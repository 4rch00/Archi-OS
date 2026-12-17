package com.nuvio.app.music.audio

import kotlinx.coroutines.flow.StateFlow

/** State of the optional direct-to-USB output path; Android drives it, iOS has no USB path yet. */
data class MusicBitPerfectUsbState(
    val enabled: Boolean = false,
    val active: Boolean = false,
    val bitPerfect: Boolean = false,
    val deviceName: String? = null,
    val message: String? = null,
)

expect object MusicBitPerfectUsb {
    val state: StateFlow<MusicBitPerfectUsbState>
}
