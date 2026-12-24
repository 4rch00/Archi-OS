package com.nuvio.app.features.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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

    /** The last request the Music screen acted on, so coming back to the tab does not open Now Playing again. */
    var handledNowPlayingRequest = 0

    /** True while the now-playing pill is on screen, so the Floating button can sit above it. */
    var nowPlayingVisible by mutableStateOf(false)

    /** True while the Music screen's own mini player is on screen (the Music tab draws that one instead of the pill). */
    var screenMiniVisible by mutableStateOf(false)

    /** How far the app's open navigation bar rises into the Music screen, so its mini player can sit above the bar. */
    var miniRise by mutableStateOf(0.dp)

    /**
     * True while the full-screen music video is laid on its side inside the upright window. The app's navigation bar is
     * turned with it, so it stays in the bottom-right corner of the picture the listener is looking at.
     */
    var videoTurned by mutableStateOf(false)

    val available: Boolean get() = screen != null
}
