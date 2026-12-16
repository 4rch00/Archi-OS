package com.nuvio.tv.music

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The current lyric line and the next one, drawn along the bottom of the music video. [audioPositionMs]
 * is the matching place in the audio track, which is what the lyric timings follow.
 */
@Composable
internal fun VideoLyricsOverlay(
    song: Song,
    audioPositionMs: Long,
    controlsVisible: Boolean,
    modifier: Modifier = Modifier
) {
    val lyrics by produceState<MusicLyricsRepository.Lyrics?>(null, song.videoId) {
        value = withContext(Dispatchers.IO) {
            runCatching { MusicLyricsRepository.lyrics(song) }.getOrNull()
        }
    }
    val bottom by animateDpAsState(if (controlsVisible) 190.dp else 56.dp, label = "videoLyricsLift")
    val data = lyrics
    if (data == null || !data.hasTiming) return
    val index = data.lines.indexOfLast { it.timeMs <= audioPositionMs }
    val line = data.lines.getOrNull(index)?.takeIf { !it.isGap && it.text.isNotBlank() } ?: return
    val next = data.lines.drop(index + 1).firstOrNull { !it.isGap && it.text.isNotBlank() }
    val shadow = Shadow(Color.Black, Offset(0f, 2f), 10f)
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 120.dp, end = 120.dp, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = line.text,
            color = Color.White,
            fontSize = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(shadow = shadow)
        )
        if (next != null) {
            Text(
                text = next.text,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(shadow = shadow)
            )
        }
    }
}
