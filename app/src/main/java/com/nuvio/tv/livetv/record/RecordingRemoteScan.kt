package com.nuvio.tv.livetv.record

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.IOException

/**
 * Reads recordings made on another device from the SMB recording folder.
 *
 * One recording whose details can't be read (missing, half-written by another TV, or malformed)
 * is skipped so the rest of the share still refreshes. Only when none of the folders with details
 * can be read does the last read error fail the whole scan, leaving the recordings already on
 * screen in place.
 */
internal object RecordingRemoteScan {
    /** What the scan needs from the share; swapped out in tests so no SMB server is needed. */
    internal class Source(
        /** Folder paths directly under [root] ("" for the TV layout, "recordings" for phone layout). */
        val listFolders: (root: String) -> List<String>,
        /** Reads a folder's info.json; null when the folder isn't a recording (no info.json). Throws if unreadable. */
        val readInfo: (relativePath: String) -> String?,
        /** Reads an optional file, such as a join index or playlist. */
        val readOptional: (relativePath: String) -> String?,
        val writeText: (relativePath: String, text: String) -> Boolean,
        val localDirFor: (id: String) -> String,
        val isRecordingHere: (id: String) -> Boolean,
    )

    fun read(
        source: Source,
        roots: List<String> = listOf("", "recordings"),
    ): List<LiveTvRecording> {
        val out = ArrayList<LiveTvRecording>()
        var readable = 0
        var unreadable: Exception? = null
        for (root in roots) {
            for (path in source.listFolders(root)) {
                // The path's last segment is the folder name; some servers return odd `name`s
                // for a subfolder listing.
                val id = path.trimEnd('/').substringAfterLast('/')
                if (id.isBlank() || id.startsWith(".") || id == "Exports") continue
                val remoteDir = if (root.isEmpty()) id else "$root/$id"
                try {
                    val info = source.readInfo("$remoteDir/info.json") ?: continue
                    val json = JSONObject(info)
                    // Details were readable even if this entry is skipped below: one bad entry
                    // must not fail the whole refresh once something else can be read.
                    readable++
                    // A path with no local files: playback reads the playlist and pieces from the share.
                    val localDir = source.localDirFor(id)
                    val rec = LiveTvRecording.fromJson(json, localDir) ?: continue
                    // The recording's own id from info.json, not the folder name. The folder is
                    // named after the show, so using it as the id made the same recording look
                    // like two: the one made here (rec1796…) and this one (named after the show).
                    val found = rec.copy(smb = true, dir = localDir, smbDir = remoteDir)
                    // A folder on the share that says RECORDING with no end is finished: the
                    // metadata was uploaded before the recording was closed off. Nothing here
                    // is making it (this TV would have it in `jobs`), so it would otherwise
                    // read as "recording now" forever, on every device. Settling waits until
                    // its scheduled stop has passed (plus a grace for the final upload), so a
                    // recording in progress elsewhere is never stamped here (see
                    // RecordingMedia.settledAfterReRead).
                    val fixed = RecordingMedia.settledAfterReRead(found, isRecordingHere = source.isRecordingHere(found.id))
                    if (fixed != null) attempt {
                        source.writeText("$remoteDir/info.json", fixed.toJson().toString())
                    }
                    // Point it at the folder it was actually found in: the name comes from the
                    // folder, not an older id, so its metadata and media are read from there.
                    val settled = (fixed ?: found).copy(smbDir = remoteDir)
                    // A recording joined into one file but still saying it has none: the
                    // player would ask for the pieces, which the join removed, and sit on
                    // "Loading". The index on the share says which file is the recording.
                    if (settled.joinedFile.isNullOrBlank() && !settled.isRecording) {
                        val index = attempt { source.readOptional("$remoteDir/${JoinIndex.NAME}") }
                        val parsed = index?.let { text -> attempt { JoinIndex.parse(text.lines()) } }
                        val one = parsed?.files?.firstOrNull { it.done }?.path
                            ?: parsed?.files?.firstOrNull()?.path
                        if (one != null) {
                            val pointed = settled.copy(joinedFile = one)
                            attempt {
                                source.writeText("$remoteDir/info.json", pointed.toJson().toString())
                            }
                            // Joined before the VOD playlist existed: rewrite it on the share
                            // so the recording seeks. A bare .ts plays but cannot be scrubbed.
                            rewritePlaylist(source, remoteDir, one, settled.durationSec)
                            out += pointed
                            continue
                        }
                    }
                    out += settled
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One recording whose details can't be read (missing, half-written by another TV)
                    // is skipped; only when none of them can be read does the whole refresh count
                    // as failed.
                    unreadable = e
                }
            }
        }
        if (readable == 0) unreadable?.let { throw it }
        return out.distinctBy { it.id }
    }

    private fun rewritePlaylist(source: Source, remoteDir: String, mediaName: String, durationSec: Double) {
        val current = attempt { source.readOptional("$remoteDir/index.m3u8") }.orEmpty()
        // Already pointing at the file and marked finished: nothing to do.
        if (current.contains(mediaName) && current.contains("#EXT-X-ENDLIST")) return
        attempt {
            source.writeText("$remoteDir/index.m3u8", JoinIndex.vodPlaylistText(mediaName, durationSec))
        }
    }

    /** Like [runCatching] but a cancelled refresh is never turned into a skipped file. */
    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * Reads a text file on the share, throwing when it exists but can't be read. [SmbClient.readText]
     * keeps its old all-or-nothing null answer for optional files; details need to distinguish
     * "not a recording folder" (null) from "this recording is unreadable" (throws).
     */
    fun readInfoText(config: SmbConfig, relative: String): String? {
        val target = SmbClient.file(config, relative)
        if (!target.exists()) return null
        val length = target.length()
        if (length < 0L || length > MAX_INFO_BYTES) throw IOException("The recording details could not be read")
        return target.openRandomAccess("r").use { raf ->
            val bytes = ByteArray(length.toInt())
            raf.readFully(bytes)
            // Some editors write a BOM; it would stop the JSON parser at the first byte.
            String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }

    /**
     * Lists a root's folders, isolating one folder whose type can't be read and letting a failed
     * root listing fail the scan instead of looking like an empty share.
     */
    fun listFolders(config: SmbConfig, root: String): List<String> {
        val base = SmbClient.file(config, root)
        // The phone layout's `recordings/` folder may not exist on a TV-layout share.
        if (root.isNotEmpty() && !base.exists()) return emptyList()
        return base.listFiles().orEmpty().mapNotNull { child ->
            attempt { child.path.takeIf { child.isDirectory } }
        }
    }

    private const val MAX_INFO_BYTES = 8L * 1024 * 1024
}
