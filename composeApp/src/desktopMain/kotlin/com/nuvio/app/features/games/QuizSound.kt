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

/** Background music, played as a loop. Composed here for Archi OS, so nobody else's rights are touched. */
internal enum class QuizMusic(private val bpm: Int, private val chords: List<List<Int>>, private val drums: Boolean, private val lead: List<Int>) {
    LOBBY(100, listOf(listOf(48, 64, 67, 71), listOf(45, 60, 64, 67), listOf(53, 60, 65, 69), listOf(55, 59, 62, 67)), true, listOf(0, 2, 1, 3, 2, 1, 3, 2)),
    THINK(92, listOf(listOf(45, 57, 60, 64), listOf(45, 57, 60, 65), listOf(43, 55, 59, 62), listOf(40, 56, 59, 64)), false, listOf(1, 2, 3, 2, 1, 2, 3, 2)),
    HURRY(138, listOf(listOf(45, 57, 60, 64), listOf(45, 57, 60, 65), listOf(43, 55, 59, 62), listOf(40, 56, 59, 64)), true, listOf(1, 3, 2, 3, 1, 3, 2, 3));

    /** Mono, 16 bit, one bar per chord. The last tones ring on into the beginning, so the loop has no seam. */
    val samples: ShortArray by lazy {
        val step = QuizSound.RATE * 60 / bpm / 2
        val out = DoubleArray(step * 8 * chords.size)
        fun tone(at: Int, midi: Int, length: Int, volume: Double, soft: Boolean) {
            val hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
            for (i in 0 until length) {
                val t = i / QuizSound.RATE.toDouble()
                val fade = minOf(1.0, i / 300.0) * exp(-(if (soft) 2.2 else 4.0) * i / length) * minOf(1.0, (length - i) / 400.0)
                out[(at + i) % out.size] += volume * fade * (sin(2 * PI * hz * t) + (if (soft) 0.25 else 0.5) * sin(4 * PI * hz * t))
            }
        }
        val noise = kotlin.random.Random(7)
        fun hit(at: Int, length: Int, volume: Double) {
            var before = 0.0
            for (i in 0 until length) {
                // Only the bright part of the noise, like brushes on a cymbal.
                val raw = noise.nextDouble() * 2 - 1
                out[(at + i) % out.size] += volume * (raw - before) * exp(-6.0 * i / length)
                before = raw
            }
        }
        chords.forEachIndexed { bar, chord ->
            for (n in 0 until 8) {
                val at = (bar * 8 + n) * step
                if (n % 2 == 0) tone(at, chord[0] - if (n == 6) 5 else 0, (step * 1.7).toInt(), 0.55, soft = true)
                tone(at, chord[lead[n]] + 12, step * 2, 0.20, soft = false)
                if (drums) hit(at, step / 3, if (n % 2 == 1) 0.10 else 0.05)
                if (drums && n % 4 == 0) tone(at, 31, step, 0.7, soft = true)
            }
            for (tone in chord.drop(1)) tone(bar * 8 * step, tone, step * 8, 0.13, soft = true)
        }
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.01)
        // Well below the show's own sounds and people talking.
        ShortArray(out.size) { (out[it] / peak * 0.20 * Short.MAX_VALUE).toInt().toShort() }
    }
}
