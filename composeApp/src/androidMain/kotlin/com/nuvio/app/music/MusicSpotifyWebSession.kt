package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android implementation of the desktop-style Spotify session storage.
 */
actual object MusicSpotifyWebSession {
    private const val PREFS_ENCRYPTED = "music_spotify_web_secure"
    private const val PREFS_PLAIN = "music_spotify_web"
    private const val KEY_COOKIE = "sp_dc"
    private const val KEY_NAME = "account_name"

    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(SpotifyWebSessionState())
    actual val state: StateFlow<SpotifyWebSessionState> = _state.asStateFlow()

    actual fun init() {
        val context = MusicPrefs.applicationContext() ?: return
        init(context)
    }

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = MusicSecurePreferences.open(
            context.applicationContext,
            PREFS_ENCRYPTED,
            PREFS_PLAIN
        )
        prefs = store
        val cookie = store.getString(KEY_COOKIE, null).orEmpty()
        val name = store.getString(KEY_NAME, null).orEmpty()
        _state.value = SpotifyWebSessionState(
            connected = cookie.isNotBlank(),
            accountName = name.takeIf { it.isNotBlank() }
        )
    }

    actual fun cookie(): String {
        init()
        return prefs?.getString(KEY_COOKIE, null).orEmpty()
    }

    actual fun save(cookie: String, accountName: String?) {
        val context = MusicPrefs.applicationContext() ?: return
        save(context, cookie, accountName)
    }

    fun save(context: Context, cookie: String, accountName: String?) {
        init(context)
        val cleanCookie = cookie.trim()
        if (cleanCookie.isBlank()) return
        val cleanName = accountName?.trim()?.takeIf { it.isNotBlank() }
        prefs?.edit()
            ?.putString(KEY_COOKIE, cleanCookie)
            ?.putString(KEY_NAME, cleanName.orEmpty())
            ?.apply()
        _state.value = SpotifyWebSessionState(connected = true, accountName = cleanName)
    }

    actual fun clear() {
        val context = MusicPrefs.applicationContext() ?: return
        init(context)
        prefs?.edit()
            ?.remove(KEY_COOKIE)
            ?.remove(KEY_NAME)
            ?.apply()
        _state.value = SpotifyWebSessionState()
    }
}
