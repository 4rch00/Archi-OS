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

    /**
     * Set before composing the surface for a muted feed preview: the iOS surface starts muted
     * and skips audio-session/Now Playing setup so it never disturbs other playback.
     */
    var feedPreview: Boolean = false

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
 * One external subtitle track handed to a [OneTubeVideoSurface].
 *
 * [url] is the track's source URL (an `http(s)` URL MPV may fetch directly, or a local path).
 * When [content] is set, the platform implementation writes it to a local `.vtt` file and loads
 * that file instead (so no extra network fetch or format guessing happens inside MPV). [headers]
 * are optional extra request headers for the subtitle URL.
 */
data class OneTubeSubtitleTrack(
    val url: String,
    val language: String,
    val name: String? = null,
    val content: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * YouTube throttles open-ended HTTP range requests for the IOS and ANDROID_VR clients, so those
 * need FFmpeg's bounded request_size workaround. VISIONOS (the Safari client) already serves
 * open-ended requests at full speed; forcing 10 MB ranges there made playback stall briefly every
 * time a range boundary was crossed. Non-OneTube streams (Live TV, direct files) keep FFmpeg's
 * defaults.
 */
internal fun shouldUseBoundedHttpRequests(
    videoUrl: String?,
    audioUrl: String?,
    clientName: String?,
): Boolean {
    val client = clientName?.trim()?.uppercase()
    if (!client.isNullOrEmpty()) return client != "VISIONOS"
    val urls = listOfNotNull(videoUrl, audioUrl).filter { it.isNotBlank() }
    if (urls.isEmpty()) return false
    val googleVideo = urls.any { it.contains("googlevideo.com", ignoreCase = true) }
    if (!googleVideo) return false
    return urls.none { it.contains("c=VISIONOS", ignoreCase = true) }
}

/**
 * Video surface for OneTube watch playback.
 *
 * On iOS it hosts the native MPV player view (see the Nuvio player bridge); on Android, where
 * the OneTube UI is not wired yet, it is a placeholder. The surface loads [videoUrl] (plus an
 * optional separate [audioUrl]) and starts at [startPositionMs]; [playWhenReady] drives
 * play/pause. [onState] receives periodic state updates and [onEnded] fires when playback
 * reaches the end.
 *
 * [subtitles] are external subtitle tracks (empty = captions off). Changing them switches the
 * selected external track without reloading the video.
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
    subtitles: List<OneTubeSubtitleTrack> = emptyList(),
    preferredAudioLanguages: List<String> = emptyList(),
    captionsPreference: String? = null,
    /** InnerTube client that resolved the URLs ("VISIONOS", "IOS", "ANDROID_VR"; null for non-OneTube streams). */
    clientName: String? = null,
    modifier: Modifier = Modifier,
)
