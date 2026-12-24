// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Lyric timing offset from the song itself.
 *
 * The song is listened to (its first few minutes, decoded to PCM from the downloaded copy) and
 * the places where a voice is singing are found. Those are lined up against where the synced
 * lyrics say the lines are sung. The shift that fits best is the offset: the lyrics are early
 * or late by that much. Nothing is kept of the audio itself, only a coarse activity envelope.
 */

/** One frame of the activity envelope and of the expected singing, in ms. */
internal const val LyricsFrameMs = 10

/** A stretch of voice the lyrics expect: one word, or the span of one line. */
internal class MusicSungSpan(val startMs: Long, val endMs: Long)

/**
 * One sung line of the lyrics. [startMs] is when it starts; [syllables] only guesses where a
 * line timed by line stops. [weight] is 0.5 for an answering (background) line. [words] is the
 * word timing when the provider has it, empty for a line timed by line.
 */
internal class MusicSungLine(
    val startMs: Long,
    val syllables: Int,
    val weight: Float = 1f,
    val words: List<MusicSungSpan> = emptyList(),
)

/** Per frame: how much a voice is singing ([presence]) and how sharply a word starts ([onsets]). */
internal class MusicVocalEnvelope(
    val presence: FloatArray,
    val onsets: FloatArray,
    /** Where frame 0 sits in the song, ms. */
    val originMs: Float,
) {
    val frames: Int get() = presence.size
}

/**
 * [offsetMs] is added to the playback position the way the lyrics offset is. [confidence] is
 * 0..1. [driftMs] is how far the timing wanders over the song, null when one offset fits.
 */
internal class MusicOffsetEstimate(
    val offsetMs: Int,
    val confidence: Float,
    val driftMs: Int?,
    val strongLines: Int,
    val totalLines: Int,
)

/**
 * The pure core: lines up the lyric line starts (and word spans) with the vocal activity and
 * returns the offset, or null when the lyrics are too few or the singing matches nothing well.
 */
internal object MusicLyricsAligner {

    /** Null when there's too little to line up or nothing agrees anywhere. */
    fun align(lines: List<MusicSungLine>, vocals: MusicVocalEnvelope, maxOffsetMs: Int): MusicOffsetEstimate? {
        if (vocals.frames == 0) return null
        val expected = expectedSinging(lines) ?: return null
        if (expected.spans.size < MinLines) return null

        val heardVoice = zscore(vocals.presence)
        val heardOnsets = zscore(vocals.onsets)
        val wantedVoice = zscore(expected.presence)
        val wantedOnsets = zscore(expected.onsets)
        val onsetWeight = if (expected.byWord) 0.6f else 0.35f

        // the whole song, coarse then fine. Shift k pairs heard frame f with lyric frame f + k.
        val maxShift = maxOffsetMs / LyricsFrameMs
        val coarseVoice = downsample(heardVoice)
        val coarseOnsets = downsample(heardOnsets)
        val coarseWantedVoice = downsample(wantedVoice)
        val coarseWantedOnsets = downsample(wantedOnsets)
        val coarseMax = maxShift / Coarse
        if (coarseMax < 2) return null
        val coarse = FloatArray(coarseMax * 2 + 1) { i ->
            val shift = i - coarseMax
            correlate(coarseVoice, coarseWantedVoice, shift) + onsetWeight * correlate(coarseOnsets, coarseWantedOnsets, shift)
        }
        val coarseBest = coarse.indices.maxByOrNull { coarse[it] } ?: return null
        val best = coarse[coarseBest]
        // at the edge of the range: the lyrics are further off than the offset can go, or another version's
        if (best <= 0f || abs(coarseBest - coarseMax) >= coarseMax - 1) return null

        // how far the best stands above the best rival outside its own hill
        val hill = if (expected.byWord) WordHillCoarse else LineHillCoarse
        val runnerUp = coarse.indices
            .filter { abs(it - coarseBest) > hill }
            .maxOfOrNull { coarse[it] } ?: 0f
        val sharpness = ((best - runnerUp) / (abs(best) + 1e-3f)).coerceIn(0f, 1f)
        if (sharpness < MinSharpness) return null

        val center = (coarseBest - coarseMax) * Coarse
        val fine = (center - Coarse - 2..center + Coarse + 2).associateWith { shift ->
            correlate(heardVoice, wantedVoice, shift) + onsetWeight * correlate(heardOnsets, wantedOnsets, shift)
        }
        val shift = fine.maxByOrNull { it.value }?.key ?: return null
        val globalOffset = shift * LyricsFrameMs + subFrame(fine, shift) - vocals.originMs
        val voiceAgreement = correlate(heardVoice, wantedVoice, shift)

        // line by line: a line timed by line pins down where it starts, so the start counts for more
        val lineOnsetWeight = if (expected.byWord) onsetWeight else 1f
        val strongLine = if (expected.byWord) StrongLine else StrongLineByLine
        val lineOffsets = refineLines(expected.spans, shift, heardVoice, heardOnsets, wantedVoice, wantedOnsets, lineOnsetWeight)
            .map { fit -> LineOffset(fit.span, (shift + fit.frames) * LyricsFrameMs - vocals.originMs, fit.strength) }
        val strong = lineOffsets.filter { it.strength >= strongLine }

        val offset = if (strong.size >= MinStrongLines) weightedMedian(strong) else globalOffset
        val agrees = abs(offset - globalOffset) <= 150f
        val drift = if (strong.size >= MinStrongLines) drift(strong) else null

        val confidence = (
            0.55f * (sharpness / 0.6f).coerceIn(0f, 1f) +
                0.3f * (voiceAgreement / 0.45f).coerceIn(0f, 1f) +
                0.15f * strong.size.toFloat() / lineOffsets.size
            ) * (if (agrees) 1f else 0.75f)

        return MusicOffsetEstimate(
            offsetMs = ((offset / 10f).roundToInt() * 10).coerceIn(-maxOffsetMs, maxOffsetMs),
            confidence = confidence.coerceIn(0f, 1f),
            driftMs = drift,
            strongLines = strong.size,
            totalLines = lineOffsets.size,
        )
    }

    /** Roughly how many syllables a line sings: vowel groups in Latin script, one per character in CJK. */
    fun syllableCount(text: String): Int {
        var count = 0
        var inVowel = false
        for (ch in text) {
            val script = Character.UnicodeScript.of(ch.code)
            when {
                script == Character.UnicodeScript.HAN ||
                    script == Character.UnicodeScript.HIRAGANA ||
                    script == Character.UnicodeScript.KATAKANA ||
                    script == Character.UnicodeScript.HANGUL -> {
                    count++
                    inVowel = false
                }
                ch.lowercaseChar() in Vowels -> {
                    if (!inVowel) count++
                    inVowel = true
                }
                else -> inVowel = false
            }
        }
        return count.coerceAtLeast(1)
    }

    // ---- 1. what the lyrics expect ----

    private class LineSpan(val startMs: Long, val endMs: Long)

    private class Expected(
        val presence: FloatArray,
        val onsets: FloatArray,
        val spans: List<LineSpan>,
        val byWord: Boolean,
    )

    private fun expectedSinging(lines: List<MusicSungLine>): Expected? {
        if (lines.isEmpty()) return null
        val byWord = lines.count { it.words.isNotEmpty() } * 2 >= lines.size

        val spans = ArrayList<LineSpan>()
        val words = ArrayList<Triple<Long, Long, Float>>()
        val starts = ArrayList<Pair<Long, Float>>()
        lines.forEachIndexed { index, line ->
            val weight = line.weight
            val timed = line.words.filter { it.endMs > it.startMs }
            if (timed.isNotEmpty()) {
                var previousEnd = -1L
                for (word in timed) {
                    val start = word.startMs
                    val end = word.endMs
                    // a quick breath between words is still one stretch of voice to the ear
                    val from = if (previousEnd >= 0 && start - previousEnd in 1..LegatoGapMs) previousEnd else start
                    words += Triple(from, end, weight)
                    starts += start to weight
                    previousEnd = end
                }
                spans += LineSpan(timed.first().startMs, timed.last().endMs)
            } else {
                // timed by line: sung from its start for about as long as its syllables take, never into the next line
                val start = line.startMs
                val next = lines.getOrNull(index + 1)?.startMs ?: (start + MaxLineMs)
                val guess = (line.syllables * MsPerSyllable).coerceIn(MinLineMs, MaxLineMs)
                val end = min(next - 50, start + guess).coerceAtLeast(start + 300)
                words += Triple(start, end, weight)
                starts += start to weight * 1.5f
                spans += LineSpan(start, end)
            }
        }

        val endMs = (words.maxOfOrNull { it.second } ?: 0L) + 2_000L
        val size = (endMs / LyricsFrameMs).toInt() + 1
        val presence = FloatArray(size)
        for ((from, to, weight) in words) {
            val a = (from / LyricsFrameMs).toInt().coerceIn(0, size)
            val b = (to / LyricsFrameMs).toInt().coerceIn(0, size)
            // a line's end is only a guess when timed by line: let it trail off rather than stop dead
            val fade = if (byWord) 0 else FadeFrames
            for (g in a until b) {
                val tail = if (fade > 0) ((b - g).toFloat() / fade).coerceAtMost(1f) else 1f
                presence[g] = max(presence[g], weight * tail)
            }
        }
        val impulses = FloatArray(size)
        for ((at, weight) in starts) {
            val g = (at / LyricsFrameMs).toInt()
            if (g in 0 until size) impulses[g] = max(impulses[g], weight)
        }
        // a word start found by ear is a blur, not a click; a line start more so
        val onsets = gaussianBlur(impulses, sigma = if (byWord) 3f else 8f)
        return Expected(presence, onsets, spans, byWord)
    }

    // ---- 3. line by line ----

    private class LineFit(val span: LineSpan, val frames: Int, val strength: Float)
    private class LineOffset(val span: LineSpan, val offsetMs: Float, val strength: Float)

    // where each line fits best within the slack of the shift, chosen together since moving a line
    // away from its neighbour costs a little
    private fun refineLines(
        spans: List<LineSpan>,
        shift: Int,
        heardVoice: FloatArray,
        heardOnsets: FloatArray,
        wantedVoice: FloatArray,
        wantedOnsets: FloatArray,
        onsetWeight: Float,
    ): List<LineFit> {
        val states = LineSlackFrames * 2 + 1
        val scores = spans.map { span ->
            val from = (span.startMs / LyricsFrameMs).toInt() - LineMarginFrames
            val to = (span.endMs / LyricsFrameMs).toInt() + LineMarginFrames
            zscore(FloatArray(states) { s ->
                val lineShift = shift + s - LineSlackFrames
                correlateWindow(heardVoice, wantedVoice, lineShift, from, to) +
                    onsetWeight * correlateWindow(heardOnsets, wantedOnsets, lineShift, from, to)
            })
        }

        // the best path through every line's spots, a little cost for each frame two neighbours differ
        val total = Array(spans.size) { FloatArray(states) }
        val from = Array(spans.size) { IntArray(states) }
        scores[0].copyInto(total[0])
        for (i in 1 until spans.size) {
            for (s in 0 until states) {
                var bestValue = Float.NEGATIVE_INFINITY
                var bestFrom = s
                for (p in 0 until states) {
                    val value = total[i - 1][p] - JumpCost * abs(s - p)
                    if (value > bestValue) {
                        bestValue = value
                        bestFrom = p
                    }
                }
                total[i][s] = bestValue + scores[i][s]
                from[i][s] = bestFrom
            }
        }
        val chosen = IntArray(spans.size)
        val lastTotal = total[spans.lastIndex]
        chosen[spans.lastIndex] = lastTotal.indices.maxByOrNull { lastTotal[it] } ?: 0
        for (i in spans.lastIndex downTo 1) chosen[i - 1] = from[i][chosen[i]]

        return spans.mapIndexed { i, span ->
            LineFit(span, frames = chosen[i] - LineSlackFrames, strength = scores[i][chosen[i]])
        }
    }

    /** The offset half the strong lines are above and half below, each counted by how sure it is. */
    private fun weightedMedian(lines: List<LineOffset>): Float {
        val sorted = lines.sortedBy { it.offsetMs }
        val half = sorted.sumOf { it.strength.toDouble() } / 2
        var running = 0.0
        for (line in sorted) {
            running += line.strength
            if (running >= half) return line.offsetMs
        }
        return sorted.last().offsetMs
    }

    // how much the strong lines' offsets change from the first line to the last, when they change
    // steadily enough to be drift rather than scatter: a straight line through them, weighted by how sure each is
    private fun drift(lines: List<LineOffset>): Int? {
        val weights = lines.map { it.strength.toDouble() }
        val xs = lines.map { it.span.startMs / 1_000.0 }
        val ys = lines.map { it.offsetMs.toDouble() }
        val totalWeight = weights.sum().takeIf { it > 0 } ?: return null
        val meanX = xs.indices.sumOf { weights[it] * xs[it] } / totalWeight
        val meanY = ys.indices.sumOf { weights[it] * ys[it] } / totalWeight
        val spreadX = xs.indices.sumOf { weights[it] * (xs[it] - meanX) * (xs[it] - meanX) }
        if (spreadX <= 1e-6) return null
        val slope = xs.indices.sumOf { weights[it] * (xs[it] - meanX) * (ys[it] - meanY) } / spreadX
        val spreadY = ys.indices.sumOf { weights[it] * (ys[it] - meanY) * (ys[it] - meanY) }
        val residual = ys.indices.sumOf {
            val fitted = meanY + slope * (xs[it] - meanX)
            weights[it] * (ys[it] - fitted) * (ys[it] - fitted)
        }
        val explained = if (spreadY > 1e-6) 1.0 - residual / spreadY else 0.0
        val across = slope * ((xs.maxOrNull() ?: 0.0) - (xs.minOrNull() ?: 0.0))
        return if (abs(across) >= MinDriftMs && explained >= 0.5) across.roundToInt() else null
    }

    // ---- maths ----

    /** The mean of heard[f] x wanted[f + shift] wherever both exist. */
    private fun correlate(heard: FloatArray, wanted: FloatArray, shift: Int): Float {
        val start = max(0, -shift)
        val end = min(heard.size, wanted.size - shift)
        if (end <= start) return 0f
        var sum = 0.0
        for (f in start until end) sum += heard[f] * wanted[f + shift]
        return (sum / (end - start)).toFloat()
    }

    /** [correlate] over lyric frames [from] until [to] only: one line and its edges. */
    private fun correlateWindow(heard: FloatArray, wanted: FloatArray, shift: Int, from: Int, to: Int): Float {
        val start = maxOf(from, 0, shift)
        val end = minOf(to, wanted.size, heard.size + shift)
        if (end <= start) return 0f
        var sum = 0.0
        for (g in start until end) sum += heard[g - shift] * wanted[g]
        return (sum / (end - start)).toFloat()
    }

    /** Where between frames the true peak sits, ms: a parabola through the best score and its neighbours. */
    private fun subFrame(scores: Map<Int, Float>, peak: Int): Float {
        val left = scores[peak - 1] ?: return 0f
        val middle = scores[peak] ?: return 0f
        val right = scores[peak + 1] ?: return 0f
        val curve = left - 2f * middle + right
        if (curve >= 0f) return 0f
        return (0.5f * (left - right) / curve).coerceIn(-0.5f, 0.5f) * LyricsFrameMs
    }

    private fun zscore(values: FloatArray): FloatArray {
        if (values.isEmpty()) return values
        val mean = values.average().toFloat()
        var variance = 0.0
        for (v in values) variance += (v - mean) * (v - mean)
        val deviation = sqrt(variance / values.size).toFloat().takeIf { it > 1e-6f } ?: return FloatArray(values.size)
        return FloatArray(values.size) { (values[it] - mean) / deviation }
    }

    private fun downsample(values: FloatArray): FloatArray = FloatArray(values.size / Coarse) { i ->
        var sum = 0f
        for (j in 0 until Coarse) sum += values[i * Coarse + j]
        sum / Coarse
    }

    private fun gaussianBlur(values: FloatArray, sigma: Float): FloatArray {
        val radius = (sigma * 3).toInt()
        val kernel = FloatArray(radius * 2 + 1) { exp(-((it - radius) * (it - radius)) / (2f * sigma * sigma)) }
        val out = FloatArray(values.size)
        for (i in values.indices) {
            if (values[i] == 0f) continue
            for (k in kernel.indices) {
                val at = i + k - radius
                if (at in out.indices) out[at] = max(out[at], values[i] * kernel[k])
            }
        }
        return out
    }

    /** Fewer lines than this give too little shape to line up with any certainty. */
    private const val MinLines = 4
    private const val MinStrongLines = 3

    /** The coarse search steps 4 frames (40 ms) at a time. */
    private const val Coarse = 4
    /** How wide the best match's hill is, either side, in coarse steps: 400 ms timed by word, 1.6 s by line. */
    private const val WordHillCoarse = 10
    private const val LineHillCoarse = 40
    /** Below this the best match hardly beats its rivals, and is chance rather than the singing. */
    private const val MinSharpness = 0.25f

    /** How far one line may sit from the song-wide shift: 400 ms either way. */
    private const val LineSlackFrames = 40
    /** How much of the music either side of a line counts toward placing it: 300 ms. */
    private const val LineMarginFrames = 30
    /** The cost of a line sitting a frame away from its neighbour, in the scores' own units. */
    private const val JumpCost = 0.04f
    /** A line whose best spot stands this many deviations above its others clearly heard its singing. */
    private const val StrongLine = 2.0f
    private const val StrongLineByLine = 1.6f

    /** Less drift than this from first line to last is too small to hear. */
    private const val MinDriftMs = 250

    private const val LegatoGapMs = 120L
    private const val MsPerSyllable = 260L
    private const val MinLineMs = 700L
    private const val MaxLineMs = 7_000L
    /** How many frames a line timed by line trails off over at its guessed end: 200 ms. */
    private const val FadeFrames = 20

    private const val Vowels = "aeiouyàáâãäåæèéêëìíîïòóôõöøùúûüýÿąęėīįōőūűų"
}

/** Turns the lyric lines of a song into the sung lines the aligner reads: blanks and gaps dropped. */
internal fun musicSungLinesOf(lines: List<LyricLine>): List<MusicSungLine> {
    val out = ArrayList<MusicSungLine>()
    for (line in lines) {
        if (line.isGap || line.text.isBlank()) continue
        out += line.toSungLine(weight = 1f)
        line.background
            ?.takeIf { it.text.isNotBlank() }
            ?.let { out += it.toSungLine(weight = 0.5f) }
    }
    return out
}

private fun LyricLine.toSungLine(weight: Float): MusicSungLine = MusicSungLine(
    startMs = timeMs,
    syllables = MusicLyricsAligner.syllableCount(text),
    weight = weight,
    words = words
        .filter { it.text.isNotBlank() && it.endMs > it.startMs }
        .map { MusicSungSpan(it.startMs, it.endMs) },
)

/**
 * Builds the vocal activity from PCM as it is decoded, without keeping the audio. A lead vocal
 * sits in the middle of the mix with a pitch between about 250 Hz and 4 kHz, so each frame keeps
 * the part of the band that is the same in both channels (the middle's power minus the sides'),
 * and how tonal that part is.
 */
internal class MusicVocalAnalyzer {
    // the last FrameSize samples of the middle (L+R) and the sides (L-R), written round and round
    private val midRing = FloatArray(FrameSize)
    private val sideRing = FloatArray(FrameSize)
    private var writeIndex = 0
    private var totalSamples = 0L

    private val real = FloatArray(FrameSize)
    private val imaginary = FloatArray(FrameSize)
    private val previousLog = FloatArray(Bins)

    private val energyDb = GrowingFloats()
    private val share = GrowingFloats()
    private val tonality = GrowingFloats()
    private val flux = GrowingFloats()

    private var resampler: MusicStereoResampler? = null
    private var originUs: Long? = null

    /** [pcm] is interleaved 16-bit audio starting [presentationUs] into the song. */
    fun feed(pcm: ShortBuffer, channels: Int, inputRate: Int, presentationUs: Long) {
        if (originUs == null) originUs = presentationUs
        val current = resampler?.takeIf { it.inputRate == inputRate }
            ?: MusicStereoResampler(inputRate).also { resampler = it }
        current.push(pcm, channels) { mid, side -> addSample(mid, side) }
    }

    /** What was heard, or null when too little audio came through to tell anything. */
    fun finish(): MusicVocalEnvelope? {
        val frames = energyDb.size
        if (frames < MinFrames) return null
        val energy = normalised(energyDb.toArray())
        val shareN = normalised(share.toArray())
        val tonalN = normalised(tonality.toArray())
        val raw = FloatArray(frames) { 0.6f * energy[it] + 0.2f * shareN[it] + 0.2f * tonalN[it] }
        // a sung syllable lasts longer than a frame: smooth over 70 ms so drum hits don't flicker it
        val presence = movingAverage(raw, radius = 3)
        val onsets = onsetEnvelope(flux.toArray())
        val origin = (originUs ?: 0L) / 1_000f + FrameSize / 2f * 1_000f / SampleRate
        return MusicVocalEnvelope(presence = presence, onsets = onsets, originMs = origin)
    }

    private fun addSample(mid: Float, side: Float) {
        midRing[writeIndex] = mid
        sideRing[writeIndex] = side
        writeIndex = (writeIndex + 1) and (FrameSize - 1)
        totalSamples++
        if (totalSamples >= FrameSize && (totalSamples - FrameSize) % HopSize == 0L) analyzeFrame()
    }

    private fun analyzeFrame() {
        // both channels in one FFT: the middle as the real part, the sides as the imaginary part
        for (i in 0 until FrameSize) {
            val at = (writeIndex + i) and (FrameSize - 1)
            real[i] = midRing[at] * Window[i]
            imaginary[i] = sideRing[at] * Window[i]
        }
        fft.transform(real, imaginary)

        var bandEnergy = 0f
        var allEnergy = 0f
        var rise = 0f
        var logSum = 0f
        var flatnessEnergy = 0f
        var flatnessBins = 0
        for (bin in 1 until Bins) {
            val mirror = FrameSize - bin
            val a = real[bin]
            val b = imaginary[bin]
            val c = real[mirror]
            val d = imaginary[mirror]
            // pull the two spectra apart again: X = (Z[k] + conj Z[N-k]) / 2, Y = (Z[k] - conj Z[N-k]) / 2i
            val midRe = (a + c) * 0.5f
            val midIm = (b - d) * 0.5f
            val sideRe = (b + d) * 0.5f
            val sideIm = (c - a) * 0.5f
            val midPower = midRe * midRe + midIm * midIm
            val sidePower = sideRe * sideRe + sideIm * sideIm
            allEnergy += midPower
            // a source panned with gains l and r gives l times r of its power here: full in the middle
            val centered = max(0f, midPower - sidePower)
            if (bin in BandFrom..BandTo) {
                bandEnergy += centered * BandWeight[bin]
                val compressed = ln(1f + 1_000f * sqrt(centered))
                val up = compressed - previousLog[bin]
                if (up > 0f) rise += up
                previousLog[bin] = compressed
            }
            if (bin in TonalFrom..TonalTo) {
                logSum += ln(centered + 1e-10f)
                flatnessEnergy += centered
                flatnessBins++
            }
        }
        energyDb.add((10.0 * log10(bandEnergy + 1e-10)).toFloat())
        share.add(if (allEnergy > 0f) bandEnergy / allEnergy else 0f)
        // spectral flatness: near 1 for noise (cymbals, breath), low for a sung note's harmonics
        val flatness = if (flatnessBins > 0 && flatnessEnergy > 0f) {
            (exp(logSum / flatnessBins) / (flatnessEnergy / flatnessBins)).coerceIn(0f, 1f)
        } else {
            1f
        }
        tonality.add(1f - flatness)
        flux.add(rise / (BandTo - BandFrom + 1))
    }

    /** The flux with its local average taken away, so only real jumps remain, scaled to 0..1. */
    private fun onsetEnvelope(raw: FloatArray): FloatArray {
        val half = 25
        val prefix = DoubleArray(raw.size + 1)
        for (i in raw.indices) prefix[i + 1] = prefix[i] + raw[i]
        val out = FloatArray(raw.size)
        for (i in raw.indices) {
            val from = (i - half).coerceAtLeast(0)
            val to = (i + half + 1).coerceAtMost(raw.size)
            val mean = ((prefix[to] - prefix[from]) / (to - from)).toFloat()
            out[i] = max(0f, raw[i] - mean)
        }
        val top = percentile(out, 0.98f).takeIf { it > 1e-6f } ?: return out
        for (i in out.indices) out[i] = min(1f, out[i] / top)
        return out
    }

    /** Each value placed between this song's 15th and 97th percentile: 0 its low, 1 its high. */
    private fun normalised(values: FloatArray): FloatArray {
        val low = percentile(values, 0.15f)
        val high = percentile(values, 0.97f)
        val span = (high - low).takeIf { it > 1e-6f } ?: return FloatArray(values.size)
        return FloatArray(values.size) { ((values[it] - low) / span).coerceIn(0f, 1f) }
    }

    private fun percentile(values: FloatArray, fraction: Float): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sortedArray()
        return sorted[(sorted.size * fraction).toInt().coerceIn(0, sorted.size - 1)]
    }

    private fun movingAverage(values: FloatArray, radius: Int): FloatArray {
        val prefix = DoubleArray(values.size + 1)
        for (i in values.indices) prefix[i + 1] = prefix[i] + values[i]
        return FloatArray(values.size) { i ->
            val from = (i - radius).coerceAtLeast(0)
            val to = (i + radius + 1).coerceAtMost(values.size)
            ((prefix[to] - prefix[from]) / (to - from)).toFloat()
        }
    }

    private class GrowingFloats {
        private var values = FloatArray(8_192)
        var size = 0
            private set

        fun add(value: Float) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun toArray(): FloatArray = values.copyOf(size)
    }

    companion object {
        const val SampleRate = 16_000

        // 32 ms windows every 10 ms: short enough to place a syllable, long enough to hear its pitch
        private const val FrameSize = 512
        private const val HopSize = 160
        private const val Bins = FrameSize / 2 + 1
        private const val HzPerBin = SampleRate.toFloat() / FrameSize

        /** Less than 15 s of audio says too little about a song to line its lyrics up. */
        private const val MinFrames = 1_500

        private val BandFrom = (250f / HzPerBin).toInt()
        private val BandTo = (4_000f / HzPerBin).toInt()
        private val TonalFrom = (300f / HzPerBin).toInt()
        private val TonalTo = (3_000f / HzPerBin).toInt()

        // where a voice carries most: its formants, 300 Hz to 3.4 kHz, count fully; the edges half
        private val BandWeight = FloatArray(Bins) { bin ->
            val hz = bin * HzPerBin
            if (hz in 300f..3_400f) 1f else 0.5f
        }

        private val Window = FloatArray(FrameSize) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / (FrameSize - 1))).toFloat() }
        private val fft = MusicFft(FrameSize)
    }
}

/**
 * Turns interleaved PCM at any rate into the middle and the sides at 16 kHz. Everything above
 * about 6.5 kHz is filtered out first, or cymbals at 12 to 15 kHz would fold down into the
 * voice's band and read as singing.
 */
internal class MusicStereoResampler(
    val inputRate: Int,
    outputRate: Int = MusicVocalAnalyzer.SampleRate,
    cutoffHz: Double = 6_500.0,
) {
    private val step = inputRate.toDouble() / outputRate
    private val filtering = inputRate > outputRate

    // a 4th-order Butterworth low-pass: two biquads per channel
    private val left = arrayOf(MusicBiquad.lowPass(inputRate, cutoffHz, 0.5412), MusicBiquad.lowPass(inputRate, cutoffHz, 1.3066))
    private val right = arrayOf(MusicBiquad.lowPass(inputRate, cutoffHz, 0.5412), MusicBiquad.lowPass(inputRate, cutoffHz, 1.3066))
    private var position = 0.0
    private var previousLeft = 0f
    private var previousRight = 0f

    fun push(pcm: ShortBuffer, channels: Int, emit: (mid: Float, side: Float) -> Unit) {
        val frames = pcm.remaining() / channels
        for (frame in 0 until frames) {
            var l = pcm.get() / 32_768f
            var r = if (channels >= 2) pcm.get() / 32_768f else l
            // a surround stream's other channels aren't part of the stereo picture
            for (c in 2 until channels) pcm.get()
            if (filtering) {
                l = left[1].process(left[0].process(l))
                r = right[1].process(right[0].process(r))
            }
            while (position <= 1.0) {
                val t = position.toFloat()
                val sampleL = previousLeft + (l - previousLeft) * t
                val sampleR = previousRight + (r - previousRight) * t
                emit((sampleL + sampleR) * 0.5f, (sampleL - sampleR) * 0.5f)
                position += step
            }
            position -= 1.0
            previousLeft = l
            previousRight = r
        }
    }
}

internal class MusicBiquad(
    private val b0: Float,
    private val b1: Float,
    private val b2: Float,
    private val a1: Float,
    private val a2: Float,
) {
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }

    companion object {
        fun lowPass(rate: Int, cutoffHz: Double, q: Double): MusicBiquad {
            val k = tan(PI * cutoffHz / rate)
            val norm = 1.0 / (1.0 + k / q + k * k)
            val b0 = k * k * norm
            return MusicBiquad(
                b0 = b0.toFloat(),
                b1 = (2.0 * b0).toFloat(),
                b2 = b0.toFloat(),
                a1 = (2.0 * (k * k - 1.0) * norm).toFloat(),
                a2 = ((1.0 - k / q + k * k) * norm).toFloat(),
            )
        }
    }
}

/** An in-place radix-2 FFT for one fixed power-of-two size, its twiddles worked out once. */
internal class MusicFft(private val size: Int) {
    private val cosTable = FloatArray(size / 2) { cos(2.0 * PI * it / size).toFloat() }
    private val sinTable = FloatArray(size / 2) { sin(2.0 * PI * it / size).toFloat() }

    fun transform(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = re[i]
                re[i] = re[j]
                re[j] = r
                val m = im[i]
                im[i] = im[j]
                im[j] = m
            }
        }
        var length = 2
        while (length <= size) {
            val half = length / 2
            for (start in 0 until size step length) {
                for (k in 0 until half) {
                    val twiddle = k * (size / length)
                    val wr = cosTable[twiddle]
                    val wi = -sinTable[twiddle]
                    val even = start + k
                    val odd = even + half
                    val oddReal = re[odd] * wr - im[odd] * wi
                    val oddImaginary = re[odd] * wi + im[odd] * wr
                    re[odd] = re[even] - oddReal
                    im[odd] = im[even] - oddImaginary
                    re[even] += oddReal
                    im[even] += oddImaginary
                }
            }
            length = length shl 1
        }
    }
}

/**
 * Reads the first minutes of a song's audio, decoded to 16-bit PCM. The audio is read through a
 * Media3 data source (the download cache, or the network for a miss), so it works for downloaded
 * songs and local files alike.
 */
internal object MusicLyricsPcmReader {
    private const val TimeoutUs = 10_000L

    /**
     * Calls [onPcm] for each decoded block until [maxUs] of the song has been read. Returns false
     * when there is no audio track to read, or its output is not 16-bit PCM.
     */
    suspend fun read(
        openAudio: () -> DataSource?,
        uri: Uri,
        maxUs: Long,
        onPcm: (pcm: ShortBuffer, channels: Int, sampleRate: Int, presentationUs: Long) -> Unit,
    ): Boolean {
        val reader = CachedMediaSource(openAudio, uri)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(reader)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)

            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TimeoutUs)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, TimeoutUs)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val output = codec.outputFormat
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    sampleRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (!output.is16BitPcm()) return false
                } else if (outIndex >= 0) {
                    val output = codec.getOutputBuffer(outIndex)
                    if (info.size > 0 && output != null && info.presentationTimeUs <= maxUs) {
                        output.position(info.offset)
                        output.limit(info.offset + info.size)
                        val shorts = output.slice().order(ByteOrder.nativeOrder()).asShortBuffer()
                        onPcm(shorts, channels, sampleRate, info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || info.presentationTimeUs > maxUs) {
                        outputDone = true
                    }
                }
            }
            return true
        } finally {
            decoder?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            runCatching { extractor.release() }
            reader.close()
        }
    }

    private fun MediaFormat.is16BitPcm(): Boolean =
        !containsKey(MediaFormat.KEY_PCM_ENCODING) || getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT

    /**
     * Lets MediaExtractor seek through a Media3 data source. A forward read continues the open
     * stream; a seek re-opens it at the new position.
     */
    private class CachedMediaSource(
        private val openAudio: () -> DataSource?,
        private val uri: Uri,
    ) : MediaDataSource() {
        private var source: DataSource? = null
        private var nextPosition = -1L
        private var knownSize = -1L

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            try {
                if (source == null || position != nextPosition) {
                    closeSource()
                    val opened = openAudio() ?: return -1
                    val remaining = opened.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                    if (remaining >= 0) knownSize = position + remaining
                    source = opened
                    nextPosition = position
                }
                val read = source?.read(buffer, offset, size) ?: return -1
                if (read < 0) return -1
                nextPosition += read
                return read
            } catch (e: IOException) {
                closeSource()
                return -1
            }
        }

        override fun getSize(): Long = knownSize

        override fun close() {
            closeSource()
        }

        private fun closeSource() {
            try {
                source?.close()
            } catch (e: IOException) {
                // nothing to do: the stream is already gone
            }
            source = null
            nextPosition = -1L
        }
    }
}

/**
 * Lyric timing offset for one song, from listening to it. The core ([MusicLyricsAligner]) is pure;
 * this class only decodes the audio, keeps the envelope of the last few songs and reports how it went.
 *
 * Nothing is saved here: the caller stores a [Outcome.Estimated] offset with [MusicLyricsOffsetStore].
 */
internal class MusicLyricsAutoSync {

    sealed interface Outcome {
        /** [sure] is false for a best guess that is worth checking by ear. */
        data class Estimated(val estimate: MusicOffsetEstimate, val sure: Boolean) : Outcome

        /** No audio to listen to: the song is not downloaded, or the source is unavailable. */
        data object NoAudio : Outcome

        /** The song's audio held too little singing to tell anything from. */
        data object TooLittleAudio : Outcome

        /** The singing and the lyrics did not agree anywhere clear enough. */
        data object NoMatch : Outcome

        /** Listening timed out or the audio could not be decoded. */
        data object Failed : Outcome
    }

    // its own quiet thread: listening must never compete with decoding the song that's playing
    private val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lyrics-offset-auto").apply {
            priority = Thread.NORM_PRIORITY - 2
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    // what the last few songs sounded like, so trying again is instant
    private val heard = object : LinkedHashMap<String, MusicVocalEnvelope>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicVocalEnvelope>?) = size > 3
    }

    fun release() {
        dispatcher.close()
        synchronized(heard) { heard.clear() }
    }

    /**
     * Estimates the offset for [songId]. [audioUri] and [openAudio] point at the song's audio: the
     * downloaded copy through the download cache, or a local file. Pass a null [audioUri] when there
     * is no copy at all. [onProgress] reports 0..1 while the song is listened to.
     */
    suspend fun estimate(
        songId: String,
        audioUri: Uri?,
        durationMs: Long,
        lines: List<LyricLine>,
        openAudio: () -> DataSource?,
        onProgress: (Float) -> Unit = {},
    ): Outcome {
        val sung = musicSungLinesOf(lines)
        if (sung.size < MinSungLines || sung.none { it.startMs > 0L }) return Outcome.NoMatch
        val uri = audioUri ?: return Outcome.NoAudio
        return try {
            withContext(dispatcher) {
                withTimeoutOrNull(TimeoutMs) {
                    listenAndAlign(songId, uri, durationMs, sung, openAudio, onProgress)
                } ?: Outcome.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Automatic lyrics timing for $songId failed", e)
            Outcome.Failed
        }
    }

    private suspend fun listenAndAlign(
        songId: String,
        uri: Uri,
        durationMs: Long,
        sung: List<MusicSungLine>,
        openAudio: () -> DataSource?,
        onProgress: (Float) -> Unit,
    ): Outcome {
        val cached = synchronized(heard) { heard[songId] }
        val vocals = if (cached != null) {
            cached
        } else {
            val analyzer = MusicVocalAnalyzer()
            val decoded = MusicLyricsPcmReader.read(openAudio, uri, MaxSongUs) { pcm, channels, sampleRate, presentationUs ->
                analyzer.feed(pcm, channels, sampleRate, presentationUs)
                if (durationMs > 0) onProgress((presentationUs / 1_000f / durationMs).coerceIn(0f, 1f))
            }
            if (!decoded) return Outcome.NoAudio
            val listened = analyzer.finish() ?: return Outcome.TooLittleAudio
            synchronized(heard) { heard[songId] = listened }
            listened
        }

        val alignment = MusicLyricsAligner.align(sung, vocals, MaxOffsetMs) ?: return Outcome.NoMatch
        if (alignment.confidence < MinConfidence) return Outcome.NoMatch
        Log.i(
            TAG,
            "$songId: offset ${alignment.offsetMs} ms, confidence ${"%.2f".format(alignment.confidence)}, " +
                "${alignment.strongLines}/${alignment.totalLines} lines clear, drift ${alignment.driftMs}",
        )
        return Outcome.Estimated(alignment, sure = alignment.confidence >= SureConfidence)
    }

    private companion object {
        const val TAG = "MusicLyricsAutoSync"

        /** The same range the offset control has. */
        const val MaxOffsetMs = 10_000
        const val MaxSongUs = 15 * 60_000_000L
        const val TimeoutMs = 120_000L
        const val MinSungLines = 4

        /** Below this the match is too unsure to save at all. */
        const val MinConfidence = 0.3f

        /** From here it's a confident match rather than a best guess. */
        const val SureConfidence = 0.55f
    }
}
