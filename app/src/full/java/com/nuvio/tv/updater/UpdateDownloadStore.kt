package com.nuvio.tv.updater

import com.nuvio.tv.core.i18n.tr
import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One in-flight update download, wherever it was started (the card or the background job). */
data class UpdateDownloadProgress(
    val tag: String,
    val downloadedBytes: Long,
    val totalBytes: Long?
) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0 }
            ?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) }
}

/**
 * Keeps the downloaded update APK in app storage and remembers which release it belongs to, so a download made in the
 * background can be installed later, from the banner or by the idle install job.
 */
@Singleton
class UpdateDownloadStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updatePreferences: UpdatePreferences,
    private val apkDownloader: ApkDownloader
) {
    // Files storage instead of cache, which the system may clear before the update is installed.
    private val updatesDir: File get() = File(context.filesDir, "updates")

    // The banner and the background job can ask for the same download; the second one waits and reuses the file.
    private val downloadMutex = Mutex()

    private val _progress = MutableStateFlow<UpdateDownloadProgress?>(null)
    /** Shared so the card shows the background job's progress instead of sitting at 0%. */
    val progress: StateFlow<UpdateDownloadProgress?> = _progress.asStateFlow()

    fun destinationFor(update: AppUpdate): File {
        val sanitized = update.assetName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val safeName = sanitized.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "update.apk"
        return File(updatesDir, safeName)
    }

    /** Returns the already downloaded APK for this release, or null when missing, incomplete or tampered. */
    suspend fun downloadedFileFor(update: AppUpdate): File? {
        val pending = updatePreferences.downloadedUpdate.first() ?: return null
        if (pending.tag != update.tag) return null
        val file = File(pending.apkPath)
        val expectedSize = update.assetSizeBytes
        if (!file.isFile || (expectedSize != null && file.length() != expectedSize)) return null
        val expectedSha = update.assetSha256 ?: pending.sha256 ?: return null
        return verifyFileSha256(file, expectedSha)
    }

    /** Returns the downloaded APK when it is newer than the installed one and still matches its digest. */
    suspend fun pendingInstall(): Pair<String, File>? {
        val pending = updatePreferences.downloadedUpdate.first() ?: return null
        val file = File(pending.apkPath)
        if (!file.isFile || !VersionUtils.isRemoteNewer(pending.tag, BuildConfig.VERSION_NAME)) return null
        val verified = verifyFileSha256(file, pending.sha256) ?: return null
        val packageCheck = UpdateApkVerifier.verify(context, verified)
        if (packageCheck.isFailure) {
            Log.w(TAG, "Pending update failed verification: ${packageCheck.exceptionOrNull()?.message}")
            return null
        }
        return pending.tag to verified
    }

    private suspend fun verifyFileSha256(file: File, expected: String?): File? {
        val normalized = Checksum.fromDigest(expected) ?: return null
        val actual = withContext(Dispatchers.IO) { Checksum.sha256(file) } ?: return null
        return file.takeIf { Checksum.matches(normalized, actual) }
    }

    suspend fun download(
        update: AppUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> }
    ): Result<File> = downloadMutex.withLock {
        downloadedFileFor(update)?.let { return@withLock Result.success(it) }
        // Never in the background until nothing is left: the card then takes the way without a file.
        if (isTight(update)) return@withLock Result.failure(IllegalStateException("Too little room to keep the update"))
        val destination = destinationFor(update)
        _progress.value = UpdateDownloadProgress(update.tag, 0L, update.assetSizeBytes)
        try {
            apkDownloader.download(update.assetUrl, destination, update.assetSha256) { downloaded, total ->
                _progress.value = UpdateDownloadProgress(
                    tag = update.tag,
                    downloadedBytes = downloaded,
                    totalBytes = total ?: update.assetSizeBytes
                )
                onProgress(downloaded, total)
            }.onSuccess { file ->
                updatesDir.listFiles()?.filter { it != file }?.forEach { it.delete() }
                updatePreferences.setDownloadedUpdate(update.tag, file.absolutePath, update.assetSha256)
            }
        } finally {
            _progress.value = null
        }
    }

    /** The file itself, the system's copy of it and what it compiles from that: with less room than this, an update fails. */
    fun isTight(update: AppUpdate): Boolean {
        val size = update.assetSizeBytes ?: return false
        return update.assetSha256 != null && context.filesDir.usableSpace < size * 3 + SPARE_BYTES
    }

    /** The way for devices with little room, see [ApkInstaller.installWhileLoading]. */
    suspend fun installWhileLoading(update: AppUpdate, onProgress: (Long, Long?) -> Unit): Result<Unit> = downloadMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                clearLocked()
                runCatching { coil3.SingletonImageLoader.get(context).diskCache?.clear() }
                val size = requireNotNull(update.assetSizeBytes)
                val missing = size + SPARE_BYTES / 2 - context.filesDir.usableSpace
                if (missing > 0) error(tr("The TV has too little free space: about {0} MB more are needed. Delete an app you don't use, then try again.", missing / 1_000_000 + 1))
                ApkInstaller.installWhileLoading(context, size) { output -> apkDownloader.stream(update.assetUrl, output, update.assetSha256, onProgress) }
            }
        }
    }

    /** Drops the downloaded APK once it is installed, outdated, or no longer wanted. */
    suspend fun clear() {
        downloadMutex.withLock {
            clearLocked()
        }
    }

    private suspend fun clearLocked() {
        updatesDir.deleteRecursively()
        updatePreferences.setDownloadedUpdate(null, null, null)
    }

    suspend fun clearIfInstalled() {
        downloadMutex.withLock {
            val pending = updatePreferences.downloadedUpdate.first()
            if (pending == null) {
                removeStaleFiles(updatesDir, null)
                return@withLock
            }
            when (pendingCleanupAction(pending.tag, BuildConfig.VERSION_NAME)) {
                PendingCleanupAction.UNRESOLVED -> {
                    Log.w(TAG, "Keeping pending update: version metadata could not be resolved")
                    return@withLock
                }
                PendingCleanupAction.CLEAR -> {
                    clearLocked()
                    return@withLock
                }
                PendingCleanupAction.KEEP -> Unit
            }
            val active = runCatching {
                val file = File(pending.apkPath).canonicalFile
                val dir = updatesDir.canonicalFile
                file.takeIf { it.path.startsWith(dir.path + File.separator) }
            }.getOrNull()
            if (active == null || !active.exists()) {
                Log.w(TAG, "Keeping update files: pending apk path could not be resolved")
                return@withLock
            }
            removeStaleFiles(updatesDir, active.absolutePath)
        }
    }

    /**
     * Removes APKs left over from an update that has already been installed, an abandoned
     * download, or a file no longer referenced by [UpdatePreferences]. The active pending APK
     * (if still newer and present) is kept.
     */
    private suspend fun removeStaleFiles(dir: File, activePath: String?) = withContext(Dispatchers.IO) {
        // A path that was supplied but cannot be resolved means the active file's identity is
        // unknown. Deleting anything in that state could remove a pending/interrupted install.
        if (activePath != null && runCatching { File(activePath).canonicalFile }.getOrNull() == null) {
            return@withContext
        }
        val stale = staleUpdateFiles(dir, activePath)
        var freed = 0L
        var removed = 0
        stale.forEach { file ->
            val size = if (file.isDirectory) {
                file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } else {
                file.length()
            }
            if (runCatching { file.deleteRecursively() }.getOrDefault(false)) {
                freed += size
                removed++
            }
        }
        if (removed > 0) {
            Log.i(TAG, "Removed $removed stale update file(s) (${freed / (1024 * 1024)} MB)")
        }
    }

    internal enum class PendingCleanupAction { KEEP, CLEAR, UNRESOLVED }

    internal companion object {
        private const val TAG = "UpdateDownload"
        private const val SPARE_BYTES = 150_000_000L

        internal fun pendingCleanupAction(tag: String, installedVersion: String): PendingCleanupAction {
            val remote = VersionUtils.parse(tag) ?: return PendingCleanupAction.UNRESOLVED
            val installed = VersionUtils.parse(installedVersion) ?: return PendingCleanupAction.UNRESOLVED
            return if (remote > installed) PendingCleanupAction.KEEP else PendingCleanupAction.CLEAR
        }

        internal fun staleUpdateFiles(dir: File, activePath: String?): List<File> {
            val children = dir.listFiles()?.toList().orEmpty()
            if (activePath == null) {
                return children.filter { file ->
                    runCatching { file.canonicalFile }.getOrNull() != null
                }
            }
            val keep = runCatching { File(activePath).canonicalFile }.getOrNull()
                ?: return emptyList()
            return children.filter { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@filter false
                canonical != keep
            }
        }
    }
}
