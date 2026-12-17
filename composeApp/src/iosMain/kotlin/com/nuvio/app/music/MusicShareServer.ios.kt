package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local music sharing is not available on iOS yet: the manager keeps its default stopped state
 * and start/stop are no-ops so the shared screens can call them safely.
 */
actual object MusicShareServerManager {
    private val _state = MutableStateFlow(MusicShareState())
    actual val state: StateFlow<MusicShareState> = _state.asStateFlow()

    actual fun start() {
        // The LAN share server is Android-only for now.
    }

    actual fun stop() {
        _state.value = MusicShareState()
    }
}
