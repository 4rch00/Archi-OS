package com.nuvio.app.core.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * What Live TV and Sports stand on instead of plain black: graphite that gets darker towards the
 * bottom, with a wide, quiet light from the upper left. It stands still and is worked out once per size.
 */
internal fun Modifier.graphiteBackdrop(): Modifier = drawWithCache {
    val big = maxOf(size.width, size.height).coerceAtLeast(1f)
    val base = Brush.verticalGradient(listOf(Color(0xFF1C1D22), Color(0xFF131418), Color(0xFF0C0C0F)))
    val light = Brush.radialGradient(
        listOf(Color(0x3D78829A), Color(0x1A78829A), Color.Transparent),
        center = Offset(size.width * 0.18f, -size.height * 0.05f), radius = big * 0.75f,
    )
    val echo = Brush.radialGradient(
        listOf(Color(0x1F6C7488), Color.Transparent),
        center = Offset(size.width, size.height * 0.95f), radius = big * 0.55f,
    )
    onDrawBehind {
        drawRect(base)
        drawRect(light)
        drawRect(echo)
    }
}
