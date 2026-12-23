@file:Suppress("DEPRECATION")

package com.nuvio.app.music

import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlin.native.EagerInitialization
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fwrite

private const val EXPORT_DIRECTORY_NAME = "MusicExports"
private const val EXPORT_FOLDER_DISPLAY_PATH = "Documents/$EXPORT_DIRECTORY_NAME"
private const val EXPORT_DEBUG_FILE_NAME = "music-export-debug.txt"
private const val IO_BUFFER_BYTES = 64 * 1024
private const val PROGRESS_PUBLISH_INTERVAL_MS = 250L
private const val EXPORT_CONNECT_TIMEOUT_MS = 15_000L
private const val EXPORT_SOCKET_TIMEOUT_MS = 30_000L
private const val EXPORT_REQUEST_TIMEOUT_MS = 10 * 60 * 1000L
private const val MAX_FILE_NAME_BYTES = 180
private const val NO_AUDIO_FILE_REASON = "No single-file audio stream is available for this track."
private const val MP3_UNAVAILABLE_REASON =
    "MP3 encoding isn't available on iOS. Export this track as M4A instead."

/**
 * Presets the shared Downloads screen's export-folder gate on iOS.
 *
 * `MusicDownloadsScreen` only starts an export once `MusicSettings.exportTreeUri` is non-null;
 * Android gets that value from its SAF folder picker, but the iOS `DownloadLocationPicker` is an
 * empty placeholder and never reports a folder. iOS exports to the fixed, Files-visible
 * `Documents/MusicExports` folder, so seed the preference once at program startup. The value is
 * only used as the label in Music settings and for that gate; [MusicExporter] itself ignores it.
 */
@OptIn(ExperimentalStdlibApi::class)
@Suppress("unused")
@EagerInitialization
private val iosExportFolderPreference: Unit = run {
    runCatching {
        MusicSettings.init()
        if (MusicSettings.exportTreeUri.value == null) {
            MusicSettings.setExportTreeUri(EXPORT_FOLDER_DISPLAY_PATH)
        }
    }
    Unit
}

/**
 * Exports Music tracks on iOS into the app's `Documents/MusicExports/` folder, which the Files app
 * and Finder (file sharing) expose because Info.plist enables `UIFileSharingEnabled` and
 * `LSSupportsOpeningDocumentsInPlace`.
 *
 * - Tracks already on the device (a completed download under `Documents/MusicDownloads` or a
 *   local-library file) are copied to `Artist - Title.<actual extension>`; ` (2)`, ` (3)`, ... is
 *   appended instead of overwriting an existing export.
 * - YouTube tracks without a local file resolve a direct audio-only stream through
 *   [YtPlayerClient.audioStreams], preferring AAC in MP4 under the download-quality cap, and are
 *   streamed into a hidden `.part` file before being moved to their final name.
 * - M4A requests save the source container as-is: `.m4a` for AAC/MP4 (and `.webm`/`.opus` if no
 *   MP4 audio is offered). There is no MP3 encoder on iOS, so an MP3 request succeeds only when
 *   the source is already an MP3 file; otherwise it reports [MusicExportResult.NotExportable] and
 *   leaves an explanatory reason in [ExportAttempt.lastReason]. AAC is never renamed to `.mp3`.
 * - [ExportAttempt.lastSavedLocation] is the friendly `MusicExports/<file name>` path shown in the
 *   shared confirmation message; the absolute path and other detail go to [ExportAttempt] notes,
 *   which are also written to `Caches/music-export-debug.txt`.
 *
 * All file work and networking run on [musicIoDispatcher]; progress and finish callbacks are
 * delivered on the main dispatcher, and the background scope survives the screen leaving.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual object MusicExporter {
    private val exportLock = SynchronizedObject()
    private var tempCounter = 0L

    private val httpClient: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = EXPORT_CONNECT_TIMEOUT_MS
                socketTimeoutMillis = EXPORT_SOCKET_TIMEOUT_MS
                requestTimeoutMillis = EXPORT_REQUEST_TIMEOUT_MS
            }
        }
    }

    /** Survives leaving the screen: an export takes a while and must finish once started. */
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    actual fun exportInBackground(
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit,
        onFinished: (MusicExportResult) -> Unit,
    ) {
        scope.launch {
            val result = try {
                val exported = runExportAttempt(song, format) { update ->
                    withContext(Dispatchers.Main) { onUpdate(update) }
                }
                if (exported == MusicExportResult.Exported) {
                    runCatching { MusicSettings.markExported(song.videoId, format.extension) }
                }
                exported
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ExportAttempt.markFailed(
                    "${format.extension}: ${errorLabel(error)}: ${error.message.orEmpty()}",
                    error.stackTraceToString().take(4000),
                )
                runCatching { writeDebugLog(ExportAttempt.debugText()) }
                MusicExportResult.Failed
            }
            withContext(Dispatchers.Main) { onFinished(result) }
        }
    }

    actual suspend fun export(
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit,
    ): MusicExportResult = withContext(musicIoDispatcher) {
        runExportAttempt(song, format) { update ->
            withContext(Dispatchers.Main) { onUpdate(update) }
        }
    }

    private suspend fun runExportAttempt(
        song: Song,
        format: MusicExportFormat,
        report: suspend (MusicExportUpdate) -> Unit,
    ): MusicExportResult {
        runCatching { MusicSettings.init() }
        ExportAttempt.begin(format, song.videoId, Clock.System.now().toEpochMilliseconds())
        return try {
            exportCore(song, format, report)
            ExportAttempt.markExported()
            MusicExportResult.Exported
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val reason = when (error) {
                is NotExportableException -> error.message?.takeIf { it.isNotBlank() }
                    ?: "${format.extension}: this track can't be exported."
                else -> "${format.extension}: ${errorLabel(error)}: ${error.message.orEmpty()}"
            }
            ExportAttempt.markFailed(reason, error.stackTraceToString().take(4000))
            if (error is NotExportableException) {
                MusicExportResult.NotExportable
            } else {
                MusicExportResult.Failed
            }
        } finally {
            runCatching { writeDebugLog(ExportAttempt.debugText()) }
        }
    }

    private suspend fun exportCore(
        song: Song,
        format: MusicExportFormat,
        report: suspend (MusicExportUpdate) -> Unit,
    ) {
        val local = resolveLocalFile(song)
        if (local != null) {
            ExportAttempt.note("source=local path=${local.path} extension=${local.extension}")
            exportLocalFile(song, format, local, report)
            return
        }

        val id = song.videoId
        if (id.isBlank()) error("This track can't be exported.")
        if (id.startsWith("local:")) {
            error("The audio file isn't on this device anymore.")
        }
        if (id.startsWith("webdav:") || id.startsWith("navidrome:")) {
            error("This track isn't stored on this device, so it can't be exported.")
        }

        if (MusicAddonRegistry.isAddonTrack(id)) {
            report(MusicExportUpdate("Downloading…", null))
            runCatching { MusicAddonRegistry.init() }
            val stream = MusicAddonRegistry.resolveStream(id).getOrElse { failure ->
                error(failure.message?.takeIf { it.isNotBlank() } ?: "The addon didn't return a stream.")
            }
            val mime = stream.resolvedMimeType()
            ExportAttempt.note("addon stream mime=${mime ?: "unknown"} format=${stream.format ?: "?"}")
            if (mime == null || !mime.startsWith("audio/")) throw NotExportableException(NO_AUDIO_FILE_REASON)
            val extension = extensionForMime(mime, null, stream.url)
            if (format == MusicExportFormat.Mp3 && extension != "mp3") {
                throw NotExportableException(MP3_UNAVAILABLE_REASON)
            }
            downloadRemote(
                song = song,
                source = RemoteAudioSource(
                    url = stream.url,
                    extension = extension,
                    bitrate = 0L,
                    contentLength = null,
                    durationMs = song.durationMillis(),
                ),
                report = report,
            )
            return
        }

        // YouTube: audioStreams only returns direct-URL audio-only formats, so a failure here means
        // the track is unplayable or offers no single-file stream.
        report(MusicExportUpdate("Downloading…", null))
        val formats = YtPlayerClient.audioStreams(id).getOrElse { failure ->
            val message = failure.message.orEmpty()
            if (message.startsWith("No audio stream available")) {
                throw NotExportableException(NO_AUDIO_FILE_REASON)
            }
            throw failure
        }
        val picked = pickExportAudioFormat(formats) ?: throw NotExportableException(NO_AUDIO_FILE_REASON)
        val url = picked.url?.takeIf { it.isNotBlank() } ?: throw NotExportableException(NO_AUDIO_FILE_REASON)
        val extension = extensionForMime(picked.mimeBase, picked.codecs, url)
        ExportAttempt.note(
            "yt formats=${formats.size} picked itag=${picked.itag} mime=${picked.mimeType} " +
                "bitrate=${picked.bitrate} ext=$extension url=${url.take(120)}",
        )
        if (format == MusicExportFormat.Mp3 && extension != "mp3") {
            throw NotExportableException(MP3_UNAVAILABLE_REASON)
        }
        downloadRemote(
            song = song,
            source = RemoteAudioSource(
                url = url,
                extension = extension,
                bitrate = picked.bitrate.toLong(),
                contentLength = picked.contentLength,
                durationMs = song.durationMillis(),
            ),
            report = report,
        )
    }

    // ---- sources ----

    private data class LocalSource(val path: String, val extension: String)

    private data class RemoteAudioSource(
        val url: String,
        val extension: String,
        val bitrate: Long,
        val contentLength: Long?,
        val durationMs: Long,
    )

    /** A completed downloads entry or a local-library file backing [song], if the file still exists. */
    private fun resolveLocalFile(song: Song): LocalSource? {
        val downloaded = runCatching { MusicDownloads.downloadedSong(song.videoId) }.getOrNull()
        val candidates = buildList {
            downloaded?.localPath?.takeIf { it.isNotBlank() }?.let { add(it) }
            localPathFromUri(downloaded?.localUri)?.let { add(it) }
            song.localPath?.takeIf { it.isNotBlank() }?.let { add(it) }
            localPathFromUri(song.localUri)?.let { add(it) }
        }
        for (candidate in candidates) {
            val path = candidate.trim()
            if (path.isEmpty()) continue
            if (fileExists(path)) return LocalSource(path, extensionForLocalFile(path))
        }
        return null
    }

    private fun localPathFromUri(uri: String?): String? {
        val value = uri?.trim().orEmpty()
        if (value.isEmpty()) return null
        val lower = value.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return null
        if (lower.startsWith("file:")) {
            val fromUrl = runCatching { NSURL(string = value).path }.getOrNull()
            if (!fromUrl.isNullOrBlank()) return fromUrl
            return value.substringAfter("file://", value).takeIf { it.isNotBlank() }
        }
        if (value.contains("://")) return null
        return value
    }

    /** Prefers AAC in MP4 like the player and downloader, capped by the download quality setting. */
    private fun pickExportAudioFormat(formats: List<YtStreamFormat>): YtStreamFormat? {
        val capKbps = MusicSettings.downloadQuality.value.maxKbps.toLong() * 1000L
        val playable = formats.filter { !it.url.isNullOrBlank() }
        if (playable.isEmpty()) return null
        val aac = playable
            .filter { it.mimeBase.equals("audio/mp4", ignoreCase = true) }
            .sortedByDescending { it.bitrate }
        aac.firstOrNull { it.bitrate.toLong() <= capKbps }?.let { return it }
        aac.lastOrNull()?.let { return it }
        val others = playable.sortedByDescending { it.bitrate }
        return others.firstOrNull { it.bitrate.toLong() <= capKbps } ?: others.lastOrNull()
    }

    private fun extensionForLocalFile(path: String): String {
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        val valid = ext.length in 1..5 && ext.all { it in 'a'..'z' || it in '0'..'9' }
        if (!valid) return "m4a"
        return when (ext) {
            "mp4" -> "m4a"
            "oga" -> "ogg"
            "aif" -> "aiff"
            else -> ext
        }
    }

    private fun extensionForMime(mimeBase: String, codecs: String?, url: String?): String {
        val base = mimeBase.substringBefore(';').trim().lowercase()
        val codecText = codecs?.lowercase().orEmpty()
        return when {
            base == "audio/mp4" || base == "audio/x-m4a" || base == "audio/m4a" -> "m4a"
            base == "audio/aac" -> "aac"
            base == "audio/webm" -> "webm"
            base == "audio/ogg" -> if ("opus" in codecText) "opus" else "ogg"
            base == "audio/opus" -> "opus"
            base.contains("mpeg") -> "mp3"
            base == "audio/flac" || base == "audio/x-flac" -> "flac"
            base == "audio/wav" || base == "audio/x-wav" || base == "audio/wave" -> "wav"
            else -> {
                val fromUrl = url
                    ?.substringBefore('?')
                    ?.substringAfterLast('/')
                    ?.substringAfterLast('.', "")
                    ?.lowercase()
                    .orEmpty()
                when (fromUrl) {
                    "m4a", "aac" -> "m4a"
                    "mp4" -> "m4a"
                    "webm" -> "webm"
                    "opus" -> "opus"
                    "ogg", "oga" -> "ogg"
                    "mp3" -> "mp3"
                    "flac" -> "flac"
                    "wav" -> "wav"
                    else -> "m4a"
                }
            }
        }
    }

    // ---- local copy ----

    private suspend fun exportLocalFile(
        song: Song,
        format: MusicExportFormat,
        local: LocalSource,
        report: suspend (MusicExportUpdate) -> Unit,
    ) {
        if (format == MusicExportFormat.Mp3 && local.extension != "mp3") {
            throw NotExportableException(MP3_UNAVAILABLE_REASON)
        }
        report(MusicExportUpdate("Saving…", null))
        val exportDir = ensureExportDirectory()
        val baseName = fileNameBase(song)
        val tempPath = newTempPath(exportDir)
        var completed = false
        try {
            val copied = NSFileManager.defaultManager.copyItemAtPath(
                local.path,
                tempPath,
                null,
            )
            if (!copied) error("Couldn't copy the audio file.")
            val finalPath = moveToUniqueDestination(tempPath, exportDir, baseName, local.extension)
            completed = true
            ExportAttempt.lastSavedLocation = savedLocationFor(finalPath)
            ExportAttempt.note("copied ${local.path} -> $finalPath")
            report(MusicExportUpdate("Saving…", 1f))
        } finally {
            if (!completed) deleteFileIfExists(tempPath)
        }
    }

    // ---- remote stream ----

    private suspend fun downloadRemote(
        song: Song,
        source: RemoteAudioSource,
        report: suspend (MusicExportUpdate) -> Unit,
    ) {
        val exportDir = ensureExportDirectory()
        val baseName = fileNameBase(song)
        val tempPath = newTempPath(exportDir)
        var completed = false
        try {
            report(MusicExportUpdate("Downloading…", null))
            var written = 0L
            var totalBytes = source.contentLength?.takeIf { it > 0L } ?: 0L
            val clock = TimeSource.Monotonic.markNow()
            var lastReportMs = 0L
            httpClient.prepareGet(source.url).execute { response ->
                val status = response.status.value
                if (status !in 200..299) {
                    error("Download failed (HTTP $status).")
                }
                val declaredLength = response.contentLength()?.takeIf { it > 0L } ?: 0L
                if (declaredLength > 0L) totalBytes = declaredLength
                val file = fopen(tempPath, "wb") ?: error("Couldn't save the export.")
                try {
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read == -1) break
                        if (read == 0) {
                            if (!channel.awaitContent()) break
                            continue
                        }
                        val wrote = buffer.usePinned { pinned ->
                            fwrite(pinned.addressOf(0), 1.convert(), read.convert(), file)
                        }.toLong()
                        if (wrote != read.toLong()) error("Couldn't save the export.")
                        written += read
                        val elapsedMs = clock.elapsedNow().inWholeMilliseconds
                        if (elapsedMs - lastReportMs >= PROGRESS_PUBLISH_INTERVAL_MS) {
                            lastReportMs = elapsedMs
                            report(
                                MusicExportUpdate(
                                    phase = "Downloading…",
                                    fraction = progressFraction(
                                        written = written,
                                        totalBytes = totalBytes,
                                        bitrate = source.bitrate,
                                        durationMs = source.durationMs,
                                    ),
                                ),
                            )
                        }
                    }
                    fflush(file)
                } finally {
                    fclose(file)
                }
            }
            if (written <= 0L) error("The download was empty.")
            ExportAttempt.note("downloaded $written bytes")
            report(MusicExportUpdate("Saving…", null))
            val finalPath = moveToUniqueDestination(tempPath, exportDir, baseName, source.extension)
            completed = true
            ExportAttempt.lastSavedLocation = savedLocationFor(finalPath)
            ExportAttempt.note("saved=$finalPath")
            report(MusicExportUpdate("Saving…", 1f))
        } finally {
            if (!completed) deleteFileIfExists(tempPath)
        }
    }

    private fun progressFraction(
        written: Long,
        totalBytes: Long,
        bitrate: Long,
        durationMs: Long,
    ): Float? {
        if (written <= 0L) return 0f
        if (totalBytes > 0L) {
            return (written.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 0.99f)
        }
        if (bitrate > 0L && durationMs > 0L) {
            val estimatedBytes = (bitrate.toDouble() / 8.0) * (durationMs / 1000.0)
            if (estimatedBytes > 0.0) {
                return (written.toDouble() / estimatedBytes).toFloat().coerceIn(0f, 0.99f)
            }
        }
        return null
    }

    // ---- naming and files ----

    private fun fileNameBase(song: Song): String {
        val artist = sanitizeName(song.artist).trim()
        val title = sanitizeName(song.title).trim()
            .ifBlank { sanitizeName(song.videoId).trim() }
            .ifBlank { "track" }
        val combined = if (artist.isBlank()) title else "$artist - $title"
        val collapsed = collapseWhitespace(combined).trim().trim('.', ' ')
        val limited = truncateUtf8(collapsed, MAX_FILE_NAME_BYTES).trim().trim('.', ' ')
        return limited.ifBlank { "track" }
    }

    private fun sanitizeName(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            val unsafe = ch.code < 0x20 || ch == '\\' || ch == '/' || ch == ':' || ch == '*' ||
                ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|'
            out.append(if (unsafe) '_' else ch)
        }
        return out.toString()
    }

    private fun collapseWhitespace(text: String): String {
        val out = StringBuilder(text.length)
        var lastWasSpace = false
        for (ch in text) {
            if (ch.isWhitespace()) {
                if (!lastWasSpace) out.append(' ')
                lastWasSpace = true
            } else {
                out.append(ch)
                lastWasSpace = false
            }
        }
        return out.toString()
    }

    /** Limits [text] to at most [maxBytes] UTF-8 bytes without splitting a surrogate pair. */
    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (text.encodeToByteArray().size <= maxBytes) return text
        val out = StringBuilder(text.length)
        var bytes = 0
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            val width = if (ch.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
            val piece = text.substring(index, index + width)
            val pieceBytes = piece.encodeToByteArray().size
            if (bytes + pieceBytes > maxBytes) break
            out.append(piece)
            bytes += pieceBytes
            index += width
        }
        return out.toString()
    }

    private fun savedLocationFor(finalPath: String): String =
        "$EXPORT_DIRECTORY_NAME/${finalPath.substringAfterLast('/')}"

    private fun newTempPath(exportDir: String): String = synchronized(exportLock) {
        tempCounter += 1L
        // Hidden and non-audio extension so the local-library scanner ignores partial files.
        "$exportDir/.nuvio-export-$tempCounter.part"
    }

    private fun moveToUniqueDestination(
        tempPath: String,
        exportDir: String,
        baseName: String,
        extension: String,
    ): String = synchronized(exportLock) {
        val fileManager = NSFileManager.defaultManager
        var index = 1
        while (index <= 999) {
            val fileName = if (index == 1) "$baseName.$extension" else "$baseName ($index).$extension"
            val targetPath = "$exportDir/$fileName"
            if (!fileExists(targetPath)) {
                val moved = fileManager.moveItemAtPath(
                    srcPath = tempPath,
                    toPath = targetPath,
                    error = null,
                )
                if (!moved) error("Couldn't save the exported file.")
                return@synchronized targetPath
            }
            index += 1
        }
        error("Couldn't find a free file name in $EXPORT_DIRECTORY_NAME.")
    }

    private fun ensureExportDirectory(): String {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        val root = docs?.takeIf { it.isNotBlank() }?.trimEnd('/')
            ?: (NSHomeDirectory().trimEnd('/') + "/Documents")
        val path = "$root/$EXPORT_DIRECTORY_NAME"
        val fileManager = NSFileManager.defaultManager
        if (!fileExists(path)) {
            val created = fileManager.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
            if (!created && !fileExists(path)) error("Couldn't create the $EXPORT_DIRECTORY_NAME folder.")
        }
        return path
    }

    private fun fileExists(path: String): Boolean =
        runCatching { NSFileManager.defaultManager.fileExistsAtPath(path) }.getOrDefault(false)

    private fun deleteFileIfExists(path: String) {
        runCatching {
            val fileManager = NSFileManager.defaultManager
            if (fileManager.fileExistsAtPath(path)) {
                fileManager.removeItemAtPath(path, null)
            }
        }
    }

    private fun writeDebugLog(text: String) {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: return
        val path = "${caches.trimEnd('/')}/$EXPORT_DEBUG_FILE_NAME"
        runCatching {
            NSString.create(string = text).writeToFile(path, true, NSUTF8StringEncoding, null)
        }
    }

    private fun errorLabel(error: Throwable): String = error::class.simpleName ?: "Error"

    /** Raised when a track offers no single-file stream, or MP3 was requested on a non-MP3 source. */
    private class NotExportableException(message: String) : Exception(message)
}
