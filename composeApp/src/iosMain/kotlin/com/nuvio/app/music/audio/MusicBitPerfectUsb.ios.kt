package com.nuvio.app.music.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No exclusive USB audio path on iOS. */
actual object MusicBitPerfectUsb {
    private val _state = MutableStateFlow(MusicBitPerfectUsbState())
    actual val state: StateFlow<MusicBitPerfectUsbState> = _state.asStateFlow()
}
