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
    AWAKE(Note(110.0, 0, 1_500, 0.9), Note(116.5, 0, 1_500, 0.9), Note(155.6, 180, 1_300, 0.7), Note(220.0, 360, 1_200, 0.5));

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
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1.0)
        ShortArray(out.size) { (out[it] / peak * 0.42 * Short.MAX_VALUE).toInt().toShort() }
    }

    companion object {
        const val RATE = 44_100
    }
}

/**
 * Background music, played as a loop: strings, bass, brass and kettledrums, like in a big evening show.
 * Composed here for Archi OS, so nobody else's rights are touched.
 */
internal enum class QuizMusic(private val bpm: Int, private val bars: List<List<Int>>) {
    /** A walking bass and short brass chords while people come in. */
    LOBBY(112, listOf(listOf(36, 55, 60, 64, 69), listOf(33, 55, 60, 64, 67), listOf(38, 53, 57, 60, 65), listOf(31, 53, 59, 62, 65), listOf(40, 55, 59, 62, 67), listOf(33, 55, 61, 64, 67), listOf(38, 53, 57, 60, 65), listOf(31, 53, 57, 59, 65))),
    /** Quiet tension: low strings over one steady tone. */
    THINK(92, listOf(listOf(33, 57, 60, 64), listOf(33, 57, 60, 65), listOf(33, 56, 59, 62), listOf(33, 57, 60, 64))),
    HURRY(126, listOf(listOf(33, 57, 60, 64), listOf(33, 57, 60, 65), listOf(33, 56, 59, 62), listOf(33, 57, 60, 64))),
    /** The bomb: a clock, and a bass that creeps upwards. */
    FUSE(138, listOf(listOf(33, 57, 60, 63), listOf(34, 58, 61, 64), listOf(35, 59, 62, 65), listOf(36, 60, 63, 66))),
    /** The castle: an organ, slow and dark. */
    CASTLE(66, listOf(listOf(26, 50, 57, 62, 65), listOf(34, 50, 58, 62, 65), listOf(31, 50, 55, 58, 62), listOf(33, 49, 57, 61, 64)));

    /** Mono, 16 bit. The last tones ring on into the beginning, so the loop has no seam. */
    val samples: ShortArray by lazy {
        val beat = QuizSound.RATE * 60 / bpm
        val out = DoubleArray(beat * 4 * bars.size)
        val noise = kotlin.random.Random(7)

        /** [parts]: how loud the overtones are; [attack]: how long the tone takes to come, in samples; [hold]: 0 dies away, 1 stays. */
        fun tone(at: Int, midi: Int, length: Int, volume: Double, parts: DoubleArray, attack: Int, hold: Double) {
            val hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
            for (i in 0 until length) {
                val come = minOf(1.0, i / attack.toDouble())
                val go = minOf(1.0, (length - i) / (QuizSound.RATE * 0.06))
                val body = hold + (1 - hold) * exp(-4.0 * i / length)
                val angle = 2 * PI * hz * i / QuizSound.RATE
                var wave = 0.0
                for (n in parts.indices) if (hz * (n + 1) < 7_000) wave += parts[n] * sin(angle * (n + 1))
                out[(at + i) % out.size] += volume * come * go * body * wave
            }
        }

        /** Two players that are never quite in tune with each other: that makes it sound like many. */
        fun strings(at: Int, midi: Int, length: Int, volume: Double) {
            val hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
            for (i in 0 until length) {
                val edge = minOf(1.0, i / (QuizSound.RATE * 0.35), (length - i) / (QuizSound.RATE * 0.35))
                val t = i / QuizSound.RATE.toDouble()
                var wave = 0.0
                for (off in doubleArrayOf(0.9975, 1.0025)) for (n in 1..5) wave += sin(2 * PI * hz * off * n * t) / (n * n)
                out[(at + i) % out.size] += volume * edge * wave
            }
        }

        fun tick(at: Int, volume: Double) {
            var before = 0.0
            val length = QuizSound.RATE / 40
            for (i in 0 until length) {
                val raw = noise.nextDouble() * 2 - 1
                out[(at + i) % out.size] += volume * (raw - before) * exp(-7.0 * i / length)
                before = raw
            }
        }

        /** Its pitch falls a little after the stroke. */
        fun kettledrum(at: Int, volume: Double) {
            var angle = 0.0
            val length = QuizSound.RATE * 7 / 10
            for (i in 0 until length) {
                angle += 2 * PI * (62 + 26 * exp(-40.0 * i / length)) / QuizSound.RATE
                out[(at + i) % out.size] += volume * minOf(1.0, i / 90.0) * exp(-5.0 * i / length) * sin(angle)
            }
        }

        val bass = doubleArrayOf(1.0, 0.55, 0.28, 0.12, 0.06)
        val brass = doubleArrayOf(0.8, 1.0, 0.75, 0.5, 0.3, 0.18, 0.1)
        val organ = doubleArrayOf(1.0, 0.7, 0.35, 0.4, 0.0, 0.18, 0.0, 0.14)
        bars.forEachIndexed { bar, chord ->
            val start = bar * 4 * beat
            val root = chord[0]
            val upper = chord.drop(1)
            when (this) {
                LOBBY -> {
                    val next = bars[(bar + 1) % bars.size][0]
                    listOf(root, root + 7, root + 12, next + if (next > root) -1 else 1).forEachIndexed { n, midi -> tone(start + n * beat, midi, beat, 0.50, bass, 260, 0.25) }
                    upper.forEach { strings(start, it, 4 * beat, 0.045) }
                    // Short chords after the first and before the last beat.
                    val hits = if (bar % 2 == 0) listOf(1.5) else listOf(0.0, 2.5)
                    hits.forEach { at -> upper.forEach { tone(start + (at * beat).toInt(), it, beat * 2 / 5, 0.075, brass, 500, 0.35) } }
                    for (n in 0 until 4) tick(start + n * beat, if (n % 2 == 1) 0.10 else 0.045)
                    if (bar % 4 == 0) kettledrum(start, 0.55)
                }
                THINK, HURRY -> {
                    val fast = this == HURRY
                    for (n in 0 until 8) tone(start + n * beat / 2, root + if (fast && n % 2 == 1) 12 else 0, beat / 2, if (n % 4 == 0) 0.46 else 0.32, bass, 220, 0.1)
                    upper.forEach { strings(start, it, 4 * beat, 0.075) }
                    kettledrum(start, 0.6)
                    if (fast) kettledrum(start + 2 * beat, 0.5)
                    for (n in 0 until 4) tick(start + n * beat, if (fast) 0.11 else 0.04)
                    if (fast && bar % 2 == 1) upper.forEach { tone(start + 3 * beat, it, beat, 0.05, brass, 3_000, 0.7) }
                }
                FUSE -> {
                    for (n in 0 until 8) {
                        tick(start + n * beat / 2, if (n % 2 == 0) 0.20 else 0.12)
                        if (n % 2 == 0) tone(start + n * beat / 2, root, beat * 4 / 5, 0.5, bass, 180, 0.15)
                    }
                    upper.forEach { strings(start, it, 4 * beat, 0.07) }
                    kettledrum(start, 0.6)
                    kettledrum(start + beat * 3 / 2, 0.4)
                }
                CASTLE -> {
                    tone(start, root + 12, 4 * beat, 0.34, organ, 1_800, 1.0)
                    tone(start, root, 4 * beat, 0.30, organ, 1_800, 1.0)
                    upper.forEach { tone(start, it, 4 * beat, 0.10, organ, 1_800, 1.0) }
                    if (bar % 2 == 0) kettledrum(start, 0.5)
                }
            }
        }
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.01)
        // Well below the show's own sounds and people talking.
        ShortArray(out.size) { (out[it] / peak * 0.20 * Short.MAX_VALUE).toInt().toShort() }
    }
}
