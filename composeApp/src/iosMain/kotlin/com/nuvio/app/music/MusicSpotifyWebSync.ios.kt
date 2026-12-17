package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Spotify library sync is not available on iOS yet: the state stays idle, and sync reports a
 * message in the existing error field so the shared integrations screen can show it.
 */
actual object MusicSpotifyWebSync {
    private val _state = MutableStateFlow(SpotifyWebSyncState())
    actual val state: StateFlow<SpotifyWebSyncState> = _state.asStateFlow()

    actual fun sync() {
        _state.value = SpotifyWebSyncState(
            busy = false,
            error = MusicText.Raw("Spotify sync isn't available on this device yet."),
        )
    }

    actual fun reset() {
        _state.value = SpotifyWebSyncState()
    }
}
