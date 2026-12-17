package com.nuvio.app.youtube.iosapp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier

/** Playback state reported by a [OneTubeVideoSurface]. */
data class OneTubePlayerState(
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
)

/**
 * Commands for a [OneTubeVideoSurface]. The platform implementation wires these callbacks while
 * the surface is on screen and clears them when it leaves composition.
 */
@Stable
class OneTubePlayerController {
    var playPause: (() -> Unit)? = null
    var seekTo: ((Long) -> Unit)? = null
    var restart: (() -> Unit)? = null

    fun togglePlay() {
        playPause?.invoke()
    }

    fun seek(positionMs: Long) {
        seekTo?.invoke(positionMs.coerceAtLeast(0L))
    }

    fun retry() {
        restart?.invoke()
    }
}

/**
 * Video surface for OneTube watch playback.
 *
 * On iOS it hosts the native MPV player view (see the Nuvio player bridge); on Android, where
 * the OneTube UI is not wired yet, it is a placeholder. The surface loads [videoUrl] (plus an
 * optional separate [audioUrl]) and starts at [startPositionMs]; [playWhenReady] drives
 * play/pause. [onState] receives periodic state updates and [onEnded] fires when playback
 * reaches the end.
 */
@Composable
expect fun OneTubeVideoSurface(
    videoUrl: String?,
    audioUrl: String?,
    headers: Map<String, String>,
    startPositionMs: Long,
    playWhenReady: Boolean,
    controller: OneTubePlayerController,
    onState: (OneTubePlayerState) -> Unit,
    onEnded: () -> Unit,
    modifier: Modifier = Modifier,
)
