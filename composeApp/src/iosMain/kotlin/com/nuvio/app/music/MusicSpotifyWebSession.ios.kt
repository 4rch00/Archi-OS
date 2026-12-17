package com.nuvio.app.music

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.Foundation.NSUserDefaults

/**
 * iOS implementation of the desktop-style Spotify session storage.
 *
 * The `sp_dc` cookie and the optional account name are kept in `NSUserDefaults` (keys
 * `spotify_web_cookie` and `spotify_web_account`). There is no shared Keychain helper in the iOS
 * Music code yet, so this mirrors the other iOS Music secrets that live in `NSUserDefaults`. The
 * cookie is never logged. Reads and writes are guarded by a lock.
 */
actual object MusicSpotifyWebSession {
    private const val KEY_COOKIE = "spotify_web_cookie"
    private const val KEY_NAME = "spotify_web_account"

    private val lock = SynchronizedObject()
    private val _state = MutableStateFlow(SpotifyWebSessionState())
    actual val state: StateFlow<SpotifyWebSessionState> = _state.asStateFlow()

    private var initialized = false
    private var storedCookie = ""

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun loadLocked() {
        if (initialized) return
        initialized = true
        val cookie = defaults().stringForKey(KEY_COOKIE).orEmpty()
        val name = defaults().stringForKey(KEY_NAME).orEmpty()
        storedCookie = cookie
        _state.value = SpotifyWebSessionState(
            connected = cookie.isNotBlank(),
            accountName = name.takeIf { it.isNotBlank() }
        )
    }

    actual fun init() {
        synchronized(lock) { loadLocked() }
    }

    actual fun cookie(): String = synchronized(lock) {
        loadLocked()
        storedCookie
    }

    actual fun save(cookie: String, accountName: String?) {
        val cleanCookie = cookie.trim()
        val cleanName = accountName?.trim()?.takeIf { it.isNotBlank() }
        synchronized(lock) {
            loadLocked()
            if (cleanCookie.isBlank()) return@synchronized
            defaults().setObject(cleanCookie, forKey = KEY_COOKIE)
            defaults().setObject(cleanName.orEmpty(), forKey = KEY_NAME)
            storedCookie = cleanCookie
            _state.value = SpotifyWebSessionState(connected = true, accountName = cleanName)
        }
    }

    actual fun clear() {
        synchronized(lock) {
            loadLocked()
            defaults().removeObjectForKey(KEY_COOKIE)
            defaults().removeObjectForKey(KEY_NAME)
            storedCookie = ""
            _state.value = SpotifyWebSessionState()
        }
    }
}
