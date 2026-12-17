package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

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
    val localPath: String? = null
) {
    fun toSong(): Song = Song(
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
}

@Serializable
data class StoredPlaylist(
    val id: String,
    val name: String,
    val songs: List<StoredSong> = emptyList(),
    val createdAt: Long = 0L
)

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
    /** Liked songs and playlists removed here since the last sync (they stay removed on other devices). */
    private const val KEY_SYNC_REMOVED = "sync_removed"
    private const val MAX_RECENTS = 60

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = SynchronizedObject()
    private var initialized = false

    private val _liked = MutableStateFlow<List<StoredSong>>(emptyList())
    val liked: StateFlow<List<StoredSong>> = _liked.asStateFlow()

    private val _recents = MutableStateFlow<List<StoredSong>>(emptyList())
    val recents: StateFlow<List<StoredSong>> = _recents.asStateFlow()

    private val _playlists = MutableStateFlow<List<StoredPlaylist>>(emptyList())
    val playlists: StateFlow<List<StoredPlaylist>> = _playlists.asStateFlow()

    fun init() {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            _liked.value = decode(MusicPrefs.getString(PREFS_NAME, KEY_LIKED), emptyList())
            _recents.value = decode(MusicPrefs.getString(PREFS_NAME, KEY_RECENTS), emptyList())
            _playlists.value = decode(MusicPrefs.getString(PREFS_NAME, KEY_PLAYLISTS), emptyList())
        }
    }

    fun isLiked(videoId: String): Boolean = _liked.value.any { it.videoId == videoId }

    /** Returns true when the song is liked after the toggle. */
    fun toggleLike(song: Song): Boolean {
        if (song.videoId.isBlank()) return false
        return synchronized(lock) {
            val current = _liked.value
            val existing = current.firstOrNull { it.videoId == song.videoId }
            val next = if (existing != null) {
                noteRemoved(setOf(song.videoId))
                current.filterNot { it.videoId == song.videoId }
            } else {
                listOf(song.toStored()) + current
            }
            _liked.value = next
            persist(KEY_LIKED, next)
            existing == null
        }
    }

    /**
     * Adds songs to Liked Songs without toggling (library sync). Returns how many were new.
     *
     * A song is also considered a duplicate when the same title/artist is already liked under a
     * different YouTube video id. That happens when two devices match the same Spotify track to
     * different uploads, and without this check every sync would add the recording again.
     */
    fun addLikedSongs(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        return synchronized(lock) {
            val current = _liked.value
            val next = mergeLikedSongs(current, songs)
            val added = next.size - current.size
            if (added <= 0) return@synchronized 0
            _liked.value = next
            persist(KEY_LIKED, next)
            added
        }
    }

    /**
     * The pure part of [addLikedSongs], kept testable without Android storage. [current] is
     * returned unchanged when every song is already liked.
     */
    internal fun mergeLikedSongs(current: List<StoredSong>, songs: List<Song>): List<StoredSong> {
        val existingIds = current.mapTo(HashSet()) { it.videoId }
        fun keyOf(title: String, artist: String): String? =
            if (title.isBlank() || artist.isBlank()) null
            else MusicMatchKeys.song(title, artist)
        val existingKeys = current.mapNotNullTo(HashSet()) { keyOf(it.title, it.artist) }
        val additions = songs
            .filter { song ->
                if (song.videoId.isBlank() || !existingIds.add(song.videoId)) return@filter false
                val key = keyOf(song.title, song.artist) ?: return@filter true
                existingKeys.add(key)
            }
            .map { it.toStored() }
        if (additions.isEmpty()) return current
        return current + additions
    }

    /** Moves [song] to the front of Recently Played, keeping one entry per video. */
    fun recordPlayed(song: Song) {
        if (song.videoId.isBlank()) return
        val next = (listOf(song.toStored()) + _recents.value.filterNot { it.videoId == song.videoId })
            .take(MAX_RECENTS)
        _recents.value = next
        persist(KEY_RECENTS, next)
    }

    fun createPlaylist(name: String? = null): StoredPlaylist {
        val title = name?.trim()?.takeIf { it.isNotBlank() }
            ?: "My Playlist ${_playlists.value.size + 1}"
        val playlist = StoredPlaylist(
            id = musicRandomId(),
            name = title,
            createdAt = Clock.System.now().toEpochMilliseconds()
        )
        _playlists.value = listOf(playlist) + _playlists.value
        persist(KEY_PLAYLISTS, _playlists.value)
        return playlist
    }

    fun addToPlaylist(playlistId: String, song: Song): Boolean {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return false
        if (playlist.songs.any { it.videoId == song.videoId }) return false
        val updated = playlist.copy(songs = playlist.songs + song.toStored())
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
        return true
    }

    /** Creates or replaces a local playlist by name; used by server imports. */
    fun importPlaylist(name: String, songs: List<Song>): StoredPlaylist {
        val title = name.trim().takeIf { it.isNotBlank() } ?: "Imported playlist"
        val existing = _playlists.value.firstOrNull { it.name.equals(title, ignoreCase = true) }
        val id = existing?.id ?: musicRandomId()
        val playlist = StoredPlaylist(
            id = id,
            name = title,
            songs = songs.distinctBy { it.videoId }.map { it.toStored() },
            createdAt = existing?.createdAt ?: Clock.System.now().toEpochMilliseconds()
        )
        _playlists.value = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        persist(KEY_PLAYLISTS, _playlists.value)
        return playlist
    }

    fun removeFromPlaylist(playlistId: String, videoId: String) {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return
        val updated = playlist.copy(songs = playlist.songs.filterNot { it.videoId == videoId })
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    fun deletePlaylist(playlistId: String) {
        synchronized(lock) {
            noteRemoved(setOf(playlistId))
            _playlists.value = _playlists.value.filterNot { it.id == playlistId }
            persist(KEY_PLAYLISTS, _playlists.value)
        }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        val title = name.trim().takeIf { it.isNotBlank() } ?: return
        _playlists.value = _playlists.value.map {
            if (it.id == playlistId) it.copy(name = title) else it
        }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    // ---------- Sync (MusicLibrarySync) ----------

    /** Replaces Liked Songs with a synced list, keeping art and lengths already known here. */
    internal fun replaceLiked(songs: List<StoredSong>): Boolean = synchronized(lock) {
        val next = withKnownDetails(songs)
        if (next == _liked.value) return@synchronized false
        _liked.value = next
        persist(KEY_LIKED, next)
        true
    }

    /** Replaces the playlists with synced ones, keeping art and lengths already known here. */
    internal fun replacePlaylists(playlists: List<StoredPlaylist>): Boolean = synchronized(lock) {
        val next = playlists.map { it.copy(songs = withKnownDetails(it.songs)) }
        if (next == _playlists.value) return@synchronized false
        _playlists.value = next
        persist(KEY_PLAYLISTS, next)
        true
    }

    private fun withKnownDetails(songs: List<StoredSong>): List<StoredSong> {
        val known = HashMap<String, StoredSong>()
        (_liked.value + _playlists.value.flatMap { it.songs } + _recents.value).forEach {
            if (it.videoId !in known) known[it.videoId] = it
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
        MusicPrefs.getStringSet(PREFS_NAME, KEY_SYNC_REMOVED).orEmpty()

    fun forgetSyncRemoved(ids: Set<String>) {
        val current = syncRemovedIds()
        if (ids.none { it in current }) return
        MusicPrefs.putStringSet(PREFS_NAME, KEY_SYNC_REMOVED, current - ids)
    }

    private fun noteRemoved(ids: Set<String>) {
        MusicPrefs.putStringSet(PREFS_NAME, KEY_SYNC_REMOVED, syncRemovedIds() + ids)
    }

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
        MusicPrefs.putString(PREFS_NAME, key, json.encodeToString(value))
    }

    private inline fun <reified T> decode(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { json.decodeFromString<T>(raw) }.getOrDefault(fallback)
    }
}
