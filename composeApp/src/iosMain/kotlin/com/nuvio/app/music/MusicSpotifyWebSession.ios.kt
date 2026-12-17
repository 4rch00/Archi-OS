package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Spotify web session isn't stored on iOS yet: the session stays disconnected and the
 * cookie is empty.
 */
actual object MusicSpotifyWebSession {
    private val _state = MutableStateFlow(SpotifyWebSessionState())
    actual val state: StateFlow<SpotifyWebSessionState> = _state.asStateFlow()

    actual fun init() = Unit

    actual fun cookie(): String = ""

    actual fun save(cookie: String, accountName: String?) = Unit

    actual fun clear() {
        _state.value = SpotifyWebSessionState()
    }
}
