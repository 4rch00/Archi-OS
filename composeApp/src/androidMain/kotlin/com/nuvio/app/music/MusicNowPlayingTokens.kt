package com.nuvio.app.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * Design tokens and small pure helpers for the Now Playing screens, taken from the phone mockup:
 * black base, flat charcoal surfaces and one colour per song.
 */

/** Easings used by the mockup's motion: emphasized for arriving, accelerate for leaving. */
internal val NpEmphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
internal val NpStandard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
internal val NpAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

internal object NpColors {
    /** rgba(40,40,44,.85): the round buttons. */
    val CircleButton = Color(0xD928282C)

    /** #26262a: the default pill. */
    val Pill = Color(0xFF26262A)

    /** rgba(255,255,255,.14): the ghost pill. */
    val PillGhost = Color(0x24FFFFFF)

    /** #1c1c1f: pills in a row, and flat chips. */
    val Chip = Color(0xFF1C1C1F)

    /** #161618: state cards. */
    val Card = Color(0xFF161618)

    /** #111113: sheets. */
    val Sheet = Color(0xFF111113)

    /** rgba(60,60,64,.7): the lyric card on the player. */
    val LyricCard = Color(0xB33C3C40)

    /** rgba(32,32,36,.92): the transport dock on the lyrics page. */
    val Dock = Color(0xEB202024)

    /** The bottom of the player's fade. */
    val PlayerBase = Color(0xFF0A0A0B)

    /** The undo bar. */
    val SnackBackground = Color(0xFFECECF2)
    val SnackText = Color(0xFF0B0B0D)
    val SnackAction = Color(0xFF2B2B8A)

    /** Switch track when off. */
    val ToggleOff = Color(0xFF3A3A40)

    /** Text on the dark base: soft is .62, dim is .5. */
    val Soft = Color(0x9EFFFFFF)
    val Dim = Color(0x80FFFFFF)
    val Muted = Color(0x94FFFFFF)

    /** Dark text on a light song-colour pill. */
    val OnAccent = Color(0xFF0B0B0D)
}

/** CSS hsl() as red, green and blue in 0..1. [hue] is in degrees; saturation and lightness are 0..1. */
internal fun hslToRgb(hue: Float, saturation: Float, lightness: Float): FloatArray {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c / 2f
    val rgb = when {
        h < 60f -> floatArrayOf(c, x, 0f)
        h < 120f -> floatArrayOf(x, c, 0f)
        h < 180f -> floatArrayOf(0f, c, x)
        h < 240f -> floatArrayOf(0f, x, c)
        h < 300f -> floatArrayOf(x, 0f, c)
        else -> floatArrayOf(c, 0f, x)
    }
    return floatArrayOf(rgb[0] + m, rgb[1] + m, rgb[2] + m)
}

/** The hue of a colour in degrees. A colour with no real hue (a grey) gets [neutralHue], a cool grey-blue. */
internal fun rgbToHue(r: Float, g: Float, b: Float, neutralHue: Float = 220f): Float {
    val top = max(r, max(g, b))
    val bottom = min(r, min(g, b))
    val d = top - bottom
    if (d < 0.02f) return neutralHue
    val sector = when {
        top == r -> ((g - b) / d) % 6f
        top == g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    }
    return ((sector * 60f) + 360f) % 360f
}

/** CSS hsl() as a Compose colour. */
internal fun hsl(hue: Float, saturation: Float, lightness: Float, alpha: Float = 1f): Color {
    val rgb = hslToRgb(hue, saturation, lightness)
    return Color(
        red = rgb[0].coerceIn(0f, 1f),
        green = rgb[1].coerceIn(0f, 1f),
        blue = rgb[2].coerceIn(0f, 1f),
        alpha = alpha
    )
}

internal fun hueOf(color: Color): Float = rgbToHue(color.red, color.green, color.blue)

/**
 * Every colour the mockup derives from the song's two hues (its `--h` and `--h2`). [hue] leads;
 * [hue2] is the supporting hue the wash uses on the right.
 */
@Immutable
internal class NowPlayingTone(val hue: Float, val hue2: Float) {
    /** hsl(h 90% 76%): the progress fill, lit text. */
    val accent = hsl(hue, 0.90f, 0.76f)

    /** hsl(h 85% 72%): the lit pill. */
    val pill = hsl(hue, 0.85f, 0.72f)

    /** hsl(h 80% 70%) and hsl(h 90% 80%): the highlighted quality chip. */
    val chipBorder = hsl(hue, 0.80f, 0.70f)
    val chipText = hsl(hue, 0.90f, 0.80f)

    /** hsl(h 90% 82%): the translation under a lyric. */
    val translation = hsl(hue, 0.90f, 0.82f)

    /** hsl(h 90% 78%): the line that says how two songs join. */
    val join = hsl(hue, 0.90f, 0.78f)

    /** hsl(h 90% 70%): the small dot in front of a status line. */
    val dot = hsl(hue, 0.90f, 0.70f)

    /** hsl(h 80% 62%): a switch that is on. */
    val toggleOn = hsl(hue, 0.80f, 0.62f)

    /** hsl(h 18% 14% / .92): where the artwork meets the fade. */
    val artShade = hsl(hue, 0.18f, 0.14f, 0.92f)

    /** hsl(h 16% 15%): the fade's middle colour. */
    val fadeMid = hsl(hue, 0.16f, 0.15f)

    /** The wash behind lyrics, queue and the wide layout. */
    val wash1 = hsl(hue, 0.65f, 0.38f, 0.75f)
    val wash2 = hsl(hue2, 0.65f, 0.36f, 0.60f)

    /** hsl(h 70% 50% / .22): the now-playing row. */
    val nowRow = hsl(hue, 0.70f, 0.50f, 0.22f)

    /** hsl(h 80% 70% / .45): the line down to a join. */
    val joinLine = hsl(hue, 0.80f, 0.70f, 0.45f)
}

/**
 * The tone for the song with [seed] (its artwork address, or its title). The colours glide to the
 * next song's over 800 ms, and are fixed when animation is off.
 */
@Composable
internal fun rememberNowPlayingTone(seed: String?): NowPlayingTone {
    val pair = musicAuroraColors(seed)
    val first = rememberSongColor(seed) ?: pair.first
    val a by animateColorAsState(first, motionTween(800), label = "npTone1")
    val b by animateColorAsState(pair.second, motionTween(800), label = "npTone2")
    val h1 = hueOf(a)
    val h2 = hueOf(b)
    return remember(h1, h2) { NowPlayingTone(h1, h2) }
}

/** Two panes only when the window is wider than it is tall; held upright, a tablet gets the same player as a phone. */
internal fun isWideLayout(widthDp: Float, heightDp: Float): Boolean = widthDp > heightDp

/**
 * The artwork on the phone player is 560 dp tall, less on a shorter screen. [spacingScale] (Compact is 0.8)
 * makes the area shorter in step with the gaps.
 */
internal fun nowPlayingArtHeightDp(pageHeightDp: Float, spacingScale: Float = 1f, uncapped: Boolean = false): Float =
    (if (uncapped) pageHeightDp * 0.676f else min(560f, pageHeightDp * 0.676f)) * spacingScale.coerceIn(0.5f, 1f)

/**
 * The player's spacing scale: 1 keeps the mockup's gaps, Compact is 0.8. Every vertical gap in the player
 * layout goes through [npGap], so one value tightens all of them.
 */
internal val LocalPlayerSpacing = compositionLocalOf { 1f }

/** A vertical gap of [baseDp] dp, scaled for the chosen player spacing. */
internal fun scaledGapDp(baseDp: Float, spacingScale: Float): Float = baseDp * spacingScale.coerceIn(0.5f, 1f)

/** [base] scaled by the player spacing in force. */
@Composable
internal fun npGap(base: Dp): Dp = scaledGapDp(base.value, LocalPlayerSpacing.current).dp

/**
 * The text of the second quality chip: "24-BIT · 96 KHZ" when both are known, just the sample rate or just
 * the depth when only one is, and null when neither is. [bitDepthText] is the depth already worded
 * ("24-bit"); [sampleRateText] is the rate ("96 kHz").
 */
internal fun npQualityDetail(bitDepthText: String?, sampleRateText: String?): String? =
    listOfNotNull(
        bitDepthText?.takeIf { it.isNotBlank() },
        sampleRateText?.takeIf { it.isNotBlank() },
    ).joinToString(" · ").takeIf { it.isNotEmpty() }?.uppercase()

/** "+300", "-100" or "0": the lyric offset the way the timing sheet shows it. */
internal fun signedOffsetText(ms: Int): String = if (ms > 0) "+$ms" else "$ms"

/**
 * How far through [line] the singing is, 0..1. Word timings drive it when the provider has them;
 * line-synced lyrics sweep across their own slot up to the next stamp.
 */
internal fun lineRevealFraction(line: LyricLine, nextLineTimeMs: Long?, positionMs: Long): Float {
    if (line.text.isEmpty()) return 0f
    val raw = if (line.isWordSynced) {
        line.revealedChars(positionMs) / line.text.length.coerceAtLeast(1)
    } else {
        val start = line.timeMs
        val end = line.sungUntilMs ?: nextLineTimeMs ?: (start + 4_000L)
        (positionMs - start).toFloat() / (end - start).coerceAtLeast(1L)
    }
    return raw.coerceIn(0f, 1f)
}

/**
 * How many characters of [text] are drawn as sung in the player's lyric card: whole words, so a word
 * is either bright or dimmed.
 */
internal fun previewSungLength(text: String, fraction: Float): Int {
    if (text.isEmpty() || fraction <= 0f) return 0
    if (fraction >= 1f) return text.length
    val raw = floor(fraction * text.length).toInt().coerceIn(0, text.length)
    if (raw == 0) return 0
    val end = text.indexOf(' ', raw)
    return if (end < 0) text.length else end
}

/** How the next song joins the one playing, for the line between them in the queue. */
internal enum class NpJoinKind { BLEND, BLEND_AUTO, FADE, GAPLESS, NONE }

internal fun npJoinKind(
    mode: MusicTransitionMode,
    crossmixLengthSeconds: Int,
    crossfadeSeconds: Int,
): Pair<NpJoinKind, Int> = when (mode) {
    MusicTransitionMode.CROSSMIX ->
        if (crossmixLengthSeconds > 0) NpJoinKind.BLEND to crossmixLengthSeconds else NpJoinKind.BLEND_AUTO to 0
    MusicTransitionMode.FADE ->
        if (crossfadeSeconds > 0) NpJoinKind.FADE to crossfadeSeconds else NpJoinKind.GAPLESS to 0
    MusicTransitionMode.GAPLESS -> NpJoinKind.GAPLESS to 0
    MusicTransitionMode.OFF -> NpJoinKind.NONE to 0
}

/** Where a song removed from the queue goes back to: its old place, or the end if the queue got shorter. */
internal fun restoredQueuePlace(oldIndex: Int, upcomingCount: Int): Int =
    oldIndex.coerceIn(0, max(0, upcomingCount))
