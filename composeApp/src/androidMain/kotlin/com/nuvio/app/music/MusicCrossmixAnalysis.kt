// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

/** The sample rate every crossmix analysis works at. */
internal const val MusicCrossmixSampleRate = 22_050

/**
 * What crossmix learns about one song from its audio: the tempo, the beat grid, the bar lines,
 * the loudness of each second and the key. The planner only blends songs that have all of this.
 */
data class MusicCrossmixTrackAnalysis(
    val analyzedMs: Long,
    /** true when the whole song was read, not just part of it */
    val complete: Boolean,
    val bpm: Float?,
    /** how sure the tempo is, 0..1. Below [ReliableConfidence] the song is not beat-matched */
    val bpmConfidence: Float,
    val beatsMs: LongArray,
    /** the beats that start a bar, as indices into [beatsMs] */
    val barBeats: IntArray,
    /** the bars a new section starts on, as indices into [barBeats] */
    val sectionBars: IntArray,
    val leadingSilenceEndMs: Long,
    val trailingSilenceStartMs: Long,
    /** loudness of each second, 0..1 against the song's loudest second */
    val energy: FloatArray,
    /** the song's key, or null when it could not be told (or the analysis was saved before keys were read) */
    val key: MusicKey? = null,
) {
    val isBeatReliable: Boolean
        get() = bpm != null && bpmConfidence >= ReliableConfidence && beatsMs.size >= 16

    /** the start of each bar, in order */
    fun barStartsMs(): LongArray = LongArray(barBeats.size) { beatsMs[barBeats[it]] }

    /** how big a phrase the bar at [barIndex] starts: 8, 4, 2 or 1 bars, counted from the section starts either side */
    fun phraseLevel(barIndex: Int): Int {
        var previous = 0
        var next = -1
        for (bar in sectionBars) {
            if (bar <= barIndex) previous = bar else { next = bar; break }
        }
        val fromPrevious = phraseLevelOf(barIndex - previous)
        return if (next < 0) fromPrevious else max(fromPrevious, phraseLevelOf(next - barIndex))
    }

    private fun phraseLevelOf(bars: Int): Int = when {
        bars % 8 == 0 -> 8
        bars % 4 == 0 -> 4
        bars % 2 == 0 -> 2
        else -> 1
    }

    /** the 0..1 loudness around [ms], averaged over [windowMs] */
    fun energyAround(ms: Long, windowMs: Long = 4_000L): Float {
        if (energy.isEmpty()) return 0.5f
        val from = ((ms - windowMs / 2) / 1_000L).toInt().coerceIn(0, energy.lastIndex)
        val to = ((ms + windowMs / 2) / 1_000L).toInt().coerceIn(from, energy.lastIndex)
        var sum = 0f
        for (i in from..to) sum += energy[i]
        return sum / (to - from + 1)
    }

    /**
     * The beat period near [ms], least squares over the beats around it. It is steadier than any
     * one detected beat, so two songs can be laid on each other without flamming. Null when there
     * are too few beats or the period is not a plausible tempo.
     */
    fun localBeatMs(ms: Long, span: Int = 12): Double? {
        if (beatsMs.size < 4) return null
        val nearest = beatsMs.indices.minByOrNull { abs(beatsMs[it] - ms) } ?: return null
        val from = (nearest - span).coerceAtLeast(0)
        val to = (nearest + span).coerceAtMost(beatsMs.lastIndex)
        val count = to - from + 1
        if (count < 4) return null
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in from..to) {
            val x = (i - from).toDouble()
            val y = beatsMs[i].toDouble()
            sx += x
            sy += y
            sxx += x * x
            sxy += x * y
        }
        val denominator = count * sxx - sx * sx
        if (denominator == 0.0) return null
        val period = (count * sxy - sx * sy) / denominator
        return period.takeIf { it > 200.0 && it < 1_500.0 }
    }

    companion object {
        /** tempo confidence needed before a song is beat-matched */
        const val ReliableConfidence = 0.35f
    }
}

/**
 * Reads a song's audio frame by frame and keeps what the beat, bar and loudness analysis needs.
 * Samples are mono at [MusicCrossmixSampleRate]; the caller resamples and downmixes.
 */
internal class MusicCrossmixAnalyzer {
    private val ring = FloatArray(FrameSize)
    private var writeIndex = 0
    private var sinceHop = 0
    private var totalSamples = 0L

    private val window = FloatArray(FrameSize) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / (FrameSize - 1))).toFloat() }
    private val real = FloatArray(FrameSize)
    private val imaginary = FloatArray(FrameSize)
    private val previousLog = FloatArray(Bins)
    private val bandRise = FloatArray(BandWeights.size)
    private val frameChroma = FloatArray(12)
    private val frameKeyChroma = FloatArray(12)

    /** pitch class energy of the whole song, summed frame by frame for the key */
    private val keyChroma = FloatArray(12)

    private val flux = GrowingFloats()
    private val rms = GrowingFloats()
    private val low = GrowingFloats()
    private val centroid = GrowingFloats()
    private val kick = GrowingFloats()
    private val snap = GrowingFloats()
    private val harmony = GrowingFloats()

    /** feeds the first [count] samples of [samples] */
    fun feed(samples: FloatArray, count: Int) {
        for (i in 0 until count) {
            ring[writeIndex] = samples[i]
            writeIndex = (writeIndex + 1) and (FrameSize - 1)
            totalSamples++
            if (totalSamples >= FrameSize && ++sinceHop >= HopSize) {
                sinceHop = 0
                analyzeFrame()
            }
        }
    }

    val analyzedMs: Long get() = totalSamples * 1_000L / MusicCrossmixSampleRate

    /** the analysis of everything fed so far, or null when there is too little audio for a tempo */
    fun finish(complete: Boolean): MusicCrossmixTrackAnalysis? {
        if (flux.size < FramesPerSecond * 8) return null

        val onset = onsetEnvelope(flux.toArray())
        val tempo = estimateTempo(onset)
        val beats = tempo?.let { trackBeats(onset, it.first) } ?: LongArray(0)
        val rmsArray = rms.toArray()
        val bars = if (beats.size >= 8) {
            MusicCrossmixBars.find(
                beatFrames = IntArray(beats.size) { msToFrame(beats[it]) },
                frames = MusicCrossmixBars.Frames(
                    onset = onset,
                    kick = kick.toArray(),
                    snap = snap.toArray(),
                    chroma = harmony.toArray(),
                    rms = rmsArray,
                    lowShare = low.toArray(),
                    centroidHz = centroid.toArray(),
                ),
            )
        } else {
            MusicCrossmixBars.None
        }
        val silence = silenceBounds(rmsArray)
        return MusicCrossmixTrackAnalysis(
            analyzedMs = analyzedMs,
            complete = complete,
            bpm = tempo?.first,
            bpmConfidence = tempo?.second ?: 0f,
            beatsMs = beats,
            barBeats = bars.bars,
            sectionBars = bars.sections,
            leadingSilenceEndMs = silence.first,
            trailingSilenceStartMs = silence.second,
            energy = loudnessPerSecond(rmsArray),
            key = MusicKeyEstimator.estimate(keyChroma),
        )
    }

    private fun analyzeFrame() {
        var energy = 0.0
        for (i in 0 until FrameSize) {
            val v = ring[(writeIndex + i) and (FrameSize - 1)]
            energy += v * v
            real[i] = v * window[i]
            imaginary[i] = 0f
        }
        fft(real, imaginary)

        bandRise.fill(0f)
        frameChroma.fill(0f)
        frameKeyChroma.fill(0f)
        var lowEnergy = 0f
        var totalEnergy = 0f
        var weighted = 0f
        for (bin in 1 until Bins) {
            val magnitude = sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin])
            // log-compressed flux: a quiet hi-hat still registers next to a loud pad
            val compressed = ln(1f + 1_000f * magnitude)
            val rise = compressed - previousLog[bin]
            if (rise > 0f) bandRise[BandOf[bin]] += rise
            previousLog[bin] = compressed
            val power = magnitude * magnitude
            totalEnergy += power
            weighted += power * bin
            if (bin <= LowBins) lowEnergy += power
            val pitchClass = PitchClassOf[bin]
            if (pitchClass >= 0 && bin >= HarmonyFromBin) frameChroma[pitchClass] += magnitude
            // the key reads the same spectrum, over the range where the notes are clearest
            if (pitchClass >= 0 && bin >= KeyFromBin && bin <= KeyToBin) frameKeyChroma[pitchClass] += sqrt(magnitude)
        }
        addToKey(sqrt(energy / FrameSize).toFloat())

        var onset = 0f
        for (band in BandWeights.indices) onset += BandWeights[band] * bandRise[band] / BandBins[band]
        flux.add(onset)
        // the kick's attack, and the snare, clap and hat attack, kept apart for finding the bar
        kick.add(bandRise[0] / BandBins[0])
        snap.add(0.5f * (bandRise[2] / BandBins[2] + bandRise[3] / BandBins[3]))
        for (value in frameChroma) harmony.add(value)
        rms.add(sqrt(energy / FrameSize).toFloat())
        low.add(if (totalEnergy > 0f) lowEnergy / totalEnergy else 0f)
        centroid.add(if (totalEnergy > 0f) (weighted / totalEnergy) * MusicCrossmixSampleRate / FrameSize else 0f)
    }

    /**
     * Adds this frame's pitch classes to the song's. Each frame counts equally however loud it is,
     * so a loud chorus does not drown out the verses; frames that are near silence count for nothing.
     */
    private fun addToKey(frameRms: Float) {
        if (frameRms < KeyMinRms) return
        var sum = 0f
        for (value in frameKeyChroma) sum += value
        if (sum <= 0f) return
        for (k in 0 until 12) keyChroma[k] += frameKeyChroma[k] / sum
    }

    /** spectral flux with its local average taken away, so only the jumps remain */
    private fun onsetEnvelope(raw: FloatArray): FloatArray {
        val half = (FramesPerSecond / 2).roundToInt()
        val prefix = DoubleArray(raw.size + 1)
        for (i in raw.indices) prefix[i + 1] = prefix[i] + raw[i]
        val out = FloatArray(raw.size)
        var peak = 0f
        for (i in raw.indices) {
            val from = (i - half).coerceAtLeast(0)
            val to = (i + half).coerceAtMost(raw.size)
            val mean = ((prefix[to] - prefix[from]) / (to - from)).toFloat()
            val value = max(0f, raw[i] - mean)
            out[i] = value
            if (value > peak) peak = value
        }
        if (peak > 0f) for (i in out.indices) out[i] /= peak
        return out
    }

    /** beat period from the onset autocorrelation, biased toward tempos people dance at (around 120); gives bpm and a 0..1 confidence */
    private fun estimateTempo(onset: FloatArray): Pair<Float, Float>? {
        val minLag = (60f / 200f * FramesPerSecond).roundToInt()
        val maxLag = min((60f / 60f * FramesPerSecond).roundToInt(), onset.size / 3)
        if (maxLag <= minLag + 2) return null
        val acf = FloatArray(maxLag + 2)
        val n = onset.size
        for (lag in minLag..maxLag + 1) {
            var sum = 0.0
            var i = 0
            while (i + lag < n) {
                sum += onset[i] * onset[i + lag]
                i++
            }
            acf[lag] = (sum / (n - lag)).toFloat()
        }
        var bestLag = -1
        var bestScore = 0f
        var total = 0f
        for (lag in minLag..maxLag) {
            val bpm = 60f * FramesPerSecond / lag
            val z = ln(bpm / 120f) / ln(2f) / 0.9f
            val prior = exp(-0.5f * z * z)
            val score = acf[lag] * prior
            total += acf[lag]
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag <= 0 || bestScore <= 0f) return null
        // sub-frame peak, so 128 and 129 bpm don't round to the same lag
        val y0 = acf[bestLag - 1]
        val y1 = acf[bestLag]
        val y2 = acf[bestLag + 1]
        val curvature = y0 - 2 * y1 + y2
        val shift = if (curvature < 0f) (0.5f * (y0 - y2) / curvature).coerceIn(-0.5f, 0.5f) else 0f
        var bpm = 60f * FramesPerSecond / (bestLag + shift)
        while (bpm < 78f) bpm *= 2f
        while (bpm > 168f) bpm /= 2f
        val mean = total / (maxLag - minLag + 1)
        val confidence = if (mean > 0f) ((acf[bestLag] / mean - 1.2f) / 2.5f).coerceIn(0f, 1f) else 0f
        return bpm to confidence
    }

    /** dynamic-programming beat tracker: the best chain of beats that lands on onsets with even spacing, each then nudged to its onset peak */
    private fun trackBeats(onset: FloatArray, bpm: Float): LongArray {
        val period = 60f * FramesPerSecond / bpm
        val n = onset.size
        val score = FloatArray(n)
        val back = IntArray(n) { -1 }
        val tightness = 400f
        val longest = (2f * period).roundToInt()
        val shortest = (period / 2f).roundToInt().coerceAtLeast(1)
        // the cost of a gap of d frames, worked out once instead of a log per comparison
        val penalty = FloatArray(longest + 1) { d ->
            if (d == 0) 0f else -tightness * ln(d / period).let { it * it }
        }
        for (t in onset.indices) {
            var best = 0f
            var bestFrom = -1
            val from = (t - longest).coerceAtLeast(0)
            val to = t - shortest
            var tau = from
            while (tau <= to) {
                val candidate = score[tau] + penalty[t - tau]
                if (bestFrom < 0 || candidate > best) {
                    best = candidate
                    bestFrom = tau
                }
                tau++
            }
            score[t] = onset[t] + if (bestFrom >= 0) max(0f, best) else 0f
            back[t] = if (bestFrom >= 0 && best > 0f) bestFrom else -1
        }
        var t = (n - period.roundToInt()).coerceAtLeast(0)
        var end = t
        var endScore = -1f
        while (t < n) {
            if (score[t] > endScore) {
                endScore = score[t]
                end = t
            }
            t++
        }
        val frames = ArrayList<Int>()
        var cursor = end
        while (cursor >= 0) {
            frames += cursor
            cursor = back[cursor]
        }
        frames.reverse()
        return LongArray(frames.size) { index ->
            val f = frames[index]
            val y0 = onset.getOrElse(f - 1) { 0f }
            val y1 = onset[f]
            val y2 = onset.getOrElse(f + 1) { 0f }
            val curvature = y0 - 2 * y1 + y2
            val shift = if (curvature < 0f) (0.5f * (y0 - y2) / curvature).coerceIn(-0.5f, 0.5f) else 0f
            frameToMs(f + shift)
        }
    }

    /** where sound starts and stops: 45 dB under the loudest frame */
    private fun silenceBounds(rms: FloatArray): Pair<Long, Long> {
        val threshold = (rms.maxOrNull() ?: 0f) * 0.0056f
        val first = rms.indexOfFirst { it > threshold }.coerceAtLeast(0)
        val last = rms.indexOfLast { it > threshold }.coerceAtLeast(first)
        return frameToMs(first.toFloat()) to min(frameToMs(last + 1f), analyzedMs)
    }

    /** each second's loudness relative to the song's loudest second (0..1), on a 24 dB scale */
    private fun loudnessPerSecond(rms: FloatArray): FloatArray {
        val seconds = (rms.size / FramesPerSecond).toInt().coerceAtLeast(1)
        val db = FloatArray(seconds)
        for (s in 0 until seconds) {
            var energy = 0.0
            val from = (s * FramesPerSecond).toInt().coerceAtMost(rms.size)
            val to = min(rms.size, ((s + 1) * FramesPerSecond).toInt())
            for (f in from until to) energy += rms[f] * rms[f]
            val count = max(1, to - from)
            db[s] = (10.0 * log10(energy / count + 1e-12)).toFloat()
        }
        val peak = db.maxOrNull() ?: 0f
        return FloatArray(seconds) { ((db[it] - (peak - 24f)) / 24f).coerceIn(0f, 1f) }
    }

    // flux peaks when a hit is about 3/4 along the analysis window, not at its centre (measured on clean kicks)
    private val onsetLagSamples = FrameSize * 0.27f

    private fun frameToMs(frame: Float): Long =
        ((frame * HopSize + FrameSize / 2f + onsetLagSamples) * 1_000f / MusicCrossmixSampleRate).toLong()

    private fun msToFrame(ms: Long): Int =
        ((ms * MusicCrossmixSampleRate / 1_000f - FrameSize / 2f - onsetLagSamples) / HopSize).roundToInt()

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until re.size) {
            var bit = re.size shr 1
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
        while (length <= re.size) {
            val half = length / 2
            for (start in re.indices step length) {
                for (k in 0 until half) {
                    val twiddle = k * (FrameSize / length)
                    val wr = CosTable[twiddle]
                    val wi = -SinTable[twiddle]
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

    private class GrowingFloats {
        private var values = FloatArray(4_096)
        var size = 0
            private set

        fun add(value: Float) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun toArray(): FloatArray = values.copyOf(size)
    }

    private companion object {
        const val FrameSize = 1_024
        const val HopSize = 256
        const val Bins = FrameSize / 2 + 1
        val FramesPerSecond = MusicCrossmixSampleRate / 256f
        // bins up to ~150 Hz: the kick and the bass line
        val LowBins = (150f * FrameSize / MusicCrossmixSampleRate).roundToInt()
        // under ~300 Hz the bins are wider than a semitone, so chord changes are only read from above it
        val HarmonyFromBin = (300f * FrameSize / MusicCrossmixSampleRate).roundToInt()
        // the key is read from ~330 Hz to 2 kHz: the bins are narrower than a semitone from there up, and hats and air add little pitch above
        val KeyFromBin = (330f * FrameSize / MusicCrossmixSampleRate).roundToInt()
        val KeyToBin = (2_000f * FrameSize / MusicCrossmixSampleRate).roundToInt()
        // frames quieter than about -50 dBFS carry no usable pitch
        const val KeyMinRms = 0.003f
        // the pitch class of each bin between 55 Hz and 5 kHz (-1 outside)
        val PitchClassOf = IntArray(Bins) { bin ->
            val frequency = bin * MusicCrossmixSampleRate.toFloat() / FrameSize
            if (bin == 0 || frequency !in 55f..5_000f) {
                -1
            } else {
                ((69 + 12 * (ln(frequency / 440f) / ln(2f))).roundToInt() % 12 + 12) % 12
            }
        }
        // onset bands: kick and bass, low mids, mids (snare body, vocals), highs (hats, air)
        val BandEdgesHz = floatArrayOf(160f, 600f, 3_000f)
        val BandWeights = floatArrayOf(1f, 0.8f, 0.55f, 0.2f)
        val BandOf = IntArray(Bins) { bin ->
            val hz = bin * MusicCrossmixSampleRate.toFloat() / FrameSize
            BandEdgesHz.indexOfFirst { hz < it }.let { if (it < 0) BandEdgesHz.size else it }
        }
        val BandBins = FloatArray(BandWeights.size) { band ->
            (1 until Bins).count { BandOf[it] == band }.coerceAtLeast(1).toFloat()
        }
        val CosTable = FloatArray(FrameSize / 2) { cos(2.0 * PI * it / FrameSize).toFloat() }
        val SinTable = FloatArray(FrameSize / 2) { sin(2.0 * PI * it / FrameSize).toFloat() }
    }
}

/**
 * Finds the bar lines of a song from its beats: which beat is the one, where the sections change.
 * Uses the chords, the kick and snare balance, the bass accents and the sound around each beat.
 */
internal object MusicCrossmixBars {

    /** what the analyser kept for every frame; chroma holds 12 values per frame */
    class Frames(
        val onset: FloatArray,
        val kick: FloatArray,
        val snap: FloatArray,
        val chroma: FloatArray,
        val rms: FloatArray,
        val lowShare: FloatArray,
        val centroidHz: FloatArray,
    )

    /** bars: the beat index each bar starts on. sections: the bar index each section starts on */
    class Found(val bars: IntArray, val sections: IntArray)

    val None = Found(IntArray(0), IntArray(0))

    fun find(beatFrames: IntArray, frames: Frames): Found {
        if (beatFrames.size < 8 || frames.rms.isEmpty()) return None
        val period = medianGap(beatFrames)
        val beats = BeatSound(beatFrames, period, frames)
        val position = barPositions(beatFrames, period, beats)
        val bars = position.indices.filter { position[it] == 0 }.toIntArray()
        return Found(bars, sectionStarts(bars, beats))
    }

    /** each beat's place in its bar (0 is the one): the best run through the evidence, where the count only jumps once bars of it disagree */
    private fun barPositions(beatFrames: IntArray, period: Float, beats: BeatSound): IntArray {
        val n = beats.size
        val harmony = harmonyChange(beats)
        val texture = textureChange(beats)
        // kick and snare on one shared scale, so a song with no snare doesn't get its hiss blown up into a backbeat
        val drumScale = 2f / (beats.kick.average() + beats.snap.average()).toFloat().coerceAtLeast(1e-6f)
        val accentScale = 1f / beats.accent.average().toFloat().coerceAtLeast(1e-9f)
        val fit = FloatArray(n * 4)
        for (i in 0 until n) {
            // kick beats (the one and three) against snare and clap beats (two and four)
            val backbeat = ((beats.kick[i] - beats.snap[i]) * drumScale).coerceIn(-2f, 2f) * BackbeatWeight
            val one = HarmonyWeight * harmony[i] + TextureWeight * texture[i] + AccentWeight * beats.accent[i] * accentScale
            fit[i * 4] = one + backbeat
            fit[i * 4 + 1] = -backbeat
            fit[i * 4 + 2] = HarmonyWeight * ThreeShare * harmony[i] + backbeat
            fit[i * 4 + 3] = -backbeat
        }

        val score = FloatArray(4) { fit[it] }
        val next = FloatArray(4)
        val back = IntArray(n * 4)
        for (i in 1 until n) {
            // a beat the tracker skipped still moves the count on by the beats its gap spans
            val step = ((beatFrames[i] - beatFrames[i - 1]) / period).roundToInt().coerceAtLeast(1)
            var leader = 0
            for (k in 1 until 4) if (score[k] > score[leader]) leader = k
            val jump = score[leader] - JumpCost
            for (k in 0 until 4) {
                val from = Math.floorMod(k - step, 4)
                val kept = score[from] >= jump
                next[k] = (if (kept) score[from] else jump) + fit[i * 4 + k]
                back[i * 4 + k] = if (kept) from else leader
            }
            next.copyInto(score)
        }
        val position = IntArray(n)
        var state = (0 until 4).maxBy { score[it] }
        for (i in n - 1 downTo 0) {
            position[i] = state
            if (i > 0) state = back[i * 4 + state]
        }
        return position
    }

    /** how far the chords move at each beat, the two beats before against the two after; a usual move is 1 and a steady drone stays near 0 */
    private fun harmonyChange(beats: BeatSound): FloatArray {
        val n = beats.size
        // square roots so one loud note can't outweigh the rest of a chord
        val rooted = FloatArray(n * 12) { sqrt(beats.chroma[it]) }
        val change = FloatArray(n)
        val before = FloatArray(12)
        val after = FloatArray(12)
        for (i in 2 until n - 1) {
            for (k in 0 until 12) {
                before[k] = rooted[(i - 2) * 12 + k] + rooted[(i - 1) * 12 + k]
                after[k] = rooted[i * 12 + k] + rooted[(i + 1) * 12 + k]
            }
            change[i] = 1f - cosine(before, after)
        }
        val usual = change.average().toFloat().coerceAtLeast(0.03f)
        for (i in change.indices) change[i] /= usual
        return change
    }

    /** a clear change in the sound right at a beat: sections start on the one, so only the peak of a big change counts */
    private fun textureChange(beats: BeatSound): FloatArray {
        val change = soundChange(arrayOf(beats.decibels(), beats.low, beats.bright, beats.density), window = 4)
        return FloatArray(change.size) { i ->
            if (change[i] >= MinSectionChange && isPeak(change, i, 2)) (change[i] - 1.5f).coerceAtMost(6f) else 0f
        }
    }

    /** bars where a new section begins: the sound clearly changes between the four bars before and the four after */
    private fun sectionStarts(bars: IntArray, beats: BeatSound): IntArray {
        val count = bars.size
        if (count < 8) return IntArray(0)
        val power = FloatArray(count)
        val low = FloatArray(count)
        val bright = FloatArray(count)
        val density = FloatArray(count)
        for (b in 0 until count) {
            val from = bars[b]
            val to = if (b + 1 < count) bars[b + 1] else min(beats.size, from + 4)
            for (i in from until to) {
                power[b] += beats.power[i]
                low[b] += beats.low[i]
                bright[b] += beats.bright[i]
                density[b] += beats.density[i]
            }
            val beatsInBar = (to - from).coerceAtLeast(1).toFloat()
            power[b] /= beatsInBar
            low[b] /= beatsInBar
            bright[b] /= beatsInBar
            density[b] /= beatsInBar
        }
        val decibels = FloatArray(count) { (10.0 * log10(power[it] + 1e-12)).toFloat() }
        val change = soundChange(arrayOf(decibels, low, bright, density), window = 4)

        // sections a few bars long keep the whole song changing, so the bar has to clear a fixed level and top its neighbours
        val picked = ArrayList<Int>()
        for (b in (2..count - 2).sortedByDescending { change[it] }) {
            if (change[b] < MinSectionChange) break
            if (isPeak(change, b, 2) && picked.none { abs(it - b) < 4 }) picked += b
        }
        return picked.sorted().toIntArray()
    }

    /** at each point, how far the average of each series moves between the window before and the window after, in that series' own spread */
    private fun soundChange(series: Array<FloatArray>, window: Int): FloatArray {
        val n = series[0].size
        val change = FloatArray(n)
        for ((index, values) in series.withIndex()) {
            val spread = standardDeviation(values).coerceAtLeast(SpreadFloors[index])
            val prefix = DoubleArray(n + 1)
            for (i in 0 until n) prefix[i + 1] = prefix[i] + values[i]
            for (i in 0 until n) {
                val w = min(window, min(i, n - i))
                if (w < 2) continue
                val before = (prefix[i] - prefix[i - w]) / w
                val after = (prefix[i + w] - prefix[i]) / w
                change[i] += (abs(after - before) / spread).toFloat()
            }
        }
        return change
    }

    /** each beat's sound, gathered over the frames from it to the next beat */
    private class BeatSound(beatFrames: IntArray, period: Float, frames: Frames) {
        val size = beatFrames.size
        val kick = FloatArray(size)
        val snap = FloatArray(size)
        val accent = FloatArray(size)
        val power = FloatArray(size)
        val low = FloatArray(size)
        val bright = FloatArray(size)
        val density = FloatArray(size)
        val chroma = FloatArray(size * 12)

        init {
            val last = frames.rms.lastIndex
            for (i in 0 until size) {
                val at = beatFrames[i].coerceIn(0, last)
                kick[i] = peakNear(frames.kick, at)
                snap[i] = peakNear(frames.snap, at)
                for (f in max(0, at - 1)..min(last, at + 4)) {
                    accent[i] = max(accent[i], frames.rms[f] * sqrt(frames.lowShare[f]))
                }
                val until = (if (i + 1 < size) beatFrames[i + 1] else (at + period).roundToInt()).coerceIn(at + 1, last + 1)
                for (f in at until until) {
                    power[i] += frames.rms[f] * frames.rms[f]
                    low[i] += frames.lowShare[f]
                    bright[i] += frames.centroidHz[f]
                    density[i] += frames.onset[f]
                    for (k in 0 until 12) chroma[i * 12 + k] += frames.chroma[f * 12 + k]
                }
                val count = (until - at).coerceAtLeast(1).toFloat()
                power[i] /= count
                low[i] /= count
                bright[i] /= count
                density[i] /= count
            }
        }

        fun decibels() = FloatArray(size) { (10.0 * log10(power[it] + 1e-12)).toFloat() }

        // the strongest attack within two frames of the beat, since a beat is placed on its onset peak give or take a frame
        private fun peakNear(values: FloatArray, at: Int): Float {
            var best = 0f
            for (f in max(0, at - 2)..min(values.lastIndex, at + 2)) best = max(best, values[f])
            return best
        }
    }

    private fun medianGap(beatFrames: IntArray): Float {
        val gaps = IntArray(beatFrames.size - 1) { beatFrames[it + 1] - beatFrames[it] }.sorted()
        return gaps[gaps.size / 2].coerceAtLeast(1).toFloat()
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var aa = 0f
        var bb = 0f
        for (k in a.indices) {
            dot += a[k] * b[k]
            aa += a[k] * a[k]
            bb += b[k] * b[k]
        }
        return if (aa <= 0f || bb <= 0f) 1f else dot / sqrt(aa * bb)
    }

    private fun isPeak(values: FloatArray, at: Int, reach: Int): Boolean =
        (max(0, at - reach)..min(values.lastIndex, at + reach)).all { values[it] <= values[at] }

    private fun standardDeviation(values: FloatArray): Float {
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size.coerceAtLeast(1)).toFloat()
    }

    private const val HarmonyWeight = 1f
    // chords change on the three now and then, never as often as on the one
    private const val ThreeShare = 0.35f
    private const val BackbeatWeight = 0.6f
    private const val TextureWeight = 0.5f
    private const val AccentWeight = 0.3f
    // roughly two clear bars of contrary evidence before the count is allowed to jump
    private const val JumpCost = 8f
    // a section start has to change at least this much, summed over the series in their own spreads
    private const val MinSectionChange = 2.5f
    // the smallest spread each series is measured in (dB, bass share, brightness in Hz, busyness)
    private val SpreadFloors = floatArrayOf(1f, 0.02f, 150f, 0.02f)
}

/** Decodes a song's audio to mono samples at [MusicCrossmixSampleRate] and feeds them to an analyzer. */
internal object MusicCrossmixDecoder {
    /** the longest song that is read whole, in microseconds */
    const val MaxTrackUs = 15 * 60_000_000L

    private const val TimeoutUs = 10_000L

    class Outcome(val reachedEnd: Boolean, val lastPresentationUs: Long, val durationUs: Long)

    /**
     * Reads the first audio track of [uri]. Throws when the source cannot be opened or decoded
     * (for example a stream that needs headers the platform does not accept), or when [deadlineMs]
     * passes first. Nothing is cached here; the caller decides what to keep.
     */
    fun decodeInto(
        context: Context,
        uri: Uri,
        headers: Map<String, String>,
        analyzer: MusicCrossmixAnalyzer,
        deadlineMs: Long,
    ): Outcome {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            when (uri.scheme?.lowercase()) {
                "http", "https" -> extractor.setDataSource(uri.toString(), headers)
                "file", null -> extractor.setDataSource(requireNotNull(uri.path) { "no file path" })
                else -> extractor.setDataSource(context, uri, headers)
            }
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("no audio type")
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var floatPcm = false
            val resampler = MonoResampler(analyzer)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var reachedEnd = false
            var last = 0L
            while (!reachedEnd) {
                if (System.currentTimeMillis() > deadlineMs) error("timed out while decoding")
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TimeoutUs)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex) ?: error("no input buffer")
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, TimeoutUs)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val changed = codec.outputFormat
                        channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        rate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        floatPcm = changed.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                            AudioFormat.ENCODING_PCM_FLOAT
                    }
                    else -> if (outIndex >= 0) {
                        val buffer = codec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            resampler.push(buffer.slice().order(ByteOrder.nativeOrder()), floatPcm, channels, rate)
                            last = info.presentationTimeUs
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) reachedEnd = true
                        if (last >= MaxTrackUs) break
                    }
                }
            }
            return Outcome(reachedEnd = reachedEnd, lastPresentationUs = last, durationUs = durationUs)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    /** downmixes interleaved PCM to mono and resamples it to the analyser rate, carrying phase between calls */
    private class MonoResampler(private val analyzer: MusicCrossmixAnalyzer) {
        private val out = FloatArray(8_192)
        private var count = 0
        private var position = 0.0
        private var previous = 0f

        fun push(pcm: ByteBuffer, floatPcm: Boolean, channels: Int, inputRate: Int) {
            if (channels <= 0 || inputRate <= 0) return
            val bytesPerSample = if (floatPcm) 4 else 2
            val frames = pcm.remaining() / (bytesPerSample * channels)
            val step = inputRate.toDouble() / MusicCrossmixSampleRate
            for (frame in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) {
                    sum += if (floatPcm) pcm.getFloat() else pcm.getShort() / 32_768f
                }
                val current = sum / channels
                // emit every output sample that falls between the previous input sample and this one
                while (position <= 1.0) {
                    out[count++] = previous + (current - previous) * position.toFloat()
                    if (count == out.size) {
                        analyzer.feed(out, count)
                        count = 0
                    }
                    position += step
                }
                position -= 1.0
                previous = current
            }
            if (count > 0) {
                analyzer.feed(out, count)
                count = 0
            }
        }
    }
}
