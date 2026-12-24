package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

// how wide a strip along each side of the picture its edge colour is taken from, as a share of the picture inside the bars
private const val EdgeBand = 0.12f

// the calmed colours keep a little of the picture's saturation, and sit dark so white lyrics and controls always read over them
private const val EdgeSaturation = 0.8f
private const val EdgeMinLightness = 0.06f
private const val EdgeMaxLightness = 0.16f

// the colours ease from one scene's to the next over this long
private const val EdgeFadeMs = 1_400

// a change smaller than this on every channel is not worth moving for
private const val EdgeMinChange = 0.04f

// the colours at the four edges of the picture, inside any bars, for the light round it
internal data class VideoEdgeColors(val left: Color, val right: Color, val top: Color, val bottom: Color) {
    companion object {
        val Black = VideoEdgeColors(Color.Black, Color.Black, Color.Black, Color.Black)
    }
}

/**
 * The picture's edge colours, calmed and eased from scene to scene, for whatever the picture does not cover. It samples
 * the view's frames while the view is attached and playing, reads the bars the same way the fit does, and only moves
 * for a change worth seeing. Starts dark ([VideoEdgeColors.Black]).
 */
@Composable
internal fun rememberVideoEdgeColors(view: PlayerView?): State<VideoEdgeColors> {
    val easing = remember { VideoEdgeEasing() }
    val steady = remember { VideoBarSteady() }

    LaunchedEffect(view) {
        if (view == null) return@LaunchedEffect
        val tap = VideoFrameTap()
        try {
            var settled = 0
            var grabbed = false
            while (isActive) {
                val player = view.player
                // only read while attached and playing; a paused picture keeps its last colours
                if (!view.isAttachedToWindow || player == null || (grabbed && !player.isPlaying)) {
                    delay(VideoIdleMs)
                    continue
                }
                if (!tap.grab(view)) {
                    delay(VideoIdleMs)
                    continue
                }
                grabbed = true
                // the strips are taken inside the bars the readings have settled on so far
                val insetX = steady.targetX
                val insetY = steady.targetY
                val (reading, edges) = withContext(Dispatchers.Default) {
                    VideoBarDetector.analyze(tap.pixels, VideoFrameSamplePx, VideoFrameSamplePx) to
                        videoEdgeStrips(tap.pixels, VideoFrameSamplePx, insetX, insetY)
                }
                val moved = steady.offer(reading, android.os.SystemClock.uptimeMillis(), this)
                easing.offer(edges, this)
                settled = if (moved) 0 else settled + 1
                delay(if (settled >= VideoSettledSamples) VideoSettledSampleMs else VideoSampleMs)
            }
        } finally {
            tap.recycle()
        }
    }
    return easing.colors
}

// the average colour of a strip down each side and along the top and bottom of the picture inside any bars, calmed
internal fun videoEdgeStrips(pixels: IntArray, size: Int, insetX: Float, insetY: Float): VideoEdgeColors {
    val top = (insetY * size).toInt().coerceIn(0, size / 2 - 1)
    val bottom = size - top
    val left = (insetX * size).toInt().coerceIn(0, size / 2 - 1)
    val right = size - left
    val bandX = ((right - left) * EdgeBand).toInt().coerceAtLeast(2)
    val bandY = ((bottom - top) * EdgeBand).toInt().coerceAtLeast(2)

    fun average(fromX: Int, toX: Int, fromY: Int, toY: Int): Color {
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        for (y in fromY until toY step 2) {
            val row = y * size
            for (x in fromX until toX step 2) {
                val c = pixels[row + x]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
                count++
            }
        }
        if (count == 0) return Color.Black
        return Color(
            red = r.toFloat() / count / 255f,
            green = g.toFloat() / count / 255f,
            blue = b.toFloat() / count / 255f,
        )
    }

    return VideoEdgeColors(
        left = average(left, left + bandX, top, bottom),
        right = average(right - bandX, right, top, bottom),
        top = average(left, right, top, top + bandY),
        bottom = average(left, right, bottom - bandY, bottom),
    )
}

// keeps a fraction of the colour's saturation and clamps its lightness into the dark range, so the wash stays calm
internal fun calmEdgeTone(color: Color, maxLightness: Float): Color {
    val r = color.red
    val g = color.green
    val b = color.blue
    val hi = max(r, max(g, b))
    val lo = minOf(r, minOf(g, b))
    val delta = hi - lo
    val lightness = (hi + lo) / 2f

    var hue = 0f
    var saturation = 0f
    if (delta > 0f) {
        saturation = delta / (1f - abs(2f * lightness - 1f))
        hue = when (hi) {
            r -> wrapHue((g - b) / delta)
            g -> wrapHue((b - r) / delta + 2f)
            else -> wrapHue((r - g) / delta + 4f)
        }
    }

    val s = (saturation * EdgeSaturation).coerceIn(0f, 1f)
    val l = lightness.coerceIn(EdgeMinLightness, maxLightness)
    val chroma = (1f - abs(2f * l - 1f)) * s
    val x = chroma * (1f - abs(hue % 2f - 1f))
    val m = l - chroma / 2f
    val sector = hue.toInt()
    val (r1, g1, b1) = when (sector) {
        0 -> Triple(chroma, x, 0f)
        1 -> Triple(x, chroma, 0f)
        2 -> Triple(0f, chroma, x)
        3 -> Triple(0f, x, chroma)
        4 -> Triple(x, 0f, chroma)
        else -> Triple(chroma, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
    )
}

private fun wrapHue(hue: Float): Float {
    var h = hue % 6f
    if (h < 0f) h += 6f
    return h
}

private fun channelDistance(a: Color, b: Color): Float =
    maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))

// eases the edge colours from the last shown ones to each new scene's, restarting the ease when a new scene comes in mid-fade
internal class VideoEdgeEasing {
    private class Span(val from: VideoEdgeColors, val to: VideoEdgeColors) {
        fun at(t: Float): VideoEdgeColors = VideoEdgeColors(
            left = mix(from.left, to.left, t),
            right = mix(from.right, to.right, t),
            top = mix(from.top, to.top, t),
            bottom = mix(from.bottom, to.bottom, t),
        )

        private fun mix(a: Color, b: Color, t: Float): Color = Color(
            red = a.red + (b.red - a.red) * t,
            green = a.green + (b.green - a.green) * t,
            blue = a.blue + (b.blue - a.blue) * t,
        )
    }

    private val progress = Animatable(1f)
    private var span by mutableStateOf(Span(VideoEdgeColors.Black, VideoEdgeColors.Black))
    private var seen: VideoEdgeColors? = null

    /** The colours to draw now. */
    val colors: State<VideoEdgeColors> = derivedStateOf { span.at(progress.value) }

    /** Offers the raw colours of one read; eases toward them only when they moved enough to see. */
    fun offer(raw: VideoEdgeColors, scope: CoroutineScope) {
        val last = seen
        if (last != null &&
            channelDistance(last.left, raw.left) < EdgeMinChange &&
            channelDistance(last.right, raw.right) < EdgeMinChange &&
            channelDistance(last.top, raw.top) < EdgeMinChange &&
            channelDistance(last.bottom, raw.bottom) < EdgeMinChange
        ) return
        seen = raw

        val target = VideoEdgeColors(
            left = calmEdgeTone(raw.left, EdgeMaxLightness),
            right = calmEdgeTone(raw.right, EdgeMaxLightness),
            top = calmEdgeTone(raw.top, EdgeMaxLightness),
            bottom = calmEdgeTone(raw.bottom, EdgeMaxLightness),
        )
        scope.launch {
            // starts from wherever the colours are now, so a mid-fade scene change never jumps
            span = Span(from = colors.value, to = target)
            progress.snapTo(0f)
            progress.animateTo(1f, tween(EdgeFadeMs, easing = FastOutSlowInEasing))
        }
    }
}
