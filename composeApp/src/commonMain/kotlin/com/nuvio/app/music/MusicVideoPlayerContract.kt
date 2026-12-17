package com.nuvio.app.music

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.music.engine.data.model.Song

/**
 * The Music section's video overlay: plays the official music video for [video] (or the video
 * behind a video-origin song) with queue controls and lyrics, and can shrink into a floating
 * mini-player. Android uses Media3; iOS plays through the shared MPV bridge.
 */
@Composable
internal expect fun MusicVideoPlayerScreen(
    video: Song,
    startPositionMs: Long,
    minimized: Boolean = false,
    onMinimize: (videoPositionMs: Long) -> Unit = {},
    onExpand: (videoPositionMs: Long) -> Unit = {},
    onClose: (videoPositionMs: Long) -> Unit,
    onSkip: (direction: Int) -> Unit = {},
    onSelectQueue: (index: Int) -> Unit = {},
    onEnded: () -> Unit = {},
    pipGestureModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
)
