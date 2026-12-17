package com.nuvio.app.music

import kotlinx.coroutines.flow.StateFlow

data class MusicShareState(
    val running: Boolean = false,
    val url: String? = null,
    val error: String? = null
)

/** Starts/stops the on-LAN page that lets a computer browse and download local tracks. */
expect object MusicShareServerManager {
    val state: StateFlow<MusicShareState>

    fun start()
    fun stop()
}
