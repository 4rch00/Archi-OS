package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** The glow behind the profiles: black and grey, whatever colour a profile has. */
@Composable
fun ProfileMeshBackground(
    modifier: Modifier = Modifier,
) {
    val baseColor = Color.Black
    val primaryMeshColor = lerp(baseColor, Glow, 0.58f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val maxDimension = maxOf(size.width, size.height)

                drawRect(color = baseColor, size = size)
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to primaryMeshColor.copy(alpha = 0.46f),
                            0.38f to primaryMeshColor.copy(alpha = 0.2f),
                            0.72f to primaryMeshColor.copy(alpha = 0.05f),
                            1f to Color.Transparent,
                        ),
                        center = Offset(size.width * -0.08f, size.height * -0.02f),
                        radius = maxDimension * 0.7f,
                    ),
                    size = size,
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Glow.copy(alpha = 0.24f),
                            0.44f to Glow.copy(alpha = 0.09f),
                            0.78f to Glow.copy(alpha = 0.02f),
                            1f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.16f, size.height * 0.18f),
                        radius = maxDimension * 0.46f,
                    ),
                    size = size,
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Glow.copy(alpha = 0.16f),
                            0.5f to Glow.copy(alpha = 0.05f),
                            1f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.9f, size.height * 0.12f),
                        radius = maxDimension * 0.36f,
                    ),
                    size = size,
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Glow.copy(alpha = 0.08f),
                            0.52f to Glow.copy(alpha = 0.03f),
                            1f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.28f, size.height * 0.4f),
                        radius = maxDimension * 0.28f,
                    ),
                    size = size,
                )
            },
    )
}

private val Glow = Color(0xFF7A7A82)
