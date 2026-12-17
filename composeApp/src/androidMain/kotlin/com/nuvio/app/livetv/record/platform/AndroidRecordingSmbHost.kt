package com.nuvio.app.livetv.record.platform

import android.content.Context
import com.nuvio.app.livetv.record.AndroidRecordingCombine
import com.nuvio.app.livetv.record.CombineResult
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.SmbClient
import com.nuvio.app.livetv.record.SmbConfig
import com.nuvio.app.livetv.record.SmbMirror
import com.nuvio.app.livetv.record.SmbSettings
import com.nuvio.app.music.MusicPrefs
import java.io.File

/**
 * Android SMB side of recordings: the configured share ([SmbSettings]), the mirror thread
 * ([SmbMirror]), share scanning for recordings made on other devices (via [SmbClient]), deleting
 * share copies, and exporting combines to the share's `Exports` folder.
 */
internal object AndroidRecordingSmbHost : RecordingSmbHost {
    private fun context(): Context? = runCatching { MusicPrefs.applicationContext() }.getOrNull()

    private fun config(): SmbConfig? = context()?.let { SmbSettings.load(it) }

    override fun isConfigured(): Boolean = config() != null

    override fun label(): String = config()?.label.orEmpty()

    override fun stagingDir(): String =
        context()?.let { File(it.filesDir, "recordings_smb").absolutePath }.orEmpty()

    override fun remoteRoot(): String =
        context()?.let { File(it.filesDir, "recordings_remote").absolutePath }.orEmpty()

    override fun startMirror(localDir: String, remoteDir: String, onProblem: (String) -> Unit): RecordingMirror {
        val cfg = config() ?: return NoSmbMirror
        return SmbMirror(cfg, File(localDir), remoteDir, onProblem = onProblem)
    }

    override fun scanRemote(): List<LiveTvRecording> {
        val cfg = config() ?: return emptyList()
        val root = remoteRoot()
        return listOf("", "recordings").flatMap { folder ->
            SmbClient.listDirs(cfg, folder).mapNotNull { dir ->
                // The path's last segment is the folder name; some servers return odd `name`s
                // for a subfolder listing.
                val name = dir.path.trimEnd('/').substringAfterLast('/')
                if (name.isBlank() || name.startsWith(".") || name == "Exports") return@mapNotNull null
                val remoteDir = if (folder.isEmpty()) name else "$folder/$name"
                val info = SmbClient.readText(cfg, "$remoteDir/info.json") ?: return@mapNotNull null
                val localDir = File(root, name).absolutePath
                LiveTvRecording.fromJsonText(info, localDir)?.let { rec ->
                    // The folder is named after the show, so it is no longer the recording's
                    // id. Take the id from info.json, which records it, and fall back to the
                    // folder name only for folders written before that.
                    val id = rec.id.ifBlank { name }
                    rec.copy(id = id, smb = true, dir = localDir, smbDir = remoteDir)
                }
            }
        }.distinctBy { it.id }
    }

    override fun deleteRemote(shareDir: String): Boolean {
        val cfg = config() ?: return false
        return runCatching { SmbClient.deleteRecursively(cfg, shareDir) }.getOrDefault(false)
    }

    override suspend fun combineToShare(
        rec: LiveTvRecording,
        onProgress: (doneBytes: Long, totalBytes: Long) -> Unit
    ): Result<CombineResult> = AndroidRecordingCombine.combineToShare(rec, onProgress)
}

private object NoSmbMirror : RecordingMirror {
    override fun start() = Unit
    override fun stop() = Unit
    override fun stopAndWait(timeoutMs: Long): Boolean = true
    override fun finish(): Boolean = false
}
