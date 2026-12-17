package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.music.MusicPrefs
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_ui_combine_failed
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_config
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_pieces
import nuvio.composeapp.generated.resources.live_tv_ui_combine_not_ts
import nuvio.composeapp.generated.resources.live_tv_ui_combine_separate
import nuvio.composeapp.generated.resources.live_tv_ui_combine_stop_first
import org.jetbrains.compose.resources.getString

/**
 * Exports a finished recording's HLS pieces into the SMB share's `Exports` folder (Android only;
 * the local export lives in the shared [RecordingCombine]). SMB recordings are read from the
 * share; local recordings are read locally and the combined file is written to the share.
 */
internal object AndroidRecordingCombine {

    suspend fun combineToShare(
        rec: LiveTvRecording,
        onProgress: (doneBytes: Long, totalBytes: Long) -> Unit
    ): Result<CombineResult> {
        if (rec.isRecording) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_stop_first)))
        }
        val context = runCatching { MusicPrefs.applicationContext() }.getOrNull()
        val config = context?.let { SmbSettings.load(it) }
        if (config == null) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_config)))
        }

        val playlist = if (rec.smb) {
            SmbClient.readText(config, "${rec.shareDir}/${RecordingMedia.PLAYLIST}")
        } else {
            LiveTvPlatform.readTextFile(pathJoin(rec.dir, RecordingMedia.PLAYLIST))
        } ?: return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))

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

        val lengths = pieces.map { piece ->
            if (rec.smb) {
                SmbClient.length(config, "${rec.shareDir}/$piece").coerceAtLeast(0L)
            } else {
                LiveTvPlatform.fileLength(pathJoin(rec.dir, piece))
            }
        }
        val total = lengths.sum()
        if (total <= 0L) {
            return Result.failure(IllegalStateException(getString(Res.string.live_tv_ui_combine_no_pieces)))
        }

        val name = RecordingCombine.exportName(rec)
        var output: java.io.OutputStream? = null
        var remotePath: String? = null
        try {
            remotePath = uniqueRemote(config, "${RecordingMedia.EXPORTS}/$name")
            output = SmbClient.openOutputStream(config, remotePath)
                ?: error(getString(Res.string.live_tv_ui_combine_failed, "couldn't create the file"))

            var done = 0L
            var lastReport = 0L
            val coroutine = currentCoroutineContext()
            onProgress(0L, total)
            fun report(fileDone: Long) {
                done = fileDone
                val now = System.currentTimeMillis()
                if (now - lastReport >= 500L) {
                    lastReport = now
                    onProgress(done, total)
                }
            }
            for (piece in pieces) {
                coroutine.ensureActive()
                if (rec.smb) {
                    val base = done
                    done += SmbClient.copyTo(
                        config,
                        "${rec.shareDir}/$piece",
                        output!!,
                        cancelled = { !coroutine.isActive },
                    ) { fileDone -> report(base + fileDone) }
                } else {
                    File(rec.dir, piece).inputStream().use { source ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            coroutine.ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            output!!.write(buffer, 0, read)
                            report(done + read)
                        }
                    }
                }
            }
            output.flush()
            output.close()
            output = null
            onProgress(done, total)
            return Result.success(CombineResult(config.label + "/" + remotePath, done))
        } catch (error: Exception) {
            runCatching { output?.close() }
            if (remotePath != null) runCatching { SmbClient.deleteRecursively(config, remotePath) }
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

    private fun uniqueRemote(config: SmbConfig, path: String): String {
        var candidate = path
        var n = 2
        while (SmbClient.exists(config, candidate)) {
            candidate = "${path.removeSuffix(".ts")} ($n).ts"
            n++
        }
        return candidate
    }
}
