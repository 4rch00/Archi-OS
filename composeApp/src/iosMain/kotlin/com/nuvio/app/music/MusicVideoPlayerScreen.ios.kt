package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song

/**
 * Music-video playback on iOS isn't wired yet. Tapping the placeholder returns to the audio
 * player at the moment the video would have started.
 */
@Composable
internal actual fun MusicVideoPlayerScreen(
    video: Song,
    startPositionMs: Long,
    minimized: Boolean,
    onMinimize: (videoPositionMs: Long) -> Unit,
    onExpand: (videoPositionMs: Long) -> Unit,
    onClose: (videoPositionMs: Long) -> Unit,
    onSkip: (direction: Int) -> Unit,
    onSelectQueue: (index: Int) -> Unit,
    onEnded: () -> Unit,
    pipGestureModifier: Modifier,
    modifier: Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .clickable { onClose(startPositionMs) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 28.dp),
        ) {
            Text(
                text = video.title,
                color = MusicPalette.text,
                fontSize = 20.sp,
                textAlign = TextAlign.Center,
            )
            if (video.artist.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = video.artist,
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Music videos aren't available on this device yet. Tap to return to the audio player.",
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
