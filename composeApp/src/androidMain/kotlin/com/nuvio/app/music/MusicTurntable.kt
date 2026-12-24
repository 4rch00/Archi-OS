package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_player_turntable_description
import org.jetbrains.compose.resources.stringResource

/*
 * The Turntable player style: the cover as the label of a dark vinyl record on a deck, with a tonearm.
 * Everything is drawn on a Canvas, so there are no image assets. The record turns while the song plays
 * and slows to a stop when it is paused, and the arm swings onto the record and off it again. With
 * animation off nothing moves: the record stands still and the arm rests on it.
 */

/** How far the arm is lowered onto the record: 1 on it, 0 lifted clear. With animation off it always rests on it. */
internal fun tonearmTarget(playing: Boolean, motionScale: Float): Float =
    if (playing || motionScale <= 0f) 1f else 0f

/** How fast the record turns, as a share of full speed: 1 while playing, 0 when paused or when animation is off. */
internal fun recordSpinTarget(playing: Boolean, motionScale: Float): Float =
    if (playing && motionScale > 0f) 1f else 0f

/** The record's diameter in an area of this size: it leaves room on the right for the arm's pivot. */
internal fun turntableDiameterDp(widthDp: Float, heightDp: Float): Float =
    min(widthDp * RECORD_WIDTH_SHARE, heightDp).coerceAtLeast(0f)

/** Full speed in degrees per second: one slow turn every six seconds. The animation speed setting scales it. */
private const val RECORD_DEGREES_PER_SECOND = 60f
private const val RECORD_WIDTH_SHARE = 0.78f

/** How far the arm swings away from the record when it is lifted, in degrees. */
private const val TONEARM_LIFT_DEGREES = 40f

/**
 * The cover on a spinning record. [topInset] and [bottomInset] keep the record clear of what sits over the
 * top and the bottom of the area (the close and More buttons, the fade into the controls); the record is
 * centred in what is left. [cornerRadius] rounds the backdrop, for the wide layout where it is a tile.
 */
@Composable
internal fun NpTurntable(
    artworkUrl: String?,
    playing: Boolean,
    tone: NowPlayingTone,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    cornerRadius: Dp = 0.dp,
    onOpenArt: (() -> Unit)? = null,
) {
    val motion = LocalMotionScale.current
    val description = stringResource(Res.string.music_player_turntable_description)

    // the record's speed (0..1) and its angle; the angle is only read when drawing, so a turn costs no recomposition
    val speed = remember { Animatable(recordSpinTarget(playing, motion)) }
    var angle by remember { mutableFloatStateOf(0f) }
    val speedSpec = motionTween<Float>(1100, LinearOutSlowInEasing)
    LaunchedEffect(playing, motion) {
        val target = recordSpinTarget(playing, motion)
        if (motion <= 0f) {
            speed.snapTo(0f)
            return@LaunchedEffect
        }
        coroutineScope {
            launch { speed.animateTo(target, speedSpec) }
            var last = 0L
            // runs while the record is playing, and until it has coasted to a stop after a pause
            while (isActive && (target > 0f || speed.value > 0.002f)) {
                androidx.compose.runtime.withFrameNanos { now ->
                    if (last != 0L) {
                        val seconds = (now - last) / 1_000_000_000f
                        angle = (angle + speed.value * seconds * RECORD_DEGREES_PER_SECOND * motion) % 360f
                    }
                    last = now
                }
            }
        }
    }

    // the arm: 1 lowered onto the record, 0 swung away
    val arm = remember { Animatable(tonearmTarget(playing, motion)) }
    val armSpec = motionTween<Float>(900)
    LaunchedEffect(playing, motion) { arm.animateTo(tonearmTarget(playing, motion), armSpec) }

    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFF050506),
                    0.55f to tone.fadeMid.copy(alpha = 0.7f),
                    1f to tone.artShade
                )
            )
            .semantics { contentDescription = description }
    ) {
        val width = maxWidth
        val free = (maxHeight - topInset - bottomInset).coerceAtLeast(0.dp)
        val diameter = turntableDiameterDp(width.value, free.value).dp
        if (diameter < 48.dp) return@BoxWithConstraints
        val centerY = topInset + free / 2
        val left = (width - diameter) / 2
        val top = centerY - diameter / 2

        // the glow of the song's colour behind the record, and the record's shadow
        Canvas(Modifier.fillMaxSize()) {
            val r = diameter.toPx() / 2f
            val c = Offset(size.width / 2f, centerY.toPx())
            drawCircle(
                brush = Brush.radialGradient(
                    0f to tone.wash1.copy(alpha = 0.5f),
                    1f to Color.Transparent,
                    center = c,
                    radius = r * 1.6f
                ),
                radius = r * 1.6f,
                center = c
            )
            val shadowCenter = c + Offset(0f, r * 0.06f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.82f to Color.Black.copy(alpha = 0.62f),
                    1f to Color.Transparent,
                    center = shadowCenter,
                    radius = r * 1.12f
                ),
                radius = r * 1.12f,
                center = shadowCenter
            )
        }

        // the record itself: it turns, and the cover turns with it
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = left, y = top)
                .size(diameter)
                .graphicsLayer { rotationZ = angle }
                .clip(CircleShape)
                .then(
                    if (onOpenArt != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenArt
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Canvas(Modifier.fillMaxSize()) { drawRecord(tone.dot) }
            MusicArtwork(
                url = artworkUrl,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(diameter * 0.48f)
                    .clip(CircleShape),
                cornerRadius = diameter * 0.24f,
                iconSize = 28.dp,
                artworkPx = 600
            )
        }

        // what does not turn with the record: the shine on the vinyl, the label's rim and the spindle
        Canvas(Modifier.fillMaxSize()) {
            val r = diameter.toPx() / 2f
            val c = Offset(size.width / 2f, centerY.toPx())
            drawCircle(
                brush = Brush.sweepGradient(
                    0f to Color.Transparent,
                    0.08f to Color.White.copy(alpha = 0.15f),
                    0.16f to Color.Transparent,
                    0.5f to Color.Transparent,
                    0.58f to Color.White.copy(alpha = 0.11f),
                    0.66f to Color.Transparent,
                    1f to Color.Transparent,
                    center = c
                ),
                radius = r,
                center = c
            )
            drawCircle(Color.Black.copy(alpha = 0.55f), radius = r * 0.48f, center = c, style = Stroke(r * 0.024f))
            drawCircle(Color(0xFF0B0B0D), radius = r * 0.05f, center = c)
            drawCircle(Color(0xFFC9CCD3), radius = r * 0.05f, center = c, style = Stroke(r * 0.016f))
        }

        // the tonearm, on top of everything
        Canvas(Modifier.fillMaxSize()) {
            val r = diameter.toPx() / 2f
            val c = Offset(size.width / 2f, centerY.toPx())
            val pivot = Offset(c.x + r * 1.10f, c.y - r * 0.98f)
            val head = Offset(c.x + r * 0.56f, c.y - r * 0.30f)
            val lift = 1f - arm.value
            withTransform({ rotate(degrees = -TONEARM_LIFT_DEGREES * lift, pivot = pivot) }) {
                drawTonearm(pivot, head, r)
            }
        }
    }
}

/** The vinyl: a dark disc, fine grooves in the song's colour of light, gaps between tracks, and a few scuffs. */
private fun DrawScope.drawRecord(rimColor: Color) {
    val r = size.minDimension / 2f
    val c = Offset(size.width / 2f, size.height / 2f)
    val hairline = (r * 0.005f).coerceAtLeast(1f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0xFF232328),
            0.55f to Color(0xFF121215),
            1f to Color(0xFF09090B),
            center = c,
            radius = r
        ),
        radius = r,
        center = c
    )
    val grooves = 44
    for (i in 0 until grooves) {
        val share = i / (grooves - 1f)
        val strong = i % 9 == 4
        drawCircle(
            color = Color.White.copy(alpha = if (strong) 0.10f else 0.04f),
            radius = r * (0.50f + share * 0.465f),
            center = c,
            style = Stroke(width = if (strong) hairline * 1.6f else hairline)
        )
    }
    for (gap in floatArrayOf(0.32f, 0.61f, 0.84f)) {
        drawCircle(
            color = Color.Black.copy(alpha = 0.5f),
            radius = r * (0.50f + gap * 0.465f),
            center = c,
            style = Stroke(width = r * 0.012f)
        )
    }
    // a few scuffs, so the turning can be seen in the vinyl itself and not only in the cover
    val scuffs = listOf(
        Triple(0.62f, 24f, 28f),
        Triple(0.80f, 150f, 20f),
        Triple(0.93f, 255f, 34f),
    )
    for ((radiusShare, start, sweep) in scuffs) {
        val sr = r * radiusShare
        drawArc(
            color = Color.White.copy(alpha = 0.13f),
            startAngle = start,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(c.x - sr, c.y - sr),
            size = androidx.compose.ui.geometry.Size(sr * 2f, sr * 2f),
            style = Stroke(width = hairline * 1.4f, cap = StrokeCap.Round)
        )
    }
    drawCircle(rimColor.copy(alpha = 0.16f), radius = r * 0.972f, center = c, style = Stroke(width = r * 0.012f))
    drawCircle(Color.White.copy(alpha = 0.10f), radius = r * 0.995f, center = c, style = Stroke(width = r * 0.008f))
}

/** The arm: a base on its pivot, a counterweight behind it, a slim tube, and a headshell with the stylus. */
private fun DrawScope.drawTonearm(pivot: Offset, head: Offset, r: Float) {
    val dir = head - pivot
    val length = dir.getDistance().coerceAtLeast(1f)
    val unit = Offset(dir.x / length, dir.y / length)
    val normal = Offset(-unit.y, unit.x)
    val elbow = pivot + unit * (length * 0.86f)

    val shadow = Offset(r * 0.05f, r * 0.08f)
    drawLine(
        color = Color.Black.copy(alpha = 0.30f),
        start = pivot + shadow,
        end = head + shadow,
        strokeWidth = r * 0.05f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = Color(0xFF2B2C31),
        start = pivot - unit * (r * 0.22f),
        end = pivot - unit * (r * 0.08f),
        strokeWidth = r * 0.13f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = Color(0xFFD5D8DE),
        start = pivot,
        end = elbow,
        strokeWidth = r * 0.036f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = Color.White.copy(alpha = 0.5f),
        start = pivot - normal * (r * 0.009f),
        end = elbow - normal * (r * 0.009f),
        strokeWidth = r * 0.011f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = Color(0xFF1F2024),
        start = elbow,
        end = head,
        strokeWidth = r * 0.075f,
        cap = StrokeCap.Round
    )
    drawCircle(Color(0xFFE8EAEE), radius = r * 0.016f, center = head)
    drawCircle(Color(0xFF3A3B41), radius = r * 0.13f, center = pivot)
    drawCircle(Color(0xFFB9BCC4), radius = r * 0.13f, center = pivot, style = Stroke(width = r * 0.018f))
    drawCircle(Color(0xFF17181B), radius = r * 0.05f, center = pivot)
}
