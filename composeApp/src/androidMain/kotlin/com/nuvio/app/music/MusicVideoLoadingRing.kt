package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.sin

/** A quick hiccup shouldn't flash a ring; only a real wait shows one. */
private const val ShowAfterMs = 350L

/** One turn of the ring at the designed animation speed. */
private const val TurnMs = 1_100f

/** The arc breathes between these shares of the circle as it turns. */
private const val ArcMin = 0.12f
private const val ArcMax = 0.62f

/** The arc's share of the circle when animations are off: a still, open ring. */
private const val StillSweep = 0.35f

private const val FadeInMs = 260
private const val FadeOutMs = 200

private val RingSize = 34.dp
private val RingStroke = 2.6.dp

/**
 * A soft ring that turns while the picture waits on the network. It fades in only after [ShowAfterMs] of waiting, and
 * fades out the moment [visible] turns false. Composed only while it shows, so its frame loop never runs behind a
 * playing picture. With animations off it stands still as an open arc.
 */
@Composable
internal fun VideoLoadingRing(visible: Boolean, modifier: Modifier = Modifier) {
    val scale = LocalMotionScale.current
    val still = scale <= 0f
    val fadeIn = motionTween<Float>(FadeInMs)
    val fadeOut = motionTween<Float>(FadeOutMs)
    val fade = remember { Animatable(0f) }
    var spinning by remember { mutableStateOf(false) }
    // read only while drawing, so each turn repaints the ring without recomposing it
    var timeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(visible) {
        if (visible) {
            delay(ShowAfterMs)
            spinning = true
            fade.animateTo(1f, fadeIn)
        } else {
            fade.animateTo(0f, fadeOut)
            spinning = false
        }
    }
    if (!spinning) return

    LaunchedEffect(Unit) {
        if (still) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) withFrameMillis { timeMs = it - start }
    }

    Canvas(
        modifier = modifier
            .size(RingSize)
            .graphicsLayer {
                this.alpha = fade.value
                val grow = 0.85f + 0.15f * fade.value
                scaleX = grow
                scaleY = grow
            },
    ) {
        val stroke = RingStroke.toPx()
        val turnMs = TurnMs / scale.coerceAtLeast(0.01f)
        val t = if (still) 0f else timeMs / turnMs
        val share = if (still) StillSweep else ArcMin + (ArcMax - ArcMin) * (0.5f + 0.5f * sin(t * 2.4f))
        val sweep = 360f * share
        drawCircle(Color.Black.copy(alpha = 0.28f), radius = this.size.minDimension / 2f + stroke * 2.2f)
        val inset = stroke / 2f
        val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
        drawCircle(Color.White.copy(alpha = 0.18f), radius = arcSize.minDimension / 2f, style = Stroke(stroke))
        rotate(degrees = (t * 360f) % 360f) {
            drawArc(
                color = Color.White,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
}
