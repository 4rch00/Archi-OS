package com.nuvio.app.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** Sine low-frequency oscillator driven one sample at a time. */
class MixItLfo(private val sampleRate: Int) {
    private var phase = 0.0
    private var increment = 0.0

    fun reset(startPhase: Double = 0.0) {
        phase = startPhase - floor(startPhase)
    }

    fun setRateHz(hz: Float) {
        increment = (if (hz.isFinite()) hz.coerceIn(0.01f, 40f) else 0.3f).toDouble() / sampleRate
    }

    /** The value at the current phase, -1..1. */
    fun value(): Float = sin(2.0 * PI * phase).toFloat()

    /** The value at the current phase shifted by [offset] of a cycle. */
    fun valueAt(offset: Double): Float {
        val p = phase + offset
        return sin(2.0 * PI * (p - floor(p))).toFloat()
    }

    fun advance() {
        phase += increment
        if (phase >= 1.0) phase -= 1.0
    }
}

/** The shape of the tempo-synced gate: steps per beat, open for [duty] of each step. */
object MixItGateShape {
    fun isOpen(beat: Double, division: Float, duty: Float): Boolean {
        val steps = beat * division.coerceIn(0.5f, 16f)
        val frac = steps - floor(steps)
        return frac < duty.coerceIn(0.05f, 0.95f)
    }
}

/** Gain follower for the gate: a short attack and release so the chops never click. */
class MixItGate(sampleRate: Int) {
    private val attack = 1f - exp(-1f / (0.0015f * sampleRate))
    private val release = 1f - exp(-1f / (0.004f * sampleRate))
    private var level = 1f

    fun reset() {
        level = 1f
    }

    /** One sample of gate gain: 1 while [open], and down to 1 - [depth] while shut. */
    fun next(open: Boolean, depth: Float): Float {
        val target = if (open) 1f else 1f - depth.coerceIn(0f, 1f)
        level += (target - level) * (if (target > level) attack else release)
        return level
    }
}

/**
 * Bit-crusher with sample-rate reduction, one state per channel. [amount] 0 is clean; 1 is 6 bits and the
 * rate cut to an eighth.
 */
class MixItCrusher {
    private var levels = 32_768f
    private var hold = 1f
    private val counter = FloatArray(2)
    private val held = FloatArray(2)

    fun reset() {
        counter.fill(0f)
        held.fill(0f)
    }

    fun configure(amount: Float) {
        val a = if (amount.isFinite()) amount.coerceIn(0f, 1f) else 0f
        val bits = 16f - 10f * a
        levels = 2f.pow(bits - 1f)
        hold = 1f + 7f * a
    }

    fun process(channel: Int, x: Float): Float {
        val c = counter[channel] + 1f
        if (c >= hold) {
            counter[channel] = c - hold
            held[channel] = Math.round(x * levels) / levels
        } else {
            counter[channel] = c
        }
        return held[channel]
    }
}

/** Four-stage phaser: a slow sweep of allpass stages with a little feedback, right channel a quarter turn behind. */
class MixItPhaser(private val sampleRate: Int) {
    private val stages = 4
    private val apL = Array(stages) { MixItAllpass() }
    private val apR = Array(stages) { MixItAllpass() }
    private val lfo = MixItLfo(sampleRate)
    private var fbL = 0f
    private var fbR = 0f
    private var countdown = 0

    var outL = 0f
        private set
    var outR = 0f
        private set

    fun reset() {
        for (a in apL) a.reset()
        for (a in apR) a.reset()
        fbL = 0f
        fbR = 0f
        countdown = 0
        lfo.reset()
    }

    fun setRateHz(hz: Float) = lfo.setRateHz(hz)

    /** [mix] 0..1: how deep the notches go. */
    fun process(l: Float, r: Float, mix: Float) {
        if (countdown <= 0) {
            countdown = CoefficientInterval
            val fl = sweepHz(lfo.value())
            val fr = sweepHz(lfo.valueAt(0.25))
            for (a in apL) a.setCentre(sampleRate, fl)
            for (a in apR) a.setCentre(sampleRate, fr)
        }
        countdown--
        lfo.advance()
        var sl = l + fbL * Feedback
        var sr = r + fbR * Feedback
        for (a in apL) sl = a.process(sl)
        for (a in apR) sr = a.process(sr)
        fbL = sl
        fbR = sr
        val m = (mix * 1.35f).coerceIn(0f, 0.95f)
        outL = l * (1f - 0.5f * m) + sl * 0.5f * m
        outR = r * (1f - 0.5f * m) + sr * 0.5f * m
    }

    private fun sweepHz(lfoValue: Float): Float =
        MinHz * (MaxHz / MinHz).pow(0.5f + 0.5f * lfoValue)

    private companion object {
        const val CoefficientInterval = 8
        const val Feedback = 0.35f
        const val MinHz = 300f
        const val MaxHz = 3_200f
    }
}

/** Noise through a swept band-pass: the body of a riser. */
class MixItRiserNoise(private val sampleRate: Int) {
    private var seed = 0x2545F491
    private var ic1 = 0.0
    private var ic2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var a3 = 0.0
    private val k = 1.0 / Q

    init {
        setCentre(1_000f)
    }

    fun reset() {
        ic1 = 0.0
        ic2 = 0.0
        seed = 0x2545F491
    }

    fun setCentre(hz: Float) {
        val f = (if (hz.isFinite()) hz.toDouble() else 1_000.0).coerceIn(80.0, sampleRate * 0.45)
        val g = tan(PI * f / sampleRate)
        a1 = 1.0 / (1.0 + g * (g + k))
        a2 = g * a1
        a3 = g * a2
    }

    /** One sample of band-limited noise, peaking near 0.5. */
    fun next(): Float {
        var s = seed
        s = s xor (s shl 13)
        s = s xor (s ushr 17)
        s = s xor (s shl 5)
        seed = s
        val white = s / 2_147_483_648.0
        val v3 = white - ic2
        val v1 = a1 * ic1 + a2 * v3
        val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = 2.0 * v1 - ic1
        ic2 = 2.0 * v2 - ic2
        return (k * v1).toFloat()
    }

    private companion object {
        const val Q = 0.9
    }
}

/** Where a source orbiting the listener sits: a pan, and how far behind them it has swung. */
class MixItOrbitPosition {
    var pan = 0f
        private set
    /** 0 in front, 1 directly behind. */
    var behind = 0f
        private set

    /** [beat] is the transition beat; one full circle takes [orbitBeats]; [amount] scales how wide it swings. */
    fun update(beat: Double, orbitBeats: Float, amount: Float) {
        val cycle = beat / orbitBeats.coerceAtLeast(1f)
        val angle = 2.0 * PI * (cycle - floor(cycle))
        pan = (sin(angle) * amount * 0.9).toFloat()
        behind = (((1.0 - cos(angle)) * 0.5) * amount).toFloat()
    }
}

/** Equal-power-style balance: the far channel is pulled down, the near one is left alone. */
object MixItBalance {
    fun left(pan: Float): Float = if (pan > 0f) cos(pan.coerceAtMost(1f) * (PI / 2.0).toFloat()) else 1f
    fun right(pan: Float): Float = if (pan < 0f) cos((-pan).coerceAtMost(1f) * (PI / 2.0).toFloat()) else 1f
}

/** A small tool the rack uses to decide whether a filter's cut-off is far enough from open to matter. */
object MixItFilterMath {
    /** 1 below [lo], 0 above [hi], linear in between. */
    fun closedWeight(hz: Float, lo: Float, hi: Float): Float =
        if (!hz.isFinite() || hz >= hi) 0f else if (hz <= lo) 1f else (hi - hz) / (hi - lo)

    /** 0 below [lo], 1 above [hi], linear in between. */
    fun openWeight(hz: Float, lo: Float, hi: Float): Float =
        if (!hz.isFinite() || hz <= lo) 0f else if (hz >= hi) 1f else (hz - lo) / (hi - lo)

    fun differs(a: Float, b: Float): Boolean = abs(a - b) > abs(b) * 0.004f + 0.01f
}
