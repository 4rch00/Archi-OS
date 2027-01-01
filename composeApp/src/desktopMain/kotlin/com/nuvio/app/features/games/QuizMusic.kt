package com.nuvio.app.features.games

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * What a part of the show sounds like. Everything is composed here for Archi OS and played by the app
 * itself: drums, bass, chords and a tune, sixteen bars that build up, hold their breath and come back.
 * Every mood has several pieces, and no evening starts with the same one twice in a row.
 *
 * The patterns are sixteen steps to a bar; "x" plays, "o" plays softly.
 */
internal enum class QuizMusic(
    internal val bpm: Int,
    internal val kick: String,
    internal val clap: String,
    internal val hat: String,
    internal val bass: String,
    /** Short chords, like a brass section. */
    internal val stab: String,
    /** Quick single notes up and down the chord. */
    internal val run: String,
    /** How loud the long chords are. */
    internal val pad: Double,
    /** How loud the tune is; 0: there is none, so people can think. */
    internal val lead: Double,
    /** How far every second step is late. */
    internal val swing: Double,
    /** A bar of chords each, four to a piece. */
    internal val pieces: List<String>,
) {
    /** People come in: bright, a little funky. */
    LOBBY(116, "x.....x.x..o....", "....x.......x..o", "x.xxx.xxx.xxx.xx", "x..x..x.x..x.xx.", "..x..x....x..x..", "................", 0.05, 0.20, 0.10, listOf("F G Em Am", "C Am7 Dm7 G7", "Bb C Am Dm", "D Bm G A")),
    /** An ordinary question: it pushes, but nobody is shouted at. */
    THINK(104, "x.......x.......", "................", "..o...o...o...o.", "x.x.x.x.x.x.x.x.", "................", "x..x..x..x..x.x.", 0.07, 0.0, 0.0, listOf("Am F Dm E", "Dm Bb Gm A", "Em C Am B", "Cm Ab Fm G")),
    /** Estimating and everything else in a hurry. */
    HURRY(128, "x...x...x...x...", "....x.......x...", "..x...x...x...x.", "..x...x...x...x.", "................", "x.xx.xx.x.xx.xx.", 0.06, 0.0, 0.0, listOf("Am G F E", "Dm C Bb A", "Em D C B")),
    /** The bomb: a clockwork with a bad conscience. */
    FUSE(138, "x..x..x.x..x..x.", "........x.......", "xoxoxoxoxoxoxoxo", "x.xx.x.xx.xx.x.x", "..........x..x..", "x...x...x...x...", 0.03, 0.10, 0.0, listOf("Am Bbm Am E", "Dm Ebm Dm A", "Cm Dbm Cm G")),
    /** Alucard's castle: slow, dark and large. */
    CASTLE(76, "x.........x.....", "........x.......", "o...o...o...o...", "x.......x.......", "................", "x..x..x..x..x...", 0.14, 0.13, 0.0, listOf("Dm Bb Gm A", "Cm Ab Fm G", "Em C Am B")),
    /** Fingers on the buzzer. */
    BUZZER(126, "x...x...x...x...", "....x.......x...", "x.x.x.x.x.x.x.x.", "x.xx..x.x.xx..x.", "x..x............", "................", 0.04, 0.0, 0.0, listOf("Em Em G A", "Am Am C D", "Dm Dm F G")),
    /** Nonsense: a brass band that has had a drink. */
    COMIC(126, "x.......x.......", "....x.......x...", "....x.......x...", "x.......x.......", "....x.......x...", "................", 0.0, 0.22, 0.22, listOf("C G7 C D7", "F C7 F G7", "G D7 G A7")),
    /** Sorting and matching: nobody is in a hurry. */
    CALM(92, "x.......x..o....", "....o.......o...", "..o...o...o...o.", "x.....x.x.......", "................", "x.x.x.x.x.x.x.x.", 0.09, 0.0, 0.14, listOf("Fmaj7 Em7 Dm7 Cmaj7", "Bbmaj7 Am7 Gm7 Fmaj7", "Gmaj7 F#m7 Em7 D")),
    /** True or false, as fast as you can. */
    RACE(150, "x...x...x...x.x.", "....x.......x..x", "x.x.x.x.x.x.x.x.", "x.xxx.xxx.xxx.xx", "x.....x...x.....", "x.x.x.x.x.x.x.x.", 0.03, 0.14, 0.0, listOf("Am F C G", "Em C G D", "Dm Bb F C")),
    /** Boxes, thieves and other temptations. */
    SNEAK(102, "x.......x.......", "....o.......o...", "o..oo..oo..oo..o", "x..x..x...x.x...", ".......x......x.", "................", 0.02, 0.17, 0.24, listOf("Dm Dm Gm A7", "Am Am Dm E7", "Gm Gm Cm D7")),
    /** The finale: everything at once. */
    FINALE(132, "x...x...x...x...", "....x.......x...", "..x...x...x...xx", "x.xxx.xxx.xxx.xx", "x..x..x...x.....", "x.xx.xx.x.xx.xx.", 0.08, 0.20, 0.0, listOf("Dm Bb F C", "Em C G D", "Am F C G", "Cm Ab Eb Bb")),
}

/** One piece of a mood, played into memory once. Half the usual rate is enough for music in the background and for small TV sticks. */
internal class QuizTune(val mood: QuizMusic, val take: Int) {
    private val made = lazy(::compose)
    val samples: ShortArray get() = made.value
    val ready: Boolean get() = made.isInitialized()

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /** The notes of a chord name, the lowest one first. */
    private fun chord(name: String): List<Int> {
        val long = name.getOrNull(1) == '#' || name.getOrNull(1) == 'b'
        val root = "C.D.EF.G.A.B".indexOf(name[0]) + if (name.getOrNull(1) == '#') 1 else if (name.getOrNull(1) == 'b') -1 else 0
        val kind = name.drop(if (long) 2 else 1)
        val steps = when (kind) { "m" -> listOf(0, 3, 7); "7" -> listOf(0, 4, 7, 10); "m7" -> listOf(0, 3, 7, 10); "maj7" -> listOf(0, 4, 7, 11); else -> listOf(0, 4, 7) }
        return steps.map { (root + 12) % 12 + it }
    }

    private fun compose(): ShortArray {
        val random = Random(mood.ordinal * 31 + take)
        val step = RATE * 60 / mood.bpm / 4
        val chords = mood.pieces[take % mood.pieces.size].split(' ').map(::chord)
        val bars = 16
        val size = step * 16 * bars
        val drums = FloatArray(size)
        val music = FloatArray(size)

        /** From a ready wave, so nothing has to be added up from single tones. */
        fun play(at: Int, freq: Double, length: Int, volume: Double, wave: FloatArray, attack: Int, fall: Double, out: FloatArray = music, slide: Double = 0.0) {
            var phase = 0.0
            for (i in 0 until length) {
                val loud = minOf(1.0, i / attack.toDouble()) * exp(-fall * i / length) * minOf(1.0, (length - i) / 220.0)
                phase += freq * (1 + slide * exp(-i / 500.0)) / RATE
                phase -= phase.toInt()
                out[(at + i) % size] += (volume * loud * wave[(phase * TABLE).toInt() and (TABLE - 1)]).toFloat()
            }
        }

        fun kick(at: Int, volume: Double) {
            var angle = 0.0
            val length = RATE / 4
            for (i in 0 until length) {
                angle += 2 * PI * (46 + 110 * exp(-i / 420.0)) / RATE
                drums[(at + i) % size] += (volume * sin(angle) * exp(-4.5 * i / length)).toFloat()
            }
        }

        /** Noise, [dull] or bright. */
        fun hiss(at: Int, length: Int, volume: Double, dull: Double) {
            var low = 0.0
            for (i in 0 until length) {
                val raw = random.nextDouble() * 2 - 1
                low += (raw - low) * dull
                drums[(at + i) % size] += (volume * (if (dull > 0.5) raw - low else low * 2 + (raw - low) * 0.4) * exp(-5.0 * i / length)).toFloat()
            }
        }

        /** A phrase of two bars that comes back, so it can be hummed: rhythm first, then notes near one another. */
        val rhythm = listOf("x..x..x.x...x...|x..x..x.........", "x.x.x..x..x.x...|x.x.x..x........", "..x.x.x.x..x..x.|x.......x.x.x...", "x...x.xx..x.x...|x...x.x.x.......", "x..xx..x..x.....|x..xx..xx.x.....")[random.nextInt(5)].split('|')
        val shape = List(16) { random.nextInt(-2, 3) }

        val kickAt = ArrayList<Int>()
        for (bar in 0 until bars) {
            val notes = chords[bar % 4]
            val start = bar * 16 * step
            // Four parts of four bars: it starts small, opens up, holds its breath, and then everybody plays.
            val part = bar / 4
            val breath = part == 2 && mood.lead > 0
            val full = part == 3
            fun at(n: Int) = start + n * step + if (n % 2 == 1) (mood.swing * step).toInt() else 0
            val root = 36 + notes[0] % 12 - if (notes[0] % 12 > 7) 12 else 0
            for (n in 0 until 16) {
                val loud = { c: Char -> if (c == 'x') 1.0 else if (c == 'o') 0.45 else 0.0 }
                if (!breath || bar % 4 == 0 && n == 0) loud(mood.kick[n]).let { if (it > 0) { kick(at(n), 0.85 * it); kickAt += at(n) } }
                if (!breath) loud(mood.clap[n]).let { if (it > 0) { hiss(at(n), RATE / 7, 0.32 * it, 0.35); if (full) hiss(at(n) + RATE / 90, RATE / 8, 0.16 * it, 0.45) } }
                if (part > 0 || n % 4 == 2) loud(mood.hat[n]).let { if (it > 0) hiss(at(n), if (n % 8 == 6) RATE / 9 else RATE / 28, 0.13 * it, 0.8) }
                loud(mood.bass[n]).let { if (it > 0 && !(breath && n % 8 != 0)) play(at(n), hz(root + if (n % 8 == 6) 12 else if (n == 14) 7 else 0), step * 2, 0.34 * it, Bass, 40, 2.6) }
                loud(mood.stab[n]).let { if (it > 0 && !breath) notes.forEach { midi -> play(at(n), hz(60 + midi), step * 3 / 2, 0.085 * it, Brass, 90, 3.2, slide = -0.03) } }
                loud(mood.run[n]).let {
                    if (it > 0) {
                        val up = notes + (notes[0] + 12)
                        val midi = 60 + up[(n * 3 + bar) % up.size] + if (full && n % 3 == 0) 12 else 0
                        // It rings on, softer every time.
                        for (echo in 0..2) play(at(n) + echo * step * 3, hz(midi), step * 2, 0.10 * it * 0.42.pow(echo), Pluck, 30, 4.5)
                    }
                }
            }
            if (mood.pad > 0) notes.forEach { midi ->
                for (off in doubleArrayOf(0.996, 1.004)) play(start, hz(60 + midi) * off, 16 * step, mood.pad * if (breath) 1.3 else 1.0, Pad, RATE / 3, 0.15)
            }
            if (mood.lead > 0 && (part == 1 || full || breath && bar % 4 >= 2)) {
                val scale = (notes + notes.map { it + 12 }).sorted()
                var place = scale.size / 2
                rhythm[bar % 2].forEachIndexed { n, c ->
                    if (c != 'x') return@forEachIndexed
                    place = (place + shape[n]).coerceIn(0, scale.size - 1)
                    val midi = 60 + scale[place]
                    play(at(n), hz(midi), step * 3, mood.lead * 0.62, Lead, 160, 1.8)
                    if (full) play(at(n), hz(midi + 12), step * 2, mood.lead * 0.2, Pluck, 60, 3.0)
                }
            }
            // A little roll into the next part.
            if (bar % 4 == 3 && mood.clap.any { it == 'x' }) for (n in 12 until 16) hiss(at(n), RATE / 12, 0.10 + 0.06 * (n - 12), 0.4)
        }
        // With every stroke of the drum the rest ducks away for a moment: that is what makes it breathe.
        val duck = FloatArray(size) { 1f }
        val length = step * 3
        kickAt.forEach { k -> for (i in 0 until length) { val n = (k + i) % size; duck[n] = minOf(duck[n], (0.45 + 0.55 * i / length).toFloat()) } }
        var peak = 0.01f
        for (i in 0 until size) { music[i] = music[i] * duck[i] + drums[i]; peak = maxOf(peak, kotlin.math.abs(music[i])) }
        // Well below the show's own sounds and people talking; the loudest strokes are rounded off and not cut.
        return ShortArray(size) { (tanh(1.6 * music[it] / peak) * 0.21 * Short.MAX_VALUE).toInt().toShort() }
    }

    companion object {
        const val RATE = QuizSound.RATE / 2
        private const val TABLE = 2048

        private fun wave(vararg parts: Double) = FloatArray(TABLE) { i -> parts.withIndex().sumOf { (n, loud) -> loud * sin(2 * PI * (n + 1) * i / TABLE) }.toFloat() }
        private val Bass = wave(1.0, 0.6, 0.35, 0.22, 0.14, 0.08)
        private val Brass = wave(0.7, 0.8, 0.65, 0.5, 0.34, 0.22, 0.13, 0.08)
        private val Pluck = wave(1.0, 0.25, 0.4, 0.08, 0.16, 0.03, 0.06)
        private val Pad = wave(1.0, 0.45, 0.2, 0.1, 0.05)
        private val Lead = wave(1.0, 0.1, 0.5, 0.06, 0.26, 0.04, 0.14, 0.02, 0.08)
    }
}

/**
 * The band never stops: it runs as one stream, goes softly from one piece into the next, and gets faster
 * when time runs out. While a new piece is still being written, the old one simply plays on, and whoever
 * sits in the same room for long hears another one after a while.
 */
internal class QuizBand {
    @Volatile var wanted: QuizMusic? = null
    @Volatile var speed: Double = 1.0
    private class Part(val tune: QuizTune) { val samples = tune.samples; var at = 0.0; var loud = 0.0; var rounds = 0 }
    private var parts = emptyList<Part>()
    private var coming: QuizTune? = null
    private var pace = 1.0
    /** Which piece of a mood comes next. */
    private val takes = HashMap<QuizMusic, Int>()

    /** Nothing to hear: the device may rest. */
    val silent: Boolean get() = wanted == null && parts.isEmpty()

    private fun next(mood: QuizMusic) = QuizTune(mood, takes.merge(mood, 1, Int::plus)!! + Evening)

    fun fill(out: ShortArray) {
        val mood = wanted
        val now = parts.lastOrNull()
        if (mood != null && (now == null || now.tune.mood != mood || now.rounds >= ROUNDS)) {
            val tune = coming?.takeIf { it.mood == mood } ?: next(mood).also { fresh ->
                coming = fresh
                kotlin.concurrent.thread(isDaemon = true, name = "quiz-composer") { runCatching { fresh.samples } }
            }
            if (tune.ready) {
                parts = parts.takeLast(1) + Part(tune)
                coming = null
            }
        }
        val step = 1.0 / (QuizSound.RATE * 0.6)
        val playing = parts.lastOrNull()
        for (i in out.indices) {
            pace += (speed - pace) * 0.00002
            var sum = 0.0
            for (part in parts) {
                // The old piece fades only once the new one is really there.
                part.loud = if (part === playing && mood != null) minOf(1.0, part.loud + step) else maxOf(0.0, part.loud - step)
                val n = part.at.toInt()
                val rest = part.at - n
                val size = part.samples.size
                sum += part.loud * (part.samples[n % size] * (1 - rest) + part.samples[(n + 1) % size] * rest)
                part.at += pace * QuizTune.RATE / QuizSound.RATE
                if (part.at >= size) { part.at -= size; part.rounds++ }
            }
            out[i] = sum.toInt().coerceIn(-32_000, 32_000).toShort()
        }
        parts = parts.filter { it.loud > 0.0 || it === playing && mood != null }
    }

    private companion object {
        const val ROUNDS = 2
        val Evening = Random.Default.nextInt(0, 12)
    }
}
