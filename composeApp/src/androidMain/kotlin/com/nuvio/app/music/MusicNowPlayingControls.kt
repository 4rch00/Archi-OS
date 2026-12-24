package com.nuvio.app.music

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_next
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.action_previous
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.music_np_seek
import org.jetbrains.compose.resources.stringResource

/*
 * The small controls every Now Playing screen is built from. Sizes are the mockup's, in dp.
 */

/**
 * Makes a control press like the mockup's: it shrinks to 95 percent while held, and shows a white
 * ring when a remote or keyboard focuses it. [label] is what a screen reader says.
 */
@Composable
internal fun Modifier.npPress(
    shape: Shape,
    onClick: () -> Unit,
    label: String? = null,
    enabled: Boolean = true,
    semanticsRole: Role = Role.Button,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = motionTween(150),
        label = "npPress"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(2.dp, Color.White, shape) else Modifier)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = semanticsRole,
            onClick = onClick
        )
}

/** The 44 dp round button on a dark glass disc (`.cb`). */
@Composable
internal fun NpCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    background: Color = NpColors.CircleButton,
    tint: Color = Color.White,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .npPress(CircleShape, onClick, label)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * The bar at the top of the player that closes it: drag it down and the player follows the finger, or tap it. The bar
 * itself is a thin pill; the area around it is the 44 dp target.
 */
@Composable
internal fun NpSwipeBar(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(Res.string.action_close)
    Box(
        modifier
            .width(132.dp)
            .height(44.dp)
            .npDragToClose()
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClose
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.55f))
        )
    }
}

/** The like button: a solid white disc with a black heart when liked, the glass disc otherwise. The heart pops. */
@Composable
internal fun NpLikeButton(
    liked: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = rememberMusicHaptics()
    val pop = remember { Animatable(1f) }
    val spec = motionSpring<Float>(0.5f, 500f)
    var first by remember { mutableStateOf(true) }
    // the heart only comes up for a tap on this button: a song that is already liked turning up when the player
    // moves to it (or a like made somewhere else) changes `liked` too, and must stay quiet
    var tappedAt by remember { mutableStateOf(0L) }
    LaunchedEffect(liked) {
        val tapped = tappedAt != 0L && android.os.SystemClock.elapsedRealtime() - tappedAt < 2000L
        tappedAt = 0L
        if (first) {
            first = false
        } else if (liked && tapped) {
            // the big heart comes up in the middle of the player and beats before it settles back into this button
            MusicLikeBurst.fire()
            pop.snapTo(0.45f)
            pop.animateTo(1f, spec)
        }
    }
    Box(
        modifier
            .size(44.dp)
            .onGloballyPositioned {
                MusicLikeBurst.buttonCenter = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f)
            }
            .npPress(CircleShape, {
                haptics.play(if (liked) MusicHapticCue.UNLIKE else MusicHapticCue.LIKE)
                tappedAt = android.os.SystemClock.elapsedRealtime()
                onClick()
            }, label)
            .clip(CircleShape)
            .background(if (liked) Color.White else NpColors.CircleButton),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (liked) NpIcons.HeartFilled else NpIcons.Heart,
            contentDescription = null,
            tint = if (liked) Color.Black else Color.White,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                }
        )
    }
}

/**
 * The mockup's `.pill`: 44 dp tall, 18 dp of padding, bold 14 sp text and an optional 19 dp glyph.
 * [enabled] false dims it to 40 percent and ignores taps.
 */
@Composable
internal fun NpPill(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    height: Dp = 44.dp,
    horizontalPadding: Dp = 18.dp,
    background: Color = NpColors.Pill,
    contentColor: Color = Color.White,
    fontSize: TextUnit = 14.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    gap: Dp = 8.dp,
    iconSize: Dp = 19.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.4f)
            .npPress(shape, onClick, enabled = enabled)
            .clip(shape)
            .background(background)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(iconSize))
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = fontSize,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** A small outlined tag for the song's format (`.q`). The highlighted one takes the song colour. */
@Composable
internal fun NpQualityChip(text: String, highlighted: Boolean, tone: NowPlayingTone, modifier: Modifier = Modifier) {
    val borderColor = if (highlighted) tone.chipBorder else Color.White.copy(alpha = 0.4f)
    val textColor = if (highlighted) tone.chipText else Color.White.copy(alpha = 0.78f)
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier
            .height(22.dp)
            .border(1.5.dp, borderColor, shape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.44.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * The 5 dp progress bar with a 14 dp knob (`.bar2`). It is 29 dp tall so a finger has room above and
 * below the line: tap or drag to seek. The knob sits at the end of the fill.
 */
@Composable
internal fun NpSeekBar(
    progress: Float,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(Res.string.music_np_seek)
    var focused by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val currentSeek by rememberUpdatedState(onSeekFraction)
    val currentProgress by rememberUpdatedState(progress)
    val shown = (dragFraction ?: progress).coerceIn(0f, 1f)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(29.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        currentSeek((currentProgress - 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight -> {
                        currentSeek((currentProgress + 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                setProgress { value ->
                    currentSeek(value.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) currentSeek((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (size.width > 0) dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragFraction?.let { currentSeek(it) }
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        if (size.width > 0) {
                            dragFraction = ((dragFraction ?: currentProgress) + amount / size.width).coerceIn(0f, 1f)
                        }
                    }
                )
            }
            .focusable()
    ) {
        val cy = size.height / 2f
        val thickness = 5.dp.toPx()
        val radius = CornerRadius(3.dp.toPx())
        val top = cy - thickness / 2f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.22f),
            topLeft = Offset(0f, top),
            size = Size(size.width, thickness),
            cornerRadius = radius
        )
        val x = size.width * shown
        if (x > 0f) {
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(0f, top),
                size = Size(x, thickness),
                cornerRadius = radius
            )
        }
        if (focused) {
            drawCircle(Color.White.copy(alpha = 0.25f), radius = 15.dp.toPx(), center = Offset(x, cy))
        }
        // the knob is 14 dp with a 3 dp dark ring around it
        drawCircle(Color.Black.copy(alpha = 0.35f), radius = 10.dp.toPx(), center = Offset(x, cy))
        drawCircle(Color.White, radius = 7.dp.toPx(), center = Offset(x, cy))
    }
}

/** Elapsed and total time under the bar (`.tm`): 13 sp, semibold, 62 percent white. */
@Composable
internal fun NpTimeRow(positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = formatMusicTime(positionMs),
            color = NpColors.Soft,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = formatMusicTime(durationMs),
            color = NpColors.Soft,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Previous, play or pause, next (`.tp`). The player uses 72 dp targets with 46 dp and 62 dp glyphs; the
 * dock on the lyrics page uses 56 dp targets with 34 dp and 44 dp glyphs.
 */
@Composable
internal fun NpTransport(
    playing: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 72.dp,
    glyph: Dp = 46.dp,
    bigGlyph: Dp = 62.dp,
    playFocus: FocusRequester? = null,
) {
    val haptics = rememberMusicHaptics()
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        NpTransportButton(NpIcons.Prev, stringResource(Res.string.action_previous), buttonSize, glyph) {
            haptics.play(MusicHapticCue.SKIP)
            onPrevious()
        }
        NpPlayPauseButton(playing, buttonSize, bigGlyph, {
            haptics.play(if (playing) MusicHapticCue.PAUSE else MusicHapticCue.PLAY)
            onPlayPause()
        }, playFocus)
        NpTransportButton(NpIcons.Next, stringResource(Res.string.action_next), buttonSize, glyph) {
            haptics.play(MusicHapticCue.SKIP)
            onNext()
        }
    }
}

@Composable
private fun NpTransportButton(icon: ImageVector, label: String, size: Dp, glyph: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .npPress(CircleShape, onClick, label),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(glyph))
    }
}

@Composable
private fun NpPlayPauseButton(
    playing: Boolean,
    size: Dp,
    glyph: Dp,
    onClick: () -> Unit,
    playFocus: FocusRequester?,
) {
    val swap = remember { Animatable(1f) }
    val spec = motionSpring<Float>(0.8f, 400f)
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(playing) {
        if (first) {
            first = false
        } else {
            swap.snapTo(0f)
            swap.animateTo(1f, spec)
        }
    }
    val label = if (playing) stringResource(Res.string.compose_action_pause) else stringResource(Res.string.action_play)
    Box(
        Modifier
            .size(size)
            .then(if (playFocus != null) Modifier.focusRequester(playFocus) else Modifier)
            .npPress(CircleShape, onClick, label),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (playing) NpIcons.Pause else NpIcons.Play,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .size(glyph)
                .graphicsLayer {
                    val t = swap.value
                    val s = 0.5f + 0.5f * t
                    scaleX = s
                    scaleY = s
                    rotationZ = -18f * (1f - t)
                    alpha = t.coerceIn(0f, 1f)
                }
        )
    }
}

/**
 * Lets an element rise into place the way the mockup's player does: it fades in while moving up
 * [distance], after a delay that grows with [index]. Without animation it is simply there.
 */
@Composable
internal fun Modifier.npRise(
    index: Int,
    baseDelayMs: Int = 140,
    stepMs: Int = 40,
    distance: Dp = 26.dp,
    durationMs: Int = 420,
    blur: Boolean = true,
): Modifier {
    val scale = LocalMotionScale.current
    val blurRadius = LocalMotionBlurRadius.current
    val progress = remember { Animatable(if (scale <= 0f) 1f else 0f) }
    val spec = motionTween<Float>(durationMs, NpEmphasized)
    LaunchedEffect(Unit) {
        if (scale > 0f) {
            delay(motionDuration(baseDelayMs + index * stepMs, scale).toLong())
            progress.animateTo(1f, spec)
        }
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * distance.toPx()
        val radius = (1f - p) * 8f
        renderEffect = if (blur && blurRadius > 0f && radius > 0.5f && Build.VERSION.SDK_INT >= 31) {
            BlurEffect(radius, radius, TileMode.Decal)
        } else {
            null
        }
    }
}

/** A negative top margin: the element is placed [amount] higher than the layout would put it. */
internal fun Modifier.npNegativeTop(amount: Dp): Modifier = this.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = amount.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, placeable.height - shift) {
        placeable.place(0, -shift)
    }
}

/** Fades the top and bottom of a scrolling area to nothing, like the lyrics' mask. */
internal fun Modifier.npVerticalMask(topFraction: Float, bottomStartFraction: Float): Modifier =
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    topFraction to Color.Black,
                    bottomStartFraction to Color.Black,
                    1f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
        }

/** The shimmer that stands in for text that is still loading (`.shim`). Still when animation is off. */
@Composable
internal fun NpShimmer(modifier: Modifier = Modifier, color: Color = Color.White) {
    val scale = LocalMotionScale.current
    val shift = if (scale > 0f) {
        val transition = rememberInfiniteTransition(label = "npShimmer")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(motionDuration(1300, scale), easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "npShimmerShift"
        ).value
    } else {
        0f
    }
    Box(
        modifier
            .clip(RoundedCornerShape(7.dp))
            .drawWithContent {
                val w = size.width.coerceAtLeast(1f)
                val start = -2f * w * shift
                drawRect(
                    Brush.linearGradient(
                        colors = listOf(
                            color.copy(alpha = 0.10f),
                            color.copy(alpha = 0.30f),
                            color.copy(alpha = 0.10f)
                        ),
                        start = Offset(start, 0f),
                        end = Offset(start + 2f * w, 0f),
                        tileMode = TileMode.Repeated
                    )
                )
            }
    )
}

/** The washes behind the lyrics, the queue and the wide layout: two soft ellipses of the song's colours. */
internal fun Modifier.npWash(tone: NowPlayingTone, alpha: Float = 1f): Modifier =
    this.drawBehind {
        val w = size.width
        val h = size.height
        // radial-gradient(110% 46% at 20% 0%, hsl(h 65% 38% / .75), transparent 70%)
        run {
            val center = Offset(w * 0.2f, 0f)
            val rx = w * 1.10f
            val ry = h * 0.46f
            val c0 = tone.wash1.copy(alpha = tone.wash1.alpha * alpha)
            val c1 = c0.copy(alpha = 0f)
            withTransform({
                scale(1f, ry / rx, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to c0, 0.7f to c1, 1f to c1,
                        center = center, radius = rx
                    ),
                    radius = rx,
                    center = center
                )
            }
        }
        // radial-gradient(90% 40% at 100% 22%, hsl(h2 65% 36% / .6), transparent 70%)
        run {
            val center = Offset(w, h * 0.22f)
            val rx = w * 0.90f
            val ry = h * 0.40f
            val c0 = tone.wash2.copy(alpha = tone.wash2.alpha * alpha)
            val c1 = c0.copy(alpha = 0f)
            withTransform({
                scale(1f, ry / rx, pivot = center)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to c0, 0.7f to c1, 1f to c1,
                        center = center, radius = rx
                    ),
                    radius = rx,
                    center = center
                )
            }
        }
    }

/** Keeps taps on a full-screen page from reaching what is drawn underneath it. */
internal fun Modifier.npBlockTouches(): Modifier = this.pointerInput(Unit) { detectTapGestures { } }
