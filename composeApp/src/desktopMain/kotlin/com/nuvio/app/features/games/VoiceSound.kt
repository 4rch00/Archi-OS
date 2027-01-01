package com.nuvio.app.features.games

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.tanh

/** Changes a spoken line: higher or lower, faster or slower, and its colour. Numbers only, nothing is installed for it. */
internal object VoiceSound {
    fun change(sound: FloatArray, rate: Int, pitch: Float, pace: Float, color: VoiceColor): FloatArray {
        if (sound.size < rate / 10) return sound
        // First longer or shorter at the same height, then played faster or slower, which moves the height.
        val long = stretch(sound, rate, pitch / pace)
        val moved = resample(long, rate, pitch, if (color == VoiceColor.WOBBLE) 0.055f else 0f)
        val out = when (color) {
            VoiceColor.SHOUT -> FloatArray(moved.size) { tanh(moved[it] * 4.5f) * 0.75f }
            VoiceColor.RADIO -> radio(moved, rate)
            VoiceColor.HALL -> hall(moved, rate)
            VoiceColor.ROBOT -> robot(moved, rate)
            else -> moved
        }
        val top = out.maxOf { abs(it) }
        return if (top > 0.02f) FloatArray(out.size) { out[it] * (0.92f / top) } else out
    }

    /** Lays short pieces over each other, each where it fits the one before best. */
    private fun stretch(x: FloatArray, rate: Int, by: Float): FloatArray {
        if (abs(by - 1f) < 0.01f) return x
        val piece = rate * 40 / 1000 / 2 * 2
        val half = piece / 2
        val reach = rate * 9 / 1000
        val window = FloatArray(piece) { (0.5 - 0.5 * kotlin.math.cos(2 * PI * it / piece)).toFloat() }
        val out = FloatArray((x.size * by).toInt() + piece)
        var to = 0
        var last = 0
        while (to + piece < out.size) {
            val want = (to / by).toInt()
            if (want + piece + reach >= x.size) break
            var best = want
            if (to > 0) {
                var score = -Float.MAX_VALUE
                val goal = last + half
                for (at in maxOf(0, want - reach)..want + reach step 2) {
                    var sum = 0f
                    var i = 0
                    while (i < half && goal + i < x.size) { sum += x[goal + i] * x[at + i]; i += 4 }
                    if (sum > score) { score = sum; best = at }
                }
            }
            for (i in 0 until piece) out[to + i] += x[best + i] * window[i]
            last = best
            to += half
        }
        return out.copyOf(to + half)
    }

    private fun resample(x: FloatArray, rate: Int, by: Float, sway: Float): FloatArray {
        val out = FloatArray((x.size / (by * (1f - sway))).toInt() + 1)
        var at = 0.0
        var n = 0
        while (at < x.size - 1 && n < out.size) {
            val i = at.toInt()
            val part = (at - i).toFloat()
            out[n] = x[i] * (1f - part) + x[i + 1] * part
            val t = n.toDouble() / rate
            at += by * (1.0 + sway * (sin(2 * PI * 0.9 * t) * 0.7 + sin(2 * PI * 2.3 * t) * 0.3))
            n++
        }
        return out.copyOf(n)
    }

    /** A commentator's microphone: no depth, no sparkle, and a little too loud. */
    private fun radio(x: FloatArray, rate: Int): FloatArray {
        val high = (1 - kotlin.math.exp(-2 * PI * 380 / rate)).toFloat()
        val low = (1 - kotlin.math.exp(-2 * PI * 3_200 / rate)).toFloat()
        var a = 0f
        var b = 0f
        return FloatArray(x.size) {
            a += high * (x[it] - a)
            b += low * (x[it] - a - b)
            tanh(b * 3.2f) * 0.8f
        }
    }

    private fun hall(x: FloatArray, rate: Int): FloatArray {
        val out = x.copyOf(x.size + rate)
        for ((ms, part) in listOf(97 to 0.34f, 151 to 0.27f, 223 to 0.2f)) {
            val back = rate * ms / 1000
            for (i in back until out.size) out[i] += out[i - back] * part * 0.72f
        }
        return out
    }

    private fun robot(x: FloatArray, rate: Int): FloatArray {
        val back = rate / 110
        val out = FloatArray(x.size)
        for (i in x.indices) out[i] = x[i] * (0.45f + 0.55f * sin(2 * PI * 62 * i / rate).toFloat()) + if (i >= back) out[i - back] * 0.55f else 0f
        return out
    }
}
