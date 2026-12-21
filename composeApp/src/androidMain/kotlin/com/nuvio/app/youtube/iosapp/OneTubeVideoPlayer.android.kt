package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Android placeholder for the OneTube (iOS) video surface. The OneTube iOS screens are only
 * wired on iOS; this keeps commonMain compiling and shows a simple message if ever rendered.
 */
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
    subtitles: List<OneTubeSubtitleTrack>,
    preferredAudioLanguages: List<String>,
    captionsPreference: String?,
    clientName: String?,
    modifier: Modifier,
) {
    LaunchedEffect(Unit) {
        onState(OneTubePlayerState())
    }
    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Video playback is not available on this platform yet.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
}
