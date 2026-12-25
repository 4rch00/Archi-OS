package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.music.bitchord.data.YtMusicRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** An album kept in the Library on purpose, from its own page or its card. */
@Serializable
internal data class SavedAlbum(
    /** What opens the album's page. */
    val browseId: String,
    val title: String,
    val artist: String = "",
    val thumbnailUrl: String? = null,
    /** The album's `OLAK5uy…` playlist, which is what saving it on the account acts on. Null until it is known. */
    val playlistId: String? = null,
    val savedAt: Long = 0L
)

/** An artist followed on purpose. */
@Serializable
internal data class SavedArtist(
    val browseId: String,
    val name: String,
    val thumbnailUrl: String? = null,
    val followedAt: Long = 0L
)

/**
 * The albums saved and artists followed in the Music Library, kept apart per YouTube Music account. Signed in, saving or removing one is
 * also sent to the account.
 */
internal object MusicSaved {
    private const val TAG = "MusicSaved"
    private const val PREFS = "nuvio_music_saved"
    private const val KEY_ALBUMS = "albums"
    private const val KEY_ARTISTS = "artists"
    const val ALBUM_PREFIX = "OLAK5uy"

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var store: SharedPreferences? = null
    private var slot = MusicAccountData.PRIMARY_SLOT

    private val _albums = MutableStateFlow<List<SavedAlbum>>(emptyList())
    val albums: StateFlow<List<SavedAlbum>> = _albums.asStateFlow()

    private val _artists = MutableStateFlow<List<SavedArtist>>(emptyList())
    val artists: StateFlow<List<SavedArtist>> = _artists.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read()
    }

    /** Shows [next]'s albums; the ones here stay saved. */
    @Synchronized
    fun useSlot(next: String) {
        if (store == null || next == slot) return
        slot = next
        read()
    }

    private fun read() {
        _albums.value = runCatching {
            json.decodeFromString<List<SavedAlbum>>(store?.getString(key(slot), null).orEmpty())
        }.getOrDefault(emptyList())
        _artists.value = runCatching {
            json.decodeFromString<List<SavedArtist>>(store?.getString(MusicAccountData.name(KEY_ARTISTS, slot), null).orEmpty())
        }.getOrDefault(emptyList())
    }

    /** Saves the album, or takes it out when it is already saved. Returns true when it is saved afterwards. */
    @Synchronized
    fun toggle(browseId: String, title: String, artist: String, thumbnailUrl: String?): Boolean {
        if (browseId.isBlank() || store == null) return false
        val existing = _albums.value.firstOrNull { it.browseId == browseId }
        if (existing != null) {
            write(_albums.value - existing)
            tellAccount(existing, saved = false)
            return false
        }
        val album = SavedAlbum(browseId, title, artist, thumbnailUrl, savedAt = System.currentTimeMillis())
        write(listOf(album) + _albums.value)
        tellAccount(album, saved = true)
        return true
    }

    fun isFollowed(browseId: String): Boolean = _artists.value.any { it.browseId == browseId }

    /** Follows the artist here, or stops. Telling the account is up to the caller. */
    @Synchronized
    fun setFollowed(browseId: String, name: String, thumbnailUrl: String?, followed: Boolean) {
        if (browseId.isBlank() || store == null || isFollowed(browseId) == followed) return
        writeArtists(
            if (followed) listOf(SavedArtist(browseId, name, thumbnailUrl, System.currentTimeMillis())) + _artists.value
            else _artists.value.filterNot { it.browseId == browseId }
        )
    }

    /** Changes made by the sync: they are not sent on to the account. */
    @Synchronized
    internal fun replaceAlbums(next: List<SavedAlbum>, expected: String) {
        if (slot == expected && next != _albums.value) write(next)
    }

    @Synchronized
    internal fun replaceArtists(next: List<SavedArtist>, expected: String) {
        if (slot == expected && next != _artists.value) writeArtists(next)
    }

    private fun writeArtists(next: List<SavedArtist>) {
        _artists.value = next
        store?.edit()?.putString(MusicAccountData.name(KEY_ARTISTS, slot), json.encodeToString(next))?.apply()
    }

    private fun tellAccount(album: SavedAlbum, saved: Boolean) {
        val owner = slot
        scope.launch {
            if (!MusicAccountRepository.isSignedIn()) return@launch
            val id = album.playlistId ?: YtMusicRepository.albumPlaylistId(album.browseId).getOrNull() ?: return@launch
            val sent = if (saved) MusicAccountRepository.saveAlbum(id) else MusicAccountRepository.unsaveAlbum(id)
            sent.onFailure { Log.w(TAG, "The account did not take the album change: ${it.javaClass.simpleName}") }
            if (saved && album.playlistId == null) noteId(owner, album.browseId, id)
        }
    }

    /** Remembers the album's playlist id, so taking it out later needs no second lookup. */
    @Synchronized
    private fun noteId(owner: String, browseId: String, playlistId: String) {
        if (owner != slot) return
        write(_albums.value.map { if (it.browseId == browseId) it.copy(playlistId = playlistId) else it })
    }

    private fun write(next: List<SavedAlbum>) {
        _albums.value = next
        store?.edit()?.putString(key(slot), json.encodeToString(next))?.apply()
    }

    private fun key(of: String) = MusicAccountData.name(KEY_ALBUMS, of)
}
