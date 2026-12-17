package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.platform.RecordingFileWriter
import com.nuvio.app.livetv.record.platform.RecordingPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_ui_combine_failed
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_pieces
import nuvio.composeapp.generated.resources.live_tv_ui_combine_not_ts
import nuvio.composeapp.generated.resources.live_tv_ui_combine_separate
import nuvio.composeapp.generated.resources.live_tv_ui_combine_smb_only
import nuvio.composeapp.generated.resources.live_tv_ui_combine_stop_first
import org.jetbrains.compose.resources.getString

internal data class CombineResult(val destination: String, val bytes: Long)

/**
 * Joins a finished recording's HLS segments into one MPEG-TS file.
 *
 * The output is byte-for-byte the recorded media (no re-encode), so it is exactly as large as
 * the segments. This shared part writes the export next to the local recording (in an `Exports`
 * folder); exporting to the SMB share stays in the Android actual (`RecordingSmbHost.combineToShare`).
 */
internal object RecordingCombine {

    private const val EXPORTS = RecordingMedia.EXPORTS
    private val invalidName = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    /** The name a combined export is written under. */
    fun exportName(rec: LiveTvRecording): String {
        val title = rec.title.trim()
            .replace(invalidName, "_")
            .trim('_', ' ', '.')
            .take(80)
            .ifBlank { "Recording" }
        return "$title ${localDateDashTime(rec.startedAtMs)}.ts"
    }

    /**
     * Combines a finished local recording into `<recording parent>/Exports/<Name>.ts`,
     * reporting bytes copied so far.
     */
    suspend fun combineLocal(
        rec: LiveTvRecording,
        onProgress: (doneBytes: Long, totalBytes: Long) -> Unit
    ): Result<CombineResult> {
        if (rec.isRecording) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_stop_first)))
        }
        if (rec.smb) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_smb_only)))
        }
        val playlist = LiveTvPlatform.readTextFile(pathJoin(rec.dir, RecordingMedia.PLAYLIST))
            ?: return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))
        if (isMaster(playlist)) {
            // Separate picture and sound need a remux, not a concatenation.
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_separate)))
        }
        if (playlist.contains("#EXT-X-KEY") && !playlist.contains("METHOD=NONE")) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_not_ts)))
        }
        if (playlist.contains("#EXT-X-MAP")) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))
        }
        val pieces = pieces(playlist)
        if (pieces.isEmpty()) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))
        }
        val lengths = pieces.map { piece -> LiveTvPlatform.fileLength(pathJoin(rec.dir, piece)) }
        val total = lengths.sum()
        if (total <= 0L) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))
        }

        val name = exportName(rec)
        val root = parentPath(rec.dir)
        if (root.isEmpty()) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_failed, "no recording folder")))
        }
        val dir = pathJoin(root, EXPORTS)
        RecordingPlatform.ensureDir(dir)
        val localFile = uniqueLocal(dir, name)
        var output: RecordingFileWriter? = null
        try {
            output = RecordingPlatform.openFileWriter(localFile, append = false)
                ?: error(getString(Res.string.live_tv_ui_combine_failed, "couldn't create the file"))
            var pieceBase = 0L
            var lastReport = 0L
            val coroutine = currentCoroutineContext()
            onProgress(0L, total)
            fun report(doneBytes: Long, force: Boolean = false) {
                val now = nowMs()
                if (force || now - lastReport >= 500L) {
                    lastReport = now
                    onProgress(doneBytes, total)
                }
            }
            val buffer = ByteArray(256 * 1024)
            for ((index, piece) in pieces.withIndex()) {
                coroutine.ensureActive()
                val path = pathJoin(rec.dir, piece)
                val length = lengths[index]
                var pos = 0L
                while (pos < length) {
                    coroutine.ensureActive()
                    val want = minOf(buffer.size.toLong(), length - pos).toInt()
                    val read = RecordingPlatform.readFileRange(path, pos, buffer, 0, want)
                    if (read <= 0) error(getString(Res.string.live_tv_ui_combine_failed, "a segment couldn't be read"))
                    if (!output.write(buffer, 0, read)) {
                        error(getString(Res.string.live_tv_ui_combine_failed, "the file couldn't be written"))
                    }
                    pos += read
                    report(pieceBase + pos)
                }
                pieceBase += length
            }
            output.flush()
            output.close()
            output = null
            onProgress(pieceBase, total)
            return Result.success(CombineResult(localFile, pieceBase))
        } catch (error: Exception) {
            runCatching { output?.close() }
            runCatching { RecordingPlatform.delete(localFile) }
            if (error is CancellationException) throw error
            return Result.failure(error)
        }
    }

    private fun isMaster(text: String): Boolean = text.contains("#EXT-X-STREAM-INF")

    /** The media pieces a recording's own playlist lists, in order. */
    private fun pieces(text: String): List<String> = text.lines().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) null else line
    }

    private fun uniqueLocal(dir: String, name: String): String {
        var candidate = name
        var n = 2
        while (RecordingPlatform.isFile(pathJoin(dir, candidate))) {
            candidate = "${name.removeSuffix(".ts")} ($n).ts"
            n++
        }
        return pathJoin(dir, candidate)
    }
}
