package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.interop.UIKitViewController
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.app.features.player.NuvioPlayerBridgeFactory
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val POLL_INTERVAL_MS = 250L
private const val LOAD_SEEK_TIMEOUT_MS = 10_000L
private const val LOAD_SEEK_POLL_MS = 50L

private val oneTubeHeadersJson = Json { encodeDefaults = true }

/**
 * iOS actual backed by the shared Nuvio MPV player bridge. Loads the resolved video URL (plus
 * a separate audio-only URL when adaptive formats were picked), seeks to [startPositionMs]
 * once the file has loaded, and polls the bridge for UI state every 250 ms.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun OneTubeVideoSurface(
    videoUrl: String?,
    audioUrl: String?,
    headers: Map<String, String>,
    startPositionMs: Long,
    playWhenReady: Boolean,
    controller: OneTubePlayerController,
    onState: (OneTubePlayerState) -> Unit,
    onEnded: () -> Unit,
    modifier: Modifier,
) {
    val latestOnState = rememberUpdatedState(onState)
    val latestOnEnded = rememberUpdatedState(onEnded)
    val latestPlayWhenReady = rememberUpdatedState(playWhenReady)
    val bridge = remember { NuvioPlayerBridgeFactory.create() }
    val headersJson = remember(headers) { encodeOneTubeBridgeHeaders(headers) }
    val sourceKey = remember(videoUrl, audioUrl, headersJson) {
        listOf(videoUrl.orEmpty(), audioUrl.orEmpty(), headersJson.orEmpty()).joinToString("\u0000")
    }
    val density = LocalDensity.current

    if (bridge == null) {
        LaunchedEffect(Unit) {
            latestOnState.value(OneTubePlayerState(error = "Video player is unavailable"))
        }
        Box(modifier.background(Color.Black)) { }
        return
    }

    var loadedSourceKey by remember(bridge) { mutableStateOf<String?>(null) }

    DisposableEffect(bridge) {
        controller.playPause = {
            if (bridge.getIsPlaying()) bridge.pause() else bridge.play()
        }
        controller.seekTo = { positionMs ->
            bridge.seekTo(positionMs.coerceAtLeast(0L))
        }
        controller.restart = {
            bridge.retry()
        }
        onDispose {
            controller.playPause = null
            controller.seekTo = null
            controller.restart = null
            bridge.destroy()
        }
    }

    // Load the video (and separate audio track, when present) once per source.
    LaunchedEffect(bridge, sourceKey) {
        loadedSourceKey = null
        if (videoUrl == null) {
            loadedSourceKey = sourceKey
            latestOnState.value(OneTubePlayerState())
            return@LaunchedEffect
        }
        bridge.loadFileWithAudio(
            videoUrl = videoUrl,
            audioUrl = audioUrl?.takeIf { it.isNotBlank() },
            headersJson = headersJson,
            subtitlesJson = null,
        )
        // Wait until mpv has the file loaded before seeking; a seek sent earlier is dropped.
        if (startPositionMs > 0L) {
            var waitedMs = 0L
            while (isActive && waitedMs < LOAD_SEEK_TIMEOUT_MS && bridge.getIsOpening()) {
                delay(LOAD_SEEK_POLL_MS)
                waitedMs += LOAD_SEEK_POLL_MS
            }
            if (isActive) {
                // Play so mpv applies the jump; the desired play/pause state is applied below.
                bridge.play()
                bridge.seekTo(startPositionMs)
            }
        }
        loadedSourceKey = sourceKey
        if (latestPlayWhenReady.value) bridge.play() else bridge.pause()
    }

    // Apply later play/pause changes, but only once the current source has loaded.
    LaunchedEffect(bridge, playWhenReady) {
        if (loadedSourceKey != sourceKey) return@LaunchedEffect
        if (playWhenReady) bridge.play() else bridge.pause()
    }

    // Poll bridge state for the UI and report the end of playback once per load.
    LaunchedEffect(bridge, sourceKey) {
        if (videoUrl == null) return@LaunchedEffect
        var endedReported = false
        while (isActive) {
            // getIsLoading() refreshes the native player's cached state; read it first.
            val isLoading = bridge.getIsLoading()
            val isEnded = bridge.getIsEnded()
            latestOnState.value(
                OneTubePlayerState(
                    isPlaying = bridge.getIsPlaying(),
                    isLoading = isLoading,
                    isEnded = isEnded,
                    positionMs = bridge.getPositionMs().coerceAtLeast(0L),
                    durationMs = bridge.getDurationMs().coerceAtLeast(0L),
                    error = bridge.getErrorMessage().ifBlank { null },
                ),
            )
            if (isEnded) {
                if (!endedReported) {
                    endedReported = true
                    latestOnEnded.value()
                }
            } else {
                endedReported = false
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    Box(modifier = modifier.background(Color.Black)) {
        if (videoUrl != null) {
            UIKitViewController(
                factory = { bridge.createPlayerViewController() },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { size ->
                        if (size.width > 1 && size.height > 1) {
                            bridge.syncVideoSurfaceLayout(
                                width = with(density) { size.width.toDp().value.toDouble() },
                                height = with(density) { size.height.toDp().value.toDouble() },
                            )
                        }
                    },
                onResize = { viewController, rect ->
                    viewController.view.setFrame(rect)
                    rect.useContents {
                        bridge.syncVideoSurfaceLayout(
                            width = size.width,
                            height = size.height,
                        )
                    }
                },
                interactive = false,
            )
        }
    }
}

private fun encodeOneTubeBridgeHeaders(headers: Map<String, String>): String? {
    if (headers.isEmpty()) return null
    return runCatching { oneTubeHeadersJson.encodeToString(headers) }.getOrNull()
}
