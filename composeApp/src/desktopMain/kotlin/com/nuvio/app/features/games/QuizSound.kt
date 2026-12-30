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
internal enum class QuizMusic(private val bpm: Int, private val bars: List<List<Int>>, private val style: Int = -1) {
    /** A walking bass and short brass chords while people come in. */
    LOBBY(112, listOf(listOf(36, 55, 60, 64, 69), listOf(33, 55, 60, 64, 67), listOf(38, 53, 57, 60, 65), listOf(31, 53, 59, 62, 65), listOf(40, 55, 59, 62, 67), listOf(33, 55, 61, 64, 67), listOf(38, 53, 57, 60, 65), listOf(31, 53, 57, 59, 65))),
    /** Quiet tension: low strings over one steady tone. */
    THINK(92, listOf(listOf(33, 57, 60, 64), listOf(33, 57, 60, 65), listOf(33, 56, 59, 62), listOf(33, 57, 60, 64))),
    HURRY(126, listOf(listOf(33, 57, 60, 64), listOf(33, 57, 60, 65), listOf(33, 56, 59, 62), listOf(33, 57, 60, 64))),
    /** The bomb: a clock, and a bass that creeps upwards. */
    FUSE(138, listOf(listOf(33, 57, 60, 63), listOf(34, 58, 61, 64), listOf(35, 59, 62, 65), listOf(36, 60, 63, 66))),
    /** The castle: an organ, slow and dark. */
    CASTLE(66, listOf(listOf(26, 50, 57, 62, 65), listOf(34, 50, 58, 62, 65), listOf(31, 50, 55, 58, 62), listOf(33, 49, 57, 61, 64))),
    /** The buzzer: a bass that runs, and brass that waits for somebody to jump. */
    BUZZER(124, listOf(listOf(28, 52, 55, 59), listOf(28, 52, 57, 60), listOf(31, 55, 59, 62), listOf(30, 54, 57, 60)), 1),
    /** Puzzles and nonsense: oom-pah, like in a cartoon. */
    COMIC(132, listOf(listOf(36, 64, 67, 72), listOf(31, 65, 67, 71), listOf(36, 64, 67, 72), listOf(38, 66, 69, 72), listOf(31, 65, 67, 71), listOf(36, 64, 67, 72)), 5),
    /** Sorting and matching: nobody is in a hurry. */
    CALM(84, listOf(listOf(41, 60, 65, 69), listOf(38, 60, 65, 69), listOf(34, 58, 62, 65), listOf(36, 58, 60, 64)), 6),
    /** The race. */
    RACE(148, listOf(listOf(33, 57, 60, 64), listOf(29, 57, 60, 65), listOf(36, 55, 60, 64), listOf(31, 55, 59, 62)), 1),
    /** Boxes, thieves and other temptations. */
    SNEAK(104, listOf(listOf(38, 62, 65, 69), listOf(37, 61, 65, 68), listOf(36, 60, 63, 67), listOf(33, 61, 64, 67)), 5),
    /** The finale: everything the orchestra has. */
    FINALE(116, listOf(listOf(26, 50, 53, 57, 62), listOf(34, 53, 58, 62, 65), listOf(29, 53, 57, 60, 65), listOf(33, 52, 57, 61, 64), listOf(26, 50, 53, 57, 62), listOf(31, 50, 55, 58, 62), listOf(33, 52, 57, 61, 64), listOf(26, 50, 54, 57, 62)), 7);

    /** Mono, 16 bit. The last tones ring on into the beginning, so the loop has no seam. */
    private val made = lazy(::compose)
    val samples: ShortArray get() = made.value
    /** Making the music takes a moment; until then the last one goes on. */
    val ready: Boolean get() = made.isInitialized()

    private fun compose(): ShortArray {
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
            when (if (style >= 0) style else ordinal) {
                // LOBBY
                0 -> {
                    val next = bars[(bar + 1) % bars.size][0]
                    listOf(root, root + 7, root + 12, next + if (next > root) -1 else 1).forEachIndexed { n, midi -> tone(start + n * beat, midi, beat, 0.50, bass, 260, 0.25) }
                    upper.forEach { strings(start, it, 4 * beat, 0.045) }
                    // Short chords after the first and before the last beat.
                    val hits = if (bar % 2 == 0) listOf(1.5) else listOf(0.0, 2.5)
                    hits.forEach { at -> upper.forEach { tone(start + (at * beat).toInt(), it, beat * 2 / 5, 0.075, brass, 500, 0.35) } }
                    for (n in 0 until 4) tick(start + n * beat, if (n % 2 == 1) 0.10 else 0.045)
                    if (bar % 4 == 0) kettledrum(start, 0.55)
                }
                // THINK, HURRY and what runs like them
                1, 2 -> {
                    val fast = this != THINK
                    for (n in 0 until 8) tone(start + n * beat / 2, root + if (fast && n % 2 == 1) 12 else 0, beat / 2, if (n % 4 == 0) 0.46 else 0.32, bass, 220, 0.1)
                    upper.forEach { strings(start, it, 4 * beat, 0.075) }
                    kettledrum(start, 0.6)
                    if (fast) kettledrum(start + 2 * beat, 0.5)
                    for (n in 0 until 4) tick(start + n * beat, if (fast) 0.11 else 0.04)
                    if (fast && bar % 2 == 1) upper.forEach { tone(start + 3 * beat, it, beat, 0.05, brass, 3_000, 0.7) }
                }
                // FUSE
                3 -> {
                    for (n in 0 until 8) {
                        tick(start + n * beat / 2, if (n % 2 == 0) 0.20 else 0.12)
                        if (n % 2 == 0) tone(start + n * beat / 2, root, beat * 4 / 5, 0.5, bass, 180, 0.15)
                    }
                    upper.forEach { strings(start, it, 4 * beat, 0.07) }
                    kettledrum(start, 0.6)
                    kettledrum(start + beat * 3 / 2, 0.4)
                }
                // COMIC
                5 -> {
                    listOf(root, root + 7).forEachIndexed { n, midi -> tone(start + n * 2 * beat, midi, beat * 3 / 4, 0.5, bass, 200, 0.05) }
                    for (n in listOf(1, 3)) upper.forEach { tone(start + n * beat, it, beat / 3, 0.10, brass, 260, 0.05) }
                    upper.forEachIndexed { n, midi -> tone(start + (n + (if (bar % 2 == 0) 0 else 1)) * beat + beat / 2, midi + 12, beat / 3, 0.13, organ, 120, 0.0) }
                    for (n in 0 until 4) tick(start + n * beat, if (n % 2 == 1) 0.09 else 0.03)
                }
                // CALM
                6 -> {
                    tone(start, root, 4 * beat, 0.34, bass, 900, 0.5)
                    upper.forEach { strings(start, it, 4 * beat, 0.05) }
                    for (n in 0 until 8) tone(start + n * beat / 2, upper[n % upper.size] + 12, beat, 0.09, organ, 160, 0.0)
                }
                // FINALE
                7 -> {
                    for (n in 0 until 8) tone(start + n * beat / 2, root + if (n % 4 == 3) 12 else 0, beat / 2, 0.42, bass, 200, 0.12)
                    upper.forEach { strings(start, it, 4 * beat, 0.07) }
                    listOf(0.0, 1.5, 3.0).forEach { at -> upper.forEach { tone(start + (at * beat).toInt(), it, beat, 0.07, brass, 600, 0.4) } }
                    listOf(0.0, 1.5, 2.0, 3.5).forEach { at -> kettledrum(start + (at * beat).toInt(), 0.5) }
                    for (n in 0 until 4) tick(start + n * beat, if (n % 2 == 1) 0.12 else 0.05)
                }
                // CASTLE
                else -> {
                    tone(start, root + 12, 4 * beat, 0.34, organ, 1_800, 1.0)
                    tone(start, root, 4 * beat, 0.30, organ, 1_800, 1.0)
                    upper.forEach { tone(start, it, 4 * beat, 0.10, organ, 1_800, 1.0) }
                    if (bar % 2 == 0) kettledrum(start, 0.5)
                }
            }
        }
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(0.01)
        // Well below the show's own sounds and people talking.
        return ShortArray(out.size) { (out[it] / peak * 0.20 * Short.MAX_VALUE).toInt().toShort() }
    }
}

/**
 * The band never stops: it runs as one stream, goes softly from one piece into the next, and gets faster
 * when time runs out. While a new piece is still being written, the old one simply plays on.
 */
internal class QuizBand {
    @Volatile var wanted: QuizMusic? = null
    @Volatile var speed: Double = 1.0
    private class Part(val music: QuizMusic) { val samples = music.samples; var at = 0.0; var loud = 0.0 }
    private var parts = emptyList<Part>()
    private var coming: QuizMusic? = null
    private var pace = 1.0

    /** Nothing to hear: the device may rest. */
    val silent: Boolean get() = wanted == null && parts.isEmpty()

    fun fill(out: ShortArray) {
        val next = wanted
        if (next != null && parts.none { it.music == next }) {
            if (next.ready) parts = parts + Part(next)
            else if (coming != next) {
                coming = next
                kotlin.concurrent.thread(isDaemon = true, name = "quiz-composer") { runCatching { next.samples } }
            }
        }
        val there = parts.any { it.music == next }
        val step = 1.0 / (QuizSound.RATE * 0.6)
        for (i in out.indices) {
            pace += (speed - pace) * 0.00002
            var sum = 0.0
            for (part in parts) {
                // The old piece fades only once the new one is really there.
                part.loud = if (part.music == next) minOf(1.0, part.loud + step) else if (there || next == null) maxOf(0.0, part.loud - step) else part.loud
                val n = part.at.toInt()
                val rest = part.at - n
                val size = part.samples.size
                sum += part.loud * (part.samples[n % size] * (1 - rest) + part.samples[(n + 1) % size] * rest)
                part.at += pace
                if (part.at >= size) part.at -= size
            }
            out[i] = sum.toInt().coerceIn(-32_000, 32_000).toShort()
        }
        parts = parts.filter { it.loud > 0.0 }
    }
}
