package com.nuvio.app.features.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * Music lives in code installed by each platform. The Android app sets [screen] at start-up and
 * the iOS app sets it from `installIosMusicHost()`; the tab is shown only when installed and the
 * Music section is enabled in settings.
 */
object MusicHost {
    var screen: (@Composable (Modifier) -> Unit)? = null

    /** A small now-playing pill shown above the app's navigation bar. */
    var nowPlayingPill: (@Composable (Modifier, onOpen: () -> Unit) -> Unit)? = null

    /** Incremented when that pill is tapped, so the Music screen opens Now Playing. */
    var openNowPlayingRequest by mutableIntStateOf(0)

    val available: Boolean get() = screen != null
}
