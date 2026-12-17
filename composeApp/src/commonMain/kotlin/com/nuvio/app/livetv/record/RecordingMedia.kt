package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.platform.RecordingPlatform

/**
 * Which file a recording plays from, and what the join leaves behind.
 *
 * Kept apart from the recorder so both answers can be checked without a device: getting them
 * wrong is what made a joined recording vanish from Recordings and refuse to play.
 */
internal object RecordingMedia {

    /** The name of the folder a manual export goes to, beside the recordings. */
    const val EXPORTS = "Exports"

    /** The playlist a recording is written to while it is being made. */
    const val PLAYLIST = Playlist

    /** The recording's metadata, which every folder keeps so it reads as a recording. */
    const val INFO = "info.json"

    /**
     * What the player has to read a recording's media as. A joined recording is one MPEG-TS file;
     * anything else is a playlist that keeps growing. Handing the file to the playlist parser is
     * what made a joined recording fail with "Input does not start with the #EXTM3U header".
     */
    fun mimeFor(url: String): String =
        if (url.substringBefore('?').lowercase().endsWith(".ts")) "video/mp2t"
        else "application/vnd.apple.mpegurl"

    private val invalidName = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    /**
     * The name a recording is published under, on the share and for the joined `.ts`: the show
     * and when it was recorded, so it reads as itself in a file manager.
     */
    fun showName(rec: LiveTvRecording): String = showName(rec.title, rec.startedAtMs)

    fun showName(title: String, startedAtMs: Long): String {
        val clean = title.trim()
            .replace(invalidName, "_")
            .trim('_', ' ', '.')
            .take(80)
            .ifBlank { "Recording" }
        return "$clean ${localDateDashTime(startedAtMs)}"
    }

    /** The recording's file: the show and its episode (or when it was recorded), then `.ts`. */
    fun fileName(rec: LiveTvRecording): String =
        RecordingNames.fileName(RecordingNames.baseName(rec), 1)

    /** How long after a recording's scheduled stop its final metadata may still be on its way. */
    const val SETTLE_GRACE_MS = 600_000L

    /**
     * What to take a stored recording for, given whether anything here is actually making it.
     * Returns the corrected recording, or null when the stored one is already right — or is
     * still within its scheduled time, and may be being made elsewhere.
     */
    fun settledAfterReRead(
        rec: LiveTvRecording,
        isRecordingHere: Boolean,
        now: Long = nowMs()
    ): LiveTvRecording? {
        if (!rec.isRecording || isRecordingHere) return null
        if (rec.stopAtMs > now - SETTLE_GRACE_MS) return null
        return rec.copy(
            status = RecordingStatus.DONE,
            endedAtMs = rec.endedAtMs ?: rec.stopAtMs.takeIf { it > 0L } ?: now,
            problem = earlyStopProblem(rec)
        )
    }

    /**
     * A recording this device was making when its process died: no job can resume it, so it is
     * finished now, whatever its scheduled stop. The app-closed note applies only when the
     * recording is actually short; one that had nearly finished when the process died is
     * settled without it.
     */
    fun afterInterruption(
        rec: LiveTvRecording,
        now: Long = nowMs()
    ): LiveTvRecording = rec.copy(
        status = RecordingStatus.DONE,
        endedAtMs = rec.endedAtMs ?: now,
        problem = earlyStopProblem(rec)
    )

    /** The app-closed note, only when less than most of the scheduled recording is there. */
    private fun earlyStopProblem(rec: LiveTvRecording): String? {
        if (rec.problem != null) return rec.problem
        val plannedSec = if (rec.stopAtMs > rec.startedAtMs) {
            (rec.stopAtMs - rec.startedAtMs) / 1000.0
        } else {
            0.0
        }
        return if (plannedSec > 0.0 && rec.durationSec < plannedSec * 0.9) {
            "The app closed before it finished, so it stops early"
        } else {
            null
        }
    }

    /**
     * The playlist file [rec] plays from: the join rewrites it to name the one joined file, or it
     * still lists the pieces while the recording is being made.
     */
    fun mediaPath(rec: LiveTvRecording): String = pathJoin(rec.dir, PLAYLIST)

    /** The joined media file of [rec] (the one file its pieces were folded into), when there is one. */
    fun joinedPath(rec: LiveTvRecording): String? {
        val name = rec.joinedFile?.takeIf { it.isNotBlank() } ?: return null
        val path = pathJoin(rec.dir, name)
        return path.takeIf { RecordingPlatform.isFile(it) }
    }

    /**
     * Whether the join's output may replace the recording's pieces: it has to be the size the
     * join reported, and it has to be inside the recording's own folder. A file anywhere else
     * is a copy (a manual export), so the pieces stay.
     */
    fun mayReplacePieces(joinedPath: String, reportedBytes: Long, recDir: String): Boolean {
        if (reportedBytes <= 0L) return false
        if (!RecordingPlatform.isFile(joinedPath) || LiveTvPlatform.fileLength(joinedPath) != reportedBytes) return false
        return normalizeDirPath(parentPath(joinedPath)) == normalizeDirPath(recDir)
    }

    /**
     * What the join leaves in the recording's folder: its joined file and `info.json`. Anything
     * else in there was one of the pieces it was made from.
     */
    fun piecesToDelete(recDir: String, joinedName: String): List<String> =
        RecordingPlatform.listDir(recDir)
            .filter { it != joinedName && it != INFO }
            .map { pathJoin(recDir, it) }
}
