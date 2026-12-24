package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class MusicCrossmixAnalysisTest {

    /** Mono audio at the analysis rate: a kick-and-click burst on every beat of [bpm], starting at 0 s. */
    private fun clickTrack(bpm: Double, seconds: Double): FloatArray {
        val rate = MusicCrossmixSampleRate
        val samples = FloatArray((seconds * rate).toInt())
        val period = 60.0 / bpm
        var beatTime = 0.0
        while (beatTime < seconds) {
            val start = (beatTime * rate).toInt()
            for (i in 0 until rate / 20) {
                val index = start + i
                if (index >= samples.size) break
                val t = i / rate.toDouble()
                val kick = 0.9 * exp(-t / 0.03) * sin(2 * PI * 60.0 * t)
                val click = 0.5 * exp(-t / 0.004) * sin(2 * PI * 1_000.0 * t)
                samples[index] += (kick + click).toFloat()
            }
            beatTime += period
        }
        return samples
    }

    private fun analyze(samples: FloatArray): MusicCrossmixTrackAnalysis? {
        val analyzer = MusicCrossmixAnalyzer()
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(4_096, samples.size - offset)
            val chunk = samples.copyOfRange(offset, offset + count)
            analyzer.feed(chunk, count)
            offset += count
        }
        return analyzer.finish(complete = true)
    }

    @Test
    fun detectsTempoOfSteadyClickTrack() {
        val analysis = analyze(clickTrack(bpm = 120.0, seconds = 30.0))
        assertNotNull(analysis)
        val bpm = analysis!!.bpm
        assertNotNull(bpm)
        assertEquals(120f, bpm!!, 2f)
        assertTrue(analysis.isBeatReliable)
    }

    @Test
    fun detectsTempoBelowTheDancePrior() {
        val analysis = analyze(clickTrack(bpm = 100.0, seconds = 30.0))
        assertNotNull(analysis)
        assertEquals(100f, analysis!!.bpm!!, 2f)
    }

    @Test
    fun beatGridHasTheClickPeriod() {
        val analysis = analyze(clickTrack(bpm = 120.0, seconds = 30.0))
        assertNotNull(analysis)
        val beats = analysis!!.beatsMs
        assertTrue("expected about 60 beats, got ${beats.size}", beats.size in 50..70)
        val period = analysis.localBeatMs(15_000L)
        assertNotNull(period)
        assertEquals(500.0, period!!, 6.0)
    }

    @Test
    fun silenceHasNoTempo() {
        val analysis = analyze(FloatArray(MusicCrossmixSampleRate * 12))
        assertNotNull(analysis)
        assertNull(analysis!!.bpm)
        assertTrue(!analysis.isBeatReliable)
    }

    @Test
    fun tooShortAudioGivesNoAnalysis() {
        assertNull(analyze(clickTrack(bpm = 120.0, seconds = 3.0)))
    }

    @Test
    fun silenceHasNoKey() {
        val analysis = analyze(FloatArray(MusicCrossmixSampleRate * 12))
        assertNotNull(analysis)
        assertNull(analysis!!.key)
    }

    @Test
    fun aSteadyChordIsReadAsItsKey() {
        // a C major chord (C, E and G over two octaves) held for twenty seconds; it has no beat, and needs none
        val rate = MusicCrossmixSampleRate
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1_046.5, 1_318.5, 1_568.0)
        val samples = FloatArray(rate * 20) { i ->
            val t = i / rate.toDouble()
            var chord = 0.0
            for (hz in notes) chord += sin(2 * PI * hz * t)
            (0.05 * chord).toFloat()
        }
        val key = analyze(samples)!!.key
        assertNotNull(key)
        assertEquals(0, key!!.tonic)
        assertTrue(!key.minor)
    }

    // ---- saved form ----

    private fun sample(key: MusicKey?) = MusicCrossmixTrackAnalysis(
        analyzedMs = 200_000L,
        complete = true,
        bpm = 124.5f,
        bpmConfidence = 0.8f,
        beatsMs = LongArray(40) { it * 484L },
        barBeats = IntArray(10) { it * 4 },
        sectionBars = intArrayOf(4, 8),
        leadingSilenceEndMs = 300L,
        trailingSilenceStartMs = 199_000L,
        energy = FloatArray(200) { it / 200f },
        key = key,
    )

    private fun saved(analysis: MusicCrossmixTrackAnalysis): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use { MusicCrossmixFormat.write(it, analysis) }
        return bytes.toByteArray()
    }

    private fun load(bytes: ByteArray): MusicCrossmixFormat.Loaded? =
        java.io.DataInputStream(java.io.ByteArrayInputStream(bytes)).use { MusicCrossmixFormat.read(it) }

    @Test
    fun aSavedAnalysisWithAKeyReadsBackTheSame() {
        val original = sample(MusicKey(tonic = 9, minor = true, strength = 0.82f))
        val loaded = load(saved(original))
        assertNotNull(loaded)
        loaded!!
        assertTrue(!loaded.legacy)
        val back = loaded.analysis
        assertEquals(MusicKey(9, minor = true, strength = 0.82f), back.key)
        assertEquals(original.analyzedMs, back.analyzedMs)
        assertEquals(original.bpm, back.bpm)
        assertEquals(original.bpmConfidence, back.bpmConfidence, 0f)
        assertTrue(original.beatsMs.contentEquals(back.beatsMs))
        assertTrue(original.barBeats.contentEquals(back.barBeats))
        assertTrue(original.sectionBars.contentEquals(back.sectionBars))
        assertEquals(original.leadingSilenceEndMs, back.leadingSilenceEndMs)
        assertEquals(original.trailingSilenceStartMs, back.trailingSilenceStartMs)
        assertTrue(original.energy.contentEquals(back.energy))
    }

    @Test
    fun aSavedAnalysisWithoutAKeyReadsBackWithoutOne() {
        val loaded = load(saved(sample(key = null)))
        assertNotNull(loaded)
        assertNull(loaded!!.analysis.key)
        assertTrue(!loaded.legacy)
    }

    @Test
    fun anOldFormatFileStillLoadsWithAnUnknownKey() {
        // the layout of version 1: everything but the key
        val bytes = java.io.ByteArrayOutputStream()
        val original = sample(key = null)
        java.io.DataOutputStream(bytes).use { out ->
            out.writeInt(MusicCrossmixFormat.VersionWithoutKey)
            out.writeLong(original.analyzedMs)
            out.writeBoolean(original.complete)
            out.writeFloat(original.bpm!!)
            out.writeFloat(original.bpmConfidence)
            out.writeInt(original.beatsMs.size)
            original.beatsMs.forEach(out::writeLong)
            out.writeInt(original.barBeats.size)
            original.barBeats.forEach(out::writeInt)
            out.writeInt(original.sectionBars.size)
            original.sectionBars.forEach(out::writeInt)
            out.writeLong(original.leadingSilenceEndMs)
            out.writeLong(original.trailingSilenceStartMs)
            out.writeInt(original.energy.size)
            original.energy.forEach(out::writeFloat)
        }
        val loaded = load(bytes.toByteArray())
        assertNotNull(loaded)
        loaded!!
        assertTrue(loaded.legacy)
        assertNull(loaded.analysis.key)
        assertEquals(124.5f, loaded.analysis.bpm!!, 0f)
        assertEquals(original.beatsMs.size, loaded.analysis.beatsMs.size)
        assertTrue(original.energy.contentEquals(loaded.analysis.energy))
    }

    @Test
    fun anUnknownVersionIsNotLoaded() {
        val bytes = saved(sample(key = null))
        // the version is the first four bytes
        bytes[3] = 99
        assertNull(load(bytes))
    }

    @Test
    fun energyIsOneEntryPerSecondWithALoudestSecondAtOne() {
        val analysis = analyze(clickTrack(bpm = 120.0, seconds = 20.0))
        assertNotNull(analysis)
        val energy = analysis!!.energy
        assertTrue(energy.size in 19..21)
        assertEquals(1f, energy.maxOrNull()!!, 0.001f)
    }
}
