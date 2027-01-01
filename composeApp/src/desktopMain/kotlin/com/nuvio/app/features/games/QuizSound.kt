package com.nuvio.app.features.games

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The show's sounds, made from plain tones, so there are no recordings to license. */
internal enum class QuizSound(vararg val notes: Note) {
    JOIN(Note(660.0, 0, 110), Note(990.0, 90, 180)),
    READY(Note(196.0, 0, 260, 0.9), Note(294.0, 180, 260, 0.9), Note(392.0, 360, 620, 1.0)),
    LOCK(Note(1318.0, 0, 90, 0.45)),
    TICK(Note(880.0, 0, 60, 0.5)),
    RIGHT(Note(523.0, 0, 200), Note(659.0, 110, 200), Note(784.0, 220, 220), Note(1047.0, 330, 520)),
    FANFARE(
        Note(392.0, 0, 180), Note(523.0, 170, 180), Note(659.0, 340, 180), Note(784.0, 510, 420), Note(659.0, 860, 180), Note(784.0, 1030, 900),
        Note(1047.0, 1030, 1200), Note(523.0, 1030, 1200),
    ),
    /** The bomb flies on. */
    PASS(Note(330.0, 0, 80, 0.6), Note(440.0, 60, 110, 0.6)),
    BOOM(Note(58.0, 0, 1_500, 1.0), Note(41.0, 40, 1_700, 1.0), Note(87.0, 0, 500, 0.6)),
    /** A heavy door. */
    DOOR(Note(98.0, 0, 420, 0.9), Note(147.0, 260, 700, 0.7), Note(185.0, 260, 700, 0.5)),
    AWAKE(Note(110.0, 0, 1_500, 0.9), Note(116.5, 0, 1_500, 0.9), Note(155.6, 180, 1_300, 0.7), Note(220.0, 360, 1_200, 0.5)),
    /** The whole studio claps. */
    APPLAUSE(Note(1.0, 0, 3_200, 0.0)),
    /** Nobody knew it: a trombone that is sorry for everybody. */
    SAD(Note(311.0, 0, 380, 0.9), Note(293.7, 400, 380, 0.9), Note(277.2, 800, 380, 0.9), Note(261.6, 1_200, 1_300, 1.0)),
    /** Before something big. */
    DRUMROLL(Note(1.0, 0, 2_400, 0.0)),
    WHOOSH(Note(1.0, 0, 650, 0.0));

    class Note(val hz: Double, val startMs: Int, val lengthMs: Int, val volume: Double = 0.7)

    /** Mono, 16 bit. */
    val samples: ShortArray by lazy {
        val out = DoubleArray(RATE * (notes.maxOf { it.startMs + it.lengthMs } + 60) / 1000)
        notes.forEach { note ->
            val from = RATE * note.startMs / 1000
            val count = RATE * note.lengthMs / 1000
            for (i in 0 until count) {
                val t = i / RATE.toDouble()
                val fade = minOf(1.0, i / 200.0) * exp(-3.2 * i / count)
                val wave = sin(2 * PI * note.hz * t) + 0.35 * sin(4 * PI * note.hz * t) + 0.15 * sin(6 * PI * note.hz * t)
                out[from + i] += wave * fade * note.volume
            }
        }
        if (this == BOOM) {
            val noise = kotlin.random.Random(3)
            var dull = 0.0
            for (i in out.indices) {
                dull += (noise.nextDouble() * 2 - 1 - dull) * 0.16
                out[i] += 3.2 * dull * exp(-4.5 * i / out.size)
            }
        }
        if (this == APPLAUSE) {
            val noise = kotlin.random.Random(11)
            val whole = out.size.toDouble()
            // Hundreds of single claps, dense at first and thinner towards the end.
            repeat(900) {
                val at = (noise.nextDouble() * noise.nextDouble().let { n -> 0.35 + 0.65 * n } * whole * 0.96).toInt()
                val length = RATE / 90
                val loud = 0.3 + 0.7 * noise.nextDouble()
                val ring = 900 + 1_500 * noise.nextDouble()
                for (i in 0 until minOf(length, out.size - at)) out[at + i] += loud * (noise.nextDouble() * 2 - 1) * sin(2 * PI * ring * i / RATE) * exp(-6.0 * i / length)
            }
            for (i in out.indices) out[i] *= minOf(1.0, i / (RATE * 0.12)) * minOf(1.0, (whole - i) / (RATE * 1.6))
        }
        if (this == DRUMROLL) {
            val noise = kotlin.random.Random(5)
            var at = 0
            while (at < out.size - RATE / 8) {
                val done = at.toDouble() / out.size
                for (i in 0 until RATE / 14) out[at + i] += (0.25 + 0.75 * done) * ((noise.nextDouble() * 2 - 1) * 0.5 + sin(2 * PI * 170 * i / RATE)) * exp(-9.0 * i / (RATE / 14))
                at += RATE / 24
            }
        }
        if (this == WHOOSH) {
            val noise = kotlin.random.Random(9)
            var low = 0.0
            for (i in out.indices) {
                val t = i.toDouble() / out.size
                low += (noise.nextDouble() * 2 - 1 - low) * (0.03 + 0.35 * sin(PI * t))
                out[i] += low * sin(PI * t)
            }
        }
        if (this == SAD) for (i in out.indices) out[i] *= 1 + 0.25 * sin(2 * PI * 5.5 * i / RATE)
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1.0)
        ShortArray(out.size) { (out[it] / peak * 0.42 * Short.MAX_VALUE).toInt().toShort() }
    }

    companion object {
        const val RATE = 44_100
    }
}
