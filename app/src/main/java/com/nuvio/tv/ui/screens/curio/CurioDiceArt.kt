package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.tv.core.curio.contract.CurioPick
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The die: a cube seen from a corner, with pips on the three faces that show. It bobs and sways a little while
 * it waits, and [throwKey] going up makes it spin and hop, as when the roll starts. With [animate] off it just sits.
 */
@Composable
internal fun DiceCube(modifier: Modifier = Modifier, throwKey: Int = 0, animate: Boolean = true) {
    val idle = rememberInfiniteTransition(label = "die-idle")
    val bob by idle.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_800, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse),
        label = "die-bob",
    )
    val sway by idle.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2_600, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse),
        label = "die-sway",
    )
    val spin = remember { Animatable(0f) }
    val hop = remember { Animatable(0f) }
    LaunchedEffect(throwKey) {
        if (throwKey > 0 && animate) {
            val target = spin.value + 720f
            coroutineScope {
                launch { spin.animateTo(target, tween(800)) }
                launch {
                    hop.animateTo(1f, tween(280))
                    hop.animateTo(0f, tween(520))
                }
            }
        }
    }
    Canvas(
        modifier.graphicsLayer {
            if (animate) {
                translationY = bob * 5.dp.toPx() - hop.value * 60.dp.toPx()
                rotationZ = sway * 3f + spin.value
                val grow = 1f + hop.value * 0.18f
                scaleX = grow
                scaleY = grow
            }
        },
    ) {
        drawDie()
    }
}

private val DieTop = Color(0xFFFFFFFF)
private val DieLeft = Color(0xFFE2DED4)
private val DieRight = Color(0xFFC8C3B7)
private val PipDark = Color(0xFF1A1A1A)
private val PipViolet = Color(0xFF7A5CE6)

/** Draws the cube to fill the canvas: a hexagon, a lighter top, a darker left and a darkest right. */
private fun DrawScope.drawDie() {
    val edge = size.height / 2f * 0.94f
    val dx = edge * 0.866f
    val dy = edge * 0.5f
    val cx = size.width / 2f
    val top = Offset(cx, (size.height - 2f * edge) / 2f)
    val r = Offset(dx, dy)
    val l = Offset(-dx, dy)
    val down = Offset(0f, edge)

    fun face(origin: Offset, u: Offset, v: Offset, color: Color) {
        val path = Path().apply {
            moveTo(origin.x, origin.y)
            lineTo(origin.x + u.x, origin.y + u.y)
            lineTo(origin.x + u.x + v.x, origin.y + u.y + v.y)
            lineTo(origin.x + v.x, origin.y + v.y)
            close()
        }
        drawPath(path, color)
        // A stroke of the same colour with round joins softens the corners without changing the shape.
        drawPath(path, color, style = Stroke(width = edge * 0.1f, join = StrokeJoin.Round))
    }

    fun pip(origin: Offset, u: Offset, v: Offset, a: Float, b: Float, radius: Float, color: Color) {
        val path = Path()
        val steps = 14
        for (i in 0 until steps) {
            val angle = (i / steps.toFloat()) * 2f * Math.PI.toFloat()
            val fa = a + radius * cos(angle)
            val fb = b + radius * sin(angle)
            val x = origin.x + fa * u.x + fb * v.x
            val y = origin.y + fa * u.y + fb * v.y
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color)
    }

    // Top face: one violet pip. Left face: three on the diagonal. Right face: two.
    face(top, r, l, DieTop)
    pip(top, r, l, 0.5f, 0.5f, 0.15f, PipViolet)
    val leftOrigin = top + l
    face(leftOrigin, r, down, DieLeft)
    listOf(0.25f to 0.25f, 0.5f to 0.5f, 0.75f to 0.75f).forEach { (a, b) -> pip(leftOrigin, r, down, a, b, 0.1f, PipDark) }
    val rightOrigin = top + r + l
    val rightU = Offset(dx, -dy)
    face(rightOrigin, rightU, down, DieRight)
    listOf(0.3f to 0.3f, 0.7f to 0.7f).forEach { (a, b) -> pip(rightOrigin, rightU, down, a, b, 0.1f, PipDark) }
}

/**
 * A hand of covers fanned out from a point at the bottom, as the Ready screen shows behind the die. Each cover
 * is a poster, or a steady tint when the title has none yet.
 */
@Composable
internal fun CoverFan(picks: List<CurioPick>, modifier: Modifier = Modifier) {
    val shown = picks.take(5)
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        shown.forEachIndexed { index, pick ->
            val angle = (index - (shown.size - 1) / 2f) * 17f
            Box(
                Modifier
                    .size(115.dp, 172.dp)
                    .graphicsLayer {
                        rotationZ = angle
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .background(tintFor(pick.key)),
            ) {
                pick.poster?.let {
                    AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0x8C0D0D0D))),
                )
            }
        }
    }
}

