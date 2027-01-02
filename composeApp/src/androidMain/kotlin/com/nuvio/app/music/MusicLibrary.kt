package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** One track as it is kept in the local Music library. */
@Serializable
data class StoredSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val isVideo: Boolean = false,
    val localUri: String? = null,
    val localPath: String? = null,
    /**
     * When the song was put in its playlist, in epoch milliseconds. 0 means unknown: songs saved
     * before this field existed, and songs a sync brought in. Only playlists stamp it.
     */
    val addedAt: Long = 0L
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artist = com.nuvio.app.music.engine.data.innertube.InnertubeParser.stripHandles(artist) ?: artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName?.takeUnless { it.trim().startsWith("@") },
        isVideo = isVideo,
        localUri = localUri,
        localPath = localPath
    )
}

@Serializable
data class StoredPlaylist(
    val id: String,
    val name: String,
    val songs: List<StoredSong> = emptyList(),
    val createdAt: Long = 0L,
    /** Brought in from another service (a Spotify link, a Navidrome server) rather than made here. */
    val imported: Boolean = false,
    /**
     * Where an import came from, as the name shown on its chip ("Spotify", "Navidrome"). Null for
     * playlists saved before this was recorded; the Imported page then shows a neutral chip.
     */
    val sourceLabel: String? = null,
    /** How many of the source's songs were matched to a playable song. Null when it was not recorded. */
    val matchedCount: Int? = null,
    /** How many of the source's songs had no match. Null when it was not recorded. */
    val notFoundCount: Int? = null,
    /** True when an import was cancelled part way, so the counts cover only the songs reached. */
    val importStopped: Boolean = false
)

/** When each song of this playlist was added, by video id. Songs with an unknown time (0) are left out. */
internal fun StoredPlaylist.addedAtByVideoId(): Map<String, Long> {
    val map = HashMap<String, Long>()
    for (song in songs) {
        if (song.addedAt > 0L) map.putIfAbsent(song.videoId, song.addedAt)
    }
    return map
}

/**
 * Gives songs that have no add time the playlist's creation time, the best guess for data saved
 * before add times were recorded. A playlist with no creation time either keeps 0 (unknown).
 * Songs that already have a time are untouched, so running it again changes nothing. The same list
 * instance is returned when there is nothing to fill in.
 */
internal fun backfillAddedAt(playlists: List<StoredPlaylist>): List<StoredPlaylist> {
    val needsFill = playlists.any { p -> p.createdAt > 0L && p.songs.any { it.addedAt <= 0L } }
    if (!needsFill) return playlists
    return playlists.map { p ->
        if (p.createdAt <= 0L || p.songs.none { it.addedAt <= 0L }) {
            p
        } else {
            p.copy(songs = p.songs.map { if (it.addedAt <= 0L) it.copy(addedAt = p.createdAt) else it })
        }
    }
}

/**
 * Keeps add times across a library sync. Synced songs arrive without one, so a song the same
 * playlist already held here gets its old time back. [incoming] playlists with no match are
 * returned as they are.
 */
internal fun carryAddedAt(previous: List<StoredPlaylist>, incoming: List<StoredPlaylist>): List<StoredPlaylist> {
    val known = previous.associate { it.id to it.addedAtByVideoId() }
    return incoming.map { p ->
        val times = known[p.id]
        if (times.isNullOrEmpty() || p.songs.none { it.addedAt <= 0L && times.containsKey(it.videoId) }) {
            p
        } else {
            p.copy(songs = p.songs.map { s ->
                val old = if (s.addedAt <= 0L) times[s.videoId] else null
                if (old != null) s.copy(addedAt = old) else s
            })
        }
    }
}

/**
 * The pure part of [MusicLibrary.addToPlaylist]: [playlist] with [song] at the end, stamped [now],
 * or null when the playlist already has the song.
 */
internal fun withSongAdded(playlist: StoredPlaylist, song: StoredSong, now: Long): StoredPlaylist? {
    if (playlist.songs.any { it.videoId == song.videoId }) return null
    return playlist.copy(songs = playlist.songs + song.copy(addedAt = now))
}

/**
 * The pure part of [MusicLibrary.removeFromPlaylist]: [playlist] without the song [videoId], or null
 * when the playlist does not hold it.
 */
internal fun withSongRemoved(playlist: StoredPlaylist, videoId: String): StoredPlaylist? {
    if (playlist.songs.none { it.videoId == videoId }) return null
    return playlist.copy(songs = playlist.songs.filterNot { it.videoId == videoId })
}

/**
 * The pure part of [MusicLibrary.moveInPlaylist]: [playlist] with the song at [fromIndex] moved so it
 * sits at [toIndex] (the song's position once the move is done). Add times travel with the song. Null
 * when either index is outside the list or they are the same, so there is nothing to save.
 */
internal fun withSongMoved(playlist: StoredPlaylist, fromIndex: Int, toIndex: Int): StoredPlaylist? {
    val songs = playlist.songs
    if (fromIndex !in songs.indices || toIndex !in songs.indices || fromIndex == toIndex) return null
    val reordered = songs.toMutableList()
    reordered.add(toIndex, reordered.removeAt(fromIndex))
    return playlist.copy(songs = reordered)
}

/**
 * The pure part of [MusicLibrary.renamePlaylist]: [playlist] under the trimmed [name], or null when
 * the name is blank or is already the playlist's name.
 */
internal fun withPlaylistRenamed(playlist: StoredPlaylist, name: String): StoredPlaylist? {
    val title = name.trim().takeIf { it.isNotBlank() } ?: return null
    if (title == playlist.name) return null
    return playlist.copy(name = title)
}

/**
 * The Music section's local library: liked songs, playlists and recently played.
 *
 * Kept on the device rather than on a YouTube Music account for this wave, so it works signed
 * out and does not touch the YouTube account. Account sync can be added over this later.
 */
object MusicLibrary {
    private const val PREFS_NAME = "nuvio_music_library"
    private const val KEY_LIKED = "liked_songs"
    private const val KEY_RECENTS = "recent_songs"
    private const val KEY_PLAYLISTS = "playlists"
    private const val KEY_IMPORTS_LIKED = "imports_added_to_liked"
    /** Liked songs and playlists removed here since the last sync (they stay removed on other devices). */
    private const val KEY_SYNC_REMOVED = "sync_removed"
    /** Songs taken out of Liked on the review page: no import or playlist puts them back. */
    private const val KEY_LIKES_DECLINED = "likes_declined"
    /** Songs the listener looked at on the review page and kept. */
    private const val KEY_LIKES_KEPT = "likes_kept"
    private const val MAX_RECENTS = 60

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** What each YouTube account has its own copy of. Liked Songs too, but [MusicAccountRepository] swaps that list. */
    private val PER_ACCOUNT = setOf(
        KEY_RECENTS, KEY_PLAYLISTS, KEY_SYNC_REMOVED, KEY_LIKES_DECLINED, KEY_LIKES_KEPT
    )

    private var prefs: SharedPreferences? = null

    /** Whose songs these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT

    private fun keyOf(base: String): String = if (base in PER_ACCOUNT) MusicAccountData.name(base, slot) else base

    private val _liked = MutableStateFlow<List<StoredSong>>(emptyList())
    val liked: StateFlow<List<StoredSong>> = _liked.asStateFlow()

    private val _recents = MutableStateFlow<List<StoredSong>>(emptyList())
    val recents: StateFlow<List<StoredSong>> = _recents.asStateFlow()

    private val _playlists = MutableStateFlow<List<StoredPlaylist>>(emptyList())
    val playlists: StateFlow<List<StoredPlaylist>> = _playlists.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        MusicServicePush.init(context)
        MusicLikedVersions.init(context)
        _liked.value = decode(store.getString(KEY_LIKED, null), emptyList<StoredSong>())
        val filled = readAccountLists(store)
        // Once: songs of playlists imported before imports fed Liked Songs are added there now (no repeats).
        if (!store.getBoolean(KEY_IMPORTS_LIKED, false)) {
            val importedSongs = filled.filter { it.imported }.flatMap { p -> p.songs.map { it.toSong() } }
            addLikedSongs(importedSongs)
            store.edit().putBoolean(KEY_IMPORTS_LIKED, true).apply()
        }
    }

    /** Reads the current slot's recently played songs and playlists. Returns the playlists. */
    private fun readAccountLists(store: SharedPreferences): List<StoredPlaylist> {
        _recents.value = decode(store.getString(keyOf(KEY_RECENTS), null), emptyList<StoredSong>())
        val storedPlaylists = decode(store.getString(keyOf(KEY_PLAYLISTS), null), emptyList<StoredPlaylist>())
        // Songs saved before add times existed get the playlist's creation time (0 stays "unknown").
        val filled = backfillAddedAt(storedPlaylists)
        _playlists.value = filled
        if (filled !== storedPlaylists) persist(KEY_PLAYLISTS, filled)
        return filled
    }

    /** Shows [next]'s recently played songs and playlists instead of the ones here, which stay saved. */
    @Synchronized
    internal fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        readAccountLists(store)
    }

    /** Runs [block] with nothing else able to change the library in between. */
    @Synchronized
    internal fun <T> exclusively(block: () -> T): T = block()

    /** Runs [block] only while the songs here are still [expected]'s, so slow work never lands in another account. */
    @Synchronized
    internal fun <T> inSlot(expected: String, block: () -> T): T? = if (slot == expected) block() else null

    /** What the first account removed since the last device backup. */
    internal fun backupRemovedIds(): Set<String> = prefs?.getStringSet(KEY_SYNC_REMOVED, null)?.toSet().orEmpty()

    @Synchronized
    internal fun forgetBackupRemoved(ids: Set<String>) {
        val store = prefs ?: return
        val current = backupRemovedIds()
        if (ids.none { it in current }) return
        store.edit().putStringSet(KEY_SYNC_REMOVED, current - ids).apply()
    }

    fun isLiked(videoId: String): Boolean = isLiked(videoId, _liked.value)

    /** Whether [liked] has the song, or a video it is the song of (see [MusicLikedVersions]). */
    fun isLiked(videoId: String, liked: List<StoredSong>): Boolean {
        val ids = MusicLikedVersions.videosOf(videoId) + videoId
        return liked.any { it.videoId in ids }
    }

    /** Returns true when the song is liked after the toggle. */
    @Synchronized
    fun toggleLike(song: Song): Boolean {
        if (song.videoId.isBlank()) return false
        val current = _liked.value
        // a song shown in place of a liked video is that like: taking it off takes the video off
        val ids = MusicLikedVersions.videosOf(song.videoId) + song.videoId
        val existing = current.firstOrNull { it.videoId in ids }
        val next = if (existing != null) {
            noteRemoved(current.mapNotNullTo(HashSet()) { liked -> liked.videoId.takeIf { it in ids } })
            current.filterNot { it.videoId in ids }
        } else {
            storeIds(KEY_LIKES_DECLINED, idsOf(KEY_LIKES_DECLINED) - song.videoId)
            listOf(song.toStored()) + current
        }
        _liked.value = next
        persist(KEY_LIKED, next)
        MusicServicePush.likeChanged(song, existing == null)
        return existing == null
    }

    /**
     * Adds songs to Liked Songs without toggling (library sync). Returns how many were new.
     *
     * A song is also considered a duplicate when the same title/artist is already liked under a
     * different YouTube video id. That happens when two devices match the same Spotify track to
     * different uploads, and without this check every sync would add the recording again.
     */
    @Synchronized
    fun addLikedSongs(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val current = _liked.value
        val next = mergeLikedSongs(current, songs)
        val added = next.size - current.size
        if (added <= 0) return 0
        _liked.value = next
        persist(KEY_LIKED, next)
        return added
    }

    /** Likes songs an import or a playlist brought in, leaving out the ones taken off on the review page. */
    @Synchronized
    fun addImportedLikes(songs: List<Song>): Int {
        val declined = idsOf(KEY_LIKES_DECLINED)
        return addLikedSongs(if (declined.isEmpty()) songs else songs.filterNot { it.videoId in declined })
    }

    /** Likes the songs of an imported playlist, when imports are set to like what they bring in. */
    private fun likeImported(songs: List<Song>) {
        if (MusicSettings.importsLiked.value) addImportedLikes(songs)
    }

    /** The songs kept on the review page, which it no longer asks about. */
    fun keptLikes(): Set<String> = idsOf(KEY_LIKES_KEPT)

    fun keepLikes(ids: Set<String>) = storeIds(KEY_LIKES_KEPT, keptLikes() + ids)

    /** Takes [ids] out of Liked Songs in one write, for good. Returns each song with the place it had, for [restoreLikes]. */
    @Synchronized
    fun removeLikes(ids: Set<String>): List<IndexedValue<StoredSong>> {
        val removed = _liked.value.withIndex().filter { it.value.videoId in ids }
        if (removed.isEmpty()) return emptyList()
        val gone = removed.mapTo(HashSet()) { it.value.videoId }
        noteRemoved(gone)
        storeIds(KEY_LIKES_DECLINED, idsOf(KEY_LIKES_DECLINED) + gone)
        val next = _liked.value.filterNot { it.videoId in gone }
        _liked.value = next
        persist(KEY_LIKED, next)
        return removed
    }

    /** Puts back what [removeLikes] took out, each song where it was. */
    @Synchronized
    fun restoreLikes(removed: List<IndexedValue<StoredSong>>) {
        if (removed.isEmpty()) return
        val ids = removed.mapTo(HashSet()) { it.value.videoId }
        forgetSyncRemoved(ids)
        storeIds(KEY_LIKES_DECLINED, idsOf(KEY_LIKES_DECLINED) - ids)
        val next = withRestored(_liked.value, removed)
        _liked.value = next
        persist(KEY_LIKED, next)
    }

    internal fun withRestored(current: List<StoredSong>, removed: List<IndexedValue<StoredSong>>): List<StoredSong> {
        val have = current.mapTo(HashSet()) { it.videoId }
        val next = current.toMutableList()
        removed.sortedBy { it.index }.forEach { (index, song) ->
            if (have.add(song.videoId)) next.add(index.coerceAtMost(next.size), song)
        }
        return next
    }

    private fun idsOf(key: String): Set<String> = prefs?.getStringSet(keyOf(key), null)?.toSet().orEmpty()

    private fun storeIds(key: String, ids: Set<String>) {
        if (ids == idsOf(key)) return
        prefs?.edit()?.putStringSet(keyOf(key), ids)?.apply()
    }

    /**
     * The pure part of [addLikedSongs], kept testable without Android storage. [current] is
     * returned unchanged when every song is already liked.
     */
    internal fun mergeLikedSongs(current: List<StoredSong>, songs: List<Song>): List<StoredSong> {
        val existingIds = current.mapTo(HashSet()) { it.videoId }
        fun matchKeyOf(title: String, artist: String): String? =
            if (title.isBlank() || artist.isBlank()) null
            else MusicMatchKeys.song(title, artist)
        val existingKeys = current.mapNotNullTo(HashSet()) { matchKeyOf(it.title, it.artist) }
        val additions = songs
            .filter { song ->
                if (song.videoId.isBlank() || !existingIds.add(song.videoId)) return@filter false
                val key = matchKeyOf(song.title, song.artist) ?: return@filter true
                existingKeys.add(key)
            }
            .map { it.toStored() }
        if (additions.isEmpty()) return current
        return current + additions
    }

    /** Moves [song] to the front of Recently Played, keeping one entry per video. */
    @Synchronized
    fun recordPlayed(song: Song) {
        // The radio keeps its own list of what was heard.
        if (song.videoId.isBlank() || song.videoId.startsWith("radio:")) return
        MusicYtSync.reportPlay(song)
        // For a recent song, addedAt is the time it was last played; Recently played groups by day with it.
        val next = (listOf(song.toStored().copy(addedAt = System.currentTimeMillis())) + _recents.value.filterNot { it.videoId == song.videoId })
            .take(MAX_RECENTS)
        _recents.value = next
        persist(KEY_RECENTS, next)
    }

    /**
     * Adds songs from the account's play history to Recently played, under the songs already there: a song already in
     * the list stays where it is. They carry no play time (0), as the real time is not known. Returns how many were new.
     */
    @Synchronized
    fun mergeHistory(songs: List<Song>): Int {
        val have = _recents.value.mapTo(HashSet()) { it.videoId }
        val fresh = songs.filter { it.videoId.isNotBlank() && it.videoId !in have }.distinctBy { it.videoId }
        if (fresh.isEmpty()) return 0
        val before = _recents.value.size
        val next = (_recents.value + fresh.map { it.toStored().copy(addedAt = 0L) }).take(MAX_RECENTS)
        if (next.size == before) return 0
        _recents.value = next
        persist(KEY_RECENTS, next)
        return next.size - before
    }

    @Synchronized
    fun createPlaylist(
        name: String? = null,
        imported: Boolean = false,
        sourceLabel: String? = null,
        matchedCount: Int? = null,
        notFoundCount: Int? = null
    ): StoredPlaylist {
        val title = name?.trim()?.takeIf { it.isNotBlank() }
            ?: "My Playlist ${_playlists.value.size + 1}"
        val playlist = StoredPlaylist(
            id = UUID.randomUUID().toString(),
            name = title,
            createdAt = System.currentTimeMillis(),
            imported = imported,
            sourceLabel = sourceLabel?.takeIf { it.isNotBlank() },
            matchedCount = matchedCount,
            notFoundCount = notFoundCount
        )
        _playlists.value = listOf(playlist) + _playlists.value
        persist(KEY_PLAYLISTS, _playlists.value)
        return playlist
    }

    @Synchronized
    fun addToPlaylist(playlistId: String, song: Song): Boolean {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return false
        val updated = withSongAdded(playlist, song.toStored(), System.currentTimeMillis()) ?: return false
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
        // songs brought in by an import also belong in Liked Songs; the merge skips ones already there
        if (playlist.imported) likeImported(listOf(song))
        MusicServicePush.songAddedToPlaylist(playlistId, song)
        return true
    }

    /** Adds several songs to a playlist in one write. Returns how many were new. */
    @Synchronized
    fun addSongsToPlaylist(playlistId: String, songs: List<Song>): Int {
        val current = _playlists.value
        var playlist = current.firstOrNull { it.id == playlistId } ?: return 0
        val now = System.currentTimeMillis()
        var added = 0
        for (song in songs) {
            val updated = withSongAdded(playlist, song.toStored(), now) ?: continue
            playlist = updated
            added++
        }
        if (added == 0) return 0
        _playlists.value = current.map { if (it.id == playlistId) playlist else it }
        persist(KEY_PLAYLISTS, _playlists.value)
        return added
    }

    /**
     * Marks a local playlist as imported and records how matching went, called when an import
     * finishes (or is cancelled part way, with [stopped] true). A null [matched] or [notFound]
     * keeps the stored value. Returns false when the playlist no longer exists.
     */
    @Synchronized
    fun markImported(
        playlistId: String,
        sourceLabel: String?,
        matched: Int?,
        notFound: Int?,
        stopped: Boolean = false
    ): Boolean {
        val current = _playlists.value
        if (current.none { it.id == playlistId }) return false
        val next = current.map { p ->
            if (p.id != playlistId) p else p.copy(
                imported = true,
                sourceLabel = sourceLabel?.takeIf { it.isNotBlank() } ?: p.sourceLabel,
                matchedCount = matched ?: p.matchedCount,
                notFoundCount = notFound ?: p.notFoundCount,
                importStopped = stopped
            )
        }
        if (next != current) {
            _playlists.value = next
            persist(KEY_PLAYLISTS, next)
        }
        // an imported playlist's songs go into Liked Songs too, without repeating any already there
        next.firstOrNull { it.id == playlistId }?.songs
            ?.let { stored -> likeImported(stored.map { it.toSong() }) }
        return true
    }

    /**
     * Creates or replaces a local playlist by name; used by server imports. Every song of a
     * server playlist is an exact entry, so all of them count as matched. The only server import
     * today is Navidrome, hence the default label.
     */
    @Synchronized
    fun importPlaylist(
        name: String,
        songs: List<Song>,
        sourceLabel: String? = "Navidrome"
    ): StoredPlaylist {
        val title = name.trim().takeIf { it.isNotBlank() } ?: "Imported playlist"
        val existing = _playlists.value.firstOrNull { it.name.equals(title, ignoreCase = true) }
        val id = existing?.id ?: UUID.randomUUID().toString()
        val unique = songs.distinctBy { it.videoId }
        val now = System.currentTimeMillis()
        val oldTimes = existing?.addedAtByVideoId().orEmpty()
        val playlist = StoredPlaylist(
            id = id,
            name = title,
            songs = unique.map { it.toStored().copy(addedAt = oldTimes[it.videoId] ?: now) },
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            imported = true,
            sourceLabel = sourceLabel?.takeIf { it.isNotBlank() } ?: existing?.sourceLabel,
            matchedCount = unique.size,
            notFoundCount = 0
        )
        _playlists.value = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        persist(KEY_PLAYLISTS, _playlists.value)
        likeImported(unique)
        return playlist
    }

    @Synchronized
    fun removeFromPlaylist(playlistId: String, videoId: String) {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return
        val updated = withSongRemoved(playlist, videoId) ?: return
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    /**
     * Moves the song at [fromIndex] of a playlist so it sits at [toIndex]. Returns true when the
     * order changed, false for a missing playlist, an index outside the list, or no move.
     */
    @Synchronized
    fun moveInPlaylist(playlistId: String, fromIndex: Int, toIndex: Int): Boolean {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return false
        val updated = withSongMoved(playlist, fromIndex, toIndex) ?: return false
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
        return true
    }

    @Synchronized
    fun deletePlaylist(playlistId: String) {
        noteRemoved(setOf(playlistId))
        _playlists.value = _playlists.value.filterNot { it.id == playlistId }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    @Synchronized
    fun renamePlaylist(playlistId: String, name: String) {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return
        val updated = withPlaylistRenamed(playlist, name) ?: return
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    // ---------- Sync (MusicLibrarySync) ----------

    /** Replaces Recently Played with the devices' lists put together, keeping art already known here. */
    @Synchronized
    internal fun replaceRecents(songs: List<StoredSong>): Boolean {
        val next = withKnownDetails(songs).take(MAX_RECENTS)
        if (next == _recents.value) return false
        _recents.value = next
        persist(KEY_RECENTS, next)
        return true
    }

    /** Replaces Liked Songs with a synced list, keeping art and lengths already known here. */
    @Synchronized
    internal fun replaceLiked(songs: List<StoredSong>): Boolean {
        val next = withKnownDetails(songs)
        if (next == _liked.value) return false
        _liked.value = next
        persist(KEY_LIKED, next)
        return true
    }

    /** Replaces the playlists with synced ones, keeping art and lengths already known here. */
    @Synchronized
    internal fun replacePlaylists(playlists: List<StoredPlaylist>): Boolean {
        val detailed = playlists.map { it.copy(songs = withKnownDetails(it.songs)) }
        // Synced songs carry no add time: keep the ones held here, and fall back to creation time.
        val next = backfillAddedAt(carryAddedAt(_playlists.value, detailed))
        if (next == _playlists.value) return false
        _playlists.value = next
        persist(KEY_PLAYLISTS, next)
        return true
    }

    private fun withKnownDetails(songs: List<StoredSong>): List<StoredSong> {
        val known = HashMap<String, StoredSong>()
        (_liked.value + _playlists.value.flatMap { it.songs } + _recents.value).forEach {
            known.putIfAbsent(it.videoId, it)
        }
        return songs.map { s ->
            val k = known[s.videoId] ?: return@map s
            s.copy(
                thumbnailUrl = k.thumbnailUrl ?: s.thumbnailUrl,
                durationText = k.durationText ?: s.durationText,
                albumName = k.albumName ?: s.albumName,
                albumId = k.albumId ?: s.albumId,
                artistId = k.artistId ?: s.artistId
            )
        }
    }

    fun syncRemovedIds(): Set<String> =
        prefs?.getStringSet(keyOf(KEY_SYNC_REMOVED), null)?.toSet().orEmpty()

    fun forgetSyncRemoved(ids: Set<String>) {
        val store = prefs ?: return
        val current = syncRemovedIds()
        if (ids.none { it in current }) return
        store.edit().putStringSet(keyOf(KEY_SYNC_REMOVED), current - ids).apply()
    }

    private fun noteRemoved(ids: Set<String>) {
        val store = prefs ?: return
        store.edit().putStringSet(keyOf(KEY_SYNC_REMOVED), syncRemovedIds() + ids).apply()
    }

    /** The stored form of [song], for the other stores that keep songs the same way. */
    internal fun toStoredSong(song: Song): StoredSong = song.toStored()

    private fun Song.toStored(): StoredSong = StoredSong(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName,
        isVideo = isVideo,
        localUri = localUri,
        localPath = localPath
    )

    private inline fun <reified T> persist(key: String, value: T) {
        prefs?.edit()?.putString(keyOf(key), json.encodeToString(value))?.apply()
    }

    private inline fun <reified T> decode(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { json.decodeFromString<T>(raw) }.getOrDefault(fallback)
    }
}
