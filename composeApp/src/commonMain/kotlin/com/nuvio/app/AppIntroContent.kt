package com.nuvio.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.archi_os_word
import org.jetbrains.compose.resources.painterResource

internal const val AppIntroMinDurationMs = 1700L

private const val FinalPoseSeconds = 1.4f
private const val MarkWidth = 185f
private const val MarkScale = 2.5f
private const val Gap = 70f
private const val WordHeight = 176f
private val LightWallColor = Color(0xFFECECEA)
private val GreyWallColor = Color(0xFF8C8C8A)

/**
 * The Archi OS start-up animation, the same as on the TV: the light wall of the mark slides in, the
 * grey one leans against it, then the name appears beside them.
 */
@Composable
internal fun AppIntroContent(modifier: Modifier = Modifier) {
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var previous = withFrameNanos { it }
        while (seconds < FinalPoseSeconds) {
            withFrameNanos { frame ->
                // A stalled frame during start-up must not skip part of the animation.
                seconds += (frame - previous).coerceIn(0L, 50_000_000L) / 1_000_000_000f
                previous = frame
            }
        }
    }

    val word = painterResource(Res.drawable.archi_os_word)
    // The two walls of the mark, on the 100 x 100 grid of docs/brand/archi-os-mark.svg.
    val lightWall = remember {
        Path().apply { moveTo(41f, 12f); lineTo(59f, 12f); lineTo(31f, 88f); lineTo(13f, 88f); close() }
    }
    val greyWall = remember {
        Path().apply { moveTo(59f, 12f); lineTo(87f, 88f); lineTo(69f, 88f); lineTo(50f, 36.43f); close() }
    }

    Canvas(modifier = modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background)) {
        val t = seconds
        val source = word.intrinsicSize
        val wordWidth = if (source.height > 0f) WordHeight * source.width / source.height else 0f
        val total = MarkWidth + Gap + wordWidth
        val unit = minOf(size.width * 0.66f, 360.dp.toPx()) / total

        translate(size.width / 2f, size.height / 2f) {
            scale(unit, unit, pivot = Offset.Zero) {
                val left = -MarkWidth / 2f + (MarkWidth - total) / 2f * smooth(0.85f, 1.30f, t)
                translate(left - 13f * MarkScale, -50f * MarkScale) {
                    scale(MarkScale, MarkScale, pivot = Offset.Zero) {
                        // The grey wall turns around its foot until its top rests against the light one.
                        rotate(20f * (1f - easeOut(0.40f, 0.92f, t)), pivot = Offset(87f, 88f)) {
                            drawPath(greyWall, GreyWallColor, alpha = smooth(0.40f, 0.62f, t))
                        }
                        val offset = 1f - easeOut(0.05f, 0.60f, t)
                        translate(28f * offset, -76f * offset) {
                            drawPath(lightWall, LightWallColor, alpha = smooth(0.05f, 0.30f, t))
                        }
                    }
                }
                translate(left + MarkWidth + Gap, -WordHeight / 2f) {
                    with(word) { draw(Size(wordWidth, WordHeight), alpha = smooth(1.02f, FinalPoseSeconds, t)) }
                }
            }
        }
    }
}

private fun progress(from: Float, to: Float, t: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

private fun smooth(from: Float, to: Float, t: Float): Float {
    val k = progress(from, to, t)
    return k * k * (3f - 2f * k)
}

private fun easeOut(from: Float, to: Float, t: Float): Float {
    val k = 1f - progress(from, to, t)
    return 1f - k * k * k
}
