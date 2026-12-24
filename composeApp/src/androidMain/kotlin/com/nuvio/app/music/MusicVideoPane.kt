package com.nuvio.app.music

import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// the share of the pane's width over which the picture goes from sharp to blurred
private const val PaneBlurRamp = 0.34f

// the edge colour laid over the blurred picture, so the pane takes on the light of the picture
private const val PaneTintAlpha = 0.6f

// without a blurred picture the pane is the edge colour alone, faded in over the same ramp
private const val FlatTintAlpha = 0.9f

// the blur on Android 12 and up: the first layer over the ramp, and on Android 13 and up the stronger one over the rest
private const val PaneBlurPx = 24f
private const val PaneBlurStrongPx = 64f

// the picture is grabbed this many times smaller than the screen: drawn back up it is already soft
private const val PaneStillDivisor = 10

// how often the picture under the pane is grabbed while the pane is up
private const val PaneStillEveryMs = 250L

// the bar that a finger slides up to open the pane, and that sits on top of it once open
private const val BarRestAlpha = 0.1f
private const val BarOpenAlpha = 0.5f
private val BarWidth = 140.dp
private val BarHeight = 4.dp
private val BarTop = 16.dp
private val BarBottom = 30.dp

// the bar's own touch zone: a strip along the bottom of the pane's side while it's away, along the top of it while open
internal val PaneBarZoneWidth = 180.dp
internal val PaneBarZoneHeight = 48.dp
internal val PaneTopZone = 56.dp

/**
 * The picture under the pane: the video, blurred more and more towards the right and tinted with the picture's edge
 * colour. The video is one PlayerView, so it can't be drawn twice; instead [still] is a small grab of its texture,
 * taken a few times a second, and it is drawn back up blurred. [modifier] is the pane's own area. The pane slides in
 * with an offset of its own, so the picture is placed from the pane's place on screen and the video's slide.
 */
@Composable
internal fun VideoPaneBackdrop(
    progress: Float,
    edgeColor: Color,
    modifier: Modifier,
    screenWidth: Dp,
    paneWidth: Dp,
    videoSlide: Dp,
    still: ImageBitmap?,
) {
    if (progress < 0.001f) return
    val density = LocalDensity.current
    val screenPx = with(density) { screenWidth.toPx() }
    val panePx = with(density) { paneWidth.toPx() }
    val slidePx = with(density) { videoSlide.toPx() }
    val blurOn = still != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val progressive = blurOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val rampPx = panePx * PaneBlurRamp
    val tintAlpha = if (blurOn) PaneTintAlpha else FlatTintAlpha
    // the video's own left edge in the pane's frame: the pane's box has moved in by (1 - progress) of its width, and the video has slid left by its slide
    val pictureLeftPx = -screenPx + progress * panePx - slidePx * progress

    Box(
        modifier = modifier
            .clipToBounds()
            .graphicsLayer { alpha = (progress * 1.4f).coerceAtMost(1f) },
    ) {
        if (still != null && blurOn) {
            PaneBlurLayer(
                still = still,
                blurPx = PaneBlurPx,
                fromPx = 0f,
                toPx = rampPx,
                pictureLeftPx = pictureLeftPx,
                screenWidth = screenWidth,
            )
            if (progressive) {
                PaneBlurLayer(
                    still = still,
                    blurPx = PaneBlurStrongPx,
                    fromPx = rampPx,
                    toPx = panePx,
                    pictureLeftPx = pictureLeftPx,
                    screenWidth = screenWidth,
                )
            }
        } else if (still != null) {
            // no blur below Android 12: the grab is soft enough on its own, faded in over the same ramp
            PaneBlurLayer(
                still = still,
                blurPx = 0f,
                fromPx = 0f,
                toPx = rampPx,
                pictureLeftPx = pictureLeftPx,
                screenWidth = screenWidth,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.horizontalGradient(
                            colors = listOf(edgeColor.copy(alpha = 0f), edgeColor.copy(alpha = tintAlpha)),
                            startX = 0f,
                            endX = rampPx,
                        )
                    )
                },
        )
    }
}

// one layer of the picture, blurred by [blurPx] and shown only between [fromPx] and [toPx] (fading in over that stretch)
@Composable
private fun PaneBlurLayer(
    still: ImageBitmap,
    blurPx: Float,
    fromPx: Float,
    toPx: Float,
    pictureLeftPx: Float,
    screenWidth: Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = fromPx,
                        endX = toPx,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        Image(
            bitmap = still,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .requiredWidth(screenWidth)
                .fillMaxHeight()
                .offset { IntOffset(pictureLeftPx.roundToInt(), 0) }
                .graphicsLayer {
                    if (blurPx > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        renderEffect = BlurEffect(blurPx, blurPx, TileMode.Clamp)
                    }
                },
        )
    }
}

/** The latest grab of the video's picture, taken from its texture so it can be blurred and drawn again. */
internal class PaneStill {
    /** The player's view; its picture is only grabbed while it is a texture view. */
    var source: PlayerView? = null

    var picture: ImageBitmap? by mutableStateOf(null)
        private set

    fun grab() {
        val texture = source?.videoSurfaceView as? TextureView ?: return
        if (!texture.isAvailable) return
        val width = texture.width / PaneStillDivisor
        val height = texture.height / PaneStillDivisor
        if (width <= 0 || height <= 0) return
        val bitmap = texture.getBitmap(width, height) ?: return
        picture = bitmap.asImageBitmap()
    }
}

/** Keeps [still] fresh a few times a second, but only while the pane is up. */
@Composable
internal fun PaneStillRefresh(still: PaneStill, active: Boolean) {
    LaunchedEffect(still, active) {
        if (!active) return@LaunchedEffect
        while (true) {
            still.grab()
            delay(PaneStillEveryMs)
        }
    }
}

/**
 * The little bar: at the bottom of the pane's side while the pane is away, sliding up to the pane's top as it opens.
 * [exclusion] keeps the system's back swipe off the bottom edge where the bar sits, while the pane is away.
 */
@Composable
internal fun BoxScope.VideoPaneBar(
    progress: Float,
    frameHeight: Dp,
    paneWidth: Dp,
    exclusion: Boolean,
) {
    val density = LocalDensity.current
    val travel = with(density) { (frameHeight - BarTop - BarBottom - BarHeight).toPx() }
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(end = ((paneWidth - BarWidth) / 2).coerceAtLeast(0.dp), top = BarTop)
            .offset { IntOffset(0, (travel * (1f - progress)).roundToInt()) }
            .graphicsLayer { alpha = BarRestAlpha + (BarOpenAlpha - BarRestAlpha) * progress }
            .size(BarWidth, BarHeight)
            .clip(CircleShape)
            .background(Color.White),
    )
    // turned sideways, the screen's bottom edge is the phone's right one: without this a swipe up from the bar is taken as back
    if (exclusion) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = ((paneWidth - PaneBarZoneWidth) / 2).coerceAtLeast(0.dp))
                .size(PaneBarZoneWidth, PaneBarZoneHeight)
                .systemGestureExclusion(),
        )
    }
}
