package com.nuvio.app.music

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/** Circular delay line with a fractional (linearly interpolated) read. */
class MixItDelayLine(capacity: Int) {
    private val size = capacity.coerceAtLeast(8)
    private val buf = FloatArray(size)
    private var write = 0

    /** The longest delay [tap] can return, in frames. */
    val maxDelay: Float get() = (size - 2).toFloat()

    fun clear() {
        buf.fill(0f)
        write = 0
    }

    fun push(x: Float) {
        buf[write] = x
        write++
        if (write == size) write = 0
    }

    /** The sample pushed [delay] pushes ago, where 1 is the most recent one. */
    fun tap(delay: Float): Float {
        val d = if (delay.isFinite()) delay.coerceIn(1f, maxDelay) else 1f
        val i = d.toInt()
        val f = d - i
        var ia = write - i
        if (ia < 0) ia += size
        var ib = ia - 1
        if (ib < 0) ib += size
        val a = buf[ia]
        val b = buf[ib]
        return a + (b - a) * f
    }
}

/**
 * Tempo-synced feedback echo with a tone filter in the loop and an optional ping-pong between the two
 * channels. [process] takes the already scaled send and leaves the repeats in [outL] and [outR].
 */
class MixItEcho(private val sampleRate: Int, maxDelayFrames: Int) {
    private val left = MixItDelayLine(maxDelayFrames + 4)
    private val right = MixItDelayLine(maxDelayFrames + 4)
    private var delay = 1f
    private var targetDelay = 1f
    private var toneCoef = 0.4f
    private var lpL = 0f
    private var lpR = 0f

    var feedback = 0.45f
    var pingPong = false
    var outL = 0f
        private set
    var outR = 0f
        private set

    fun reset() {
        left.clear()
        right.clear()
        lpL = 0f
        lpR = 0f
        outL = 0f
        outR = 0f
    }

    /** Sets the repeat time. A running echo glides to it so a change never clicks. */
    fun setDelayFrames(frames: Float, immediate: Boolean = false) {
        val f = if (frames.isFinite()) frames.coerceIn(8f, left.maxDelay) else 8f
        targetDelay = f
        if (immediate) delay = f
    }

    /** 0 dark repeats, 1 bright ones. */
    fun setTone(tone: Float) {
        val t = if (tone.isFinite()) tone.coerceIn(0f, 1f) else 0.5f
        val hz = 1_200f + 7_800f * t
        toneCoef = 1f - exp(-2f * PI.toFloat() * hz / sampleRate)
    }

    /** Test hook: the one-pole coefficient of the loop filter, 1 meaning no filtering. */
    fun setToneCoefficient(coefficient: Float) {
        toneCoef = coefficient.coerceIn(0.001f, 1f)
    }

    fun process(inL: Float, inR: Float) {
        delay += (targetDelay - delay) * DelayGlide
        val dl = left.tap(delay)
        val dr = right.tap(delay)
        lpL += toneCoef * (dl - lpL)
        lpR += toneCoef * (dr - lpR)
        val fb = feedback
        if (pingPong) {
            left.push((inL + inR) * 0.5f + fb * lpR + Tiny)
            right.push(fb * lpL + Tiny)
        } else {
            left.push(inL + fb * lpL + Tiny)
            right.push(inR + fb * lpR + Tiny)
        }
        outL = lpL
        outR = lpR
    }

    private companion object {
        const val DelayGlide = 0.0008f
        // keeps a dying tail out of the denormal range
        const val Tiny = 1e-20f
    }
}

/**
 * A small Schroeder/Freeverb room: eight damped combs and four allpasses per side, tuned for 44.1 kHz and
 * scaled to the sample rate. Mono in, stereo out; [outL] and [outR] hold the wet signal after [process].
 */
class MixItReverb(private val sampleRate: Int) {
    private val combs = 8
    private val allpasses = 4
    private val combBuf: Array<FloatArray>
    private val combIdx = IntArray(combs * 2)
    private val combFilt = FloatArray(combs * 2)
    private val apBuf: Array<FloatArray>
    private val apIdx = IntArray(allpasses * 2)

    private var feedback = 0.9f
    private var damp = 0.25f
    private var inputGain = 0.1f

    var outL = 0f
        private set
    var outR = 0f
        private set

    init {
        val scale = sampleRate / 44_100.0
        combBuf = Array(combs * 2) { i ->
            val side = if (i < combs) 0 else StereoSpread
            FloatArray(((CombTuning[i % combs] + side) * scale).toInt().coerceAtLeast(16))
        }
        apBuf = Array(allpasses * 2) { i ->
            val side = if (i < allpasses) 0 else StereoSpread
            FloatArray(((AllpassTuning[i % allpasses] + side) * scale).toInt().coerceAtLeast(8))
        }
        setRoom(0.84f, 0f)
    }

    fun reset() {
        for (b in combBuf) b.fill(0f)
        for (b in apBuf) b.fill(0f)
        combIdx.fill(0)
        apIdx.fill(0)
        combFilt.fill(0f)
        outL = 0f
        outR = 0f
    }

    /** [size] 0..1 is the room, [freeze] 0..1 holds the tail (1 never dies, and stops taking new sound in). */
    fun setRoom(size: Float, freeze: Float) {
        val s = if (size.isFinite()) size.coerceIn(0f, 1f) else 0.8f
        val fz = if (freeze.isFinite()) freeze.coerceIn(0f, 1f) else 0f
        val base = 0.60f + 0.35f * s
        feedback = base + (0.9965f - base) * fz
        damp = 0.25f * (1f - fz)
        inputGain = 0.25f * sqrt((1f - base * base).coerceAtLeast(0.01f)) * (1f - fz)
    }

    fun process(x: Float) {
        val input = x * inputGain
        var sumL = 0f
        var sumR = 0f
        for (i in 0 until combs) {
            sumL += comb(i, input)
            sumR += comb(i + combs, input)
        }
        for (j in 0 until allpasses) {
            sumL = allpass(j, sumL)
            sumR = allpass(j + allpasses, sumR)
        }
        outL = sumL
        outR = sumR
    }

    private fun comb(i: Int, input: Float): Float {
        val buf = combBuf[i]
        var idx = combIdx[i]
        val out = buf[idx]
        val filt = out * (1f - damp) + combFilt[i] * damp + Tiny
        combFilt[i] = filt
        buf[idx] = input + filt * feedback
        idx++
        if (idx >= buf.size) idx = 0
        combIdx[i] = idx
        return out
    }

    private fun allpass(i: Int, input: Float): Float {
        val buf = apBuf[i]
        var idx = apIdx[i]
        val held = buf[idx]
        val out = held - input
        buf[idx] = input + held * 0.5f + Tiny
        idx++
        if (idx >= buf.size) idx = 0
        apIdx[i] = idx
        return out
    }

    private companion object {
        val CombTuning = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val AllpassTuning = intArrayOf(556, 441, 341, 225)
        const val StereoSpread = 23
        const val Tiny = 1e-20f
    }
}
