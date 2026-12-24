package com.nuvio.app.music

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/*
 * Pure building blocks for the Mix It audio effects. Nothing here touches Android or Media3, never allocates
 * after construction, and keeps its own per-channel state, so every class can be tested on the JVM.
 */

/**
 * One second-order filter section, direct form II transposed with double precision state so low cut-offs
 * stay clean. Coefficients follow the usual audio-EQ cookbook shapes.
 */
class MixItBiquad {
    var b0 = 1.0
    var b1 = 0.0
    var b2 = 0.0
    var a1 = 0.0
    var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun process(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1
        z1 = b1 * xd - a1 * y + z2
        z2 = b2 * xd - a2 * y
        return y.toFloat()
    }

    fun setPassThrough() {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
    }

    fun setLowPass(sampleRate: Int, hz: Float, q: Float) {
        val w0 = omega(sampleRate, hz)
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * safeQ(q))
        val a0 = 1.0 + alpha
        b0 = (1.0 - c) / 2.0 / a0
        b1 = (1.0 - c) / a0
        b2 = b0
        a1 = -2.0 * c / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighPass(sampleRate: Int, hz: Float, q: Float) {
        val w0 = omega(sampleRate, hz)
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * safeQ(q))
        val a0 = 1.0 + alpha
        b0 = (1.0 + c) / 2.0 / a0
        b1 = -(1.0 + c) / a0
        b2 = b0
        a1 = -2.0 * c / a0
        a2 = (1.0 - alpha) / a0
    }

    /** Band-pass with 0 dB gain at the centre frequency. */
    fun setBandPass(sampleRate: Int, hz: Float, q: Float) {
        val w0 = omega(sampleRate, hz)
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * safeQ(q))
        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = -2.0 * c / a0
        a2 = (1.0 - alpha) / a0
    }

    /** Copies the coefficients of [other] (the state stays this section's own). */
    fun copyCoefficientsFrom(other: MixItBiquad) {
        b0 = other.b0; b1 = other.b1; b2 = other.b2; a1 = other.a1; a2 = other.a2
    }

    private fun safeQ(q: Float): Double = (if (q.isFinite()) q else 0.707f).coerceIn(0.1f, 4f).toDouble()

    private fun omega(sampleRate: Int, hz: Float): Double {
        val limit = sampleRate * 0.46
        val f = (if (hz.isFinite()) hz.toDouble() else 1_000.0).coerceIn(8.0, limit)
        return 2.0 * PI * f / sampleRate
    }
}

/** First-order allpass, the stage a phaser stacks up. */
class MixItAllpass {
    private var a = 0.0
    private var z = 0.0

    fun reset() {
        z = 0.0
    }

    /** Sets the frequency where the phase has turned a quarter of the way round. */
    fun setCentre(sampleRate: Int, hz: Float) {
        val limit = sampleRate * 0.45
        val t = tan(PI * hz.toDouble().coerceIn(20.0, limit) / sampleRate)
        a = (t - 1.0) / (t + 1.0)
    }

    fun process(x: Float): Float {
        val xd = x.toDouble()
        val y = a * xd + z
        z = xd - a * y
        return y.toFloat()
    }
}

/** A value that glides to its target in a fixed number of frames, without allocating. */
class MixItRamp(initial: Float = 0f) {
    var value = initial
        private set
    private var target = initial
    private var step = 0f
    private var remaining = 0

    /** Moves toward [newTarget] over [frames]; zero or less jumps there at once. */
    fun set(newTarget: Float, frames: Int) {
        target = newTarget
        if (frames <= 0) {
            value = newTarget
            step = 0f
            remaining = 0
        } else {
            step = (newTarget - value) / frames
            remaining = frames
        }
    }

    fun snap(v: Float) {
        value = v
        target = v
        step = 0f
        remaining = 0
    }

    fun next(): Float {
        if (remaining > 0) {
            remaining--
            value = if (remaining == 0) target else value + step
        }
        return value
    }
}
