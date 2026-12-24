package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** An album kept in the Library on purpose: saved from its own page, not just one that a liked song belongs to. */
@Serializable
internal data class SavedAlbum(
    /** What opens the album's page. */
    val browseId: String,
    val title: String,
    val artist: String = "",
    val thumbnailUrl: String? = null,
    /** The album's `OLAK5uy…` playlist, which is what saving it on the YouTube account acts on. Null until it is known. */
    val playlistId: String? = null,
    val savedAt: Long = 0L,
)

/** An artist followed on purpose. */
@Serializable
internal data class SavedArtist(
    val browseId: String,
    val name: String,
    val thumbnailUrl: String? = null,
    val followedAt: Long = 0L,
)

/**
 * The albums saved and the artists followed in the Music Library. They sit beside the albums and artists the Library
 * already shows for the songs you liked. When the YouTube sync page's switches are on, saving or following here is
 * sent to the YouTube Music account as it happens.
 */
internal object MusicSaved {
    private const val PREFS = "nuvio_music_saved"
    private const val KEY_ALBUMS = "albums"
    private const val KEY_ARTISTS = "artists"
    private val json = Json { ignoreUnknownKeys = true }

    private var store: SharedPreferences? = null

    /** Whose albums and artists these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT

    private val _albums = MutableStateFlow<List<SavedAlbum>>(emptyList())
    val albums: StateFlow<List<SavedAlbum>> = _albums.asStateFlow()

    private val _artists = MutableStateFlow<List<SavedArtist>>(emptyList())
    val artists: StateFlow<List<SavedArtist>> = _artists.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        store = prefs
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read(prefs)
    }

    /** Shows [next]'s albums and artists; the ones here stay saved. */
    @Synchronized
    fun useSlot(next: String) {
        val prefs = store ?: return
        if (next == slot) return
        slot = next
        read(prefs)
    }

    private fun read(prefs: SharedPreferences) {
        _albums.value = runCatching { json.decodeFromString<List<SavedAlbum>>(prefs.getString(MusicAccountData.name(KEY_ALBUMS, slot), null).orEmpty()) }
            .getOrDefault(emptyList())
        _artists.value = runCatching { json.decodeFromString<List<SavedArtist>>(prefs.getString(MusicAccountData.name(KEY_ARTISTS, slot), null).orEmpty()) }
            .getOrDefault(emptyList())
    }

    fun isAlbumSaved(browseId: String): Boolean = _albums.value.any { it.browseId == browseId }

    fun isArtistFollowed(browseId: String): Boolean = _artists.value.any { it.browseId == browseId }

    /** Saves the album, or takes it out when it is already saved. Returns true when it is saved afterwards. */
    @Synchronized
    fun toggleAlbum(browseId: String, title: String, artist: String, thumbnailUrl: String?): Boolean {
        if (browseId.isBlank()) return false
        val existing = _albums.value.firstOrNull { it.browseId == browseId }
        if (existing != null) {
            writeAlbums(_albums.value.filterNot { it.browseId == browseId })
            MusicYtSync.albumChanged(existing, saved = false)
            return false
        }
        val album = SavedAlbum(browseId, title, artist, thumbnailUrl, savedAt = System.currentTimeMillis())
        writeAlbums(listOf(album) + _albums.value)
        MusicYtSync.albumChanged(album, saved = true)
        return true
    }

    /** Follows the artist, or stops when already following. Returns true when followed afterwards. */
    @Synchronized
    fun toggleArtist(browseId: String, name: String, thumbnailUrl: String?): Boolean {
        if (browseId.isBlank()) return false
        val existing = _artists.value.firstOrNull { it.browseId == browseId }
        if (existing != null) {
            writeArtists(_artists.value.filterNot { it.browseId == browseId })
            MusicYtSync.artistChanged(existing, followed = false)
            return false
        }
        val artist = SavedArtist(browseId, name, thumbnailUrl, followedAt = System.currentTimeMillis())
        writeArtists(listOf(artist) + _artists.value)
        MusicYtSync.artistChanged(artist, followed = true)
        return true
    }

    /** Changes made by the sync itself: they are not sent back to the account. */
    @Synchronized
    internal fun replaceAlbums(next: List<SavedAlbum>, expected: String = slot) {
        if (slot != expected) return
        if (next != _albums.value) writeAlbums(next)
    }

    @Synchronized
    internal fun replaceArtists(next: List<SavedArtist>, expected: String = slot) {
        if (slot != expected) return
        if (next != _artists.value) writeArtists(next)
    }

    private fun writeAlbums(next: List<SavedAlbum>) {
        _albums.value = next
        runCatching { store?.edit()?.putString(MusicAccountData.name(KEY_ALBUMS, slot), json.encodeToString(next))?.apply() }
    }

    private fun writeArtists(next: List<SavedArtist>) {
        _artists.value = next
        runCatching { store?.edit()?.putString(MusicAccountData.name(KEY_ARTISTS, slot), json.encodeToString(next))?.apply() }
    }
}
