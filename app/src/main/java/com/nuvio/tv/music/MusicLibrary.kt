package com.nuvio.tv.music

import android.content.Context
import com.nuvio.tv.core.util.withAppLocale
import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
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
    /** When the song was last played (Recently Played) or added (a playlist); 0 when that is not known. */
    val addedAt: Long = 0L
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artist = artist.withoutChannelHandles(),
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
    // Written by the phone's playlist import; kept so a sync through this TV doesn't lose them.
    val imported: Boolean = false,
    val sourceLabel: String? = null,
    val matchedCount: Int? = null,
    val notFoundCount: Int? = null,
    val importStopped: Boolean = false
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
    private const val KEY_SYNC_REMOVED = "sync_removed"
    private const val KEY_SYNC_OWNER = "sync_owner"
    /**
     * Recently played is kept effectively unlimited for a TV listener: one entry per track and
     * old rows age out only once this many distinct songs have been played. Stored as a single
     * JSON string, so it stays bounded rather than growing with every play.
     */
    private const val MAX_RECENTS = 500

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    /** Whose songs these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT

    /** Everything kept here belongs to one account, so every key carries its slot. */
    private fun keyOf(base: String, of: String = slot): String = MusicAccountData.name(base, of)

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
        appContext = context.applicationContext
        MusicLikedVersions.init(context)
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read()
    }

    private fun read() {
        _liked.value = likedOf(slot)
        _recents.value = decode(prefs?.getString(keyOf(KEY_RECENTS), null), emptyList<StoredSong>())
        _playlists.value = playlistsOf(slot)
    }

    private fun likedOf(of: String) = decode(prefs?.getString(keyOf(KEY_LIKED, of), null), emptyList<StoredSong>())

    private fun playlistsOf(of: String) = decode(prefs?.getString(keyOf(KEY_PLAYLISTS, of), null), emptyList<StoredPlaylist>())

    /** Shows [next]'s songs and playlists instead of the ones here, which stay saved. */
    @Synchronized
    internal fun useSlot(next: String) {
        if (prefs == null || next == slot) return
        slot = next
        read()
    }

    /** Runs [block] with nothing else able to change the library in between. */
    @Synchronized
    internal fun <T> exclusively(block: () -> T): T = block()

    @Synchronized
    internal fun currentSlot(): String = slot

    /** Runs [block] only while the songs here are still [expected]'s, so a long import never lands in another account. */
    @Synchronized
    internal fun <T> inSlot(expected: String, block: () -> T): T {
        if (slot != expected) {
            throw java.io.IOException(appContext?.withAppLocale()?.getString(com.nuvio.tv.R.string.music_account_changed))
        }
        return block()
    }

    /** The account the plain-named library was synced for; blank when it never was. */
    internal fun plainOwner(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SYNC_OWNER, null).orEmpty()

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
            current.filterNot { it.videoId in ids }
        } else {
            listOf(song.toStored()) + current
        }
        if (existing != null) noteRemoved(current.mapNotNullTo(HashSet()) { liked -> liked.videoId.takeIf { it in ids } })
        else forgetRemoved(slot, setOf(song.videoId))
        _liked.value = next
        persist(KEY_LIKED, next)
        return existing == null
    }

    /**
     * Adds Spotify-liked songs to this device's Liked Songs. Existing likes are kept and
     * duplicates are skipped; the returned count is how many were added.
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
        forgetRemoved(slot, songs.mapTo(HashSet()) { it.videoId })
        _liked.value = next
        persist(KEY_LIKED, next)
        return added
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
    @Synchronized
    fun recordPlayed(song: Song) {
        // The radio keeps its own list of what was heard.
        if (song.videoId.isBlank() || song.videoId.startsWith("radio:")) return
        val next = (listOf(song.toStored().copy(addedAt = System.currentTimeMillis())) + _recents.value.filterNot { it.videoId == song.videoId })
            .take(MAX_RECENTS)
        _recents.value = next
        persist(KEY_RECENTS, next)
    }

    @Synchronized
    fun createPlaylist(
        name: String? = null,
        songs: List<Song> = emptyList(),
        importedFrom: String? = null,
        matched: Int? = null,
        notFound: Int? = null
    ): StoredPlaylist {
        val title = name?.trim()?.takeIf { it.isNotBlank() }
            ?: "My Playlist ${_playlists.value.size + 1}"
        val playlist = StoredPlaylist(
            id = UUID.randomUUID().toString(),
            name = title,
            songs = songs.distinctBy { it.videoId }.map { it.toStored() },
            createdAt = System.currentTimeMillis(),
            imported = importedFrom != null,
            sourceLabel = importedFrom,
            matchedCount = matched,
            notFoundCount = notFound
        )
        _playlists.value = listOf(playlist) + _playlists.value
        persist(KEY_PLAYLISTS, _playlists.value)
        return playlist
    }

    @Synchronized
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
    @Synchronized
    fun importPlaylist(name: String, songs: List<Song>): StoredPlaylist {
        val title = name.trim().takeIf { it.isNotBlank() } ?: "Imported playlist"
        val existing = _playlists.value.firstOrNull { it.name.equals(title, ignoreCase = true) }
        val id = existing?.id ?: UUID.randomUUID().toString()
        val playlist = StoredPlaylist(
            id = id,
            name = title,
            songs = songs.distinctBy { it.videoId }.map { it.toStored() },
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        _playlists.value = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        persist(KEY_PLAYLISTS, _playlists.value)
        return playlist
    }

    @Synchronized
    fun removeFromPlaylist(playlistId: String, videoId: String) {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return
        val updated = playlist.copy(songs = playlist.songs.filterNot { it.videoId == videoId })
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    /** Puts a song where [targetVideoId] is now, moving the ones between them along. */
    @Synchronized
    fun moveInPlaylist(playlistId: String, videoId: String, targetVideoId: String) {
        val current = _playlists.value
        val playlist = current.firstOrNull { it.id == playlistId } ?: return
        val updated = withSongMoved(playlist, videoId, targetVideoId)
        if (updated == playlist) return
        _playlists.value = current.map { if (it.id == playlistId) updated else it }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    internal fun withSongMoved(playlist: StoredPlaylist, videoId: String, targetVideoId: String): StoredPlaylist {
        val from = playlist.songs.indexOfFirst { it.videoId == videoId }
        val to = playlist.songs.indexOfFirst { it.videoId == targetVideoId }
        if (from < 0 || to < 0 || from == to) return playlist
        val songs = playlist.songs.toMutableList()
        songs.add(to, songs.removeAt(from))
        return playlist.copy(songs = songs)
    }

    @Synchronized
    fun deletePlaylist(playlistId: String) {
        noteRemoved(setOf(playlistId))
        _playlists.value = _playlists.value.filterNot { it.id == playlistId }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    @Synchronized
    fun renamePlaylist(playlistId: String, name: String) {
        val title = name.trim().takeIf { it.isNotBlank() } ?: return
        _playlists.value = _playlists.value.map {
            if (it.id == playlistId) it.copy(name = title) else it
        }
        persist(KEY_PLAYLISTS, _playlists.value)
    }

    // ---------- Sync (MusicLibrarySync) ----------

    /** Replaces Recently Played with the devices' lists put together, keeping art already known here. */
    @Synchronized
    internal fun replaceRecents(songs: List<StoredSong>): Boolean {
        val next = withKnownDetails(slot, songs).take(MAX_RECENTS)
        if (next == _recents.value) return false
        _recents.value = next
        persist(KEY_RECENTS, next)
        return true
    }

    @Synchronized
    internal fun sharedLiked(of: String): List<StoredSong> = if (of == slot) _liked.value else likedOf(of)

    @Synchronized
    internal fun sharedPlaylists(of: String): List<StoredPlaylist> = if (of == slot) _playlists.value else playlistsOf(of)

    /** Replaces [of]'s Liked Songs with the synced list, keeping art and lengths already known here. */
    @Synchronized
    internal fun replaceLiked(of: String, songs: List<StoredSong>): Boolean {
        val next = withKnownDetails(of, songs)
        if (next == sharedLiked(of)) return false
        if (of == slot) _liked.value = next
        persist(KEY_LIKED, next, of)
        return true
    }

    @Synchronized
    internal fun replacePlaylists(of: String, playlists: List<StoredPlaylist>): Boolean {
        val next = playlists.map { it.copy(songs = withKnownDetails(of, it.songs)) }
        if (next == sharedPlaylists(of)) return false
        if (of == slot) _playlists.value = next
        persist(KEY_PLAYLISTS, next, of)
        return true
    }

    private fun withKnownDetails(of: String, songs: List<StoredSong>): List<StoredSong> {
        val known = HashMap<String, StoredSong>()
        (sharedLiked(of) + sharedPlaylists(of).flatMap { it.songs } + _recents.value).forEach {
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

    private fun removedOf(of: String): Set<String> =
        prefs?.getStringSet(keyOf(KEY_SYNC_REMOVED, of), null)?.toSet().orEmpty()

    /** Songs unliked and playlists deleted here since the last sync, for the general rules of the setup sync. */
    fun syncRemovedIds(): Set<String> = removedOf(slot)

    fun forgetSyncRemoved(ids: Set<String>) = forgetRemoved(slot, ids)

    @Synchronized
    private fun forgetRemoved(of: String, ids: Set<String>) {
        val current = removedOf(of)
        if (ids.none { it in current }) return
        prefs?.edit()?.putStringSet(keyOf(KEY_SYNC_REMOVED, of), current - ids)?.apply()
    }

    @Synchronized
    private fun noteRemoved(ids: Set<String>) {
        if (ids.isEmpty()) return
        prefs?.edit()?.putStringSet(keyOf(KEY_SYNC_REMOVED), removedOf(slot) + ids)?.apply()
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

    private inline fun <reified T> persist(key: String, value: T, of: String = slot) {
        prefs?.edit()?.putString(keyOf(key, of), json.encodeToString(value))?.apply()
    }

    private inline fun <reified T> decode(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { json.decodeFromString<T>(raw) }.getOrDefault(fallback)
    }
}

/** Changes the library on the main thread, but only while it still belongs to [slot]; otherwise it fails and says so. */
internal suspend fun <T> inMusicAccount(slot: String, block: () -> T): T =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { MusicLibrary.inSlot(slot, block) }
