package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.jsonBoolean
import com.nuvio.app.livetv.platform.jsonDouble
import com.nuvio.app.livetv.platform.jsonLong
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a recording is up to. */
enum class RecordingStatus { RECORDING, DONE, FAILED }

/**
 * One recording: what it is (show, channel, times) and how it went. Saved as `info.json` in the
 * recording's own folder, next to its pieces and playlist, so a folder is complete on its own.
 */
data class LiveTvRecording(
    val id: String,
    val channelKey: String,
    val channelName: String,
    val channelLogo: String?,
    val title: String,
    val episode: String? = null,
    val description: String? = null,
    /** The show's times in the guide (0 when recorded with no guide listing). */
    val programStartMs: Long = 0L,
    val programStopMs: Long = 0L,
    /** When recording began, and when it stops (or stopped). */
    val startedAtMs: Long,
    val stopAtMs: Long,
    val endedAtMs: Long? = null,
    val status: RecordingStatus = RecordingStatus.RECORDING,
    /** Length recorded so far, and its size on disk. */
    val durationSec: Double = 0.0,
    val sizeBytes: Long = 0L,
    /** Why it failed or stopped early, in plain words. */
    val problem: String? = null,
    /** The folder it's in (absolute path). */
    val dir: String,
    /** Recorded by a series rule (its id): "keep the last N" applies. */
    val seriesId: String? = null,
    /** Downloaded from the provider's catch-up (rather than recorded as it aired). */
    val fromCatchup: Boolean = false,
    /** Mirrored to the configured SMB share; local media pieces may have been removed. */
    val smb: Boolean = false,
    /**
     * Folder on the share holding the media, relative to the configured recording folder
     * (for example `recordings/abc` or `abc`). Null means the recording's [id]; older
     * recordings predate this field.
     */
    val smbDir: String? = null,
    /**
     * The one file the recording's pieces were joined into when it finished, as a name inside
     * [dir]. The pieces and playlists it replaced are gone, so this is the recording's media:
     * what the player opens and what has to be kept.
     */
    val joinedFile: String? = null
) {
    val isRecording: Boolean get() = status == RecordingStatus.RECORDING

    fun toJson(): JsonObject = buildJsonObject {
        put("id", id); put("channelKey", channelKey); put("channelName", channelName)
        put("channelLogo", channelLogo ?: ""); put("title", title)
        put("episode", episode ?: ""); put("description", description ?: "")
        put("programStartMs", programStartMs); put("programStopMs", programStopMs)
        put("startedAtMs", startedAtMs); put("stopAtMs", stopAtMs)
        put("endedAtMs", endedAtMs ?: 0L); put("status", status.name)
        put("durationSec", durationSec); put("sizeBytes", sizeBytes)
        put("problem", problem ?: "")
        put("seriesId", seriesId ?: "")
        put("fromCatchup", fromCatchup)
        put("smb", smb)
        put("smbDir", smbDir ?: "")
        put("joinedFile", joinedFile ?: "")
    }

    companion object {
        /** Reads `info.json`; [dir] is the folder the recording lives in (not stored in the file). */
        fun fromJson(o: JsonObject, dir: String): LiveTvRecording? = runCatching {
            LiveTvRecording(
                id = o.jsonString("id"),
                channelKey = o.jsonString("channelKey"),
                channelName = o.jsonString("channelName"),
                channelLogo = o.jsonString("channelLogo").ifBlank { null },
                title = o.jsonString("title").ifBlank { "Recording" },
                episode = o.jsonString("episode").ifBlank { null },
                description = o.jsonString("description").ifBlank { null },
                programStartMs = o.jsonLong("programStartMs"),
                programStopMs = o.jsonLong("programStopMs"),
                startedAtMs = o.jsonLong("startedAtMs"),
                stopAtMs = o.jsonLong("stopAtMs"),
                endedAtMs = o.jsonLong("endedAtMs").takeIf { it > 0 },
                status = runCatching { RecordingStatus.valueOf(o.jsonString("status")) }.getOrDefault(RecordingStatus.DONE),
                durationSec = o.jsonDouble("durationSec", 0.0),
                sizeBytes = o.jsonLong("sizeBytes"),
                problem = o.jsonString("problem").ifBlank { null },
                dir = dir,
                seriesId = o.jsonString("seriesId").ifBlank { null },
                fromCatchup = o.jsonBoolean("fromCatchup", false),
                smb = o.jsonBoolean("smb", false),
                smbDir = o.jsonString("smbDir").ifBlank { null },
                joinedFile = o.jsonString("joinedFile").ifBlank { null },
            )
        }.getOrNull()

        /** Reads `info.json` text; null when the text isn't a recording's metadata. */
        fun fromJsonText(text: String, dir: String): LiveTvRecording? =
            runCatching { liveTvJson.parseToJsonElement(text) as? JsonObject }.getOrNull()?.let { fromJson(it, dir) }
    }
}

/** Folder on the share holding this recording's media (TV root layout or mobile `recordings/`). */
internal val LiveTvRecording.shareDir: String
    get() = (smbDir ?: if (smb) "recordings/$id" else id).trim('/')
