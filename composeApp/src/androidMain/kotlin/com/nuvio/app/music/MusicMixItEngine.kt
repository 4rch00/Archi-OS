// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Which side of a transition a DSP evaluation is for. */
enum class MusicMixItRole { Outgoing, Incoming }

/**
 * Per-block DSP parameters produced by [MusicMixItScriptEvaluator]. A player-side renderer reads these
 * to shape audio; this file only computes them. Field meanings match the Mochy crossmix processor.
 */
class MusicMixItFxParams {
    /** Level of the track itself; echo and reverb returns have their own. */
    var gain = 1f
    var lowCutHz = 0f
    var highCutHz = OpenHz
    var resonance = 0.707f
    var lowBand = 1f
    var midBand = 1f
    var highBand = 1f
    /** 0 untouched, 1 strips centered vocal energy in the mid band. */
    var vocalCenterCut = 0f
    /** 0 untouched, 1 strips wide stereo accompaniment in the mid band. */
    var sideCut = 0f
    /** 0 bass present, 1 bass removed behind a steep cut near 200 Hz. */
    var bassCut = 0f
    var echoSend = 0f
    var echoBeats = 0.75f
    var echoFeedback = 0.45f
    /** 0 dark, 1 bright repeats. */
    var echoTone = 0.6f
    var echoPingPong = false
    var reverbSend = 0f
    var reverbSize = 0.84f
    /** 1 holds the reverb tail forever. */
    var reverbFreeze = 0f
    var gateDepth = 0f
    /** Gate steps per beat: 2 eighths, 4 sixteenths. */
    var gateDivision = 4f
    var gateDuty = 0.5f
    var flangerMix = 0f
    var flangerRateHz = 0.3f
    var crush = 0f
    var pan = 0f
    var width = 1f
    /** 0..1 how far the sound circles the listener. */
    var orbit = 0f
    var orbitBeats = 8f
    var noiseLevel = 0f
    var noiseHz = 1_000f
    var deck = Deck.Live
    /** Spin-back and tape-stop: 0..1 through the move. Loop roll: loop length in beats. */
    var deckAmount = 0f
    /** Loop roll: the transition beat the current loop started on. */
    var deckMark = 0f

    fun reset() {
        gain = 1f; lowCutHz = 0f; highCutHz = OpenHz; resonance = 0.707f
        lowBand = 1f; midBand = 1f; highBand = 1f; vocalCenterCut = 0f; sideCut = 0f; bassCut = 0f
        echoSend = 0f; echoBeats = 0.75f; echoFeedback = 0.45f; echoTone = 0.6f; echoPingPong = false
        reverbSend = 0f; reverbSize = 0.84f; reverbFreeze = 0f
        gateDepth = 0f; gateDivision = 4f; gateDuty = 0.5f
        flangerMix = 0f; flangerRateHz = 0.3f; crush = 0f
        pan = 0f; width = 1f; orbit = 0f; orbitBeats = 8f
        noiseLevel = 0f; noiseHz = 1_000f
        deck = Deck.Live; deckAmount = 0f; deckMark = 0f
    }

    enum class Deck { Live, Loop, SpinBack, TapeStop }

    companion object {
        const val OpenHz = 20_000f
    }
}

private const val MixItOpenHz = MusicMixItFxParams.OpenHz

// A 0..1 ramp from a to b.
private fun mixItRamp(x: Float, a: Float, b: Float): Float =
    if (b <= a) (if (x >= b) 1f else 0f) else ((x - a) / (b - a)).coerceIn(0f, 1f)

private fun mixItSmooth(x: Float): Float = x * x * (3f - 2f * x)

// Equal-power fades: two uncorrelated songs at these levels add up to the same loudness.
private fun mixItFadeOut(x: Float): Float = cos(x.coerceIn(0f, 1f) * PI.toFloat() / 2f)
private fun mixItFadeIn(x: Float): Float = sin(x.coerceIn(0f, 1f) * PI.toFloat() / 2f)

// Full until [at], gone 1/16 of a beat later: a cut that lands on the beat without clicking.
private fun mixItCutAt(beat: Float, at: Float): Float = 1f - mixItRamp(beat, at - 0.0625f, at)

// Exponential sweeps, the way ears hear filter movement.
private fun mixItSweep(t: Float, from: Float, to: Float): Float {
    if (t <= 0f) return from
    if (t >= 1f) return to
    val a = from.coerceAtLeast(20f)
    val b = to.coerceAtLeast(20f)
    val value = a * (b / a).pow(t)
    // A cut that sweeps to "off" ends exactly there instead of hovering at 20 Hz.
    return if (to <= 0f && t >= 0.98f) 0f else value
}

private fun mixItSweepDown(t: Float, from: Float, to: Float): Float = mixItSweep(t, from, to)
private fun mixItSweepUp(t: Float, from: Float, to: Float): Float = mixItSweep(t, from, to)

// The incoming song's body lifted out while it comes in: hats and air first, the full song well before it is alone.
private fun mixItEntryHighPass(p: Float, topHz: Float, openBy: Float): Float {
    val remaining = 1f - mixItRamp(p, 0f, openBy)
    if (remaining <= 0f) return 0f
    return 20f * (topHz / 20f).pow(remaining.pow(0.35f))
}

// Pulls the filters and levels of a track back by [distance], used for the far-away style.
private fun MusicMixItFxParams.mixItRecede(distance: Float, side: Float, room: Float = 1f) {
    val d = distance.coerceIn(0f, 1f)
    if (d <= 0f) return
    gain *= 10f.pow(-12f * d.pow(1.25f) / 20f)
    highCutHz = min(highCutHz, mixItSweep(d.pow(0.85f), MixItOpenHz, 950f))
    resonance += (0.62f - resonance) * d
    midBand *= 1f - 0.4f * d
    width *= 1f - 0.8f * d
    pan = (pan + side * 0.6f * d).coerceIn(-1f, 1f)
    reverbSend = max(reverbSend, 0.3f * room * d)
}

/**
 * Pure, allocation-free evaluator for a Mix It transition. For a given transition beat it fills
 * [MusicMixItFxParams]: every song is untouched before beat 0, silent before its entry, quiet after
 * its window plus tail beats, and dry again once settled.
 */
object MusicMixItScriptEvaluator {
    fun evaluate(
        spec: MusicMixItSpec,
        role: MusicMixItRole,
        beat: Float,
        length: Float,
        swap: Float,
        out: MusicMixItFxParams,
    ) {
        out.reset()
        val safeLen = length.coerceAtLeast(0.5f)
        val p = (beat / safeLen).coerceIn(0f, 1f)
        val outgoing = role == MusicMixItRole.Outgoing

        // Outside the transition window: untouched or silent boundaries.
        if (!outgoing && beat < 0f) {
            out.gain = 0f
            return
        }
        if (outgoing && beat <= 0f) {
            out.gain = 1f
            return
        }

        if (outgoing) {
            val fadeProgress = mixItRamp(p, spec.outFadeStart, spec.outFadeEnd)
            out.gain = mixItFadeOut(fadeProgress)
            applyOutgoingEffect(spec.outEffect, beat, safeLen, p, fadeProgress, spec.outFadeEnd, out)
            // Engage the Voice / Bass / Instrument levels over the first 15% so beat 0 never clicks.
            val stemEnv = mixItSmooth(mixItRamp(p, 0f, 0.15f))
            applyStemMix(spec.outVoiceLevel, spec.outBassLevel, spec.outInstrumentLevel, stemEnv, out)
            // After the window plus one beat, stop feeding delay, reverb and noise so tails die cleanly.
            val feed = mixItCutAt(beat, safeLen + 1f)
            out.echoSend *= feed
            out.reverbSend *= feed
            out.noiseLevel *= feed
            if (beat >= safeLen + 0.1f) {
                out.gain = 0f
                out.deck = MusicMixItFxParams.Deck.Live
            }
        } else {
            val fadeProgress = mixItRamp(p, spec.inFadeStart, spec.inFadeEnd)
            out.gain = if (p < spec.inFadeStart) 0f else mixItFadeIn(fadeProgress)
            if (beat <= safeLen + 4f) {
                applyIncomingEffect(spec.inEffect, beat, safeLen, p, fadeProgress, spec.inFadeStart, spec.inFadeEnd, out)
                // Hold the incoming Voice / Bass / Instrument mix across the blend, then release back to dry.
                val releaseEnv = 1f - mixItSmooth(mixItRamp(beat, safeLen * 0.85f, safeLen + 2f))
                if (p >= spec.inFadeStart && releaseEnv > 0.001f) {
                    applyStemMix(spec.inVoiceLevel, spec.inBassLevel, spec.inInstrumentLevel, releaseEnv, out)
                }
            }
        }

        // Clean 24 dB/oct bass hand-off over half a beat ending on the swap point.
        if (spec.bassSwap && beat >= 0f && beat <= safeLen + 1f) {
            val handed = mixItRamp(beat, swap - 0.5f, swap)
            val swapCut = if (outgoing) handed else 1f - handed
            out.bassCut = max(out.bassCut, swapCut)
        }
        if (!outgoing && beat > safeLen + 0.5f) {
            out.bassCut = 0f
        }
        if (outgoing && beat >= safeLen) {
            out.bassCut = 0f
        }
    }

    /** Applies user Voice / Bass / Instrument reduction smoothly, without jumps or clipping. */
    private fun applyStemMix(
        voiceLevel: Float,
        bassLevel: Float,
        instrumentLevel: Float,
        envelope: Float,
        out: MusicMixItFxParams,
    ) {
        val env = envelope.coerceIn(0f, 1f)
        if (env <= 0.001f) return
        val voiceCut = (1f - voiceLevel.coerceIn(0f, 1f)) * env
        val bassCutAmt = (1f - bassLevel.coerceIn(0f, 1f)) * env
        val instCut = (1f - instrumentLevel.coerceIn(0f, 1f)) * env

        if (voiceCut > 0.001f) {
            out.vocalCenterCut = max(out.vocalCenterCut, voiceCut)
            out.midBand *= 1f - 0.55f * voiceCut
        }
        if (bassCutAmt > 0.001f) {
            out.lowBand *= (1f - bassCutAmt)
            if (bassCutAmt > 0.65f) {
                out.bassCut = max(out.bassCut, ((bassCutAmt - 0.65f) / 0.35f).coerceIn(0f, 1f))
            }
        }
        if (instCut > 0.001f) {
            out.highBand *= (1f - 0.85f * instCut)
            out.sideCut = max(out.sideCut, instCut)
            // Trim low end softly too, only when bass is kept high while instruments are stripped.
            if (bassLevel > 0.85f && instCut > 0.4f) {
                out.lowBand *= (1f - 0.35f * instCut)
            }
        }
    }

    private fun applyOutgoingEffect(
        effect: MusicMixItEffect,
        beat: Float,
        length: Float,
        p: Float,
        fadeProgress: Float,
        fadeEnd: Float,
        out: MusicMixItFxParams,
    ) {
        val cutBeat = (length * fadeEnd).coerceIn(0.5f, length)
        when (effect) {
            MusicMixItEffect.NONE -> Unit

            MusicMixItEffect.CROSSFADE -> {
                out.highCutHz = mixItSweepDown(fadeProgress.pow(0.9f), MixItOpenHz, 2_200f)
            }

            MusicMixItEffect.ECHO -> {
                out.echoBeats = 0.75f
                out.echoFeedback = 0.48f
                out.echoTone = 0.58f
                val sendRamp = mixItRamp(beat, (cutBeat - 2f).coerceAtLeast(0f), cutBeat - 0.05f)
                out.echoSend = 0.85f * sendRamp * mixItCutAt(beat, cutBeat + 0.05f)
                out.highCutHz = mixItSweepDown(fadeProgress, MixItOpenHz, 6_500f)
            }

            MusicMixItEffect.DUB_ECHO -> {
                out.echoBeats = 0.5f
                out.echoPingPong = true
                out.echoFeedback = 0.68f
                out.echoTone = 0.28f
                val sendRamp = mixItRamp(beat, (cutBeat - 4f).coerceAtLeast(0f), cutBeat - 0.1f)
                out.echoSend = 0.9f * sendRamp * mixItCutAt(beat, cutBeat + 0.05f)
                out.reverbSend = 0.2f * sendRamp * mixItCutAt(beat, cutBeat + 0.05f)
                out.highCutHz = mixItSweepDown(fadeProgress, MixItOpenHz, 1_900f)
            }

            MusicMixItEffect.REVERB -> {
                out.reverbSize = 0.90f
                out.reverbFreeze = mixItRamp(p, 0.75f, 1f) * 0.55f
                out.reverbSend = 0.9f * mixItSmooth(p) * mixItCutAt(beat, cutBeat + 0.1f)
                out.highCutHz = mixItSweepDown(mixItRamp(p, 0.2f, 1f), MixItOpenHz, 2_200f)
            }

            MusicMixItEffect.LOW_PASS -> {
                out.highCutHz = mixItSweepDown(p.pow(0.65f), MixItOpenHz, 280f)
                out.resonance = 0.75f + 0.35f * sin(PI.toFloat() * p)
            }

            MusicMixItEffect.HIGH_PASS -> {
                out.lowCutHz = mixItSweepUp(p.pow(1.25f), 20f, 2_200f)
                out.resonance = 0.95f
                out.reverbSend = 0.22f * p * mixItCutAt(beat, cutBeat + 0.1f)
            }

            MusicMixItEffect.BACKSPIN -> {
                val spinBeats = min(2f, cutBeat * 0.6f).coerceAtLeast(0.75f)
                val t = mixItRamp(beat, cutBeat - spinBeats, cutBeat)
                if (t > 0f && beat < cutBeat + 0.05f) {
                    out.deck = MusicMixItFxParams.Deck.SpinBack
                    out.deckAmount = t
                }
                out.highCutHz = mixItSweepDown(t, MixItOpenHz, 2_400f)
                out.gain = min(out.gain, mixItCutAt(beat, cutBeat))
            }

            MusicMixItEffect.TAPE_STOP -> {
                val stopBeats = min(2.5f, cutBeat * 0.65f).coerceAtLeast(0.75f)
                val t = mixItRamp(beat, cutBeat - stopBeats, cutBeat)
                if (t > 0f && beat < cutBeat + 0.05f) {
                    out.deck = MusicMixItFxParams.Deck.TapeStop
                    out.deckAmount = t
                }
                out.highCutHz = mixItSweepDown(t, MixItOpenHz, 1_400f)
                out.gain = min(out.gain, mixItCutAt(beat, cutBeat))
            }

            MusicMixItEffect.LOOP_ROLL -> {
                val rollWindow = min(4f, cutBeat * 0.75f).coerceAtLeast(1f)
                val rollStart = cutBeat - rollWindow
                if (beat >= rollStart && beat < cutBeat) {
                    val step = (((beat - rollStart) / rollWindow) * 4f).toInt().coerceIn(0, 3)
                    out.deck = MusicMixItFxParams.Deck.Loop
                    out.deckAmount = 1f / (1 shl step)
                    out.deckMark = rollStart + step * (rollWindow / 4f)
                }
                out.lowCutHz = mixItSweepUp(mixItRamp(beat, (rollStart - 2f).coerceAtLeast(0f), cutBeat), 20f, 1_300f)
                out.gain = min(out.gain, mixItCutAt(beat, cutBeat))
            }

            MusicMixItEffect.STUTTER_GATE -> {
                out.gateDivision = 4f
                out.gateDepth = 0.88f * mixItSmooth(mixItRamp(p, 0.05f, 0.65f))
                out.gateDuty = 0.58f - 0.32f * p
                out.echoBeats = 0.25f
                out.echoSend = 0.2f * mixItRamp(p, 0.4f, 1f) * mixItCutAt(beat, cutBeat + 0.1f)
            }

            MusicMixItEffect.RISER -> {
                out.noiseLevel = 0.28f * mixItRamp(p, 0.15f, 1f).pow(1.5f) * mixItCutAt(beat, cutBeat)
                out.noiseHz = mixItSweepUp(mixItRamp(p, 0.15f, 1f), 350f, 8_800f)
                out.lowCutHz = mixItSweepUp(mixItRamp(p, 0.25f, 1f), 20f, 900f)
                out.reverbSend = 0.32f * mixItRamp(p, 0.35f, 1f) * mixItCutAt(beat, cutBeat + 0.1f)
            }

            MusicMixItEffect.PHASER -> {
                out.flangerMix = 0.68f * mixItSmooth(mixItRamp(p, 0f, 0.55f))
                out.flangerRateHz = 0.22f + 0.32f * p
            }

            MusicMixItEffect.LOFI_MELT -> {
                out.crush = 0.85f * mixItSmooth(mixItRamp(p, 0f, 0.8f))
                out.highCutHz = mixItSweepDown(p, MixItOpenHz, 2_600f)
                out.width = 1f - 0.55f * p
            }

            MusicMixItEffect.ORBIT -> {
                out.orbit = mixItSmooth(mixItRamp(p, 0f, 0.75f))
                out.orbitBeats = 8f
                out.width = 1f + 0.5f * p
                out.reverbSend = 0.45f * mixItRamp(p, 0.2f, 1f) * mixItCutAt(beat, cutBeat + 0.1f)
            }

            MusicMixItEffect.DAMPEN -> {
                out.mixItRecede(0.88f * mixItSmooth(mixItRamp(p, 0f, 0.45f)), 0f, room = 0.65f)
            }
        }
    }

    private fun applyIncomingEffect(
        effect: MusicMixItEffect,
        beat: Float,
        length: Float,
        p: Float,
        fadeProgress: Float,
        fadeStart: Float,
        fadeEnd: Float,
        out: MusicMixItFxParams,
    ) {
        if (p < fadeStart) return
        val settle = mixItRamp(beat, length, length + 2f)
        val openProgress = fadeProgress.coerceIn(0f, 1f)
        when (effect) {
            MusicMixItEffect.NONE -> Unit

            MusicMixItEffect.CROSSFADE -> {
                val openBy = fadeEnd.coerceIn(0.25f, 0.95f)
                out.lowCutHz = mixItEntryHighPass(mixItRamp(p, fadeStart, openBy), 650f, 0.85f) * (1f - settle)
            }

            MusicMixItEffect.ECHO -> {
                out.echoBeats = 0.5f
                out.echoFeedback = 0.38f
                out.echoTone = 0.65f
                out.echoSend = 0.45f * (1f - openProgress) * (1f - settle)
            }

            MusicMixItEffect.REVERB -> {
                out.reverbSize = 0.86f
                out.reverbSend = 0.55f * (1f - openProgress) * (1f - settle)
                out.highCutHz = mixItSweepUp(openProgress, 1_400f, MixItOpenHz)
            }

            MusicMixItEffect.LOW_PASS -> {
                out.highCutHz = mixItSweepUp(openProgress.pow(0.8f), 420f, MixItOpenHz)
                out.resonance = 0.72f + 0.3f * sin(PI.toFloat() * openProgress) * (1f - settle)
            }

            MusicMixItEffect.HIGH_PASS -> {
                out.lowCutHz = mixItSweepDown(openProgress.pow(0.75f), 1_600f, 0f) * (1f - settle)
                out.resonance = 0.88f - 0.17f * openProgress
            }

            MusicMixItEffect.PHASER -> {
                out.flangerMix = 0.55f * (1f - openProgress) * (1f - settle)
                out.flangerRateHz = 0.34f
            }

            MusicMixItEffect.LOFI_MELT -> {
                out.crush = 0.55f * (1f - openProgress) * (1f - settle)
                out.highCutHz = mixItSweepUp(openProgress, 2_400f, MixItOpenHz)
            }

            MusicMixItEffect.ORBIT -> {
                val env = (1f - mixItSmooth(openProgress)) * (1f - settle)
                out.pan = -0.78f * env
                out.width = 0.35f + 0.65f * (1f - env)
            }

            else -> Unit
        }
    }
}

/** Beat grid for a stretch of steady beats: beat n falls at firstBeatMs + n * periodMs. */
data class MusicMixItBeatGrid(val firstBeatMs: Double, val periodMs: Double) {
    /** The beat time nearest [ms] on this grid. */
    fun snap(ms: Long): Long {
        val n = Math.round((ms - firstBeatMs) / periodMs)
        return Math.round(firstBeatMs + n * periodMs)
    }
}

/**
 * What the planner needs to know about one song's tempo. A host supplies this from its own beat
 * analysis; nothing here runs analysis itself. Null from the host means "no tempo data".
 */
interface MusicMixItTrackTiming {
    /** Tempo in beats per minute, or null when unknown. */
    val bpm: Double?
    /** True when the tempo is steady enough to beat-match against. */
    val isBeatReliable: Boolean
    /** Milliseconds of silence at the start of the song, used as a default entry point. */
    val leadingSilenceEndMs: Long

    /** The local beat grid around [ms], or null when none is known there. */
    fun gridAt(ms: Long): MusicMixItBeatGrid?

    val beatMs: Double? get() = bpm?.takeIf { it > 0.0 }?.let { 60_000.0 / it }
}

/** Beat-locked plan the player-side renderer follows for one transition. */
data class MusicMixItPlan(
    val lengthBeats: Int,
    val swapBeat: Int,
    val exactLengthBeats: Float,
    val exactSwapBeat: Float,
    val outStartMs: Long,
    val outBeatMs: Double,
    /** Where the incoming song sits at the swap beat, in its own media time. */
    val inCueMs: Long,
    /** Incoming media ms per transition beat. */
    val inMediaPerBeat: Double,
    val inSpeed: Float,
    val outSpeed: Float,
    val beatMatched: Boolean,
    /** Transition beat the incoming song starts on; negative means silent pre-roll. */
    val inStartBeat: Float,
    val spec: MusicMixItSpec,
) {
    val tailBeats: Int get() = spec.tailBeats

    /** Incoming media time heard at a transition beat. */
    fun inMediaAt(beat: Float): Double = inCueMs + (beat - exactSwapBeat) * inMediaPerBeat

    /** Outgoing media time at a transition beat. */
    fun outMediaAt(beat: Float): Double = outStartMs + beat * outBeatMs

    /** Incoming media position where playback starts. */
    val inStartMs: Long get() = inMediaAt(inStartBeat).toLong().coerceAtLeast(0L)

    /** The outgoing song can be released after this, tails included. */
    val outReleaseMs: Long get() = outMediaAt(exactLengthBeats + tailBeats + 1f).toLong()

    /**
     * Incoming media position at beat 0, where the player starts the incoming song when the window opens.
     * The silent pre-roll before beat 0 is not played: the incoming song is silent there anyway.
     */
    val inBlendStartMs: Long get() = inMediaAt(0f).toLong().coerceAtLeast(0L)

    /**
     * How long the window lasts on the clock, for a listener playing at [listenerSpeed]. When the outgoing
     * song is sped up to meet the incoming tempo, its beats are shorter than [outBeatMs] by [outSpeed].
     */
    fun blendRealMs(listenerSpeed: Float): Long {
        val speed = (listenerSpeed.coerceAtLeast(0.25f) * outSpeed.coerceAtLeast(0.25f)).toDouble()
        return (exactLengthBeats * outBeatMs / speed).toLong().coerceAtLeast(1L)
    }

    /**
     * The level (0..1) of one side of the transition at [beat]. This is the part of the script a plain
     * volume can follow: the fade shape, the cut of a backspin or a tape stop, the silence after the window.
     * [scratch] is reused between calls so a running blend does not allocate.
     */
    fun levelAt(role: MusicMixItRole, beat: Float, scratch: MusicMixItFxParams = MusicMixItFxParams()): Float {
        MusicMixItScriptEvaluator.evaluate(spec, role, beat, exactLengthBeats, exactSwapBeat, scratch)
        val gain = scratch.gain
        return if (gain.isFinite()) gain.coerceIn(0f, 1f) else 0f
    }

    /** Media milliseconds that one transition beat spans in the song on [role]'s side. */
    fun beatMsFor(role: MusicMixItRole): Double =
        (if (role == MusicMixItRole.Outgoing) outBeatMs else inMediaPerBeat).coerceAtLeast(MinBeatMs)

    /** The transition beat that falls at [mediaMs] of the song on [role]'s side. */
    fun beatAtMediaMs(role: MusicMixItRole, mediaMs: Double): Double =
        if (role == MusicMixItRole.Outgoing) (mediaMs - outStartMs) / beatMsFor(role)
        else exactSwapBeat + (mediaMs - inCueMs) / beatMsFor(role)

    /**
     * The beat after which [role]'s song is finished with the effects: the outgoing song once its echo and
     * reverb tails have rung out, the incoming one a few beats after the window, once everything settled.
     */
    fun effectEndBeat(role: MusicMixItRole): Float =
        if (role == MusicMixItRole.Outgoing) exactLengthBeats + tailBeats + 1f
        else exactLengthBeats + IncomingSettleBeats

    /**
     * What the audio effects do at transition [beat]: fills [out] with the DSP settings of [role]'s song and
     * returns the level (0..1) of its echo and reverb returns, which holds at 1 and falls to 0 over the last
     * beat before [effectEndBeat]. Pure and allocation-free given a reused [out].
     */
    fun effectState(role: MusicMixItRole, beat: Float, out: MusicMixItFxParams): Float {
        MusicMixItScriptEvaluator.evaluate(spec, role, beat, exactLengthBeats, exactSwapBeat, out)
        if (!out.gain.isFinite()) out.gain = 0f
        val left = effectEndBeat(role) - beat
        return when {
            !left.isFinite() || left <= 0f -> 0f
            left >= 1f -> 1f
            else -> left
        }
    }

    private companion object {
        const val MinBeatMs = 50.0
        const val IncomingSettleBeats = 5f
    }
}

/** Whether a saved Mix It transition can play right now, and if not, which setting is in the way. */
enum class MusicMixItAvailability { AVAILABLE, USB_DIRECT, TRANSITIONS_OFF, NEEDS_PRELOAD }

/**
 * A saved mix needs a second player holding the next song, so it follows the same rules as every other
 * blend: not with USB direct output, not with transitions Off, and only with Preload next song on.
 */
fun mixItAvailability(
    mode: MusicTransitionMode,
    preloadNext: Boolean,
    usbDirect: Boolean,
): MusicMixItAvailability = when {
    usbDirect -> MusicMixItAvailability.USB_DIRECT
    mode == MusicTransitionMode.OFF -> MusicMixItAvailability.TRANSITIONS_OFF
    !preloadNext -> MusicMixItAvailability.NEEDS_PRELOAD
    else -> MusicMixItAvailability.AVAILABLE
}

/**
 * The song that plays after the one at [index], the way the player moves on: the next in the queue, the
 * first one when the queue repeats, nothing at the end or when one song repeats.
 */
fun <T> mixItNextSong(queue: List<T>, index: Int, repeat: RepeatMode): T? = when {
    index !in queue.indices || repeat == RepeatMode.ONE -> null
    index < queue.lastIndex -> queue[index + 1]
    repeat == RepeatMode.ALL && queue.size > 1 -> queue[0]
    else -> null
}

/**
 * Chooses what plays when the player moves from song A to song B: the plan built from the saved
 * [transition] of the pair, or null when the player should use its usual transition (no mix saved, a
 * song too short to hold one, a mix saved against a longer version of song A). Pure: the player passes
 * in what it knows and does the rest.
 */
fun chooseMixItPlan(
    transition: MusicMixItTransition?,
    outDurationMs: Long,
    inDurationMs: Long,
    outTiming: MusicMixItTrackTiming?,
    inTiming: MusicMixItTrackTiming?,
): MusicMixItPlan? {
    if (transition == null) return null
    if (outDurationMs in 1 until MusicMixItLimits.MinTrackMs) return null
    if (inDurationMs in 1 until MusicMixItLimits.MinTrackMs) return null
    // the window must start inside song A with room to run
    if (outDurationMs > 0L && transition.outStartMs > outDurationMs - MusicMixItLimits.MinDurationMs) return null
    return MusicMixItPlanner.buildPlan(transition, outDurationMs, inDurationMs, outTiming, inTiming)
}

/** How the two tempos relate, for the editor's tempo line. */
enum class MusicMixItTempoDirection {
    NONE,
    NATURAL_LOCK,
    SONG2_TO_SONG1,
    SONG1_TO_SONG2,
    GAP,
}

data class MusicMixItTempoSummary(
    val direction: MusicMixItTempoDirection,
    val isLocked: Boolean,
    val outBpm: Float?,
    val inBpm: Float?,
    val inSpeed: Float,
    val outSpeed: Float,
    /** The BPM both songs end up at, when the direction locks them. */
    val syncedBpm: Float?,
)

/** How a transition is named in lists: a preset, a single effect, a bass swap or a plain fade. */
sealed interface MusicMixItName {
    data class Preset(val preset: MusicMixItPreset) : MusicMixItName
    data class Effect(val effect: MusicMixItEffect) : MusicMixItName
    object BassSwap : MusicMixItName
    object CustomFade : MusicMixItName
    data class Stored(val name: String) : MusicMixItName
}

/** Pure planning for Mix It transitions: beat alignment, tempo resolution and descriptions. */
object MusicMixItPlanner {
    private const val DefaultBeatMs = 500.0 // 120 BPM fallback when no steady beat is known.
    private val MusicalBeatCounts = listOf(1, 2, 4, 6, 8, 12, 16, 24, 32)

    /** Builds an executable plan from the exact positions the listener chose in each song. */
    fun buildPlan(
        transition: MusicMixItTransition,
        outDurationMs: Long,
        inDurationMs: Long,
        outTiming: MusicMixItTrackTiming?,
        inTiming: MusicMixItTrackTiming?,
    ): MusicMixItPlan {
        val durationMs = transition.durationMs.coerceIn(MusicMixItLimits.MinDurationMs, MusicMixItLimits.MaxDurationMs)
        val safeOutDur = if (outDurationMs > 0L) outDurationMs else transition.outStartMs + durationMs + 5_000L
        val maxOutStart = (safeOutDur - 400L).coerceAtLeast(0L)
        val outStartMs = transition.outStartMs.coerceIn(0L, maxOutStart)
        val effectiveDurationMs = min(durationMs, (safeOutDur - outStartMs - 100L).coerceAtLeast(400L))

        val rawInStart = if (inDurationMs > 1_000L) {
            transition.inStartMs.coerceIn(0L, (inDurationMs - 500L).coerceAtLeast(0L))
        } else {
            transition.inStartMs.coerceAtLeast(0L)
        }

        val outGrid = outTiming?.takeIf { it.isBeatReliable }?.gridAt(outStartMs)
        val outBeatMs = outGrid?.periodMs
            ?: outTiming?.beatMs?.takeIf { it in 250.0..1_200.0 }
            ?: DefaultBeatMs

        val inGrid = inTiming?.takeIf { it.isBeatReliable }?.gridAt(rawInStart)
        val inBeatMsRaw = inGrid?.periodMs
            ?: inTiming?.beatMs?.takeIf { it in 250.0..1_200.0 }

        val speeds = resolveSpeeds(
            outBeatMs = outBeatMs,
            inBeatMsRaw = inBeatMsRaw,
            outReliable = outTiming?.isBeatReliable == true,
            inReliable = inTiming?.isBeatReliable == true,
            mode = transition.beatMatchMode,
            customSpeedRatio = transition.customSpeedRatio,
        )

        // Phase lock: song 2 shifts by at most half a beat so its kicks land on song 1's kicks.
        val phaseAlignedInStart = if (speeds.beatMatched && outGrid != null && inGrid != null && transition.customSpeedRatio == 0f) {
            val outPhase = positiveMod((outStartMs - outGrid.firstBeatMs) / outGrid.periodMs, 1.0)
            val inPeriod = speeds.inMediaPerBeat
            val inPhase = positiveMod((rawInStart - inGrid.firstBeatMs) / inPeriod, 1.0)
            var deltaBeats = inPhase - outPhase
            if (deltaBeats > 0.5) deltaBeats -= 1.0
            if (deltaBeats < -0.5) deltaBeats += 1.0
            var aligned = rawInStart - deltaBeats * inPeriod
            if (aligned < 0.0) aligned += inPeriod
            if (inDurationMs > 1_000L && aligned > inDurationMs - 500L) aligned -= inPeriod
            aligned.toLong().coerceAtLeast(0L)
        } else {
            rawInStart
        }

        val nudgedInStart = (phaseAlignedInStart + transition.beatNudgeMs).let { raw ->
            if (inDurationMs > 1_000L) raw.coerceIn(0L, (inDurationMs - 500L).coerceAtLeast(0L))
            else raw.coerceAtLeast(0L)
        }

        val exactLengthBeats = (effectiveDurationMs / outBeatMs).toFloat().coerceIn(0.5f, 128f)
        val lengthBeatsInt = exactLengthBeats.roundToInt().coerceAtLeast(1)
        val swapFrac = transition.swapFrac.coerceIn(0.1f, 0.95f)
        val exactSwapBeat = (exactLengthBeats * swapFrac)
            .coerceIn(min(0.5f, exactLengthBeats * 0.5f), exactLengthBeats)
        val swapBeatInt = exactSwapBeat.roundToInt().coerceIn(1, lengthBeatsInt)

        val inMediaPerBeat = speeds.inMediaPerBeat
        val inCueMs = (nudgedInStart + exactSwapBeat * inMediaPerBeat).toLong().coerceAtLeast(0L)

        // Up to four beats of silent pre-roll when both songs have room before beat 0.
        val maxInPreRoll = (nudgedInStart / inMediaPerBeat).toFloat()
        val maxOutPreRoll = (outStartMs / outBeatMs).toFloat()
        val preRollBeats = min(4f, min(maxInPreRoll, maxOutPreRoll)).coerceAtLeast(0f)

        return MusicMixItPlan(
            lengthBeats = lengthBeatsInt,
            swapBeat = swapBeatInt,
            exactLengthBeats = exactLengthBeats,
            exactSwapBeat = exactSwapBeat,
            outStartMs = outStartMs,
            outBeatMs = outBeatMs,
            inCueMs = inCueMs,
            inMediaPerBeat = inMediaPerBeat,
            inSpeed = speeds.inSpeed,
            outSpeed = speeds.outSpeed,
            beatMatched = speeds.beatMatched,
            inStartBeat = -preRollBeats,
            spec = MusicMixItSpec.from(transition),
        )
    }

    private fun positiveMod(value: Double, mod: Double): Double {
        val r = value % mod
        return if (r < 0.0) r + mod else r
    }

    private data class ResolvedSpeeds(
        val inMediaPerBeat: Double,
        val inSpeed: Float,
        val outSpeed: Float,
        val beatMatched: Boolean,
    )

    private fun resolveSpeeds(
        outBeatMs: Double,
        inBeatMsRaw: Double?,
        outReliable: Boolean,
        inReliable: Boolean,
        mode: MusicMixItBeatMatchMode,
        customSpeedRatio: Float,
    ): ResolvedSpeeds {
        // Explicit custom speed from the listener.
        if (customSpeedRatio in 0.80f..1.25f && abs(customSpeedRatio - 1f) > 0.002f) {
            return ResolvedSpeeds(
                inMediaPerBeat = outBeatMs * customSpeedRatio,
                inSpeed = customSpeedRatio,
                outSpeed = 1f,
                beatMatched = true,
            )
        }
        if (mode == MusicMixItBeatMatchMode.OFF || !outReliable || !inReliable || inBeatMsRaw == null) {
            return ResolvedSpeeds(outBeatMs, 1f, 1f, beatMatched = false)
        }
        val baseInBeat: Double = inBeatMsRaw

        // Fold half and double time so 85 BPM and 170 BPM match cleanly.
        var bestInBeat: Double = baseInBeat
        var bestDiff = abs(baseInBeat / outBeatMs - 1.0)
        for (factor in doubleArrayOf(0.5, 2.0)) {
            val candidate = baseInBeat * factor
            val diff = abs(candidate / outBeatMs - 1.0)
            if (diff < bestDiff) {
                bestDiff = diff
                bestInBeat = candidate
            }
        }
        val ratio = (bestInBeat / outBeatMs).toFloat()
        val maxShift = MusicMixItLimits.MaxManualSpeedShift
        val minRatio = 1f - maxShift
        val maxRatio = 1f + maxShift

        return when (mode) {
            MusicMixItBeatMatchMode.OFF -> ResolvedSpeeds(outBeatMs, 1f, 1f, false)

            MusicMixItBeatMatchMode.AUTO -> when {
                abs(ratio - 1f) < 0.003f -> ResolvedSpeeds(bestInBeat, 1f, 1f, beatMatched = true)
                // Song 2 is slightly slower: speed song 2 up during the overlap.
                ratio > 1f && ratio - 1f <= MusicMixItLimits.MaxAutoSpeedUp ->
                    ResolvedSpeeds(bestInBeat, ratio, 1f, beatMatched = true)
                // Song 1 is slightly slower: gently ramp song 1 up before the mix.
                ratio < 1f && (1f / ratio) - 1f <= MusicMixItLimits.MaxAutoSpeedUp ->
                    ResolvedSpeeds(bestInBeat, 1f, 1f / ratio, beatMatched = true)
                else -> ResolvedSpeeds(outBeatMs, 1f, 1f, beatMatched = false)
            }

            // Bring song 2 to song 1's tempo, within plus or minus 25 percent.
            MusicMixItBeatMatchMode.MATCH_OUT -> {
                if (ratio !in (minRatio - 0.03f)..(maxRatio + 0.03f)) {
                    ResolvedSpeeds(outBeatMs, 1f, 1f, beatMatched = false)
                } else {
                    val speed = if (abs(ratio - 1f) < 0.003f) 1f else ratio.coerceIn(minRatio, maxRatio)
                    ResolvedSpeeds(bestInBeat, speed, 1f, beatMatched = true)
                }
            }

            // Bring song 1 to song 2's tempo, within plus or minus 25 percent.
            MusicMixItBeatMatchMode.MATCH_IN -> {
                val outTarget = 1f / ratio
                if (outTarget !in (minRatio - 0.03f)..(maxRatio + 0.03f)) {
                    ResolvedSpeeds(outBeatMs, 1f, 1f, beatMatched = false)
                } else {
                    val speed = if (abs(outTarget - 1f) < 0.003f) 1f else outTarget.coerceIn(minRatio, maxRatio)
                    ResolvedSpeeds(bestInBeat, 1f, speed, beatMatched = true)
                }
            }
        }
    }

    /**
     * Starting draft for a pair with no saved transition. Uses the incoming song's leading silence
     * as the entry point and a window of up to [MusicMixItLimits.DefaultDurationMs] near the end of song 1.
     */
    fun defaultDraft(
        fromSongId: String,
        toSongId: String,
        outDurationMs: Long,
        inTiming: MusicMixItTrackTiming?,
    ): MusicMixItTransition {
        val safeOutDur = outDurationMs.coerceAtLeast(15_000L)
        val fallbackDur = min(
            MusicMixItLimits.DefaultDurationMs,
            (safeOutDur * 0.35f).toLong().coerceAtLeast(MusicMixItLimits.MinDurationMs),
        )
        val outStart = (safeOutDur - fallbackDur - 2_000L).coerceAtLeast(0L)
        val inStart = inTiming?.leadingSilenceEndMs?.coerceAtMost(30_000L) ?: 0L
        return MusicMixItTransition(
            fromSongId = fromSongId,
            toSongId = toSongId,
            outStartMs = outStart,
            inStartMs = inStart,
            durationMs = fallbackDur,
        )
    }

    /** Snaps [ms] to the nearest beat of the local grid when within [maxSnapMs]; otherwise returns [ms]. */
    fun snapToNearestBeat(ms: Long, timing: MusicMixItTrackTiming?, maxSnapMs: Long = 180L): Long {
        if (timing == null || !timing.isBeatReliable) return ms.coerceAtLeast(0L)
        val grid = timing.gridAt(ms) ?: return ms.coerceAtLeast(0L)
        val snapped = grid.snap(ms)
        return if (abs(snapped - ms) <= maxSnapMs) snapped.coerceAtLeast(0L) else ms.coerceAtLeast(0L)
    }

    /** Aligns both songs to the nearest beats at the positions the listener is hovering over. */
    fun autoAlignAtRegion(
        outStartMs: Long,
        inStartMs: Long,
        outTiming: MusicMixItTrackTiming?,
        inTiming: MusicMixItTrackTiming?,
    ): Pair<Long, Long> =
        snapToNearestBeat(outStartMs, outTiming) to snapToNearestBeat(inStartMs, inTiming)

    /** Rounds [durationMs] to the nearest musical beat count (1, 2, 4, 6, 8, 12, 16, 24, 32 beats). */
    fun snapDurationToBeats(durationMs: Long, timing: MusicMixItTrackTiming?): Long {
        val beatMs = timing?.beatMs?.takeIf { it in 250.0..1_200.0 } ?: DefaultBeatMs
        val rawBeats = durationMs / beatMs
        val targetBeats = MusicalBeatCounts.minByOrNull { abs(it - rawBeats) } ?: 8
        return (targetBeats * beatMs).toLong()
            .coerceIn(MusicMixItLimits.MinDurationMs, MusicMixItLimits.MaxDurationMs)
    }

    /** Describes how the two tempos relate, for the editor's tempo line. */
    fun describeTempoMatch(
        outTiming: MusicMixItTrackTiming?,
        inTiming: MusicMixItTrackTiming?,
        mode: MusicMixItBeatMatchMode,
        customSpeedRatio: Float = 0f,
    ): MusicMixItTempoSummary {
        val outBpm = outTiming?.takeIf { it.isBeatReliable }?.bpm
        val inBpm = inTiming?.takeIf { it.isBeatReliable }?.bpm
        val outBeatMs = outBpm?.let { 60_000.0 / it } ?: DefaultBeatMs
        val inBeatMs = inBpm?.let { 60_000.0 / it }
        val resolved = resolveSpeeds(
            outBeatMs = outBeatMs,
            inBeatMsRaw = inBeatMs,
            outReliable = outBpm != null,
            inReliable = inBpm != null,
            mode = mode,
            customSpeedRatio = customSpeedRatio,
        )
        val hasCustomSpeed = customSpeedRatio in 0.75f..1.30f && abs(customSpeedRatio - 1f) > 0.002f
        val direction = when {
            hasCustomSpeed -> MusicMixItTempoDirection.SONG2_TO_SONG1
            mode == MusicMixItBeatMatchMode.OFF -> MusicMixItTempoDirection.NONE
            outBpm == null || inBpm == null -> MusicMixItTempoDirection.NONE
            !resolved.beatMatched -> MusicMixItTempoDirection.GAP
            abs(resolved.inSpeed - 1f) < 0.005f && abs(resolved.outSpeed - 1f) < 0.005f -> MusicMixItTempoDirection.NATURAL_LOCK
            resolved.inSpeed != 1f -> MusicMixItTempoDirection.SONG2_TO_SONG1
            else -> MusicMixItTempoDirection.SONG1_TO_SONG2
        }
        val syncedBpm = when (direction) {
            MusicMixItTempoDirection.NATURAL_LOCK, MusicMixItTempoDirection.SONG2_TO_SONG1 -> outBpm?.toFloat()
            MusicMixItTempoDirection.SONG1_TO_SONG2 -> inBpm?.toFloat()
            else -> null
        }
        return MusicMixItTempoSummary(
            direction = direction,
            isLocked = resolved.beatMatched,
            outBpm = outBpm?.toFloat(),
            inBpm = inBpm?.toFloat(),
            inSpeed = resolved.inSpeed,
            outSpeed = resolved.outSpeed,
            syncedBpm = syncedBpm,
        )
    }

    /** Which name a transition should be listed under. */
    fun nameFor(transition: MusicMixItTransition): MusicMixItName {
        val stored = transition.presetName
        if (!stored.isNullOrBlank()) {
            return MusicMixItPreset.fromStoredName(stored)?.let { MusicMixItName.Preset(it) }
                ?: MusicMixItName.Stored(stored)
        }
        val outFx = transition.outEffect
        val inFx = transition.inEffect
        return when {
            outFx != MusicMixItEffect.CROSSFADE && outFx != MusicMixItEffect.NONE -> MusicMixItName.Effect(outFx)
            inFx != MusicMixItEffect.CROSSFADE && inFx != MusicMixItEffect.NONE -> MusicMixItName.Effect(inFx)
            transition.bassSwap -> MusicMixItName.BassSwap
            else -> MusicMixItName.CustomFade
        }
    }

    /** Window length as seconds, such as "8s" or "7.5s". */
    fun formatDuration(durationMs: Long): String {
        val sec = durationMs / 1000f
        val rounded = sec.roundToInt()
        return if (abs(sec - rounded) < 0.15f) "${rounded}s"
        else String.format(Locale.US, "%.1fs", sec)
    }
}

/**
 * Everything the Mix It editor needs from the player. Implement this on the Music player side
 * (see the report for the wiring) so the engine never depends on player internals.
 */
interface MusicMixItHost {
    /** The song the player is on, or null when nothing is loaded. */
    fun currentSong(): Song?

    /** The up-next queue, including the current song at [currentIndex]. */
    fun queue(): List<Song>

    fun currentIndex(): Int

    /** Playback position of the current song, in milliseconds. */
    fun positionMs(): Long

    /** Tempo and beat data for [song], or null when the host has no analysis for it. */
    fun timingFor(song: Song): MusicMixItTrackTiming?

    /** Appends [songs] to the end of the queue. */
    fun enqueue(songs: List<Song>)

    /** Replaces the queue with [songs] and starts playback at [startIndex]. */
    fun replaceQueue(songs: List<Song>, startIndex: Int)
}
