package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.platform.RecordingPlatform
import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Where each piece of a recording ended up, once the pieces are joined into one file.
 *
 * The playlist keeps naming the pieces (`seg0.ts`, `seg1.ts`…), so the player and the recordings
 * server look a piece up here and read its part of the joined file. Nothing else has to know a
 * recording is one file instead of a folder of pieces.
 *
 * A recording is only joined when its pieces can simply be put end to end: plain TS pieces of one
 * stream. Anything else (separate picture and sound, fMP4 pieces) is left as pieces, and the
 * decision is written down so it's made once.
 *
 * The index is text, one item per line, tab separated:
 *   NUVIO-JOIN 1
 *   M  JOIN | PIECES              (missing until the first pieces show which it is)
 *   B  <name>                     (the joined file's name, without ".ts")
 *   F  <no> <0|1 done> <path>     (one joined file; a second after 4 GB)
 *   P  <piece> <no> <offset> <length>
 *
 * Pieces are appended, so a join that stops part way only ever loses the piece it was on.
 * Folders are absolute paths (the shared filesystem helpers in `recording.platform` do the I/O).
 */
internal class JoinIndex private constructor(
    val mode: Mode?,
    /** The joined file's name without ".ts", so a second part keeps the same name. */
    val base: String?,
    val files: List<JoinFile>,
    val pieces: Map<String, JoinPiece>
) {
    enum class Mode { JOIN, PIECES }

    data class JoinFile(val no: Int, val done: Boolean, val path: String)
    data class JoinPiece(val name: String, val file: Int, val offset: Long, val length: Long)

    fun file(no: Int): JoinFile? = files.firstOrNull { it.no == no }

    /** How far file [no] has been written: its pieces end to end. */
    fun lengthOf(no: Int): Long =
        pieces.values.filter { it.file == no }.maxOfOrNull { it.offset + it.length } ?: 0L

    /** The file new pieces go into: the newest one not finished. */
    val current: JoinFile? get() = files.filter { !it.done }.maxByOrNull { it.no }

    companion object {
        const val NAME = "join.idx"

        /** Written once every piece is in: a folder can be checked without reading the index. */
        const val DONE_NAME = "join.ok"

        private const val HEADER = "NUVIO-JOIN 1"

        /** Pieces larger than this can't be appended to one file on many USB drives (FAT32). */
        private const val FOUR_GB = 0xFFFFFFFFL

        fun exists(dir: String): Boolean = RecordingPlatform.isFile(pathJoin(dir, NAME))

        fun finished(dir: String): Boolean = RecordingPlatform.isFile(pathJoin(dir, DONE_NAME))

        /** Starts an index for a new recording; it becomes JOIN or PIECES once pieces are in. */
        fun start(dir: String) {
            if (exists(dir)) return
            runCatching {
                RecordingPlatform.ensureDir(dir)
                LiveTvPlatform.writeTextFile(pathJoin(dir, NAME), "$HEADER\n")
            }
        }

        fun read(dir: String): JoinIndex? = runCatching {
            val text = LiveTvPlatform.readTextFile(pathJoin(dir, NAME)) ?: return null
            parse(text.lines())
        }.getOrNull()

        fun parse(lines: List<String>): JoinIndex? {
            if (lines.firstOrNull()?.trim() != HEADER) return null
            var mode: Mode? = null
            var base: String? = null
            val files = LinkedHashMap<Int, JoinFile>()
            val pieces = LinkedHashMap<String, JoinPiece>()
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                when (f.getOrNull(0)) {
                    "M" -> mode = runCatching { Mode.valueOf(f[1]) }.getOrNull()
                    "B" -> base = f.drop(1).joinToString("\t").ifBlank { null }
                    "F" -> if (f.size >= 4) f[1].toIntOrNull()?.let { no ->
                        files[no] = JoinFile(no, f[2] == "1", f.drop(3).joinToString("\t"))
                    }
                    "P" -> if (f.size >= 5) {
                        val no = f[2].toIntOrNull()
                        val off = f[3].toLongOrNull()
                        val len = f[4].toLongOrNull()
                        if (no != null && off != null && len != null) {
                            pieces[f[1]] = JoinPiece(f[1], no, off, len)
                        }
                    }
                }
            }
            return JoinIndex(mode, base, files.values.toList(), pieces)
        }

        /** Rewrites the whole index (its mode or files changed). */
        fun write(
            dir: String,
            mode: Mode?,
            base: String?,
            files: List<JoinFile>,
            pieces: Collection<JoinPiece>
        ) {
            val out = StringBuilder(HEADER).append('\n')
            mode?.let { out.append("M\t").append(it.name).append('\n') }
            base?.let { out.append("B\t").append(it).append('\n') }
            files.forEach { f ->
                out.append("F\t").append(f.no).append('\t').append(if (f.done) "1" else "0")
                    .append('\t').append(f.path).append('\n')
            }
            pieces.forEach { out.append(pieceLine(it)) }
            writeAtomically(pathJoin(dir, NAME), out.toString())
        }

        /** Appends one joined piece, so a long recording never rewrites the index. */
        fun addPiece(dir: String, p: JoinPiece) {
            runCatching {
                val writer = RecordingPlatform.openFileWriter(pathJoin(dir, NAME), append = true) ?: return@runCatching
                try {
                    val bytes = pieceLine(p).encodeToByteArray()
                    writer.write(bytes, 0, bytes.size)
                } finally {
                    writer.close()
                }
            }
        }

        private fun pieceLine(p: JoinPiece) = "P\t${p.name}\t${p.file}\t${p.offset}\t${p.length}\n"

        private fun writeAtomically(path: String, text: String) {
            LiveTvPlatform.writeTextFile(path, text)
        }

        // ── Joining ─────────────────────────────────────────────────────────────────────

        /**
         * Decides once, from the first pieces, whether the recording can be joined: plain TS of
         * one stream, put end to end. Anything else is kept as pieces and says so.
         */
        fun decide(dir: String, rec: LiveTvRecording): JoinIndex? {
            val idx = read(dir) ?: return null
            if (idx.mode != null) return idx
            val names = playlistOrder(dir)
            if (names.isEmpty()) return idx
            val text = LiveTvPlatform.readTextFile(pathJoin(dir, Playlist)).orEmpty()
            // A master (picture and sound apart) or fMP4 can't be put end to end.
            val plainTs = !text.contains("#EXT-X-STREAM-INF") && !text.contains("#EXT-X-MAP") &&
                names.all { it.endsWith(".ts", ignoreCase = true) } &&
                startsWithTsSync(pathJoin(dir, names.first()))
            return if (!plainTs) {
                write(dir, Mode.PIECES, null, emptyList(), emptyList())
                read(dir)
            } else {
                val base = RecordingNames.baseName(rec)
                val path = RecordingNames.fileName(base, 1) + RecordingNames.IN_PROGRESS
                write(dir, Mode.JOIN, base, listOf(JoinFile(1, false, path)), emptyList())
                read(dir)
            }
        }

        /**
         * Appends every finished piece, in playlist order, onto the end of the joined file and
         * removes it. Stops at the first piece that isn't complete yet, so the order is never
         * wrong and a piece can't be half-read.
         *
         * Returns the index as it now stands.
         */
        fun join(dir: String, start: JoinIndex): JoinIndex {
            var idx = start
            if (idx.mode != Mode.JOIN) return idx
            var cur = idx.current ?: return idx
            var length = idx.lengthOf(cur.no)
            for (name in playlistOrder(dir)) {
                if (idx.pieces.containsKey(name)) continue
                val piece = pathJoin(dir, name)
                if (!RecordingPlatform.isFile(piece)) break
                val size = LiveTvPlatform.fileLength(piece)
                if (size <= 0L) break
                try {
                    append(dir, cur, length, piece, size)
                } catch (e: Exception) {
                    // Some drives can't hold a file past 4 GB: carry on in a second one.
                    if (length > 0 && length + size > FOUR_GB) {
                        runCatching { trim(dir, cur, length) }
                        val no = idx.files.size + 1
                        val next = JoinFile(
                            no,
                            false,
                            RecordingNames.fileName(idx.base ?: "Recording", no) +
                                RecordingNames.IN_PROGRESS
                        )
                        write(dir, idx.mode, idx.base, idx.files + next, idx.pieces.values)
                        idx = read(dir) ?: return idx
                        cur = next
                        length = 0L
                        append(dir, cur, length, piece, size)
                    } else {
                        throw e
                    }
                }
                addPiece(dir, JoinPiece(name, cur.no, length, size))
                length += size
                // Only now that the bytes are safely in the joined file.
                runCatching { RecordingPlatform.delete(piece) }
            }
            return read(dir) ?: idx
        }

        private fun append(dir: String, file: JoinFile, offset: Long, piecePath: String, size: Long) {
            val out = RecordingPlatform.openRandomAccessWriter(pathJoin(dir, file.path))
                ?: error("the joined file couldn't be opened")
            try {
                val buf = ByteArray(1 shl 20)
                var pos = 0L
                while (pos < size) {
                    val want = minOf(buf.size.toLong(), size - pos).toInt()
                    val n = RecordingPlatform.readFileRange(piecePath, pos, buf, 0, want)
                    if (n <= 0) error("the piece couldn't be read")
                    if (!out.writeAt(offset + pos, buf, 0, n)) error("the joined file couldn't be written")
                    pos += n
                }
                if (out.length() < offset + size) {
                    throw IllegalStateException("the joined file came out short")
                }
            } finally {
                out.close()
            }
        }

        /** Cuts off anything past [length], left by a join that stopped part way. */
        private fun trim(dir: String, file: JoinFile, length: Long) {
            val out = RecordingPlatform.openRandomAccessWriter(pathJoin(dir, file.path)) ?: return
            try {
                if (out.length() != length) out.truncate(length)
            } finally {
                out.close()
            }
        }

        /**
         * Every piece is in: the joined file takes its final name and the folder is marked done.
         * Safe to call again; a recording that is still being made is left alone.
         */
        fun finish(dir: String, rec: LiveTvRecording, idx: JoinIndex? = read(dir)): JoinIndex? {
            if (idx == null) return null
            if (finished(dir)) return idx
            if (rec.isRecording) return idx
            when (idx.mode) {
                // Nothing was recorded.
                null -> {
                    if (playlistOrder(dir).isEmpty()) markDone(dir)
                    return idx
                }
                Mode.PIECES -> {
                    markDone(dir)
                    return idx
                }
                Mode.JOIN -> Unit
            }
            // Pieces still here that haven't gone in yet: the join stopped at the first
            // missing piece, so everything after that gap is unjoined. If every piece is
            // present, joining simply hasn't finished — leave it for the next pass. If there
            // is a gap, finalize what joined: the recording ends at the gap rather
            // than never being cleaned up at all (leaving `.part` staging files behind).
            val order = playlistOrder(dir)
            // A gap is a piece that neither joined (its file was consumed) nor is on disk.
            val hasGap = order.any { it !in idx.pieces && !RecordingPlatform.isFile(pathJoin(dir, it)) }
            val unjoinedPresent = order.any { it !in idx.pieces && RecordingPlatform.isFile(pathJoin(dir, it)) }
            if (unjoinedPresent && !hasGap) return idx
            // Per-piece durations from the playlist being replaced, for the playlist below.
            val durations = playlistDurations(dir)
            val files = idx.files.filter { f ->
                f.done || idx.pieces.values.any { it.file == f.no }
            }.map { f ->
                if (f.done) return@map f
                trim(dir, f, idx.lengthOf(f.no))
                val wanted = f.path.removeSuffix(RecordingNames.IN_PROGRESS)
                val finalPath = unique(dir, wanted)
                if (!RecordingPlatform.moveFile(pathJoin(dir, f.path), pathJoin(dir, finalPath))) {
                    throw IllegalStateException("couldn't name the joined file")
                }
                f.copy(done = true, path = finalPath)
            }
            if (files.isEmpty()) {
                if (order.none { RecordingPlatform.isFile(pathJoin(dir, it)) }) markDone(dir)
                return idx
            }
            val keptPieces = idx.pieces.values.filter { piece -> files.any { it.no == piece.file } }
            LiveTvLoadReport.add(
                "Recording join finish ${fileNameOf(dir)}: kept ${keptPieces.size} piece(s) in " +
                    "${files.size} file(s), dropped ${idx.pieces.size - keptPieces.size} unjoined, gap=$hasGap"
            )
            write(dir, idx.mode, idx.base, files, keptPieces)
            // Left-overs: the joined files, the index and the playlist are all this folder
            // needs now. Stale ".part" staging files from interrupted uploads go too: at
            // finish time nothing is being written any more.
            val keep = files.map { it.path }.toSet()
            RecordingPlatform.listDir(dir)
                .filter { it !in keep && it !in META_KEEP && RecordingPlatform.isFile(pathJoin(dir, it)) }
                .forEach { deleteQuietly(pathJoin(dir, it)) }
            writeJoinedPlaylist(dir, files, keptPieces, durations, rec.durationSec)
            markDone(dir)
            return read(dir)
        }

        /**
         * A media name as a playlist segment line. Names carry spaces and dashes, and strict
         * clients (mpv/libcurl) reject those raw in a segment URL; the recordings server
         * URL-decodes the request path, so the encoded form still finds the file.
         */
        private fun encodeSegmentName(name: String): String =
            name.encodeURLParameter(spaceToPlus = false)

        /**
         * The one-entry VOD playlist for a joined recording's file: the text written both on this
         * device and on a share, so a recording plays and seeks wherever it is kept.
         */
        fun vodPlaylistText(mediaName: String, durationSec: Double): String {
            val seconds = durationSec.coerceAtLeast(0.0)
            // HLS counts the target duration in whole seconds, rounded up.
            val target = kotlin.math.ceil(seconds).toInt().coerceAtLeast(1)
            return buildString {
                append("#EXTM3U\n")
                append("#EXT-X-VERSION:6\n")
                append("#EXT-X-TARGETDURATION:$target\n")
                append("#EXT-X-PLAYLIST-TYPE:VOD\n")
                append("#EXTINF:").append(formatFixed3(seconds))
                    .append(",\n")
                append(encodeSegmentName(mediaName)).append('\n')
                append("#EXT-X-ENDLIST\n")
            }
        }

        /**
         * A one-entry media playlist naming the recording's one file.
         *
         * EXT-X-TARGETDURATION is the recording's whole length, and `#EXT-X-ENDLIST` marks it
         * finished so nothing treats it as a live stream still growing. Without these the player
         * has no length to seek within.
         */
        private fun writeVodPlaylist(dir: String, mediaName: String, durationSec: Double) {
            writeAtomically(pathJoin(dir, Playlist), vodPlaylistText(mediaName, durationSec))
        }

        /** Files a finished folder keeps besides the joined files: metadata, index, playlist. */
        private val META_KEEP = setOf("info.json", NAME, DONE_NAME, Playlist)

        /**
         * The finished recording's playlist: one entry per piece, each a byte range of its
         * joined file. Seeking then lands on a piece boundary (~8s) instead of making the
         * player scan a multi-GB single TS segment from the start, which read as a lock-up
         * on fast-forward. Durations come from the pre-join playlist when they were kept,
         * else they are estimated from piece lengths against the whole recording.
         */
        private fun writeJoinedPlaylist(
            dir: String,
            files: List<JoinFile>,
            pieces: List<JoinPiece>,
            durations: Map<String, Double>,
            totalDurationSec: Double
        ) {
            val byNo = files.associateBy { it.no }
            val ordered = pieces.sortedWith(compareBy<JoinPiece>({ it.file }, { it.offset }))
            if (ordered.isEmpty()) {
                files.firstOrNull()?.let { writeVodPlaylist(dir, it.path, totalDurationSec) }
                return
            }
            val totalLen = ordered.sumOf { it.length }.coerceAtLeast(1L)
            fun durationOf(piece: JoinPiece): Double {
                durations[piece.name]?.takeIf { it > 0.0 }?.let { return it }
                return if (totalDurationSec > 0.0) {
                    (totalDurationSec * piece.length.toDouble() / totalLen.toDouble()).coerceAtLeast(0.001)
                } else {
                    // No recorded duration to scale by: estimate at ~10 Mbps.
                    (piece.length.toDouble() / 1_250_000.0).coerceAtLeast(0.001)
                }
            }
            val target = ordered.maxOfOrNull { durationOf(it) }
                ?.let { kotlin.math.ceil(it).toInt() }?.coerceAtLeast(1) ?: 1
            val text = buildString {
                append("#EXTM3U\n")
                append("#EXT-X-VERSION:6\n")
                append("#EXT-X-TARGETDURATION:$target\n")
                append("#EXT-X-PLAYLIST-TYPE:VOD\n")
                for (piece in ordered) {
                    val file = byNo[piece.file] ?: continue
                    append("#EXTINF:${formatFixed3(durationOf(piece))},\n")
                    append("#EXT-X-BYTERANGE:${piece.length}@${piece.offset}\n")
                    append(encodeSegmentName(file.path)).append('\n')
                }
                append("#EXT-X-ENDLIST\n")
            }
            writeAtomically(pathJoin(dir, Playlist), text)
        }

        /** The per-piece durations the current playlist lists, by piece name. */
        private fun playlistDurations(dir: String): Map<String, Double> {
            val lines = LiveTvPlatform.readTextFile(pathJoin(dir, Playlist))?.lines().orEmpty()
            val out = LinkedHashMap<String, Double>()
            var pending: Double? = null
            for (raw in lines) {
                val line = raw.trim()
                when {
                    line.startsWith("#EXTINF:") ->
                        pending = line.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull()
                    line.isNotEmpty() && !line.startsWith("#") -> {
                        pending?.let { out[line] = it }
                        pending = null
                    }
                }
            }
            return out
        }

        /** Writes the VOD playlist for a recording that was joined before this was recorded. */
        fun rewritePlaylist(dir: String, durationSec: Double): Boolean {
            val idx = read(dir) ?: return false
            if (idx.mode != Mode.JOIN) return false
            val file = idx.files.firstOrNull { it.done }?.path
                ?: idx.files.firstOrNull()?.path
                ?: return false
            if (!RecordingPlatform.isFile(pathJoin(dir, file))) return false
            // Only when the playlist isn't the per-piece byte-range one yet: an old
            // one-entry playlist gets rewritten, a current one is left alone, so this
            // can run on every start.
            val current = LiveTvPlatform.readTextFile(pathJoin(dir, Playlist)).orEmpty()
            if (idx.pieces.isEmpty()) {
                if (current.contains(file) && current.contains("#EXT-X-ENDLIST")) return false
            } else if (current.contains("#EXT-X-BYTERANGE") && current.contains("#EXT-X-ENDLIST")) {
                return false
            }
            writeJoinedPlaylist(dir, idx.files, idx.pieces.values.toList(), playlistDurations(dir), durationSec)
            return true
        }

        /** "Name.ts", with " (2)" added when that name is already in the folder. */
        private fun unique(dir: String, wanted: String): String {
            if (!RecordingPlatform.isFile(pathJoin(dir, wanted))) return wanted
            val stem = wanted.removeSuffix(".ts")
            var n = 2
            while (RecordingPlatform.isFile(pathJoin(dir, "$stem ($n).ts"))) n++
            return "$stem ($n).ts"
        }

        private fun markDone(dir: String) {
            runCatching { LiveTvPlatform.writeTextFile(pathJoin(dir, DONE_NAME), "") }
        }

        /** Recording metadata and joined files: everything a folder needs, besides pieces. */
        fun isMeta(name: String): Boolean =
            name == "info.json" || name == NAME || name == DONE_NAME ||
                name.endsWith(".m3u8") || name.endsWith(".tmp") || name.endsWith(".part") ||
                name.endsWith(".idx.tmp")

        /** The pieces index.m3u8 lists, in order. */
        fun playlistOrder(dir: String): List<String> =
            LiveTvPlatform.readTextFile(pathJoin(dir, Playlist)).orEmpty().lines()
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() && !it.startsWith("#") && !it.contains('/') &&
                        !it.endsWith(".m3u8")
                }
    }
}

/**
 * Looks a recording's piece up for the recordings server once it is inside the joined file
 * instead of being a file of its own, so the playlist keeps working while recording.
 */
internal object RecordingPieces {

    /** Where a piece is: all of it, or the given part of it. */
    data class Part(val file: String, val offset: Long, val length: Long)

    private data class Cached(val modified: Long, val size: Long, val index: JoinIndex)
    private val lock = SynchronizedObject()
    private val cache = HashMap<String, Cached>()

    private fun index(dir: String): JoinIndex? {
        val path = pathJoin(dir, JoinIndex.NAME)
        if (!RecordingPlatform.isFile(path)) return null
        val key = normalizeDirPath(dir)
        val modified = LiveTvPlatform.fileLastModified(path)
        val size = LiveTvPlatform.fileLength(path)
        synchronized(lock) {
            cache[key]?.takeIf { it.modified == modified && it.size == size }?.let { return it.index }
        }
        val idx = JoinIndex.read(dir) ?: return null
        synchronized(lock) { cache[key] = Cached(modified, size, idx) }
        return idx
    }

    /**
     * The part of the joined file holding piece [name], or null when it isn't joined (a piece
     * still on its own, or a recording kept as pieces).
     */
    fun find(dir: String, name: String): Part? {
        val idx = index(dir) ?: return null
        if (idx.mode != JoinIndex.Mode.JOIN) return null
        // Only pieces the index knows: index.m3u8 and info.json are files of their own.
        val piece = idx.pieces[name] ?: return null
        val file = idx.file(piece.file) ?: return null
        if (piece.length <= 0L) return null
        // Not renamed yet: the name in the index is the one being written.
        val joined = pathJoin(dir, file.path)
        if (!RecordingPlatform.isFile(joined)) return null
        return Part(joined, piece.offset, piece.length)
    }
}

/** The recording's playlist file name, shared so the index and the recorder agree. */
internal const val Playlist = "index.m3u8"
