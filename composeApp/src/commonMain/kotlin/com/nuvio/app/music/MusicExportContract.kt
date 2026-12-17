package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song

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
 * Music/Nuvio. On iOS an export copies an already-local/downloaded audio file or streams the
 * track's audio-only format into `Documents/MusicExports/`, which the Files app and Finder expose
 * through file sharing; there is no MP3 encoder on iOS, so an MP3 request on a non-MP3 source
 * reports [MusicExportResult.NotExportable] with a reason suggesting M4A.
 */
internal expect object MusicExporter {
    /** Starts an export that keeps running if the screen goes away. */
    fun exportInBackground(
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit = {},
        onFinished: (MusicExportResult) -> Unit,
    )

    suspend fun export(
        song: Song,
        format: MusicExportFormat = MusicExportFormat.M4a,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ): MusicExportResult
}

/** Records what an export attempt did, for the confirmation message and readable debug logs. */
internal object ExportAttempt {
    @kotlin.concurrent.Volatile
    var lastReason: String? = null
        private set

    /** Where the last successful export landed, for the confirmation message. */
    @kotlin.concurrent.Volatile
    var lastSavedLocation: String? = null
        internal set

    private val lines = mutableListOf<String>()

    fun note(message: String) {
        lines += message
    }

    fun begin(format: MusicExportFormat, videoId: String, timestampMs: Long) {
        lines.clear()
        lines += "=== export ${format.extension} $videoId $timestampMs ==="
        lastSavedLocation = null
    }

    fun markExported() {
        lines += "OK saved=$lastSavedLocation"
        lastReason = null
    }

    fun markFailed(reason: String, detail: String? = null) {
        lastReason = reason
        lines += "FAIL $reason"
        if (!detail.isNullOrEmpty()) lines += detail
    }

    fun debugText(): String = lines.joinToString("\n")
}

/** Human-readable byte size for download rows. */
internal fun formatDownloadBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1000 && index < units.lastIndex) {
        value /= 1000.0
        index++
    }
    return if (index <= 1) {
        "${kotlin.math.round(value).toLong()} ${units[index]}"
    } else {
        val tenths = kotlin.math.round(value * 10.0).toLong()
        "${tenths / 10}.${tenths % 10} ${units[index]}"
    }
}
