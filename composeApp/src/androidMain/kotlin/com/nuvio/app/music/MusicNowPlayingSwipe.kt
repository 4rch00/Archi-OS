package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What a horizontal swipe on the player's artwork does: left plays the next song, right the one before. */
internal enum class NpSwipeSkip { NONE, NEXT, PREVIOUS }

/**
 * Decides a finished swipe. [dragPx] is the total horizontal movement (negative is to the left). A drag past
 * [thresholdPx] skips; a shorter one is just a slide that springs back.
 */
internal fun npSwipeSkipFor(dragPx: Float, thresholdPx: Float): NpSwipeSkip = when {
    dragPx <= -thresholdPx -> NpSwipeSkip.NEXT
    dragPx >= thresholdPx -> NpSwipeSkip.PREVIOUS
    else -> NpSwipeSkip.NONE
}

/**
 * Swipe left or right on this element to skip to the next or previous song. The element follows the finger a little
 * while it is dragged and springs back when let go, so the gesture reads as a gesture. With animations off
 * ([LocalMotionScale] at 0) it only skips.
 */
@Composable
internal fun Modifier.npSwipeToSkip(
    enabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): Modifier {
    val thresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentPrevious by rememberUpdatedState(onPrevious)
    val currentNext by rememberUpdatedState(onNext)
    val haptics = rememberMusicHaptics()
    val follow = LocalMotionScale.current > 0f
    return this
        .graphicsLayer {
            translationX = offset.value
            alpha = 1f - (abs(offset.value) / (thresholdPx * 6f)).coerceIn(0f, 0.35f)
        }
        .pointerInput(enabled, thresholdPx, follow) {
            if (!enabled) return@pointerInput
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragCancel = { scope.launch { offset.animateTo(0f, spring()) } },
                onDragEnd = {
                    val result = npSwipeSkipFor(drag, thresholdPx)
                    when (result) {
                        NpSwipeSkip.NEXT -> { haptics.play(MusicHapticCue.SKIP); currentNext() }
                        NpSwipeSkip.PREVIOUS -> { haptics.play(MusicHapticCue.SKIP); currentPrevious() }
                        NpSwipeSkip.NONE -> Unit
                    }
                    // after a skip the picture settles gently back while the next song's artwork fades in under it
                    val settle = if (result == NpSwipeSkip.NONE) {
                        spring<Float>(dampingRatio = 0.8f, stiffness = 400f)
                    } else {
                        spring<Float>(dampingRatio = 1f, stiffness = 140f)
                    }
                    scope.launch { offset.animateTo(0f, settle) }
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    drag += amount
                    if (follow) scope.launch { offset.snapTo(drag * 0.4f) }
                },
            )
        }
}
