package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVMetadataCommonIdentifierAlbumName
import platform.AVFoundation.AVMetadataCommonIdentifierArtist
import platform.AVFoundation.AVMetadataCommonIdentifierTitle
import platform.AVFoundation.AVMetadataItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.commonMetadata
import platform.AVFoundation.duration
import platform.AVFoundation.metadataItemsFromArray
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * Audio on the device, for iOS.
 *
 * The app has no media library of its own, so local music is whatever audio files users drop
 * into the app's Documents folder through the Files app, Finder file sharing or "Open in Nuvio"
 * (which lands in `Documents/Inbox`). No runtime permission is needed; [hasPermission] is
 * always true. [scan] recursively walks `Documents`, skipping hidden folders, `tmp` and the
 * app's own download folders (`MusicDownloads` holds offline music downloads with their own
 * list, `nuvio_downloads` holds video downloads), reads tags and duration with AVFoundation
 * for each supported audio file, and publishes the sorted [Song] rows.
 */
@OptIn(ExperimentalForeignApi::class)
actual object LocalMusicRepository {
    private const val TAG = "LocalMusicIos"
    private const val MAX_DEPTH = 8
    private const val MAX_TRACKS = 2000
    private const val MAX_FILE_BYTES = 2L * 1024L * 1024L * 1024L
    private const val DOWNLOADS_DIRECTORY_NAME = "MusicDownloads"
    private const val VIDEO_DOWNLOADS_DIRECTORY_NAME = "nuvio_downloads"

    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "aiff", "aif", "ogg", "opus", "mp4"
    )

    /** Folder names inside Documents that the scanner never descends into. */
    private val skippedDirectoryNames = setOf(
        DOWNLOADS_DIRECTORY_NAME,
        VIDEO_DOWNLOADS_DIRECTORY_NAME,
        "tmp",
        ".Trash",
    )

    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private var scanJob: Job? = null

    private val _tracks = MutableStateFlow<List<Song>>(emptyList())
    actual val tracks: StateFlow<List<Song>> = _tracks.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    actual val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    actual val error: StateFlow<String?> = _error.asStateFlow()

    actual fun requiredPermission(): String = ""

    actual fun hasPermission(): Boolean = true

    actual fun scan() {
        synchronized(lock) {
            if (scanJob?.isActive == true) return@synchronized
            _scanning.value = true
            _error.value = null
            scanJob = scope.launch {
                try {
                    val found = withContext(musicIoDispatcher) { scanBlocking() }
                    _tracks.value = found
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    InAppLogger.warn(TAG, "local music scan failed: ${failure.message}")
                    _error.value = "The local music scan failed."
                } finally {
                    _scanning.value = false
                }
            }
        }
    }

    // ---- scanning (runs on musicIoDispatcher) ----

    private fun scanBlocking(): List<Song> {
        val fileManager = NSFileManager.defaultManager
        val root = documentsDirectoryPath()
        val rootExists = runCatching { fileManager.fileExistsAtPath(root) }.getOrDefault(false)
        if (!rootExists) {
            throw IllegalStateException("The app's Documents folder isn't available.")
        }
        val paths = ArrayList<String>()
        collectAudioFiles(fileManager, root, depth = 0, out = paths)
        val songs = paths.mapNotNull { path ->
            runCatching { songForFile(root, path) }
                .onFailure { InAppLogger.warn(TAG, "skipping $path: ${it.message}") }
                .getOrNull()
        }
        return songs.sortedWith(
            compareBy<Song>(
                { it.title.lowercase() },
                { it.artist.lowercase() },
                { it.localPath.orEmpty().lowercase() },
            )
        )
    }

    private fun documentsDirectoryPath(): String {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        val root = docs?.takeIf { it.isNotBlank() }
            ?: (NSHomeDirectory().trimEnd('/') + "/Documents")
        return root.trimEnd('/')
    }

    private fun collectAudioFiles(
        fileManager: NSFileManager,
        dirPath: String,
        depth: Int,
        out: MutableList<String>,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_TRACKS) return
        val names = runCatching { fileManager.contentsOfDirectoryAtPath(dirPath, null) }
            .getOrNull()
            ?.filterIsInstance<String>()
            ?: return
        for (name in names.sorted()) {
            if (out.size >= MAX_TRACKS) return
            if (name.isBlank() || name.startsWith(".")) continue
            val fullPath = if (dirPath.endsWith("/")) "$dirPath$name" else "$dirPath/$name"
            if (isDirectory(fileManager, fullPath)) {
                if (name in skippedDirectoryNames) continue
                collectAudioFiles(fileManager, fullPath, depth + 1, out)
            } else if (isAudioFile(name) && isScannableAudioFile(fileManager, fullPath)) {
                out += fullPath
            }
        }
    }

    private fun isDirectory(fileManager: NSFileManager, path: String): Boolean = runCatching {
        val attrs = fileManager.attributesOfItemAtPath(path, error = null)
        (attrs?.get("NSFileType") as? String) == "NSFileTypeDirectory"
    }.getOrDefault(false)

    private fun isAudioFile(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return false
        return name.substring(dot + 1).lowercase() in audioExtensions
    }

    private fun isScannableAudioFile(fileManager: NSFileManager, path: String): Boolean =
        runCatching {
            val attrs = fileManager.attributesOfItemAtPath(path, error = null)
                ?: return@runCatching false
            val size = when (val value = attrs.get("NSFileSize")) {
                is Long -> value
                is Number -> value.toLong()
                else -> return@runCatching false
            }
            size in 1L..MAX_FILE_BYTES
        }.getOrDefault(false)

    // ---- track metadata ----

    private fun songForFile(root: String, path: String): Song {
        val fileName = path.substringAfterLast('/')
        val baseName = fileName.substringBeforeLast('.', fileName).trim()
        val fallbackTitle = baseName.ifBlank { fileName.ifBlank { "Unknown track" } }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var durationText: String? = null

        val url = runCatching { NSURL.fileURLWithPath(path) }.getOrNull()
        if (url != null) {
            val asset = runCatching { AVURLAsset(uRL = url, options = null) }.getOrNull()
            if (asset != null) {
                title = metadataString(asset, AVMetadataCommonIdentifierTitle)
                artist = metadataString(asset, AVMetadataCommonIdentifierArtist)
                album = metadataString(asset, AVMetadataCommonIdentifierAlbumName)
                durationText = runCatching {
                    formatDurationSeconds(CMTimeGetSeconds(asset.duration))
                }.getOrNull()
            }
        }

        val relativePath = path.removePrefix("$root/").ifBlank { fileName }
        return Song(
            videoId = "local:ios:$relativePath",
            title = title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
            artist = artist?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
            thumbnailUrl = null,
            durationText = durationText,
            albumName = album?.takeIf { it.isNotBlank() },
            isVideo = false,
            localUri = fileUrl(path),
            localPath = path,
        )
    }

    /**
     * First non-blank [String] value among the asset's common metadata entries for [identifier]
     * (title, artist or album name). Returns null when the file has no such tag or the tags
     * can't be read, so callers fall back to the file name and "Unknown Artist".
     */
    private fun metadataString(asset: AVURLAsset, identifier: String?): String? = runCatching {
        val key = identifier?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val items = AVMetadataItem.metadataItemsFromArray(
            metadataItems = asset.commonMetadata,
            filteredByIdentifier = key,
        ).filterIsInstance<AVMetadataItem>()
        for (item in items) {
            val text = (item.value as? String)?.trim()
            if (!text.isNullOrEmpty() && !text.equals("<unknown>", ignoreCase = true)) {
                return@runCatching text
            }
        }
        null
    }.getOrNull()

    private fun formatDurationSeconds(seconds: Double): String? {
        if (seconds.isNaN() || seconds.isInfinite() || seconds <= 0.0) return null
        val totalSeconds = seconds.toLong()
        if (totalSeconds <= 0L) return null
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return if (hours > 0L) {
            "$hours:${minutes.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
        } else {
            "$minutes:${secs.toString().padStart(2, '0')}"
        }
    }

    private fun fileUrl(path: String): String =
        runCatching { NSURL.fileURLWithPath(path).absoluteString }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "file://$path"
}
