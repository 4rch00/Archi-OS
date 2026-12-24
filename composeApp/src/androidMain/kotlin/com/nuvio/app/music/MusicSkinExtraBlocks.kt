package com.nuvio.app.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.JsonNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_quality_badge_hi_res
import nuvio.composeapp.generated.resources.music_quality_badge_high
import nuvio.composeapp.generated.resources.music_quality_badge_lossless
import nuvio.composeapp.generated.resources.music_quality_badge_standard
import nuvio.composeapp.generated.resources.music_ui_repeat
import nuvio.composeapp.generated.resources.music_ui_repeat_all
import nuvio.composeapp.generated.resources.music_ui_repeat_one
import nuvio.composeapp.generated.resources.music_ui_shuffle
import nuvio.composeapp.generated.resources.music_ui_shuffle_on
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Four more block types for a theme's player layout: a plain shape, the song time, a thin divider and a small
 * pill (quality, source, shuffle, repeat). Each has a model, a forgiving parser and a drawing function. The
 * parsers clamp every number the same way MusicSkinParser does. Nothing here starts playback or changes state.
 *
 * Opacity is not read here: every block's place already reads "opacity" and skinPlace applies it.
 */

internal enum class SkinShapeKind { Rect, Circle, Line, Ring }

internal enum class SkinTimeKind { Elapsed, Remaining, Duration }

internal enum class SkinBadgeKind { Quality, Source, Shuffle, Repeat }

/**
 * A filled or stroked shape. One colour is a flat fill; two or more make a linear gradient at [angleDeg]
 * (0 runs left to right, 90 runs top to bottom). [strokeDp] 0 means filled. A line's thickness is its height.
 */
internal data class SkinShapeBlock(
    val kind: SkinShapeKind,
    val colors: List<SkinColor>,
    val cornerDp: Float,
    val strokeDp: Float,
    val angleDeg: Float,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/** The song time as m:ss, elapsed, remaining (with a minus sign) or the whole duration. */
internal data class SkinTimeBlock(
    val kind: SkinTimeKind,
    val text: SkinText,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/** A thin horizontal rule. Its "height" is the rule's thickness, so the place's own height is not used for it. */
internal data class SkinDividerBlock(
    val heightDp: Float,
    val color: SkinColor?,
    val insetDp: Float,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/** A small pill showing the stream's quality, the source, or whether shuffle or repeat is on. */
internal data class SkinBadgeBlock(
    val kind: SkinBadgeKind,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

// ---- parsing ----

private fun JsonObject.extraStr(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.extraNum(name: String): Float? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.let { it.floatOrNull ?: it.contentOrNull?.trim()?.toFloatOrNull() }?.takeIf { it.isFinite() }

/** The colours of a shape: a "colors" list, or a single "color"; unreadable entries are dropped, at most six kept. */
private fun JsonObject.extraColors(): List<SkinColor> {
    val array = this["colors"] as? JsonArray
    val raw: List<String> = if (array != null) {
        array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    } else {
        listOfNotNull(extraStr("color"))
    }
    return raw.mapNotNull { MusicSkinParser.color(it) }.take(6)
}

private fun extraWeight(raw: String?): Int? = when (raw?.trim()?.lowercase()) {
    "thin" -> 100
    "light" -> 300
    "normal", "regular" -> 400
    "medium" -> 500
    "semibold" -> 600
    "bold" -> 700
    "extrabold" -> 800
    "black" -> 900
    else -> raw?.trim()?.toIntOrNull()?.coerceIn(100, 900)
}

private fun extraAlign(raw: String?): SkinAlign? = when (raw?.trim()?.lowercase()) {
    "start", "left" -> SkinAlign.Start
    "center", "centre" -> SkinAlign.Center
    "end", "right" -> SkinAlign.End
    else -> null
}

/** `{"type":"shape","kind":"rect|circle|line|ring", "colors", "corner", "stroke", "angle"}`; an unknown kind is a rect. */
internal fun parseSkinShapeBlock(o: JsonObject, place: SkinPlace): SkinShapeBlock? {
    val kind = when (o.extraStr("kind")?.lowercase()) {
        "circle", "ellipse" -> SkinShapeKind.Circle
        "line" -> SkinShapeKind.Line
        "ring" -> SkinShapeKind.Ring
        else -> SkinShapeKind.Rect
    }
    val angle = o.extraNum("angle") ?: 90f
    return SkinShapeBlock(
        kind = kind,
        colors = o.extraColors().ifEmpty { listOf(SkinColor.Ink) },
        cornerDp = (o.extraNum("corner") ?: 0f).coerceIn(0f, 200f),
        strokeDp = (o.extraNum("stroke") ?: 0f).coerceIn(0f, 40f),
        angleDeg = ((angle % 360f) + 360f) % 360f,
        place = place,
    )
}

/** `{"type":"time","kind":"elapsed|remaining|duration","size","weight","color","align"}`; an unknown kind is elapsed. */
internal fun parseSkinTimeBlock(o: JsonObject, place: SkinPlace): SkinTimeBlock? {
    val kind = when (o.extraStr("kind")?.lowercase()) {
        "remaining", "left" -> SkinTimeKind.Remaining
        "duration", "total" -> SkinTimeKind.Duration
        else -> SkinTimeKind.Elapsed
    }
    val text = SkinText(
        sizeSp = o.extraNum("size")?.coerceIn(8f, 96f),
        weight = extraWeight(o.extraStr("weight")),
        color = MusicSkinParser.color(o.extraStr("color")),
        align = extraAlign(o.extraStr("align")),
    )
    return SkinTimeBlock(kind, text, place)
}

/** `{"type":"divider","height","color","inset"}`; the thickness is clamped to 0.5 to 24 dp. */
internal fun parseSkinDividerBlock(o: JsonObject, place: SkinPlace): SkinDividerBlock? = SkinDividerBlock(
    heightDp = (o.extraNum("height") ?: 1f).coerceIn(0.5f, 24f),
    color = MusicSkinParser.color(o.extraStr("color")),
    insetDp = (o.extraNum("inset") ?: 0f).coerceIn(0f, 200f),
    place = place,
)

/** `{"type":"badge","kind":"quality|source|shuffle|repeat"}`; a missing or unknown kind draws nothing (null). */
internal fun parseSkinBadgeBlock(o: JsonObject, place: SkinPlace): SkinBadgeBlock? {
    val kind = when (o.extraStr("kind")?.lowercase()) {
        "quality" -> SkinBadgeKind.Quality
        "source" -> SkinBadgeKind.Source
        "shuffle" -> SkinBadgeKind.Shuffle
        "repeat" -> SkinBadgeKind.Repeat
        else -> null
    } ?: return null
    return SkinBadgeBlock(kind, place)
}

/** Reads one of this file's block types by its lower-cased type name; null for any other type. */
internal fun parseSkinExtraBlock(type: String, o: JsonObject, place: SkinPlace): SkinBlock? =
    when (type.trim().lowercase()) {
        "shape" -> parseSkinShapeBlock(o, place)
        "time" -> parseSkinTimeBlock(o, place)
        "divider" -> parseSkinDividerBlock(o, place)
        "badge" -> parseSkinBadgeBlock(o, place)
        else -> null
    }

// ---- drawing ----

/** A flat brush for one colour, or a linear gradient across the box at [angleDeg] for two or more. */
private fun DrawScope.skinShapeBrush(colors: List<Color>, angleDeg: Float): Brush {
    if (colors.size < 2) return SolidColor(colors.firstOrNull() ?: Color.White)
    val radians = Math.toRadians(angleDeg.toDouble())
    val dirX = cos(radians).toFloat()
    val dirY = sin(radians).toFloat()
    // half the length of the box's extent along the direction, so the gradient spans the whole box
    val half = (abs(size.width * dirX) + abs(size.height * dirY)) / 2f
    val cx = size.width / 2f
    val cy = size.height / 2f
    return Brush.linearGradient(
        colors = colors,
        start = Offset(cx - dirX * half, cy - dirY * half),
        end = Offset(cx + dirX * half, cy + dirY * half),
    )
}

/** A plain shape: a rect, an ellipse, a line or a ring. Its size is its place, with sensible defaults. */
@Composable
internal fun SkinShapeBlockContent(block: SkinShapeBlock, env: SkinEnv, modifier: Modifier) {
    val colors = block.colors.map { it.resolve(env, Color.White) }
    val fixedWidth = block.place.widthDp
    val fixedHeight = block.place.heightDp
    val sized: Modifier = when (block.kind) {
        SkinShapeKind.Rect -> modifier
            .then(if (fixedWidth != null) Modifier.width(fixedWidth.dp) else Modifier.fillMaxWidth())
            .height((fixedHeight ?: 48f).dp)
        SkinShapeKind.Line -> modifier
            .then(if (fixedWidth != null) Modifier.width(fixedWidth.dp) else Modifier.fillMaxWidth())
            .height((fixedHeight ?: block.strokeDp.takeIf { it > 0f } ?: 2f).dp)
        SkinShapeKind.Circle, SkinShapeKind.Ring -> {
            val width = fixedWidth ?: fixedHeight ?: 48f
            modifier.size(width.dp, (fixedHeight ?: width).dp)
        }
    }
    Canvas(sized.skinPlace(block.place)) {
        val brush = skinShapeBrush(colors, block.angleDeg)
        val stroked = block.strokeDp > 0f && block.kind != SkinShapeKind.Line
        val strokePx = when (block.kind) {
            SkinShapeKind.Ring -> if (block.strokeDp > 0f) block.strokeDp.dp.toPx() else 4.dp.toPx()
            else -> block.strokeDp.dp.toPx()
        }
        val inset = if (stroked || block.kind == SkinShapeKind.Ring) strokePx / 2f else 0f
        val drawWidth = size.width - inset * 2f
        val drawHeight = size.height - inset * 2f
        when (block.kind) {
            SkinShapeKind.Rect -> {
                val corner = min(block.cornerDp.dp.toPx(), min(drawWidth, drawHeight) / 2f)
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(inset, inset),
                    size = Size(drawWidth, drawHeight),
                    cornerRadius = CornerRadius(max(0f, corner - inset)),
                    style = if (stroked) Stroke(strokePx) else Fill,
                )
            }
            SkinShapeKind.Line -> drawRoundRect(
                brush = brush,
                cornerRadius = CornerRadius(size.height / 2f),
            )
            SkinShapeKind.Circle -> drawOval(
                brush = brush,
                topLeft = Offset(inset, inset),
                size = Size(drawWidth, drawHeight),
                style = if (stroked) Stroke(strokePx) else Fill,
            )
            SkinShapeKind.Ring -> drawOval(
                brush = brush,
                topLeft = Offset(inset, inset),
                size = Size(drawWidth, drawHeight),
                style = Stroke(strokePx),
            )
        }
    }
}

/** The song time as m:ss from the player state. Remaining is shown with a leading minus sign. */
@Composable
internal fun SkinTimeBlockContent(block: SkinTimeBlock, env: SkinEnv, modifier: Modifier) {
    val state = env.state
    val shown = when (block.kind) {
        SkinTimeKind.Elapsed -> formatMusicTime(state.positionMs)
        SkinTimeKind.Remaining -> "-" + formatMusicTime(max(0L, state.durationMs - state.positionMs))
        SkinTimeKind.Duration -> formatMusicTime(state.durationMs)
    }
    val style = block.text
    Text(
        text = shown,
        modifier = modifier
            .fillMaxWidth()
            .skinPlace(block.place),
        color = style.color.resolve(env, Color.White),
        fontFamily = MusicSans,
        fontWeight = FontWeight((style.weight ?: 600).coerceIn(1, 1000)),
        fontSize = (style.sizeSp ?: 14f).sp,
        textAlign = when (style.align) {
            SkinAlign.Center -> TextAlign.Center
            SkinAlign.End -> TextAlign.End
            SkinAlign.Start, null -> TextAlign.Start
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A thin horizontal rule, inset from both edges by [SkinDividerBlock.insetDp]. */
@Composable
internal fun SkinDividerBlockContent(block: SkinDividerBlock, env: SkinEnv, modifier: Modifier) {
    val color = block.color.resolve(env, Color.White.copy(alpha = 0.14f))
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = block.insetDp.dp)
            .height(block.heightDp.dp)
            .background(color)
            .skinPlace(block.place),
    )
}

/** What a badge says, whether it is on (white pill) or off, and what a screen reader hears. */
private class SkinBadgeLook(val text: String, val on: Boolean, val muted: Boolean, val description: String)

/** The badge's words and state, or null when there is nothing to show (no codec, no source). */
@Composable
private fun skinBadgeLook(block: SkinBadgeBlock, env: SkinEnv): SkinBadgeLook? {
    val state = env.state
    return when (block.kind) {
        SkinBadgeKind.Quality -> {
            val badge = musicQualityBadge(
                codec = state.audioCodec,
                bitrateKbps = state.audioBitrate?.let { it / 1000 },
                sampleRateHz = state.audioSampleRateHz,
                bitDepth = state.audioBitDepth,
                isLossless = state.playbackSource.equals(MusicProviderIds.MONOCHROME_LABEL, ignoreCase = true),
            )
            val text: String = when (badge) {
                MusicQualityBadge.LOSSLESS -> stringResource(Res.string.music_quality_badge_lossless)
                MusicQualityBadge.HI_RES -> stringResource(Res.string.music_quality_badge_hi_res)
                MusicQualityBadge.HIGH -> stringResource(Res.string.music_quality_badge_high)
                MusicQualityBadge.STANDARD -> stringResource(Res.string.music_quality_badge_standard)
                null -> state.audioCodec
                    ?.substringBefore(';')
                    ?.substringAfterLast('/')
                    ?.trim()
                    ?.uppercase()
                    ?.takeIf { it.isNotEmpty() }
                    ?: return null
            }
            SkinBadgeLook(text, on = false, muted = false, description = text)
        }
        SkinBadgeKind.Source -> {
            val text = state.playbackSource?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            SkinBadgeLook(text, on = false, muted = false, description = text)
        }
        SkinBadgeKind.Shuffle -> {
            val text = if (state.shuffle) stringResource(Res.string.music_ui_shuffle_on) else stringResource(Res.string.music_ui_shuffle)
            SkinBadgeLook(text, on = state.shuffle, muted = !state.shuffle, description = text)
        }
        SkinBadgeKind.Repeat -> {
            val on = state.repeatMode != RepeatMode.OFF
            val text = when (state.repeatMode) {
                RepeatMode.OFF -> stringResource(Res.string.music_ui_repeat)
                RepeatMode.ALL -> stringResource(Res.string.music_ui_repeat_all)
                RepeatMode.ONE -> stringResource(Res.string.music_ui_repeat_one)
            }
            SkinBadgeLook(text, on = on, muted = !on, description = text)
        }
    }
}

/** A small pill: charcoal, or white with black text while shuffle or repeat is on. Not clickable. */
@Composable
internal fun SkinBadgeBlockContent(block: SkinBadgeBlock, env: SkinEnv, modifier: Modifier) {
    val look = skinBadgeLook(block, env) ?: return
    val fill = if (look.on) Color.White else MusicPalette.surfaceRaised
    val ink = when {
        look.on -> Color.Black
        look.muted -> MusicPalette.textSecondary
        else -> MusicPalette.text
    }
    Box(
        modifier
            .semantics { contentDescription = look.description }
            .skinPlace(block.place)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = look.text,
            color = ink,
            fontFamily = MusicSans,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.06f.em,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Draws one of this file's blocks. Returns false for any other block, so the caller can try its own list. */
@Composable
internal fun SkinExtraBlockHost(block: SkinBlock, env: SkinEnv, modifier: Modifier): Boolean {
    when (block) {
        is SkinShapeBlock -> SkinShapeBlockContent(block, env, modifier)
        is SkinTimeBlock -> SkinTimeBlockContent(block, env, modifier)
        is SkinDividerBlock -> SkinDividerBlockContent(block, env, modifier)
        is SkinBadgeBlock -> SkinBadgeBlockContent(block, env, modifier)
        else -> return false
    }
    return true
}
