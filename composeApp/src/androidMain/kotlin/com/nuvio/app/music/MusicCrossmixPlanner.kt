// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_crossmix_style_auto
import nuvio.composeapp.generated.resources.music_crossmix_style_long
import nuvio.composeapp.generated.resources.music_crossmix_style_short
import org.jetbrains.compose.resources.StringResource

/** How long a crossmix blend runs. Auto picks from the two songs' energy. */
enum class MusicCrossmixStyle(
    val labelRes: StringResource,
    /** the blend length in beats, or null when the planner chooses it */
    val fixedBeats: Int?,
) {
    AUTO(Res.string.music_crossmix_style_auto, null),
    SHORT(Res.string.music_crossmix_style_short, 8),
    LONG(Res.string.music_crossmix_style_long, 16),
}

/**
 * One planned hand-over on the outgoing song's clock. The outgoing song starts the blend at
 * [outStartMs], which is a bar line; the incoming song is heard from [incomingStartMs], which is
 * also one. When [beatMatched], the incoming song plays at [incomingSpeed] so both count beats at
 * the same rate for the whole blend.
 */
data class MusicCrossmixPlan(
    val outStartMs: Long,
    val lengthBeats: Int,
    /** the outgoing song's beat length in ms, in its own media time */
    val beatMs: Double,
    val incomingStartMs: Long,
    /** incoming playback speed against the listener's own speed: 1 unless the tempos were laid on each other */
    val incomingSpeed: Float,
    val beatMatched: Boolean,
) {
    /** the blend length in ms of outgoing media time */
    val lengthMs: Long get() = (lengthBeats * beatMs).toLong()
}

/**
 * What the listener asked of a blend, on top of the style.
 *
 * [matchBeat] off means the incoming song is never sped up or slowed: the blend still starts on a
 * bar line, but the beats are not locked. [closeOnly] on means a pair whose tempos are more than
 * [MusicCrossmixPlanner.MaxCloseBpmGap] apart (half and double time count as the same tempo), or
 * whose keys are known and do not go together, gets no plan, so the plain fade is used for it.
 * [targetLengthMs], when set, picks the blend length (to the nearest whole bar) instead of the style.
 */
data class MusicCrossmixOptions(
    val matchBeat: Boolean = true,
    val closeOnly: Boolean = false,
    val targetLengthMs: Long? = null,
)

/**
 * The blend lengths in beats to try for a wanted length, longest first. Always whole bars (a
 * multiple of four beats), at least one bar and never longer than the planner's lead window.
 */
internal fun crossmixBeatLengths(targetMs: Long, beatMs: Double): List<Int> {
    if (beatMs <= 0.0) return emptyList()
    val longest = ((MusicCrossmixPlanner.MaxLeadMs / beatMs).toInt() / 4 * 4).coerceAtLeast(4)
    val wanted = ((targetMs / beatMs / 4.0).roundToInt() * 4).coerceIn(4, longest)
    val shorter = (wanted / 2 / 4 * 4).coerceAtLeast(4)
    return listOf(wanted, shorter).distinct()
}

/** Chooses where and how long a blend between two analysed songs runs. Pure: no player is touched. */
object MusicCrossmixPlanner {
    /** with "only when songs are close" on, tempos further apart than this (in BPM) are not blended, nor are keys that clash */
    const val MaxCloseBpmGap = 6.0

    /** the blend may start this long before the outgoing song's end, and no earlier */
    const val MaxLeadMs = 30_000L

    /** the incoming song's first bar must come within this far, or it is not blended in */
    const val MaxIncomingStartMs = 60_000L

    /** the blend ends this long before the outgoing song's last sound */
    const val TailMarginMs = 150L

    /** tempos within this share of each other are laid on each other by playback speed */
    const val MaxTempoStretch = 0.03f

    /** closer than this, nothing is stretched: the difference is inaudible */
    private const val NoStretch = 0.003f

    /** an energy below this, averaged over the blend, counts as calm: calm songs get the longer blend */
    private const val CalmEnergy = 0.45f

    /**
     * The blend for [outgoing] (of [outgoingDurationMs]) into [incoming], or null when the pair
     * cannot be blended on the beat. A null plan means the caller uses the plain crossfade.
     */
    fun plan(
        outgoing: MusicCrossmixTrackAnalysis,
        outgoingDurationMs: Long,
        incoming: MusicCrossmixTrackAnalysis,
        style: MusicCrossmixStyle,
        options: MusicCrossmixOptions = MusicCrossmixOptions(),
    ): MusicCrossmixPlan? {
        if (outgoingDurationMs <= 0L || !outgoing.complete || !incoming.complete) return null
        if (!outgoing.isBeatReliable || outgoing.barBeats.size < 4) return null
        if (!incoming.isBeatReliable || incoming.barBeats.size < 4) return null

        val naturalEnd = naturalEnd(outgoing, outgoingDurationMs)
        val outBeat = outgoing.localBeatMs(max(0L, naturalEnd - 12_000L))
            ?: outgoing.bpm?.let { 60_000.0 / it }
            ?: return null

        val incomingStart = incoming.barStartsMs().firstOrNull { it >= incoming.leadingSilenceEndMs }
            ?.takeIf { it <= MaxIncomingStartMs }
            ?: return null
        val inBeat = incoming.localBeatMs(incomingStart)
            ?: incoming.bpm?.let { 60_000.0 / it }
            ?: return null
        val ratio = inBeat / outBeat
        // the tempos in beats per minute: a beat 500 ms long is 120 BPM
        if (options.closeOnly && !songsAreClose(60_000.0 / outBeat, 60_000.0 / inBeat, outgoing.key, incoming.key)) return null
        val matched = options.matchBeat && abs(ratio - 1.0) <= MaxTempoStretch
        val incomingSpeed = if (matched && abs(ratio - 1.0) >= NoStretch) ratio.toFloat() else 1f

        val calm = max(
            outgoing.energyAround(naturalEnd - 10_000L, 16_000L),
            incoming.energyAround(incomingStart, 16_000L),
        ) < CalmEnergy
        val lengths = options.targetLengthMs?.let { crossmixBeatLengths(it, outBeat) }
            ?: style.fixedBeats?.let { listOf(it) }
            ?: if (calm) listOf(16, 8) else listOf(8, 16)

        val bars = outgoing.barStartsMs()
        val windowStart = max(0L, outgoingDurationMs - MaxLeadMs)
        val latestEnd = naturalEnd - TailMarginMs
        for (beats in lengths) {
            val lengthMs = beats * outBeat
            var best = -1
            var bestLevel = 0
            for (bar in bars.indices) {
                val start = bars[bar]
                if (start < windowStart || start + lengthMs > latestEnd) continue
                // a blend starts on the biggest phrase boundary it can, then the latest one
                val level = outgoing.phraseLevel(bar)
                if (best < 0 || level > bestLevel || (level == bestLevel && bar > best)) {
                    best = bar
                    bestLevel = level
                }
            }
            if (best >= 0) {
                return MusicCrossmixPlan(
                    outStartMs = bars[best],
                    lengthBeats = beats,
                    beatMs = outBeat,
                    incomingStartMs = incomingStart,
                    incomingSpeed = incomingSpeed,
                    beatMatched = matched,
                )
            }
        }
        return null
    }

    /**
     * Whether two songs are close enough for "only when songs are close": the tempos within
     * [MaxCloseBpmGap] of each other (or of half or double time of each other) and the keys
     * compatible. An unknown key is not held against the pair, so then the tempo alone decides.
     */
    fun songsAreClose(outgoingBpm: Double, incomingBpm: Double, outgoingKey: MusicKey?, incomingKey: MusicKey?): Boolean =
        tempoIsClose(outgoingBpm, incomingBpm) && musicKeysCompatible(outgoingKey, incomingKey)

    /** tempos within [MaxCloseBpmGap] of each other, counting half time and double time as the same tempo */
    fun tempoIsClose(firstBpm: Double, secondBpm: Double): Boolean =
        doubleArrayOf(1.0, 0.5, 2.0).any { abs(firstBpm - secondBpm * it) <= MaxCloseBpmGap }

    /** where the song really ends: before any trailing silence, when that silence is trusted */
    private fun naturalEnd(track: MusicCrossmixTrackAnalysis, durationMs: Long): Long {
        val silence = track.trailingSilenceStartMs.takeIf { track.complete && it > durationMs / 2 }
        return min(durationMs, silence ?: durationMs)
    }
}

/** Equal-power fade in: two uncorrelated songs at these levels keep the same loudness. [t] runs 0..1. */
internal fun crossmixFadeIn(t: Float): Float = sin(t.coerceIn(0f, 1f) * PI.toFloat() / 2f)

/** Equal-power fade out, the partner of [crossmixFadeIn]. [t] runs 0..1. */
internal fun crossmixFadeOut(t: Float): Float = cos(t.coerceIn(0f, 1f) * PI.toFloat() / 2f)
