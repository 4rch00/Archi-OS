package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCrossmixPlannerTest {

    /** A steady song: a beat every [bpm], a bar every four beats, all of it loud at [energy]. */
    private fun track(
        bpm: Double,
        seconds: Int,
        leadingSilenceMs: Long = 0L,
        energy: Float = 0.6f,
        complete: Boolean = true,
        confidence: Float = 0.9f,
        withBars: Boolean = true,
        key: MusicKey? = null,
    ): MusicCrossmixTrackAnalysis {
        val period = 60_000.0 / bpm
        val count = (seconds * 1_000 / period).toInt()
        val beats = LongArray(count) { (it * period).toLong() }
        return MusicCrossmixTrackAnalysis(
            analyzedMs = seconds * 1_000L,
            complete = complete,
            bpm = bpm.toFloat(),
            bpmConfidence = confidence,
            beatsMs = beats,
            barBeats = if (withBars) IntArray(count / 4) { it * 4 } else IntArray(0),
            sectionBars = IntArray(0),
            leadingSilenceEndMs = leadingSilenceMs,
            trailingSilenceStartMs = seconds * 1_000L,
            energy = FloatArray(seconds) { energy },
            key = key,
        )
    }

    private val duration = 200_000L

    private val cMajor = MusicKey(tonic = 0, minor = false, strength = 0.8f)
    private val aMinor = MusicKey(tonic = 9, minor = true, strength = 0.8f)
    private val gMajor = MusicKey(tonic = 7, minor = false, strength = 0.8f)
    private val fSharpMajor = MusicKey(tonic = 6, minor = false, strength = 0.8f)

    private fun closePlan(outBpm: Double, outKey: MusicKey?, inBpm: Double, inKey: MusicKey?) =
        MusicCrossmixPlanner.plan(
            outgoing = track(outBpm, 200, key = outKey),
            outgoingDurationMs = duration,
            incoming = track(inBpm, 200, key = inKey),
            style = MusicCrossmixStyle.SHORT,
            options = MusicCrossmixOptions(closeOnly = true),
        )

    @Test
    fun closeOnlyBlendsSongsWithCompatibleKeysAndTempos() {
        assertNotNull(closePlan(120.0, cMajor, 122.0, cMajor))
        // relative minor and a neighbor on the wheel
        assertNotNull(closePlan(120.0, cMajor, 122.0, aMinor))
        assertNotNull(closePlan(120.0, cMajor, 122.0, gMajor))
    }

    @Test
    fun closeOnlyRefusesSongsWhoseKeysClash() {
        assertNull(closePlan(120.0, cMajor, 122.0, fSharpMajor))
    }

    @Test
    fun keysAreIgnoredWhenCloseOnlyIsOff() {
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, key = cMajor),
            outgoingDurationMs = duration,
            incoming = track(122.0, 200, key = fSharpMajor),
            style = MusicCrossmixStyle.SHORT,
            options = MusicCrossmixOptions(closeOnly = false),
        )
        assertNotNull(plan)
    }

    @Test
    fun closeOnlyFallsBackToTempoWhenEitherKeyIsUnknown() {
        assertNotNull(closePlan(120.0, null, 122.0, fSharpMajor))
        assertNotNull(closePlan(120.0, cMajor, 122.0, null))
        assertNotNull(closePlan(120.0, null, 122.0, null))
        // and the tempo still has to be close
        assertNull(closePlan(120.0, null, 130.0, null))
    }

    @Test
    fun closeOnlyStillRefusesATempoGapWhenTheKeysMatch() {
        assertNull(closePlan(120.0, cMajor, 130.0, cMajor))
    }

    @Test
    fun closeOnlyCountsHalfAndDoubleTimeAsTheSameTempo() {
        // 120 against 62 is within 6 BPM of half time; against 236 it is within 6 BPM of double time
        assertNotNull(closePlan(120.0, cMajor, 62.0, cMajor))
        assertNotNull(closePlan(120.0, cMajor, 236.0, cMajor))
        assertNull(closePlan(120.0, cMajor, 80.0, cMajor))
    }

    @Test
    fun songsAreCloseCombinesTempoAndKey() {
        assertTrue(MusicCrossmixPlanner.songsAreClose(120.0, 125.0, cMajor, gMajor))
        assertFalse(MusicCrossmixPlanner.songsAreClose(120.0, 125.0, cMajor, fSharpMajor))
        assertFalse(MusicCrossmixPlanner.songsAreClose(120.0, 128.0, cMajor, cMajor))
        assertTrue(MusicCrossmixPlanner.songsAreClose(120.0, 125.0, null, fSharpMajor))
    }

    @Test
    fun tempoIsCloseUsesSixBpmAndHalfOrDoubleTime() {
        assertTrue(MusicCrossmixPlanner.tempoIsClose(120.0, 126.0))
        assertFalse(MusicCrossmixPlanner.tempoIsClose(120.0, 126.5))
        assertTrue(MusicCrossmixPlanner.tempoIsClose(124.0, 62.0))
        assertTrue(MusicCrossmixPlanner.tempoIsClose(62.0, 124.0))
        assertFalse(MusicCrossmixPlanner.tempoIsClose(124.0, 90.0))
    }

    @Test
    fun blendStartsOnABarLineInTheLastThirtySeconds() {
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        plan!!
        // bars are two seconds apart at 120 bpm
        assertEquals(0L, plan.outStartMs % 2_000L)
        assertTrue(plan.outStartMs >= duration - MusicCrossmixPlanner.MaxLeadMs)
        assertTrue(plan.outStartMs + plan.lengthMs <= duration - MusicCrossmixPlanner.TailMarginMs)
        assertEquals(8, plan.lengthBeats)
        assertEquals(4_000L, plan.lengthMs)
    }

    @Test
    fun blendPrefersTheBiggestPhraseBoundary() {
        // bars 0, 8, 16 ... (every 16 s) are eight-bar phrase starts
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        assertEquals(0L, plan!!.outStartMs % 16_000L)
    }

    @Test
    fun incomingSongStartsOnItsFirstBarAfterItsSilence() {
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200, leadingSilenceMs = 3_000L),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        assertEquals(4_000L, plan!!.incomingStartMs)
    }

    @Test
    fun equalTempoIsBeatMatchedAtFullSpeed() {
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        assertTrue(plan!!.beatMatched)
        assertEquals(1f, plan.incomingSpeed, 0f)
    }

    @Test
    fun tempoWithinThreePercentIsLaidOnByPlaybackSpeed() {
        // 123 bpm against 120: the incoming beat is about 2.4% shorter, so it plays about 2.4% slower
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(123.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        assertTrue(plan!!.beatMatched)
        assertEquals(60_000.0 / 123.0 / 500.0, plan.incomingSpeed.toDouble(), 0.002)
    }

    @Test
    fun tempoOutsideThreePercentStaysAtFullSpeedAndUnmatched() {
        // 110 bpm against 120 is about 9% apart: the blend still starts on a bar, but beats are not locked
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(110.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNotNull(plan)
        assertFalse(plan!!.beatMatched)
        assertEquals(1f, plan.incomingSpeed, 0f)
    }

    @Test
    fun longStyleBlendsSixteenBeats() {
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.LONG,
        )
        assertNotNull(plan)
        assertEquals(16, plan!!.lengthBeats)
    }

    @Test
    fun autoStyleUsesTheLongBlendForCalmSongsOnly() {
        val calm = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, energy = 0.3f),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200, energy = 0.3f),
            style = MusicCrossmixStyle.AUTO,
        )
        val busy = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, energy = 0.8f),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200, energy = 0.8f),
            style = MusicCrossmixStyle.AUTO,
        )
        assertEquals(16, calm!!.lengthBeats)
        assertEquals(8, busy!!.lengthBeats)
    }

    @Test
    fun noPlanWithoutAReliableTempoOrBars() {
        val noTempo = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, confidence = 0.1f),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        val noBars = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, withBars = false),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNull(noTempo)
        assertNull(noBars)
    }

    @Test
    fun noPlanWhenEitherSongWasNotReadWhole() {
        val partialOutgoing = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200, complete = false),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        val partialIncoming = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 200),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200, complete = false),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNull(partialOutgoing)
        assertNull(partialIncoming)
    }

    @Test
    fun noPlanWhenNoBarFallsInTheWindow() {
        // the song's beats stop after eight seconds, long before its end: nothing to start on
        val plan = MusicCrossmixPlanner.plan(
            outgoing = track(120.0, 8),
            outgoingDurationMs = duration,
            incoming = track(120.0, 200),
            style = MusicCrossmixStyle.SHORT,
        )
        assertNull(plan)
    }
}
