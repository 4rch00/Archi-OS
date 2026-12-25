package com.nuvio.tv.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

private const val PlaceTickMs = 250L

/** The keys have to rest this long before the song is moved, so holding one down moves it once. */
private const val SeekSettleMs = 350L

/** Where the song is, read from the player a few times a second. Collect it as low down as possible. */
@Composable
internal fun rememberSongPlaceMs(): Long {
    var place by remember { mutableLongStateOf(MusicPlayer.livePositionMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            place = MusicPlayer.livePositionMs()
            delay(PlaceTickMs)
        }
    }
    return place
}

/** The next place when Left or Right is pressed: five seconds a press, faster while it is held down. */
internal fun seekStep(fromMs: Long, durationMs: Long, forward: Boolean, repeats: Int): Long {
    val step = when {
        repeats < 4 -> 5_000L
        repeats < 20 -> maxOf(5_000L, durationMs / 60)
        else -> maxOf(10_000L, durationMs / 30)
    }
    return (fromMs + if (forward) step else -step).coerceIn(0L, (durationMs - 1_000L).coerceAtLeast(0L))
}

/**
 * The song's time, its bar and its length. With the bar in focus Left and Right move along it; the song follows once
 * the keys rest. Only this row is drawn again as the song goes on, not the page around it.
 */
@Composable
internal fun MusicSeekRow(durationMs: Long, modifier: Modifier = Modifier, barModifier: Modifier = Modifier) {
    val place = rememberSongPlaceMs()
    val length by rememberUpdatedState(durationMs)
    val now by rememberUpdatedState(place)
    var aim by remember { mutableStateOf<Long?>(null) }
    var repeats by remember { mutableLongStateOf(0L) }
    LaunchedEffect(aim) {
        val to = aim ?: return@LaunchedEffect
        delay(SeekSettleMs)
        MusicPlayer.seekTo(to)
        // until the player says it is there
        delay(PlaceTickMs * 2)
        aim = null
        repeats = 0L
    }
    val shown = aim ?: place
    // a layer of its own, so its every tick redraws only this strip
    Row(modifier.fillMaxWidth().graphicsLayer(), verticalAlignment = Alignment.CenterVertically) {
        Text(formatMusicTime(shown), color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp)
        Spacer(Modifier.width(12.dp))
        SeekBar(
            progress = { if (length > 0L) (shown.toFloat() / length).coerceIn(0f, 1f) else 0f },
            modifier = barModifier
                .weight(1f)
                .onPreviewKeyEvent { event ->
                    val forward = when (event.key) {
                        Key.DirectionRight -> true
                        Key.DirectionLeft -> false
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown && length > 0L) {
                        aim = seekStep(aim ?: now, length, forward, repeats.toInt())
                        repeats++
                    }
                    true
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width > 0 && length > 0L) aim = (length * (offset.x / size.width).coerceIn(0f, 1f)).toLong()
                    }
                }
        )
        Spacer(Modifier.width(12.dp))
        Text(formatMusicTime(durationMs), color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp)
    }
}

@Composable
private fun SeekBar(progress: () -> Float, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier
            .height(24.dp)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
    ) {
        val centerY = size.height / 2f
        val knobX = (size.width * progress()).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx())
        drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, centerY), Offset(size.width, centerY), 4.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White.copy(alpha = if (focused) 1f else 0.92f), Offset(0f, centerY), Offset(knobX, centerY), 4.dp.toPx(), StrokeCap.Round)
        if (focused) drawCircle(MusicPalette.accent.copy(alpha = 0.32f), radius = 12.dp.toPx(), center = Offset(knobX, centerY))
        drawCircle(Color.White, radius = 6.dp.toPx(), center = Offset(knobX, centerY))
    }
}
