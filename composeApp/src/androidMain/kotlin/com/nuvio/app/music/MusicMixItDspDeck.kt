package com.nuvio.app.music

import kotlin.math.floor
import kotlin.math.pow

/** Playback-rate curves of the two turntable moves, over 0..1 through the move. */
object MixItDeckCurves {
    /** Rate 1 is normal, negative runs backwards. Pulled back hard in the first tenth, then slowing to a halt. */
    fun spinBackRate(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.1f) {
            val u = x / 0.1f
            1f + (-2.6f - 1f) * (u * u * (3f - 2f * u))
        } else {
            val u = (x - 0.1f) / 0.9f
            -2.6f * (1f - u).pow(1.4f)
        }
    }

    /** Slows from normal speed to a stop, pitch falling with it. */
    fun tapeStopRate(t: Float): Float = (1f - t.coerceIn(0f, 1f)).pow(1.7f)
}

/**
 * A capture ring of the last few seconds with two ways to read it back: [spin] reads at a changing rate
 * (backwards and tape-stop moves), [loopStep] repeats the last stretch (loop roll). Always stereo inside.
 */
class MixItDeck(capacityFrames: Int) {
    private val cap = capacityFrames.coerceAtLeast(4_096)
    private val ring = FloatArray(cap * 2)
    private var written = 0L

    // spin and tape stop
    private var pos = 0.0

    // loop
    private var loopEnd = 0L
    private var loopLen = 0
    private var loopPos = 0L
    private var xfadeLeft = 0
    private var holdL = 0f
    private var holdR = 0f

    var outL = 0f
        private set
    var outR = 0f
        private set

    fun reset() {
        ring.fill(0f)
        written = 0L
        pos = 0.0
        loopLen = 0
        xfadeLeft = 0
        outL = 0f
        outR = 0f
    }

    /** Records the live frame. Call once per frame, before any read. */
    fun write(l: Float, r: Float) {
        val i = slot(written) * 2
        ring[i] = l
        ring[i + 1] = r
        written++
    }

    /** Starts a spin or stop from the live frame: the first read matches what was just written. */
    fun engageSpin() {
        pos = (written - 1).toDouble()
    }

    /** Moves the read position by [rate] frames and reads there into [outL] and [outR]. */
    fun spin(rate: Float) {
        val oldest = (written - cap + 8).coerceAtLeast(0L).toDouble()
        val newest = (written - 1).coerceAtLeast(0L).toDouble()
        var p = pos + (if (rate.isFinite()) rate else 0f)
        if (p > newest) p = newest
        if (p < oldest) p = oldest
        pos = p
        val i0 = floor(p).toLong()
        val f = (p - i0).toFloat()
        val i1 = if (i0 + 1 <= written - 1) i0 + 1 else i0
        val a = slot(i0) * 2
        val b = slot(i1) * 2
        var l = ring[a] + (ring[b] - ring[a]) * f
        var r = ring[a + 1] + (ring[b + 1] - ring[a + 1]) * f
        // running into the oldest audio means the ring is spent: fade out instead of buzzing
        val room = ((p - oldest) / 2_048.0).toFloat().coerceIn(0f, 1f)
        l *= room
        r *= room
        outL = l
        outR = r
    }

    /** Starts repeating the last [lengthFrames] frames recorded. */
    fun startLoop(lengthFrames: Int) {
        loopLen = lengthFrames.coerceIn(MinLoop, cap / 2)
        loopEnd = written
        loopPos = loopEnd - loopLen
        holdL = outL
        holdR = outR
        xfadeLeft = LoopFade
    }

    /** Reads the next frame of the loop into [outL] and [outR]. */
    fun loopStep() {
        if (loopLen <= 0) return
        val start = loopEnd - loopLen
        var i = slot(loopPos) * 2
        var l = ring[i]
        var r = ring[i + 1]
        val intoEnd = (loopEnd - loopPos).toInt()
        if (intoEnd <= SeamFade) {
            // approaching the seam, fold in the audio that sat just before the loop start
            val t = 1f - intoEnd / SeamFade.toFloat()
            i = slot(loopPos - loopLen) * 2
            l += (ring[i] - l) * t
            r += (ring[i + 1] - r) * t
        }
        loopPos++
        if (loopPos >= loopEnd) loopPos = start
        if (xfadeLeft > 0) {
            val t = 1f - xfadeLeft / LoopFade.toFloat()
            l = holdL + (l - holdL) * t
            r = holdR + (r - holdR) * t
            xfadeLeft--
        }
        outL = l
        outR = r
    }

    private fun slot(index: Long): Int = Math.floorMod(index, cap.toLong()).toInt()

    private companion object {
        const val MinLoop = 256
        const val SeamFade = 64
        const val LoopFade = 64
    }
}
