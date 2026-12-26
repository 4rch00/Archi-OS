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
    );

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
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1.0)
        ShortArray(out.size) { (out[it] / peak * 0.42 * Short.MAX_VALUE).toInt().toShort() }
    }

    companion object {
        const val RATE = 44_100
    }
}
