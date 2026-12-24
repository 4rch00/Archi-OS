package com.nuvio.app.music

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * Fades the top and bottom edges of what it wraps into whatever is behind it, so a list that scrolls under a bar or
 * ends above the mini player dissolves instead of stopping on a hard line. The fade is eased over many steps, so it
 * has no visible start or end.
 */
internal fun Modifier.musicEdgeFade(top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier {
    if (top <= 0.dp && bottom <= 0.dp) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val topPx = top.toPx().coerceIn(0f, size.height / 2f)
            val bottomPx = bottom.toPx().coerceIn(0f, size.height / 2f)
            if (topPx > 0f) {
                drawRect(
                    brush = easedAlphaBrush(fromTransparent = true, startY = 0f, endY = topPx),
                    topLeft = Offset.Zero,
                    size = Size(size.width, topPx),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (bottomPx > 0f) {
                drawRect(
                    brush = easedAlphaBrush(fromTransparent = false, startY = size.height - bottomPx, endY = size.height),
                    topLeft = Offset(0f, size.height - bottomPx),
                    size = Size(size.width, bottomPx),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}

/** A black mask whose alpha follows a smooth S curve across 17 stops, so the fade has no edge at either end. */
private fun easedAlphaBrush(fromTransparent: Boolean, startY: Float, endY: Float): Brush {
    val steps = 16
    val stops = Array(steps + 1) { i ->
        val t = i / steps.toFloat()
        val eased = t * t * (3f - 2f * t)
        val alpha = if (fromTransparent) eased else 1f - eased
        t to Color.Black.copy(alpha = alpha)
    }
    return Brush.verticalGradient(colorStops = stops, startY = startY, endY = endY)
}

/**
 * The darkening over the Home banner's artwork: clear over the face of the picture, then rising to black under the
 * title, in many small steps (like the banner's own fade) so no band shows where it starts.
 */
internal fun heroScrimBrush(): Brush {
    val steps = 24
    val stops = Array(steps + 1) { i ->
        val t = i / steps.toFloat()
        // a light overall dim, then an eased rise from 45% of the height to full black at the bottom edge
        val rise = ((t - 0.45f) / 0.55f).coerceIn(0f, 1f)
        val eased = rise * rise * (3f - 2f * rise)
        val alpha = 1f - (1f - 0.06f) * (1f - eased.pow(1.1f))
        t to Color.Black.copy(alpha = alpha.coerceIn(0f, 1f))
    }
    return Brush.verticalGradient(colorStops = stops)
}
