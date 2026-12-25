package com.nuvio.tv.core.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class VlcEngineUiState(
    val installed: Boolean = false,
    val versionName: String? = null,
    val downloading: Boolean = false,
    val awaitingInstall: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val error: String? = null
) {
    val progressFraction: Float?
        get() = totalBytes?.takeIf { it > 0L }?.let { total ->
            (downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * Downloads and hands off the optional VLC engine add-on APK to Android's package installer.
 *
 * The engine is a separate signed package (BuildConfig.VLC_ENGINE_PACKAGE) distributed from
 * its own companion feed, separate from the main app update feed, with one APK per ABI. Android
 * requires native libraries to be installed as
 * part of an APK, so the engine cannot be a plain zip of .so files.
 */
@Singleton
class VlcEngineManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gitHubReleaseApi: GitHubReleaseApi,
    private val okHttpClient: OkHttpClient
) {
    private val _state = MutableStateFlow(VlcEngineUiState())
    val state: StateFlow<VlcEngineUiState> = _state.asStateFlow()

    private val installMutex = Mutex()

    fun refresh() {
        val installed = VlcEngineRuntime.isInstalled(context)
        val version = if (installed) VlcEngineRuntime.installedVersionName(context) else null
        if (installed) {
            clearCachedInstaller()
        } else {
            clearStaleCachedInstaller()
        }
        _state.update { old ->
            if (installed) {
                old.copy(
                    installed = true,
                    versionName = version,
                    downloading = false,
                    awaitingInstall = false,
                    error = null
                )
            } else {
                old.copy(installed = false, versionName = null)
            }
        }
    }

    /** The downloaded add-on APK is disposable once Android has installed the add-on. */
    private fun clearCachedInstaller() {
        val bytes = cachedInstallerBytes()
        if (deleteCachedInstaller(context.cacheDir)) {
            Log.i(TAG, "Removed cached VLC engine installer (${bytes / (1024 * 1024)} MB)")
        }
    }

    private fun clearStaleCachedInstaller() {
        val file = File(File(context.cacheDir, ENGINE_CACHE_DIR), ENGINE_APK)
        val age = System.currentTimeMillis() - file.lastModified()
        if (file.exists() && age > STALE_INSTALLER_MS) clearCachedInstaller()
    }

    private fun cachedInstallerBytes(): Long =
        File(context.cacheDir, ENGINE_CACHE_DIR)
            .walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }

    /** Loads the installed engine's libraries before switching to VLC; records a load error. */
    fun loadForUse(): Result<Unit> {
        val result = VlcEngineRuntime.ensureLoaded(context)
        if (result.isFailure) {
            _state.update {
                it.copy(
                    error = result.exceptionOrNull()?.message
                        ?: "VLC engine couldn't be loaded."
                )
            }
        }
        return result
    }

    /**
     * Fetches the engine APK matching the installed app ABI, verifies its SHA-256, and opens
     * Android's installer screen. The app checks [refresh] when it returns to the foreground.
     */
    suspend fun downloadAndInstall(): Result<Unit> {
        refresh()
        if (_state.value.installed) return Result.success(Unit)
        if (_state.value.downloading) return Result.success(Unit)

        if (!canRequestPackageInstalls()) {
            openUnknownSourcesSettings()
            _state.update {
                it.copy(
                    error = "Allow installs from this app, then tap Download again.",
                    awaitingInstall = false
                )
            }
            return Result.failure(IllegalStateException(_state.value.error))
        }

        return installMutex.withLock {
            if (VlcEngineRuntime.isInstalled(context)) {
                refresh()
                return@withLock Result.success(Unit)
            }
            _state.update {
                it.copy(
                    downloading = true,
                    awaitingInstall = false,
                    downloadedBytes = 0L,
                    totalBytes = null,
                    error = null
                )
            }
            try {
                val asset = findEngineAsset()
                    ?: error("No VLC engine download is available for this device yet.")
                val expectedSha = expectedSha256(asset)
                    ?: error("The VLC engine download has no safety checksum.")
                val downloadUrl = validatedDownloadUrl(asset.browserDownloadUrl)
                val apk = withContext(Dispatchers.IO) {
                    downloadAsset(asset, downloadUrl, expectedSha)
                }
                _state.update { it.copy(downloading = false, downloadedBytes = apk.length()) }
                VlcEngineRuntime.validateDownloadedEngine(context, apk).getOrThrow()
                launchSystemInstaller(apk)
                _state.update { it.copy(awaitingInstall = true, error = null) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                clearCachedInstaller()
                _state.update { it.copy(downloading = false, awaitingInstall = false) }
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't download the VLC engine. Try again."
                Log.w(TAG, "VLC engine install failed: $message", e)
                clearCachedInstaller()
                _state.update {
                    it.copy(
                        downloading = false,
                        awaitingInstall = false,
                        error = message
                    )
                }
                Result.failure(e)
            }
        }
    }

    suspend fun findEngineAsset(): GitHubAssetDto? {
        val owner = BuildConfig.VLC_ENGINE_REPO_OWNER
        val repo = BuildConfig.VLC_ENGINE_REPO_NAME
        if (owner.isBlank() || repo.isBlank()) {
            error("No VLC engine download feed is configured.")
        }
        val response = gitHubReleaseApi.getReleases(
            owner = owner,
            repo = repo
        )
        if (!response.isSuccessful) {
            error("Couldn't check for the VLC engine download (${response.code()})")
        }
        val abi = installedAbi(context)
        return response.body().orEmpty()
            .asSequence()
            .filterNot { it.draft }
            .mapNotNull { release -> chooseEngineAsset(release.assets, abi) }
            .firstOrNull()
    }

    private fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    private fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "Couldn't open unknown-sources settings", it) }
    }

    private fun expectedSha256(asset: GitHubAssetDto): String? {
        val digest = asset.digest?.trim().orEmpty()
        val sha = digest.removePrefix("sha256:").trim()
        return sha.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch.lowercaseChar() in 'a'..'f' } }
    }

    private fun validatedDownloadUrl(raw: String): okhttp3.HttpUrl {
        val url = raw.trim().toHttpUrlOrNull()
            ?: error("The VLC engine download address is invalid.")
        if (!url.isHttps) error("The VLC engine download address is not secure.")
        val host = url.host.lowercase()
        if (host != "github.com" && !host.endsWith(".githubusercontent.com")) {
            error("The VLC engine download address isn't from the configured release feed.")
        }
        return url
    }

    private fun downloadAsset(asset: GitHubAssetDto, url: okhttp3.HttpUrl, expectedSha256: String): File {
        val directory = File(context.cacheDir, ENGINE_CACHE_DIR).apply { mkdirs() }
        val destination = File(directory, ENGINE_APK)
        if (destination.exists()) destination.delete()

        val request = Request.Builder().url(url).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("VLC engine download failed (HTTP ${response.code})")
            }
            val body = response.body ?: error("VLC engine download was empty")
            val total = body.contentLength().takeIf { it > 0L } ?: asset.size
            val digest = MessageDigest.getInstance("SHA-256")
            _state.update { it.copy(totalBytes = total) }

            var downloaded = 0L
            var lastReportAt = 0L
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReportAt >= 200L) {
                            lastReportAt = now
                            _state.update {
                                it.copy(downloadedBytes = downloaded, totalBytes = total)
                            }
                        }
                    }
                    output.flush()
                }
            }
            _state.update { it.copy(downloadedBytes = downloaded, totalBytes = total) }
            val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                destination.delete()
                error("The VLC engine download failed its safety check. Try again.")
            }
        }
        return destination
    }

    private fun launchSystemInstaller(apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    internal companion object {
        private const val TAG = "VlcEngine"
        private const val ENGINE_CACHE_DIR = "vlc-engine"
        private const val ENGINE_APK = "vlc-engine.apk"
        private const val STALE_INSTALLER_MS = 24L * 60 * 60 * 1000

        internal fun deleteCachedInstaller(cacheDir: File): Boolean {
            val dir = File(cacheDir, ENGINE_CACHE_DIR)
            return dir.exists() && dir.deleteRecursively()
        }

        private val abiToken = Regex(
            "(?:^|[-_.])(arm64-v8a|armeabi-v7a|x86_64|x86)(?=$|[-_.])",
            RegexOption.IGNORE_CASE
        )

        /** Chooses the engine add-on APK for the exact installed ABI, never another/unknown ABI. */
        fun chooseEngineAsset(assets: List<GitHubAssetDto>, abi: String?): GitHubAssetDto? {
            val normalized = normalizeAbi(abi) ?: return null
            val matches = assets.filter { asset ->
                asset.name.endsWith(".apk", ignoreCase = true) &&
                    asset.name.startsWith("vlc-engine-", ignoreCase = true) &&
                    assetToken(asset.name) == normalized
            }
            return matches.singleOrNull()
        }

        fun assetToken(name: String): String? =
            abiToken.find(name)?.groupValues?.getOrNull(1)?.lowercase()

        fun normalizeAbi(raw: String?): String? {
            val abi = raw?.trim()?.lowercase().orEmpty()
            return when (abi) {
                "arm64-v8a", "arm64" -> "arm64-v8a"
                "armeabi-v7a", "armeabi", "arm" -> "armeabi-v7a"
                "x86_64", "x64" -> "x86_64"
                "x86", "i386", "i686" -> "x86"
                else -> null
            }
        }

        fun installedAbi(context: Context): String? {
            val appInfo = context.applicationInfo
            val nativeDir = appInfo.nativeLibraryDir?.takeIf { it.isNotBlank() }?.let(::File)?.name
            normalizeAbi(
                when (nativeDir?.lowercase()) {
                    "arm64" -> "arm64-v8a"
                    "arm" -> "armeabi-v7a"
                    "x86_64" -> "x86_64"
                    "x86" -> "x86"
                    else -> null
                }
            )?.let { return it }

            val supported = Build.SUPPORTED_ABIS?.toList().orEmpty()
            val preferred = if (Process.is64Bit()) {
                supported.filter { it == "arm64-v8a" || it == "x86_64" }
            } else {
                supported.filter { it == "armeabi-v7a" || it == "x86" }
            }
            return preferred.firstNotNullOfOrNull(::normalizeAbi) ?: supported.firstNotNullOfOrNull(::normalizeAbi)
        }
    }
}
