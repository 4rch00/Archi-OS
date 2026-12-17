package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No audio-session equalizer on iOS yet. */
actual object MusicEqualizer {
    private val _available = MutableStateFlow(false)
    actual val available: StateFlow<Boolean> = _available.asStateFlow()
}
