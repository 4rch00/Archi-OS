package com.nuvio.app.music

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform audio-session equalizer. [available] tells the UI whether an equalizer effect is
 * attached to the player's audio session; iOS has no equalizer wired yet, so it reports false.
 */
expect object MusicEqualizer {
    val available: StateFlow<Boolean>
}
