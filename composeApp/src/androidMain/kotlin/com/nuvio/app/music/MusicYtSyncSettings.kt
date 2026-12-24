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

/**
 * What stays in step with the signed-in YouTube Music account. These are choices for this device. Liked songs keep
 * the behaviour Music already had (a heart is sent to the account) until it is turned off; everything that writes
 * playlists or history to the account in bulk starts off.
 */
internal object MusicYtSyncSettings {
    private const val PREFS = "nuvio_music_ytsync_settings"
    private const val KEY_ON_LAUNCH = "on_launch"
    private const val KEY_LIKES = "likes"
    private const val KEY_PLAYLISTS = "playlists"
    private const val KEY_NEW_PLAYLISTS = "new_playlists"
    private const val KEY_HISTORY_IN = "history_in"
    private const val KEY_HISTORY_OUT = "history_out"
    private const val KEY_SAVED_ALBUMS = "saved_albums"
    private const val KEY_FOLLOWED_ARTISTS = "followed_artists"
    private const val KEY_LAST_SYNCED = "last_synced"

    private var store: SharedPreferences? = null

    private val _onLaunch = MutableStateFlow(true)
    /** Sync when Music starts and the account's library has loaded. */
    val onLaunch: StateFlow<Boolean> = _onLaunch.asStateFlow()

    private val _likes = MutableStateFlow(true)
    /** Likes both ways: a heart is sent to the account, and what the account likes comes here. */
    val likes: StateFlow<Boolean> = _likes.asStateFlow()

    private val _playlists = MutableStateFlow(false)
    /** Playlists mirrored both ways: songs, names, and deletions. */
    val playlists: StateFlow<Boolean> = _playlists.asStateFlow()

    private val _newPlaylists = MutableStateFlow(false)
    /** A playlist made here is also made on the account. */
    val newPlaylists: StateFlow<Boolean> = _newPlaylists.asStateFlow()

    private val _historyIn = MutableStateFlow(false)
    /** The account's play history comes into Recently played. */
    val historyIn: StateFlow<Boolean> = _historyIn.asStateFlow()

    private val _historyOut = MutableStateFlow(false)
    /** Songs played here are added to the account's play history. */
    val historyOut: StateFlow<Boolean> = _historyOut.asStateFlow()

    private val _savedAlbums = MutableStateFlow(false)
    /** Albums saved here are saved on the account, and the other way round. */
    val savedAlbums: StateFlow<Boolean> = _savedAlbums.asStateFlow()

    private val _followedArtists = MutableStateFlow(false)
    /** Artists followed here are subscribed to on the account. */
    val followedArtists: StateFlow<Boolean> = _followedArtists.asStateFlow()

    private val _lastSyncedAt = MutableStateFlow(0L)
    val lastSyncedAt: StateFlow<Long> = _lastSyncedAt.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        store = prefs
        _onLaunch.value = prefs.getBoolean(KEY_ON_LAUNCH, true)
        _likes.value = prefs.getBoolean(KEY_LIKES, true)
        _playlists.value = prefs.getBoolean(KEY_PLAYLISTS, false)
        _newPlaylists.value = prefs.getBoolean(KEY_NEW_PLAYLISTS, false)
        _historyIn.value = prefs.getBoolean(KEY_HISTORY_IN, false)
        _historyOut.value = prefs.getBoolean(KEY_HISTORY_OUT, false)
        _savedAlbums.value = prefs.getBoolean(KEY_SAVED_ALBUMS, false)
        _followedArtists.value = prefs.getBoolean(KEY_FOLLOWED_ARTISTS, false)
        _lastSyncedAt.value = prefs.getLong(KEY_LAST_SYNCED, 0L)
    }

    fun setOnLaunch(value: Boolean) = save(KEY_ON_LAUNCH, value, _onLaunch)
    fun setLikes(value: Boolean) = save(KEY_LIKES, value, _likes)
    fun setPlaylists(value: Boolean) = save(KEY_PLAYLISTS, value, _playlists)
    fun setNewPlaylists(value: Boolean) = save(KEY_NEW_PLAYLISTS, value, _newPlaylists)
    fun setHistoryIn(value: Boolean) = save(KEY_HISTORY_IN, value, _historyIn)
    fun setHistoryOut(value: Boolean) = save(KEY_HISTORY_OUT, value, _historyOut)
    fun setSavedAlbums(value: Boolean) = save(KEY_SAVED_ALBUMS, value, _savedAlbums)
    fun setFollowedArtists(value: Boolean) = save(KEY_FOLLOWED_ARTISTS, value, _followedArtists)

    fun markSynced(at: Long) {
        _lastSyncedAt.value = at
        store?.edit()?.putLong(KEY_LAST_SYNCED, at)?.apply()
    }

    private fun save(key: String, value: Boolean, flow: MutableStateFlow<Boolean>) {
        flow.value = value
        store?.edit()?.putBoolean(key, value)?.apply()
    }
}

/** One playlist kept in step: the playlist here, its twin on the account, and what both held when last in agreement. */
@Serializable
internal data class YtPlaylistLink(
    val localId: String,
    val remoteId: String,
    val name: String,
    val songs: List<String>,
    /** The account refused a change to it (it is not the user's own), so changes here stay here. */
    val readOnly: Boolean = false,
)

/** What was true on the account the last time it was synced, per account. */
@Serializable
internal data class YtSyncState(
    val likedRemote: List<String> = emptyList(),
    val likedKnown: Boolean = false,
    val playlists: List<YtPlaylistLink> = emptyList(),
    /** The account's saved albums (their playlist ids) at the last sync. */
    val albumsRemote: List<String> = emptyList(),
    val albumsKnown: Boolean = false,
    /** The followed artists that were subscribed to on the account at the last sync. */
    val artistsSubscribed: List<String> = emptyList(),
)

internal object MusicYtSyncStore {
    private const val PREFS = "nuvio_music_ytsync_state"
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(accountId: String?) = "state_${accountId ?: "default"}"

    fun load(context: Context, accountId: String?): YtSyncState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return runCatching { json.decodeFromString<YtSyncState>(prefs.getString(key(accountId), null).orEmpty()) }
            .getOrDefault(YtSyncState())
    }

    fun save(context: Context, accountId: String?, state: YtSyncState) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        runCatching { prefs.edit().putString(key(accountId), json.encodeToString(state)).apply() }
    }

    fun forget(context: Context, accountId: String?) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key(accountId)).apply()
    }
}
