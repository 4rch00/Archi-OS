package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of the transition, equalizer preamp and blur settings. */
class MusicTransitionsTest {

    // ---- transition mode ----

    @Test
    fun crossmixWinsOverACrossfadeLength() {
        assertEquals(MusicTransitionMode.CROSSMIX, reconcileTransitionMode(null, true, 6))
        assertEquals(MusicTransitionMode.CROSSMIX, reconcileTransitionMode(MusicTransitionMode.OFF, true, 0))
    }

    @Test
    fun aCrossfadeLengthIsFade() {
        assertEquals(MusicTransitionMode.FADE, reconcileTransitionMode(null, false, 6))
        assertEquals(MusicTransitionMode.FADE, reconcileTransitionMode(MusicTransitionMode.OFF, false, 4))
    }

    @Test
    fun withNothingOnTheModeIsGaplessUnlessItWasOff() {
        assertEquals(MusicTransitionMode.GAPLESS, reconcileTransitionMode(null, false, 0))
        assertEquals(MusicTransitionMode.GAPLESS, reconcileTransitionMode(MusicTransitionMode.FADE, false, 0))
        assertEquals(MusicTransitionMode.GAPLESS, reconcileTransitionMode(MusicTransitionMode.CROSSMIX, false, 0))
        assertEquals(MusicTransitionMode.OFF, reconcileTransitionMode(MusicTransitionMode.OFF, false, 0))
    }

    @Test
    fun crossmixLengthSnapsToAllowedValues() {
        assertEquals(0, normalizeCrossmixLength(0))
        assertEquals(0, normalizeCrossmixLength(-3))
        assertEquals(4, normalizeCrossmixLength(1))
        assertEquals(12, normalizeCrossmixLength(13))
        assertEquals(24, normalizeCrossmixLength(30))
        assertTrue(CrossmixLengthSteps.all { normalizeCrossmixLength(it) == it })
    }

    // ---- blur ----

    @Test
    fun aSavedBlurLevelWins() {
        assertEquals(MotionBlur.LOW, blurLevelFromStored("LOW", false))
        assertEquals(MotionBlur.OFF, blurLevelFromStored("OFF", true))
    }

    @Test
    fun theOldBlurSwitchMapsToFullAndOff() {
        assertEquals(MotionBlur.FULL, blurLevelFromStored(null, true))
        assertEquals(MotionBlur.OFF, blurLevelFromStored(null, false))
    }

    @Test
    fun aFreshInstallOrUnknownLevelStartsFullUnlessTheSwitchWasOff() {
        assertEquals(MotionBlur.FULL, blurLevelFromStored(null, null))
        assertEquals(MotionBlur.FULL, blurLevelFromStored("nonsense", null))
        assertEquals(MotionBlur.OFF, blurLevelFromStored("nonsense", false))
    }

    @Test
    fun blurGetsStrongerFromOffToFull() {
        assertEquals(0f, MotionBlur.OFF.pageRadius, 0f)
        assertTrue(MotionBlur.LOW.pageRadius in 0.1f..MotionBlur.FULL.pageRadius)
        assertTrue(MotionBlur.LOW.glassDp < MotionBlur.FULL.glassDp)
    }

    // ---- preamp ----

    @Test
    fun aBoostIsMillibelsAndACutIsNot() {
        assertEquals(600, preampBoostMillibels(6, bypassed = false))
        assertEquals(1_200, preampBoostMillibels(12, bypassed = false))
        assertEquals(0, preampBoostMillibels(0, bypassed = false))
        assertEquals(0, preampBoostMillibels(-6, bypassed = false))
    }

    @Test
    fun aCutIsALinearVolumeFactor() {
        assertEquals(0.501f, preampCutFactor(-6, bypassed = false, directOutput = false), 0.001f)
        assertEquals(0.251f, preampCutFactor(-12, bypassed = false, directOutput = false), 0.001f)
        assertEquals(1f, preampCutFactor(0, bypassed = false, directOutput = false), 0f)
        assertEquals(1f, preampCutFactor(6, bypassed = false, directOutput = false), 0f)
    }

    @Test
    fun bypassAndDirectOutputLeaveTheLevelAlone() {
        assertEquals(0, preampBoostMillibels(6, bypassed = true))
        assertEquals(1f, preampCutFactor(-12, bypassed = true, directOutput = false), 0f)
        assertEquals(1f, preampCutFactor(-12, bypassed = false, directOutput = true), 0f)
    }

    @Test
    fun decibelLabelsCarryTheirSign() {
        assertEquals("+3", signedDb(3))
        assertEquals("0", signedDb(0))
        assertEquals("-3", signedDb(-3))
    }

    // ---- blend length ----

    @Test
    fun blendLengthsAreWholeBars() {
        // 500 ms beats (120 BPM): 6 s is 12 beats, three bars; the shorter fallback is one bar
        assertEquals(listOf(12, 4), crossmixBeatLengths(6_000L, 500.0))
        assertEquals(listOf(48, 24), crossmixBeatLengths(24_000L, 500.0))
        assertTrue(crossmixBeatLengths(8_000L, 480.0).all { it % 4 == 0 })
    }

    @Test
    fun blendLengthsStayInsideTheLeadWindow() {
        // 60 s asked for, but the planner never starts a blend more than 30 s from the end
        val lengths = crossmixBeatLengths(60_000L, 500.0)
        assertEquals(60, lengths.first())
        assertTrue(lengths.first() * 500.0 <= MusicCrossmixPlanner.MaxLeadMs)
        // a very short ask is still a bar
        assertEquals(listOf(4), crossmixBeatLengths(1_000L, 500.0))
    }

    // ---- planner options ----

    private fun track(bpm: Double, seconds: Int = 200, key: MusicKey? = null): MusicCrossmixTrackAnalysis {
        val period = 60_000.0 / bpm
        val count = (seconds * 1_000 / period).toInt()
        return MusicCrossmixTrackAnalysis(
            analyzedMs = seconds * 1_000L,
            complete = true,
            bpm = bpm.toFloat(),
            bpmConfidence = 0.9f,
            beatsMs = LongArray(count) { (it * period).toLong() },
            barBeats = IntArray(count / 4) { it * 4 },
            sectionBars = IntArray(0),
            leadingSilenceEndMs = 0L,
            trailingSilenceStartMs = seconds * 1_000L,
            energy = FloatArray(seconds) { 0.6f },
            key = key,
        )
    }

    private val duration = 200_000L

    private fun plan(outBpm: Double, inBpm: Double, options: MusicCrossmixOptions) =
        MusicCrossmixPlanner.plan(track(outBpm), duration, track(inBpm), MusicCrossmixStyle.SHORT, options)

    @Test
    fun defaultOptionsChangeNothing() {
        val withOptions = plan(120.0, 123.0, MusicCrossmixOptions())
        val without = MusicCrossmixPlanner.plan(track(120.0), duration, track(123.0), MusicCrossmixStyle.SHORT)
        assertEquals(without, withOptions)
    }

    @Test
    fun onlyWhenSongsAreCloseRefusesTempoGapsOverSixBpm() {
        // 120 against 128 BPM is 8 apart: with the switch on there is no blend, so the plain fade is used
        assertNull(plan(120.0, 128.0, MusicCrossmixOptions(closeOnly = true)))
        assertNotNull(plan(120.0, 128.0, MusicCrossmixOptions(closeOnly = false)))
    }

    @Test
    fun onlyWhenSongsAreCloseAllowsGapsUpToSixBpm() {
        // 5 BPM apart is too far to lay on each other (over 3 percent) but close enough to blend
        val plan = plan(120.0, 125.0, MusicCrossmixOptions(closeOnly = true))
        assertNotNull(plan)
        assertFalse(plan!!.beatMatched)
    }

    @Test
    fun onlyWhenSongsAreCloseAlsoWantsKeysThatGoTogether() {
        val cMajor = MusicKey(tonic = 0, minor = false, strength = 0.8f)
        val aMinor = MusicKey(tonic = 9, minor = true, strength = 0.8f)
        val fSharpMajor = MusicKey(tonic = 6, minor = false, strength = 0.8f)
        val closeOnly = MusicCrossmixOptions(closeOnly = true)
        fun planWithKeys(outKey: MusicKey?, inKey: MusicKey?) = MusicCrossmixPlanner.plan(
            track(120.0, key = outKey), duration, track(122.0, key = inKey), MusicCrossmixStyle.SHORT, closeOnly,
        )
        assertNotNull(planWithKeys(cMajor, aMinor))
        assertNull(planWithKeys(cMajor, fSharpMajor))
        // an unknown key (an analysis saved before keys were read, for one) leaves the tempo to decide
        assertNotNull(planWithKeys(null, fSharpMajor))
        assertNotNull(planWithKeys(cMajor, null))
    }

    @Test
    fun onlyWhenSongsAreCloseCountsHalfTimeAsTheSameTempo() {
        assertNotNull(plan(120.0, 62.0, MusicCrossmixOptions(closeOnly = true)))
    }

    @Test
    fun matchTheBeatOffNeverChangesTheIncomingSpeed() {
        val on = plan(120.0, 123.0, MusicCrossmixOptions(matchBeat = true))
        val off = plan(120.0, 123.0, MusicCrossmixOptions(matchBeat = false))
        assertTrue(on!!.beatMatched)
        assertTrue(on.incomingSpeed != 1f)
        assertFalse(off!!.beatMatched)
        assertEquals(1f, off.incomingSpeed, 0f)
        // the blend still starts on a bar line (bars are two seconds apart at 120 BPM)
        assertEquals(0L, off.outStartMs % 2_000L)
    }

    @Test
    fun aTargetLengthOverridesTheStyle() {
        val plan = plan(120.0, 120.0, MusicCrossmixOptions(targetLengthMs = 6_000L))
        assertNotNull(plan)
        // SHORT would be 8 beats; 6 seconds at 120 BPM is 12
        assertEquals(12, plan!!.lengthBeats)
        assertEquals(6_000L, plan.lengthMs)
    }
}
