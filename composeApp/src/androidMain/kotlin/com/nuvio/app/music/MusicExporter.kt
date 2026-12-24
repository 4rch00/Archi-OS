package com.nuvio.app.music

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import androidx.media3.exoplayer.offline.DownloadRequest
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Result of an export attempt, so the UI can show something specific. */
enum class MusicExportResult {
    Exported,
    /** The track only offers DASH/HLS, so there is no single file to save. */
    NotExportable,
    Failed,
}

/** File format for an export. */
enum class MusicExportFormat(val label: String, val extension: String) {
    /** Straight copy of the stream: no re-encode, best quality, fastest. */
    M4a("M4A (original quality)", "m4a"),

    /** Re-encoded to MP3 for players that don't accept AAC/Opus. */
    Mp3("MP3 (compatible)", "mp3"),
}

/** What an export is doing now. [fraction] is null while the work cannot be measured yet. */
internal data class MusicExportUpdate(val phase: String, val fraction: Float?)

/**
 * Writes a finished download out to shared storage as a normal audio file.
 *
 * A finished YouTube download holds the DASH manifest plus the audio as cache spans, not one media
 * file, so an export fetches the track's muxed stream and keeps only its audio track. The fetch
 * goes through the same data source the download used: googlevideo ties a URL to the client that
 * asked for it, and any other client is answered with 403 even while the URL keeps playing.
 *
 * On Android 10+ the file is published through MediaStore, which needs no permission and makes it
 * visible to file managers and other players. Older releases fall back to a plain file under
 * Music/Nuvio.
 */
internal object MusicExporter {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val unsafeNameCharacters = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    /** Survives leaving the screen: an export takes a while and must finish once started. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Starts an export that keeps running if the screen goes away. */
    fun exportInBackground(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit = {},
        onFinished: (MusicExportResult) -> Unit,
    ) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch {
            val result = export(context, song, format) { update ->
                // Updates arrive on the main thread from the remuxer and on this IO thread from
                // the encoder, so always hop back before touching UI state.
                main.post { onUpdate(update) }
            }
            if (result == MusicExportResult.Exported) {
                MusicSettings.markExported(song.videoId, format.extension)
            }
            withContext(Dispatchers.Main.immediate) { onFinished(result) }
        }
    }

    suspend fun export(
        context: Context,
        song: Song,
        format: MusicExportFormat = MusicExportFormat.M4a,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ): MusicExportResult = withContext(Dispatchers.IO) {
        ExportAttempt.run(context, format, song.videoId) {
            onUpdate(MusicExportUpdate("Reading the download", null))
            val download = MusicDownloads.completedRequest(song.videoId)
            // A YouTube download stores the DASH manifest, so its audio only exists as cache
            // spans. Remuxing through the player reads those spans; re-resolving a URL instead
            // gets a 403 even though the download itself succeeded.
            if (download != null && !download.isMediaFile()) {
                ExportAttempt.note("remuxing cached download ${download.mimeType}")
                remuxFromCache(context, song, format, download, onUpdate)
                return@run
            }
            val stream = if (download != null) {
                val key = download.customCacheKey ?: download.uri.toString()
                ExportAttempt.note("download key=$key mime=${download.mimeType}")
                ResolvedMusicStream(
                    videoId = song.videoId,
                    url = download.uri.toString(),
                    mimeType = download.mimeType,
                    carriesVideo = download.mimeType?.startsWith("video/") == true,
                    cacheKey = key,
                )
            } else {
                ExportAttempt.note("resolving a fetchable file stream")
                MusicStreamResolver.resolveFileStream(song.videoId)
            } ?: throw NoStream
            ExportAttempt.note("stream=${stream.mimeType} url=${stream.url.take(120)}")
            when (format) {
                MusicExportFormat.M4a -> download(context, song, stream)
                MusicExportFormat.Mp3 -> exportMp3(context, song, stream, onUpdate)
            }
        }
    }

    /** Writes the cached download to shared storage as M4A, or as MP3 from that M4A. */
    private suspend fun remuxFromCache(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        download: DownloadRequest,
        onUpdate: (MusicExportUpdate) -> Unit,
    ) {
        val m4a = File.createTempFile("nuvio-remux-", ".m4a", context.cacheDir)
        try {
            // Remuxing is most of the work for M4A; for MP3 it is the first half.
            val share = if (format == MusicExportFormat.Mp3) 0.5f else 1f
            // No numeric 0 here: the transformer reports nothing until decoding starts, so a real
            // 0 would pin the bar at 0% for the whole setup. Unmeasured shows a moving bar instead.
            onUpdate(MusicExportUpdate("Extracting audio", null))
            val remuxStarted = android.os.SystemClock.elapsedRealtime()
            var lastReported = 0f
            val mime = CacheRemuxer.remuxToM4a(
                context,
                download,
                m4a,
                expectedBytes = MusicDownloads.downloadedBytes(song.videoId),
            ) { fraction ->
                if (fraction > lastReported) {
                    lastReported = fraction
                    onUpdate(MusicExportUpdate("Extracting audio", fraction * share))
                }
            }
            ExportAttempt.note(
                "remuxed $mime ${m4a.length()} bytes in " +
                    "${android.os.SystemClock.elapsedRealtime() - remuxStarted}ms"
            )
            when (format) {
                MusicExportFormat.M4a -> {
                    onUpdate(MusicExportUpdate("Saving", 0.97f))
                    m4a.inputStream().use {
                        store(context, fileName(song, "m4a"), "audio/mp4", it)
                    }
                    onUpdate(MusicExportUpdate("Saving", 1f))
                }
                MusicExportFormat.Mp3 -> {
                    onUpdate(MusicExportUpdate("Converting to MP3", share))
                    val mp3 = File.createTempFile("nuvio-mp3-", ".mp3", context.cacheDir)
                    try {
                        val encodeStarted = android.os.SystemClock.elapsedRealtime()
                        Mp3Encoder.encode(
                            input = m4a,
                            output = mp3,
                            bitrateKbps = MP3_BITRATE_KBPS,
                            title = song.title,
                            artist = song.artist,
                            album = song.albumName,
                            onProgress = { fraction ->
                                onUpdate(
                                    MusicExportUpdate(
                                        "Converting to MP3",
                                        share + fraction * (0.9f - share),
                                    )
                                )
                            },
                        )
                        ExportAttempt.note(
                            "encoded mp3 in " +
                                "${android.os.SystemClock.elapsedRealtime() - encodeStarted}ms"
                        )
                        onUpdate(MusicExportUpdate("Saving", 0.95f))
                        mp3.inputStream().use {
                            store(context, fileName(song, "mp3"), "audio/mpeg", it)
                        }
                        onUpdate(MusicExportUpdate("Saving", 1f))
                    } finally {
                        mp3.delete()
                    }
                }
            }
        } finally {
            m4a.delete()
        }
    }

    /** Thrown when the track exposes no fetchable single-file audio format. */
    private object NoStream : Exception("no single-file audio format")

    /** Records what an export attempt did, to a file readable over adb. */
    internal object ExportAttempt {
        @Volatile
        var lastReason: String? = null
            private set

        /** Where the last successful export landed, for the confirmation message. */
        @Volatile
        var lastSavedLocation: String? = null
            internal set

        private val lines = mutableListOf<String>()

        private fun logFile(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "export-debug.txt")

        fun note(message: String) {
            lines += message
        }

        suspend fun run(context: Context, format: MusicExportFormat, videoId: String, block: suspend () -> Unit): MusicExportResult {
            lines.clear()
            lines += "=== export ${format.extension} $videoId ${System.currentTimeMillis()} ==="
            lastSavedLocation = null
            return try {
                block()
                lines += "OK saved=${ExportAttempt.lastSavedLocation}"
                lastReason = null
                MusicExportResult.Exported
            } catch (error: Throwable) {
                lastReason = "${format.extension}: ${error::class.simpleName}: ${error.message}"
                lines += "FAIL $lastReason"
                lines += error.stackTraceToString().take(4000)
                if (error === NoStream) MusicExportResult.NotExportable else MusicExportResult.Failed
            } finally {
                runCatching { logFile(context).writeText(lines.joinToString("\n")) }
            }
        }
    }

    /**
     * Re-encode to MP3: the source is AAC or Opus, so it is decoded to PCM with MediaCodec and
     * encoded with LAME. This is lossy-to-lossy and slower than the copy, which is why M4A stays
     * the default.
     */
    private fun exportMp3(
        context: Context,
        song: Song,
        stream: ResolvedMusicStream,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ) {
        val temp = File.createTempFile("nuvio-export-", ".bin", context.cacheDir)
        val mp3 = File.createTempFile("nuvio-mp3-", ".mp3", context.cacheDir)
        try {
            onUpdate(MusicExportUpdate("Downloading the track", null))
            downloadToFile(song, stream, temp)
            onUpdate(MusicExportUpdate("Converting to MP3", null))
            Mp3Encoder.encode(
                input = temp,
                output = mp3,
                bitrateKbps = MP3_BITRATE_KBPS,
                title = song.title,
                artist = song.artist,
                album = song.albumName,
                onProgress = { fraction -> onUpdate(MusicExportUpdate("Converting to MP3", fraction)) },
            )
            onUpdate(MusicExportUpdate("Saving", 1f))
            mp3.inputStream().use { store(context, fileName(song, "mp3"), "audio/mpeg", it) }
        } finally {
            temp.delete()
            mp3.delete()
        }
    }

    /**
     * Reads the stream through the download cache. Bytes the app already downloaded come off
     * disk; anything missing falls through to the network. This is what makes export work for a
     * completed download even when the original URL has expired or rejects a second fetch.
     */
    private fun openCachedStream(stream: ResolvedMusicStream): InputStream? {
        val source = MusicDownloads.cacheBackedDataSource() ?: return null
        val key = stream.cacheKey ?: stream.url
        return runCatching {
            source.open(
                androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(stream.url))
                    .setKey(key)
                    .build(),
            )
            DataSourceInputStream(source)
        }.getOrNull()
    }

    /** Adapts a media3 [androidx.media3.datasource.DataSource] to an [InputStream]. */
    private class DataSourceInputStream(
        private val source: androidx.media3.datasource.DataSource,
    ) : InputStream() {
        private val buffer = ByteArray(64 * 1024)
        private var offset = 0
        private var available = 0
        private var ended = false

        override fun read(): Int {
            if (!fill()) return -1
            return buffer[offset++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val take = minOf(len, available - offset)
            System.arraycopy(buffer, offset, b, off, take)
            offset += take
            return take
        }

        private fun fill(): Boolean {
            if (offset < available) return true
            if (ended) return false
            val read = source.read(buffer, 0, buffer.size)
            if (read == androidx.media3.common.C.RESULT_END_OF_INPUT || read <= 0) {
                ended = true
                return false
            }
            offset = 0
            available = read
            return true
        }

        override fun close() {
            runCatching { source.close() }
        }
    }

    /** A download that stored a playable media file, rather than a manifest of segments. */
    private fun DownloadRequest.isMediaFile(): Boolean {
        val type = mimeType.orEmpty()
        if (type.contains("dash", ignoreCase = true)) return false
        if (type.contains("mpegurl", ignoreCase = true)) return false
        return type.startsWith("audio/") || type.startsWith("video/")
    }

    private fun downloadToFile(song: Song, stream: ResolvedMusicStream, target: File) {
        val cached = openCachedStream(stream)
        if (cached != null) {
            cached.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            ExportAttempt.note("read ${target.length()} bytes from cache")
            return
        }
        fetchToFile(stream, target)
    }

    /**
     * Fetches through the player's own network stack. googlevideo ties a URL to the client that
     * requested it, so a separate HTTP client is answered with 403 even while the same URL keeps
     * playing; using the download's data source keeps the request identical to one that works.
     */
    private fun fetchToFile(stream: ResolvedMusicStream, target: File) {
        val source = MusicDownloads.exportDataSource()
        val dataSpec = androidx.media3.datasource.DataSpec.Builder()
            .setUri(android.net.Uri.parse(stream.url))
            .setKey(stream.url)
            .build()
        source.open(dataSpec)
        try {
            val input = DataSourceInputStream(source)
            target.outputStream().use { output -> input.copyTo(output) }
        } finally {
            runCatching { source.close() }
        }
        ExportAttempt.note("fetched ${target.length()} bytes via player data source")
    }

    private fun download(context: Context, song: Song, stream: ResolvedMusicStream) {
        val container = stream.mimeType?.takeIf { it.startsWith("audio/") || it.startsWith("video/") }
        // The engine's only fetchable stream is the combined muxed one, so pull a temp copy and
        // keep just the audio track when it also carries video.
        if (stream.carriesVideo || container == null) {
            val temp = File.createTempFile("nuvio-export-", ".bin", context.cacheDir)
            try {
                downloadToFile(song, stream, temp)
                ExportAttempt.note("downloaded ${temp.length()} bytes, stripping video")
                val audioOnly = File.createTempFile("nuvio-audio-", ".m4a", context.cacheDir)
                try {
                    val mime = AudioTrackStripper.stripToAudio(temp, audioOnly)
                    ExportAttempt.note("stripped audio: $mime ${audioOnly.length()} bytes")
                    audioOnly.inputStream().use {
                        store(context, fileName(song, extensionFor(mime)), mime, it)
                    }
                } finally {
                    audioOnly.delete()
                }
            } finally {
                temp.delete()
            }
            return
        }
        val mimeType = container
        val name = fileName(song, extensionFor(mimeType))
        val cached = openCachedStream(stream)
        if (cached != null) {
            cached.use { store(context, name, mimeType, it) }
            return
        }
        val temp = File.createTempFile("nuvio-export-", ".bin", context.cacheDir)
        try {
            fetchToFile(stream, temp)
            temp.inputStream().use { store(context, name, mimeType, it) }
        } finally {
            temp.delete()
        }
    }

    private fun store(context: Context, fileName: String, mimeType: String, source: InputStream) {
        // The folder the user picked in Music settings. Downloads only start once one is picked (see MusicDownloadsScreen).
        val treeUri = MusicSettings.exportTreeUri.value ?: error("Choose a download folder first")
        ExportAttempt.lastSavedLocation = storeInChosenFolder(context, treeUri, fileName, mimeType, source)
            ?: error("The chosen download folder can't be written to. Choose it again.")
    }

    /**
     * Writes into the folder the user picked, through the access the app was given when they picked it. Returns null
     * (having read nothing) when that folder can't be written to any more.
     */
    private fun storeInChosenFolder(
        context: Context,
        treeUri: String,
        fileName: String,
        mimeType: String,
        source: InputStream,
    ): String? {
        val uri = Uri.parse(treeUri)
        val folder = runCatching {
            val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            if (granted) DocumentFile.fromTreeUri(context, uri)?.takeIf { it.isDirectory && it.canWrite() } else null
        }.getOrNull() ?: return null
        val target = folder.createFile(mimeType, fileName) ?: return null
        try {
            val output = context.contentResolver.openOutputStream(target.uri, "w")
                ?: error("Could not open the exported file")
            output.use { source.copyTo(it) }
        } catch (error: Exception) {
            runCatching { target.delete() }
            throw error
        }
        return "${folder.name ?: "Chosen folder"}/${target.name ?: fileName}"
    }

    internal fun extensionFor(mimeType: String): String = when {
        mimeType.contains("webm", ignoreCase = true) -> "webm"
        mimeType.contains("mpeg", ignoreCase = true) -> "mp3"
        else -> "m4a"
    }

    internal fun fileName(song: Song, extension: String): String {
        val artist = song.artist.trim()
        val title = song.title.trim().ifBlank { song.videoId }
        val base = if (artist.isBlank()) title else "$artist - $title"
        return "${base.replace(unsafeNameCharacters, "_").trim()}.$extension"
    }

    private const val MP3_BITRATE_KBPS = 256
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

}
