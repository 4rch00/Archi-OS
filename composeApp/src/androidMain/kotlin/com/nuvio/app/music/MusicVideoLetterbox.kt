package com.nuvio.app.music

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.TextureView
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// frames are copied this small: enough to find bars, and each copy stays cheap
internal const val VideoFrameSamplePx = 72

// how often a frame is read while bars are still settling, and once they have held
internal const val VideoSampleMs = 500L
internal const val VideoSettledSampleMs = 1_000L

// how long to wait before looking again when there is nothing to read (detached, paused, no player)
internal const val VideoIdleMs = 500L

// this many reads with no change in the bars counts as settled
internal const val VideoSettledSamples = 10

// filling the screen may cut at most this share of the picture; a picture that would lose more shows whole with room round it
internal const val VideoFillMaxLoss = 0.3f

private const val VideoBarZoomMs = 700

// what one frame says about the bars on one axis: top and bottom for letterbox, left and right for pillarbox
internal sealed interface VideoAxisReading {
    /** The frame can't tell: a fade, a black frame, a dark scene, or bars that don't match. */
    data object Unknown : VideoAxisReading

    /** Bars cover [inset] of the frame on each side of this axis. 0 means there are none. */
    data class Inset(val inset: Float) : VideoAxisReading
}

internal data class VideoFrameReading(
    /** Bars on the top and bottom. */
    val vertical: VideoAxisReading,
    /** Bars on the left and right. */
    val horizontal: VideoAxisReading,
)

// finds black bars baked into a music video's frames, so the picture can zoom past them and back out when a scene drops them; runs on every read, since many videos cut between letterboxed and full frame scenes
internal object VideoBarDetector {
    /** Largest bar, per side, worth believing. Anything taller is a dark frame, not a bar. */
    const val MAX_INSET = 0.4f

    // a pixel this dark is bar-black; encoded black decodes to roughly 0-16
    private const val DARK_LUMA = 26

    // a pixel this bright is clearly picture
    private const val BRIGHT_LUMA = 44

    // a bar line is almost entirely black and has no real brightness in it
    private const val BAR_DARK_FRACTION = 0.96f
    private const val BAR_MAX_MEAN = 16f

    // a line inside a bar that carries a channel logo or a subtitle is still mostly black
    private const val MOSTLY_DARK_FRACTION = 0.6f

    // how far a logo or subtitle may interrupt a bar before the bar is considered to have ended
    private const val MAX_GAP = 0.06f

    // a bar must end in a hard edge onto picture; a dark scene fades out gradually instead
    private const val EDGE_PROBE_LINES = 3
    private const val EDGE_BRIGHT_FRACTION = 0.1f
    private const val EDGE_MIN_MEAN = 34f

    // bars thinner than this are encoder edge noise, not letterboxing
    private const val MIN_BAR_LINES = 2

    // crop one extra line so the soft, half-grey line at the bar's edge never shows
    private const val EDGE_MARGIN_LINES = 1

    // real letterboxing is centred; bars that differ by more than this are a scene, not bars
    private const val SYMMETRY_MIN_LINES = 3
    private const val SYMMETRY_FRACTION = 0.2f

    // a frame with almost nothing bright in it is a fade or a black frame
    private const val FRAME_MIN_BRIGHT_FRACTION = 0.01f

    private const val EDGE_UNKNOWN = -1
    private const val EDGE_NONE = 0

    private class LineStats(val darkFraction: Float, val brightFraction: Float, val mean: Float) {
        val isBar: Boolean get() = darkFraction >= BAR_DARK_FRACTION && mean <= BAR_MAX_MEAN
        val isMostlyDark: Boolean get() = darkFraction >= MOSTLY_DARK_FRACTION
        val isPicture: Boolean get() = brightFraction >= EDGE_BRIGHT_FRACTION || mean >= EDGE_MIN_MEAN
    }

    // reads one frame given as argb pixels, width by height, covering the whole video frame
    fun analyze(pixels: IntArray, width: Int, height: Int): VideoFrameReading {
        val unknown = VideoFrameReading(VideoAxisReading.Unknown, VideoAxisReading.Unknown)
        if (width < 8 || height < 8 || pixels.size < width * height) return unknown

        val luma = IntArray(width * height)
        var brightPixels = 0
        for (i in luma.indices) {
            val p = pixels[i]
            val l = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            luma[i] = l
            if (l >= BRIGHT_LUMA) brightPixels++
        }
        if (brightPixels < luma.size * FRAME_MIN_BRIGHT_FRACTION) return unknown

        val rowStats = Array(height) { y -> lineStats(width) { x -> luma[y * width + x] } }
        val columnStats = Array(width) { x -> lineStats(height) { y -> luma[y * width + x] } }

        return VideoFrameReading(
            vertical = readAxis(rowStats),
            horizontal = readAxis(columnStats),
        )
    }

    private inline fun lineStats(length: Int, lumaAt: (Int) -> Int): LineStats {
        var dark = 0
        var bright = 0
        var sum = 0L
        for (i in 0 until length) {
            val l = lumaAt(i)
            if (l <= DARK_LUMA) dark++
            if (l >= BRIGHT_LUMA) bright++
            sum += l
        }
        return LineStats(dark.toFloat() / length, bright.toFloat() / length, sum.toFloat() / length)
    }

    private fun readAxis(lines: Array<LineStats>): VideoAxisReading {
        val count = lines.size
        val start = readEdge(count) { lines[it] }
        val end = readEdge(count) { lines[count - 1 - it] }

        // picture touching either edge means there is no letterbox on this axis
        if (start == EDGE_NONE || end == EDGE_NONE) return VideoAxisReading.Inset(0f)
        if (start == EDGE_UNKNOWN || end == EDGE_UNKNOWN) return VideoAxisReading.Unknown

        val tolerance = max(SYMMETRY_MIN_LINES.toFloat(), max(start, end) * SYMMETRY_FRACTION)
        if (abs(start - end) > tolerance) return VideoAxisReading.Unknown

        val inset = (min(start, end) + EDGE_MARGIN_LINES).toFloat() / count
        return VideoAxisReading.Inset(inset.coerceAtMost(MAX_INSET))
    }

    // how many lines of bar sit at one edge walking inwards; none when the picture starts right at the edge, unknown when the frame is too dark to tell
    private inline fun readEdge(count: Int, lineAt: (Int) -> LineStats): Int {
        val maxGap = max(1, (count * MAX_GAP).toInt())
        var extent = 0
        var i = 0
        while (i < count) {
            val line = lineAt(i)
            if (line.isBar) {
                extent = i + 1
            } else if (!line.isMostlyDark || i - extent >= maxGap) {
                break
            }
            i++
        }

        if (extent > count * MAX_INSET) return EDGE_UNKNOWN
        if (extent < MIN_BAR_LINES) return EDGE_NONE

        val probeEnd = min(count, extent + EDGE_PROBE_LINES)
        for (j in extent until probeEnd) {
            if (lineAt(j).isPicture) return extent
        }
        return EDGE_UNKNOWN
    }
}

// turns per frame readings for one axis into a steady inset, so a single odd frame never moves the zoom: bars must show in enough agreeing reads before the zoom goes in, and be gone for enough before it comes back out; unknown readings are skipped
internal class VideoBarStabilizer(
    private val samplesToZoomIn: Int = 3,
    private val samplesToZoomOut: Int = 2,
    private val tolerance: Float = 0.015f,
    private val maxSampleAgeMs: Long = 2_500L,
) {
    /** The inset the picture should currently be zoomed past. */
    var inset: Float = 0f
        private set

    private val recentTimes = ArrayDeque<Long>()
    private val recentInsets = ArrayDeque<Float>()

    /** Feeds one reading taken at [nowMs]; returns true when [inset] changed. */
    fun offer(reading: VideoAxisReading, nowMs: Long): Boolean {
        while (recentTimes.isNotEmpty() && nowMs - recentTimes.first() > maxSampleAgeMs) {
            recentTimes.removeFirst()
            recentInsets.removeFirst()
        }
        if (reading !is VideoAxisReading.Inset) return false

        recentTimes.addLast(nowMs)
        recentInsets.addLast(reading.inset)
        while (recentInsets.size > max(samplesToZoomIn, samplesToZoomOut)) {
            recentTimes.removeFirst()
            recentInsets.removeFirst()
        }

        val needed = if (reading.inset > inset) samplesToZoomIn else samplesToZoomOut
        if (recentInsets.size < needed) return false

        val window = recentInsets.toList().takeLast(needed)
        var low = window[0]
        var high = window[0]
        for (v in window) {
            if (v < low) low = v
            if (v > high) high = v
        }
        if (high - low > tolerance) return false
        // every sample in the window has to point the same way, away from where the picture is
        if (window.any { abs(it - inset) <= tolerance }) return false
        if (window.any { it > inset } && window.any { it < inset }) return false

        // the widest agreeing reading, so no sliver of bar is left showing
        inset = high
        return true
    }
}

// the zoom for the video view, the picture is shown at its real aspect with its bars cropped out; apply it with a top left transform origin and translations as a share of the view's size
internal data class VideoFit(
    val scaleX: Float,
    val scaleY: Float,
    val translateXFraction: Float,
    val translateYFraction: Float,
    /** True when the picture covers the whole view, with no room round it. */
    val fillsScreen: Boolean,
) {
    companion object {
        // fills the view and crops nothing: what shows before there is a steady reading
        val Default = VideoFit(scaleX = 1f, scaleY = 1f, translateXFraction = 0f, translateYFraction = 0f, fillsScreen = true)
    }
}

/** Eases every value of two fits by [t]; used to slide between filling the screen and showing the whole picture. */
internal fun VideoFit.lerpTo(other: VideoFit, t: Float): VideoFit {
    val f = t.coerceIn(0f, 1f)
    return VideoFit(
        scaleX = scaleX + (other.scaleX - scaleX) * f,
        scaleY = scaleY + (other.scaleY - scaleY) * f,
        translateXFraction = translateXFraction + (other.translateXFraction - translateXFraction) * f,
        translateYFraction = translateYFraction + (other.translateYFraction - translateYFraction) * f,
        fillsScreen = if (f < 0.5f) fillsScreen else other.fillsScreen,
    )
}

// the fit that shows a video stretched to fill the view at its real aspect, with the bars cropped out and the picture centre cropped to cover the view; at most maxLoss of the picture is cut to fill, past that the picture stops short and shows with room round it
internal fun videoCropFit(
    viewWidth: Float,
    viewHeight: Float,
    videoAspect: Float,
    insetX: Float,
    insetY: Float,
    maxLoss: Float,
): VideoFit {
    if (viewWidth <= 0f || viewHeight <= 0f) return VideoFit.Default
    val viewAspect = viewWidth / viewHeight
    val aspect = if (videoAspect > 0f && videoAspect.isFinite()) videoAspect else viewAspect

    val keepX = 1f - 2f * insetX.coerceIn(0f, VideoBarDetector.MAX_INSET)
    val keepY = 1f - 2f * insetY.coerceIn(0f, VideoBarDetector.MAX_INSET)
    // the picture inside the bars, which is what has to be shown
    val pictureAspect = aspect * keepX / keepY

    var pictureWidth: Float
    var pictureHeight: Float
    val keep = (1f - maxLoss).coerceIn(0.01f, 1f)
    if (pictureAspect > viewAspect) {
        pictureHeight = viewHeight
        pictureWidth = viewHeight * pictureAspect
        if (viewWidth / pictureWidth < keep) {
            pictureWidth = viewWidth / keep
            pictureHeight = pictureWidth / pictureAspect
        }
    } else {
        pictureWidth = viewWidth
        pictureHeight = viewWidth / pictureAspect
        if (viewHeight / pictureHeight < keep) {
            pictureHeight = viewHeight / keep
            pictureWidth = pictureHeight * pictureAspect
        }
    }

    // the whole frame, bars included, is the picture grown back by the bars that were cut
    val frameWidth = pictureWidth / keepX
    val frameHeight = pictureHeight / keepY
    val tolerance = 1e-4f
    val covers = pictureWidth >= viewWidth * (1f - tolerance) && pictureHeight >= viewHeight * (1f - tolerance)
    return VideoFit(
        scaleX = frameWidth / viewWidth,
        scaleY = frameHeight / viewHeight,
        translateXFraction = (viewWidth - frameWidth) / 2f / viewWidth,
        translateYFraction = (viewHeight - frameHeight) / 2f / viewHeight,
        fillsScreen = covers,
    )
}

// one read of the video view's frame: a small copy taken on the main thread (a single texture copy and a pixel read, both tiny at this size), analysed afterwards on a background thread
internal class VideoFrameTap {
    private val bitmap: Bitmap = Bitmap.createBitmap(VideoFrameSamplePx, VideoFrameSamplePx, Bitmap.Config.ARGB_8888)

    /** The last copy's pixels, argb, [VideoFrameSamplePx] square. */
    val pixels = IntArray(VideoFrameSamplePx * VideoFrameSamplePx)

    /** Copies the view's current frame. False when the texture is not ready or has no picture. Main thread only. */
    fun grab(view: PlayerView): Boolean {
        val texture = view.videoSurfaceView as? TextureView ?: return false
        if (!texture.isAvailable || bitmap.isRecycled) return false
        val copy = texture.getBitmap(bitmap) ?: return false
        copy.getPixels(pixels, 0, VideoFrameSamplePx, 0, 0, VideoFrameSamplePx, VideoFrameSamplePx)
        return true
    }

    fun recycle() {
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

// the two bar insets, each zoomed to only once the reads agree, and animated so the zoom glides
internal class VideoBarSteady {
    private val horizontal = VideoBarStabilizer()
    private val vertical = VideoBarStabilizer()
    private val zoomSpec = tween<Float>(VideoBarZoomMs, easing = FastOutSlowInEasing)

    /** The animated insets the picture is drawn with. */
    val insetX = Animatable(0f)
    val insetY = Animatable(0f)

    /** The insets the readings have settled on so far, not yet animated. */
    val targetX: Float get() = horizontal.inset
    val targetY: Float get() = vertical.inset

    /** Feeds one frame's reading; returns true when a bar inset moved. */
    fun offer(reading: VideoFrameReading, nowMs: Long, scope: CoroutineScope): Boolean {
        val movedX = horizontal.offer(reading.horizontal, nowMs)
        val movedY = vertical.offer(reading.vertical, nowMs)
        if (movedX) scope.launch { insetX.animateTo(horizontal.inset, zoomSpec) }
        if (movedY) scope.launch { insetY.animateTo(vertical.inset, zoomSpec) }
        return movedX || movedY
    }
}

private fun frameAspectOf(player: Player): Float {
    val size = player.videoSize
    if (size.width <= 0 || size.height <= 0) return 0f
    return size.width * size.pixelWidthHeightRatio / size.height
}

/**
 * The fit for [view]'s picture. It samples the view's frames while the view is attached and its player is playing,
 * zooms past bars baked into the picture once they agree over several reads, and zooms back out when a scene drops them.
 * With [fill] the picture fills the view unless that would cut more than [VideoFillMaxLoss]; without it the whole picture
 * shows with room round it. Apply the result with a top left transform origin, scale and translation (fractions of the
 * view's size). The view must be stretched to fill its frame (AspectRatioFrameLayout resize mode FILL) for the maths to hold.
 * Until there is a steady reading it stays at [VideoFit.Default].
 */
@Composable
internal fun rememberVideoFit(
    view: PlayerView?,
    fill: Boolean,
    screenWidthPx: Float,
    screenHeightPx: Float,
): State<VideoFit> {
    val steady = remember { VideoBarSteady() }
    val aspect = remember { mutableStateOf(0f) }
    val currentFill by rememberUpdatedState(fill)
    val width by rememberUpdatedState(screenWidthPx)
    val height by rememberUpdatedState(screenHeightPx)
    val fit = remember {
        derivedStateOf {
            videoCropFit(
                viewWidth = width,
                viewHeight = height,
                videoAspect = aspect.value,
                insetX = steady.insetX.value,
                insetY = steady.insetY.value,
                maxLoss = if (currentFill) VideoFillMaxLoss else 0f,
            )
        }
    }

    LaunchedEffect(view) {
        if (view == null) return@LaunchedEffect
        val tap = VideoFrameTap()
        try {
            var settled = 0
            var grabbed = false
            while (isActive) {
                val player = view.player
                // only read while attached and playing; a paused picture keeps its last fit
                if (!view.isAttachedToWindow || player == null || (grabbed && !player.isPlaying)) {
                    delay(VideoIdleMs)
                    continue
                }
                aspect.value = frameAspectOf(player)
                if (!tap.grab(view)) {
                    delay(VideoIdleMs)
                    continue
                }
                grabbed = true
                val reading = withContext(Dispatchers.Default) {
                    VideoBarDetector.analyze(tap.pixels, VideoFrameSamplePx, VideoFrameSamplePx)
                }
                val moved = steady.offer(reading, SystemClock.uptimeMillis(), this)
                settled = if (moved) 0 else settled + 1
                delay(if (settled >= VideoSettledSamples) VideoSettledSampleMs else VideoSampleMs)
            }
        } finally {
            tap.recycle()
        }
    }
    return fit
}
