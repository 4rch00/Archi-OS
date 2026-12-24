package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** The like heart's hand-off between the small button, which says where it is, and the overlay that draws the beat. */
internal object MusicLikeBurst {
    private val _fired = MutableStateFlow(0)
    val fired: StateFlow<Int> = _fired.asStateFlow()

    /** Where the small like button is, in window coordinates (its centre), once it has been laid out. */
    @Volatile
    var buttonCenter: Offset? = null

    fun fire() {
        _fired.value = _fired.value + 1
    }
}

private val HeartFront = Color(0xFFFF3B4E)
private val HeartDeep = Color(0xFF7A0C1A)
private const val DepthLayers = 10

/**
 * A big heart that comes up in the middle of the player when a song is liked, beats twice like a real one, then
 * shrinks back into the small like button. It is drawn as a thick, lit object: a stack of darker layers behind the
 * face gives it depth, the face carries a highlight and a shade, and it turns a little in space as it beats so the
 * thickness shows. It sits over the whole player and takes no touches. With animations off it does not play, and it
 * plays once for a like, never again when the player is opened later.
 */
@Composable
internal fun NpLikeBurstOverlay(modifier: Modifier = Modifier) {
    val count by MusicLikeBurst.fired.collectAsState()
    // the likes already made before this player opened are not played again
    var handled by remember { mutableIntStateOf(MusicLikeBurst.fired.value) }
    val scale = remember { Animatable(0f) }
    val shown = remember { Animatable(0f) }
    val fly = remember { Animatable(0f) }
    val turnY = remember { Animatable(0f) }
    val turnX = remember { Animatable(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var frame by remember { mutableStateOf(IntSize.Zero) }
    val motion = LocalMotionScale.current
    val density = LocalDensity.current

    LaunchedEffect(count) {
        if (count == handled) return@LaunchedEffect
        handled = count
        if (motion <= 0f) return@LaunchedEffect
        fly.snapTo(0f)
        scale.snapTo(0.25f)
        shown.snapTo(0f)
        turnY.snapTo(-75f)
        turnX.snapTo(0f)
        // it comes up with a little overshoot, swinging round to face you
        coroutineScope {
            launch { shown.animateTo(1f, tween(130)) }
            launch { scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 380f)) }
            launch { turnY.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 170f)) }
        }
        // two beats: swell hard, settle back, swell again, settle; it leans one way, then the other, as it beats
        coroutineScope {
            launch {
                repeat(2) {
                    scale.animateTo(1.2f, tween(105, easing = FastOutSlowInEasing))
                    scale.animateTo(0.94f, tween(150, easing = FastOutSlowInEasing))
                }
                scale.animateTo(1.04f, tween(110))
            }
            launch {
                turnY.animateTo(17f, tween(250, easing = FastOutSlowInEasing))
                turnY.animateTo(-13f, tween(300, easing = FastOutSlowInEasing))
                turnY.animateTo(0f, tween(180, easing = LinearOutSlowInEasing))
            }
            launch {
                turnX.animateTo(-11f, tween(250, easing = FastOutSlowInEasing))
                turnX.animateTo(8f, tween(300, easing = FastOutSlowInEasing))
                turnX.animateTo(0f, tween(180, easing = LinearOutSlowInEasing))
            }
        }
        delay(40)
        // then it goes home, small, into the button, turning once on the way
        coroutineScope {
            launch { fly.animateTo(1f, tween(440, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))) }
            launch { scale.animateTo(0.16f, tween(440, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))) }
            launch { turnY.animateTo(360f, tween(440, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))) }
            launch {
                delay(280)
                shown.animateTo(0f, tween(150))
            }
        }
        shown.snapTo(0f)
        turnY.snapTo(0f)
    }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned {
                origin = it.positionInWindow()
                frame = it.size
            }
    ) {
        if (shown.value > 0.01f) {
            val depthStepPx = with(density) { 1.7.dp.toPx() }
            val restDropPx = with(density) { 0.8.dp.toPx() }
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(132.dp)
                    .graphicsLayer {
                        val centerX = frame.width / 2f
                        val centerY = frame.height / 2f
                        val target = MusicLikeBurst.buttonCenter?.let { it - origin } ?: Offset(centerX, centerY)
                        translationX = (target.x - centerX) * fly.value
                        translationY = (target.y - centerY) * fly.value
                        scaleX = scale.value
                        scaleY = scale.value
                        rotationY = turnY.value
                        rotationX = turnX.value
                        cameraDistance = 18f * density.density
                        alpha = shown.value
                    }
                    // a soft red glow under it, so it sits in the light rather than on the picture
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to HeartFront.copy(alpha = 0.34f),
                                1f to Color.Transparent,
                                center = center,
                                radius = size.minDimension * 0.8f
                            ),
                            radius = size.minDimension * 0.8f,
                            center = center
                        )
                    }
            ) {
                // the thickness: darker copies stacked behind the face. They sit straight behind it at rest and slide
                // apart as the heart turns, which is what makes it read as a solid.
                for (layer in DepthLayers downTo 1) {
                    val t = layer / DepthLayers.toFloat()
                    Icon(
                        imageVector = NpIcons.HeartFilled,
                        contentDescription = null,
                        tint = lerp(HeartFront, HeartDeep, t),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val depth = layer * depthStepPx
                                val ry = (turnY.value * PI / 180.0)
                                val rx = (turnX.value * PI / 180.0)
                                translationX = (-sin(ry) * depth * 1.4).toFloat()
                                translationY = (sin(rx) * depth * 1.4).toFloat() + layer * restDropPx
                            }
                    )
                }
                // the face, with light from the top left and shade towards the bottom
                Icon(
                    imageVector = NpIcons.HeartFilled,
                    contentDescription = null,
                    tint = HeartFront,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.radialGradient(
                                    0f to Color.White.copy(alpha = 0.55f),
                                    0.55f to Color.White.copy(alpha = 0.08f),
                                    1f to Color.Transparent,
                                    center = Offset(size.width * 0.32f, size.height * 0.26f),
                                    radius = size.minDimension * 0.62f
                                ),
                                blendMode = BlendMode.SrcAtop
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.45f to Color.Transparent,
                                    1f to Color(0xFF5A0010).copy(alpha = 0.42f)
                                ),
                                blendMode = BlendMode.SrcAtop
                            )
                        }
                )
            }
        }
    }
}
