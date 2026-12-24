package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * The YouTube Music song each imported track became, kept across imports and across services so the same song in
 * three playlists, or on Spotify and on Apple Music, is searched once. A match found by an import is reused for the
 * same title and artist when the length agrees (a live or extended take of the same name is a different song). A
 * match the listener picked by hand is pinned: it wins in every later import and an import never replaces it.
 *
 * It lives in one small file, written once per playlist rather than once per song, by writing a temporary file and
 * renaming it so a crash never leaves half a file.
 */
internal class MusicImportMatches private constructor(private val file: File) {
    private class Entry(
        val song: Song,
        /** The length of the track that was searched for, which a later track must agree with. */
        val seconds: Double?,
        val pinned: Boolean,
    )

    private val lock = Any()
    private var entries: LinkedHashMap<String, Entry>? = null
    private var dirty = false

    private fun all(): LinkedHashMap<String, Entry> = entries ?: read().also { entries = it }

    /** The song the listener picked for this track, whatever its length. */
    fun pinned(title: String, artist: String): Song? = synchronized(lock) {
        keyOf(title, artist)?.let { all()[it] }?.takeIf { it.pinned }?.song
    }

    /** The song an earlier import found for this track, when it was a recording of the same length. */
    fun remembered(title: String, artist: String, seconds: Double?): Song? = synchronized(lock) {
        val entry = keyOf(title, artist)?.let { all()[it] } ?: return@synchronized null
        when {
            entry.pinned -> entry.song
            !sameLength(entry.seconds, seconds) -> null
            // earlier versions could keep another artist's song here; such a match is searched for again
            !MusicImportMatcher.plausible(title, artist, entry.song) -> null
            else -> entry.song
        }
    }

    /** Notes what an import found. A pinned song is never replaced here. */
    fun remember(title: String, artist: String, seconds: Double?, song: Song) = synchronized(lock) {
        val key = keyOf(title, artist) ?: return@synchronized
        if (song.videoId.isBlank()) return@synchronized
        val map = all()
        val old = map[key]
        if (old?.pinned == true) return@synchronized
        if (old != null && old.song.videoId == song.videoId && old.seconds == seconds) return@synchronized
        map.remove(key)
        map[key] = Entry(song, seconds, pinned = false)
        // the oldest matches go first, and hand picks are kept
        if (map.size > MAX_ENTRIES) {
            val iterator = map.entries.iterator()
            while (map.size > MAX_ENTRIES && iterator.hasNext()) {
                if (!iterator.next().value.pinned) iterator.remove()
            }
        }
        dirty = true
    }

    /** From now on [song] is the match for this track, in this import and every later one. */
    fun pin(title: String, artist: String, seconds: Double?, song: Song) = synchronized(lock) {
        val key = keyOf(title, artist) ?: return@synchronized
        if (song.videoId.isBlank()) return@synchronized
        val map = all()
        map.remove(key)
        map[key] = Entry(song, seconds, pinned = true)
        dirty = true
        flushLocked()
    }

    /** Lets imports search for this track again; the song stays as a plain remembered match. */
    fun unpin(title: String, artist: String) = synchronized(lock) {
        val key = keyOf(title, artist) ?: return@synchronized
        val map = all()
        val old = map[key]?.takeIf { it.pinned } ?: return@synchronized
        map[key] = Entry(old.song, old.seconds, pinned = false)
        dirty = true
        flushLocked()
    }

    /** Forgets every remembered match but keeps the hand picks. */
    fun forgetAutomatic() = synchronized(lock) {
        val map = all()
        if (map.values.removeAll { !it.pinned }) dirty = true
        flushLocked()
    }

    fun count(): Int = synchronized(lock) { all().size }

    /** A song an import put in for [title] by [artist]; [suspect] when it looks like another artist's song. */
    class Imported(val title: String, val artist: String, val videoId: String, val suspect: Boolean)

    /** Everything imports have matched, for the review of Liked Songs. A song picked by hand is never suspect. */
    fun imported(): List<Imported> = synchronized(lock) { all().map { (key, entry) -> Triple(key, entry.song, entry.pinned) } }
        .map { (key, song, pinned) ->
            val title = key.substringBeforeLast('|')
            val artist = key.substringAfterLast('|')
            Imported(title, artist, song.videoId, !pinned && !MusicImportMatcher.plausible(title, artist, song))
        }

    /** Writes what changed since the last write. */
    fun flush() = synchronized(lock) { flushLocked() }

    private fun flushLocked() {
        if (!dirty) return
        val map = entries ?: return
        runCatching {
            val array = JSONArray()
            map.forEach { (key, entry) ->
                array.put(
                    JSONObject()
                        .put("k", key)
                        .put("id", entry.song.videoId)
                        .put("t", entry.song.title)
                        .put("a", entry.song.artist)
                        .put("img", entry.song.thumbnailUrl ?: JSONObject.NULL)
                        .put("len", entry.song.durationText ?: JSONObject.NULL)
                        .put("alb", entry.song.albumName ?: JSONObject.NULL)
                        .put("s", entry.seconds ?: JSONObject.NULL)
                        .put("p", entry.pinned)
                )
            }
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "${file.name}.tmp")
            temporary.writeText(array.toString())
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText())
                temporary.delete()
            }
            dirty = false
        }
    }

    private fun read(): LinkedHashMap<String, Entry> {
        val map = LinkedHashMap<String, Entry>()
        runCatching {
            if (!file.exists()) return map
            val array = JSONArray(file.readText())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val key = item.optString("k", "").takeIf { it.isNotBlank() } ?: continue
                val id = item.optString("id", "").takeIf { it.isNotBlank() } ?: continue
                val song = Song(
                    videoId = id,
                    title = item.optString("t", ""),
                    artist = item.optString("a", ""),
                    thumbnailUrl = item.optString("img", "").takeIf { it.isNotBlank() },
                    durationText = item.optString("len", "").takeIf { it.isNotBlank() },
                    albumName = item.optString("alb", "").takeIf { it.isNotBlank() },
                )
                val seconds = if (item.isNull("s")) null else item.optDouble("s")
                map[key] = Entry(song, seconds, item.optBoolean("p", false))
            }
        }
        return map
    }

    companion object {
        private const val MAX_ENTRIES = 20_000
        private const val SAME_LENGTH_SECONDS = 3.0

        @Volatile
        private var shared: MusicImportMatches? = null

        fun get(context: Context): MusicImportMatches =
            shared ?: synchronized(this) {
                shared ?: MusicImportMatches(File(context.applicationContext.filesDir, "music_import_matches.json"))
                    .also { shared = it }
            }

        /** For a test: a store on its own file. */
        internal fun forFile(file: File): MusicImportMatches = MusicImportMatches(file)

        internal fun keyOf(title: String, artist: String): String? =
            if (title.isBlank() || artist.isBlank()) null else MusicMatchKeys.song(title, artist)

        /** A track whose length is not known agrees with any length. */
        internal fun sameLength(a: Double?, b: Double?): Boolean =
            a == null || b == null || abs(a - b) <= SAME_LENGTH_SECONDS

        /** A track length in seconds, or null when the service gave none. */
        internal fun secondsOf(durationMs: Long): Double? = durationMs.takeIf { it > 0L }?.let { it / 1000.0 }
    }
}
