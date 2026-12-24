package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.BrowseItem
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** What a Recent row stands for: a typed search, a song that was opened, or an album, artist or playlist. */
internal enum class MusicRecentKind { QUERY, SONG, BROWSE }

/**
 * One row of the Recent list under the search box.
 *
 * [key] is what makes two entries "the same": the lowercased query, the song's id or the browse id.
 * A query row has no cover; a song row carries the whole [Song] so it can be played again without
 * a new search; a browse row carries what is needed to open its page.
 */
internal data class MusicRecentEntry(
    val key: String,
    val kind: MusicRecentKind,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val browseId: String? = null,
    val browseType: BrowseType? = null,
    val song: Song? = null,
    val savedAt: Long = 0L,
) {
    fun toBrowseItem(): BrowseItem? {
        val id = browseId ?: return null
        return BrowseItem(
            browseId = id,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnailUrl,
            type = browseType ?: BrowseType.OTHER,
        )
    }
}

/** The rules of the Recent list, kept free of Android so they can be tested on their own. */
internal object MusicRecentSearchesLogic {
    /** Typed searches kept. */
    const val MaxQueries = 12

    /** Opened songs, albums, artists and playlists kept. */
    const val MaxItems = 12

    /** Rows shown at once under the search box. */
    const val MaxShown = 12

    /** Longest query kept; anything past this is cut. */
    const val MaxQueryLength = 120

    /** A query as it is compared: trimmed, single-spaced and lowercase, so "Daft  Punk" equals "daft punk". */
    fun normalizeQuery(query: String): String =
        query.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    fun queryKey(query: String): String = "q:" + normalizeQuery(query)

    fun songKey(videoId: String): String = "s:$videoId"

    fun browseKey(browseId: String): String = "b:$browseId"

    /** The text that is kept and shown for a typed query, or null when there is nothing to keep. */
    fun cleanQuery(query: String): String? =
        query.trim().replace(Regex("\\s+"), " ").take(MaxQueryLength).trim().takeIf { it.isNotEmpty() }

    /**
     * Puts [entry] first. An older entry with the same key (ignoring case) is dropped, so a repeat
     * moves to the top instead of appearing twice. Typed searches and opened items are each capped on
     * their own, so a long run of one never pushes out the other.
     */
    fun add(current: List<MusicRecentEntry>, entry: MusicRecentEntry): List<MusicRecentEntry> {
        val others = current.filterNot { it.key.equals(entry.key, ignoreCase = true) }
        var queries = 0
        var items = 0
        return (listOf(entry) + others).filter {
            if (it.kind == MusicRecentKind.QUERY) ++queries <= MaxQueries else ++items <= MaxItems
        }
    }

    fun remove(current: List<MusicRecentEntry>, key: String): List<MusicRecentEntry> =
        current.filterNot { it.key.equals(key, ignoreCase = true) }

    /** The rows to show, newest first. */
    fun visible(entries: List<MusicRecentEntry>): List<MusicRecentEntry> =
        entries.sortedByDescending { it.savedAt }.take(MaxShown)
}

/**
 * What the user searched for and opened from search, newest first.
 *
 * Kept in SharedPreferences as one JSON string, like the queue snapshot: it is a short list that is
 * written rarely. Each YouTube account has its own. Call
 * [init] once before use; until then reads are empty and writes are dropped.
 */
internal object MusicRecentSearchesStore {
    private const val PREFS = "nuvio_music_recent_searches"
    private const val KEY_ENTRIES = "entries"

    private var prefs: SharedPreferences? = null

    /** Whose searches these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT

    private val _entries = MutableStateFlow<List<MusicRecentEntry>>(emptyList())

    /** Every kept entry, newest first. Use [MusicRecentSearchesLogic.visible] for what the screen shows. */
    val entries: StateFlow<List<MusicRecentEntry>> = _entries.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        _entries.value = decode(store.getString(MusicAccountData.name(KEY_ENTRIES, slot), null))
    }

    /** Shows [next]'s searches; the ones here stay saved. */
    @Synchronized
    fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        _entries.value = decode(store.getString(MusicAccountData.name(KEY_ENTRIES, slot), null))
    }

    /** Remembers a submitted search. Blank queries are ignored. */
    @Synchronized
    fun recordQuery(query: String) {
        val clean = MusicRecentSearchesLogic.cleanQuery(query) ?: return
        commit(
            MusicRecentSearchesLogic.add(
                _entries.value,
                MusicRecentEntry(
                    key = MusicRecentSearchesLogic.queryKey(clean),
                    kind = MusicRecentKind.QUERY,
                    title = clean,
                    savedAt = System.currentTimeMillis(),
                )
            )
        )
    }

    /** Remembers a song opened from search results. */
    @Synchronized
    fun recordSong(song: Song) {
        if (song.videoId.isBlank()) return
        commit(
            MusicRecentSearchesLogic.add(
                _entries.value,
                MusicRecentEntry(
                    key = MusicRecentSearchesLogic.songKey(song.videoId),
                    kind = MusicRecentKind.SONG,
                    title = song.title,
                    subtitle = song.artist,
                    thumbnailUrl = song.thumbnailUrl,
                    song = song,
                    savedAt = System.currentTimeMillis(),
                )
            )
        )
    }

    /** Remembers an album, artist or playlist opened from search results. */
    @Synchronized
    fun recordBrowse(item: BrowseItem) {
        if (item.browseId.isBlank()) return
        commit(
            MusicRecentSearchesLogic.add(
                _entries.value,
                MusicRecentEntry(
                    key = MusicRecentSearchesLogic.browseKey(item.browseId),
                    kind = MusicRecentKind.BROWSE,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    browseId = item.browseId,
                    browseType = item.type,
                    savedAt = System.currentTimeMillis(),
                )
            )
        )
    }

    @Synchronized
    fun remove(key: String) {
        commit(MusicRecentSearchesLogic.remove(_entries.value, key))
    }

    @Synchronized
    fun clear() {
        commit(emptyList())
    }

    private fun commit(next: List<MusicRecentEntry>) {
        _entries.value = next
        val store = prefs ?: return
        store.edit().putString(MusicAccountData.name(KEY_ENTRIES, slot), encode(next)).apply()
    }

    private fun encode(entries: List<MusicRecentEntry>): String =
        JSONArray().apply { entries.forEach { put(entryJson(it)) } }.toString()

    private fun decode(raw: String?): List<MusicRecentEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    entryFromJson(array.optJSONObject(i))?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun entryJson(entry: MusicRecentEntry): JSONObject = JSONObject().apply {
        put("key", entry.key)
        put("kind", entry.kind.name)
        put("title", entry.title)
        put("subtitle", entry.subtitle)
        put("thumbnailUrl", entry.thumbnailUrl ?: JSONObject.NULL)
        put("browseId", entry.browseId ?: JSONObject.NULL)
        put("browseType", entry.browseType?.name ?: JSONObject.NULL)
        put("savedAt", entry.savedAt)
        entry.song?.let { put("song", songJson(it)) }
    }

    private fun entryFromJson(json: JSONObject?): MusicRecentEntry? {
        if (json == null) return null
        val key = json.optString("key").takeIf { it.isNotBlank() } ?: return null
        val kind = runCatching { MusicRecentKind.valueOf(json.optString("kind")) }.getOrNull() ?: return null
        val title = json.optString("title").takeIf { it.isNotBlank() } ?: return null
        val song = songFromJson(json.optJSONObject("song"))
        if (kind == MusicRecentKind.SONG && song == null) return null
        val browseId = json.stringOrNull("browseId")
        if (kind == MusicRecentKind.BROWSE && browseId == null) return null
        return MusicRecentEntry(
            key = key,
            kind = kind,
            title = title,
            subtitle = json.optString("subtitle"),
            thumbnailUrl = json.stringOrNull("thumbnailUrl"),
            browseId = browseId,
            browseType = runCatching { BrowseType.valueOf(json.optString("browseType")) }.getOrNull(),
            song = song,
            savedAt = json.optLong("savedAt", 0L),
        )
    }

    private fun songJson(song: Song): JSONObject = JSONObject().apply {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        put("thumbnailUrl", song.thumbnailUrl ?: JSONObject.NULL)
        put("durationText", song.durationText ?: JSONObject.NULL)
        put("artistId", song.artistId ?: JSONObject.NULL)
        put("albumId", song.albumId ?: JSONObject.NULL)
        put("albumName", song.albumName ?: JSONObject.NULL)
        put("isVideo", song.isVideo)
        put("isVideoOrigin", song.isVideoOrigin)
        put("localUri", song.localUri ?: JSONObject.NULL)
        put("localPath", song.localPath ?: JSONObject.NULL)
    }

    private fun songFromJson(json: JSONObject?): Song? {
        if (json == null) return null
        val videoId = json.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        return Song(
            videoId = videoId,
            title = json.optString("title", videoId),
            artist = json.optString("artist"),
            thumbnailUrl = json.stringOrNull("thumbnailUrl"),
            durationText = json.stringOrNull("durationText"),
            artistId = json.stringOrNull("artistId"),
            albumId = json.stringOrNull("albumId"),
            albumName = json.stringOrNull("albumName"),
            isVideo = json.optBoolean("isVideo", false),
            isVideoOrigin = json.optBoolean("isVideoOrigin", false),
            localUri = json.stringOrNull("localUri"),
            localPath = json.stringOrNull("localPath"),
        )
    }

    private fun JSONObject.stringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }
}
