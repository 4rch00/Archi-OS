// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMixItEngineTest {
    private class FakeTiming(
        override val bpm: Double?,
        override val isBeatReliable: Boolean = true,
        override val leadingSilenceEndMs: Long = 0L,
        private val grid: MusicMixItBeatGrid? = null,
    ) : MusicMixItTrackTiming {
        override fun gridAt(ms: Long): MusicMixItBeatGrid? = grid
    }

    private fun transition(
        outEffect: MusicMixItEffect = MusicMixItEffect.CROSSFADE,
        inEffect: MusicMixItEffect = MusicMixItEffect.CROSSFADE,
        bassSwap: Boolean = true,
        swapFrac: Float = 0.5f,
        presetName: String? = null,
    ) = MusicMixItTransition(
        fromSongId = "a",
        toSongId = "b",
        outEffect = outEffect,
        inEffect = inEffect,
        bassSwap = bassSwap,
        swapFrac = swapFrac,
        presetName = presetName,
    )

    @Test
    fun outgoingSongIsUntouchedAtBeatZeroAndSilentAfterTheWindow() {
        val spec = MusicMixItSpec.from(transition())
        val out = MusicMixItFxParams()

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Outgoing, 0f, 16f, 8f, out)
        assertEquals(1f, out.gain, 0.0001f)

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Outgoing, 17f, 16f, 8f, out)
        assertEquals(0f, out.gain, 0.0001f)
        assertEquals(MusicMixItFxParams.Deck.Live, out.deck)
    }

    @Test
    fun incomingSongIsSilentBeforeBeatZeroAndFullAtTheEnd() {
        val spec = MusicMixItSpec.from(transition())
        val out = MusicMixItFxParams()

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Incoming, -1f, 16f, 8f, out)
        assertEquals(0f, out.gain, 0.0001f)

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Incoming, 16f, 16f, 8f, out)
        assertEquals(1f, out.gain, 0.0001f)
    }

    @Test
    fun bassSwapCutsTheOutgoingLowEndAtTheSwapBeat() {
        val spec = MusicMixItSpec.from(transition(bassSwap = true))
        val out = MusicMixItFxParams()

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Outgoing, 0.5f, 16f, 8f, out)
        assertEquals(0f, out.bassCut, 0.0001f)

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Outgoing, 8f, 16f, 8f, out)
        assertEquals(1f, out.bassCut, 0.0001f)
    }

    @Test
    fun echoOutgoingFeedsTheDelayNearTheCut() {
        val spec = MusicMixItSpec.from(transition(outEffect = MusicMixItEffect.ECHO))
        val out = MusicMixItFxParams()

        MusicMixItScriptEvaluator.evaluate(spec, MusicMixItRole.Outgoing, 14f, 16f, 8f, out)
        assertTrue(out.echoSend > 0f)
        assertEquals(0.48f, out.echoFeedback, 0.0001f)
    }

    @Test
    fun specClampsBrokenEnvelopeValues() {
        val spec = MusicMixItSpec.from(
            transition(swapFrac = 5f).copy(
                outFadeStart = Float.NaN,
                outFadeEnd = 0.1f,
            ),
        )
        assertEquals(0.2f, spec.outFadeStart, 0.0001f)
        assertEquals(0.23f, spec.outFadeEnd, 0.0001f)
        assertEquals(0.95f, spec.swapFrac, 0.0001f)
    }

    @Test
    fun presetAppliesBeatLengthAndClampsToLimits() {
        val base = transition()
        val atHalfSecondBeats = MusicMixItPreset.SMOOTH_BLEND.applyTo(base, 500.0)
        assertEquals(6_000L, atHalfSecondBeats.durationMs)
        assertEquals("Smooth Blend", atHalfSecondBeats.presetName)
        assertEquals(MusicMixItEffect.CROSSFADE, atHalfSecondBeats.outEffect)

        val tooShort = MusicMixItPreset.VINYL_BACKSPIN.applyTo(base, 10.0)
        assertEquals(MusicMixItLimits.MinDurationMs, tooShort.durationMs)

        val tooLong = MusicMixItPreset.SPATIAL_ORBIT.applyTo(base, 2_000.0)
        assertEquals(MusicMixItLimits.MaxDurationMs, tooLong.durationMs)
    }

    @Test
    fun presetLookupUsesStoredTitle() {
        assertEquals(MusicMixItPreset.ECHO_DROP, MusicMixItPreset.fromStoredName("Echo Drop"))
        assertNull(MusicMixItPreset.fromStoredName("Unknown"))
    }

    @Test
    fun planWithoutTimingFallsBackToTheHalfSecondGrid() {
        val plan = MusicMixItPlanner.buildPlan(
            transition = transition(),
            outDurationMs = 200_000L,
            inDurationMs = 200_000L,
            outTiming = null,
            inTiming = null,
        )
        assertFalse(plan.beatMatched)
        assertEquals(500.0, plan.outBeatMs, 0.0001)
        assertEquals(16, plan.lengthBeats)
        assertEquals(1f, plan.inSpeed, 0.0001f)
        assertEquals(1f, plan.outSpeed, 0.0001f)
    }

    @Test
    fun matchedTempoPlanLocksAtFullSpeed() {
        val grid = MusicMixItBeatGrid(firstBeatMs = 0.0, periodMs = 500.0)
        val timing = FakeTiming(bpm = 120.0, grid = grid)
        val plan = MusicMixItPlanner.buildPlan(
            transition = transition(),
            outDurationMs = 200_000L,
            inDurationMs = 200_000L,
            outTiming = timing,
            inTiming = timing,
        )
        assertTrue(plan.beatMatched)
        assertEquals(1f, plan.inSpeed, 0.0001f)
        assertEquals(0.0, plan.inStartMs.toDouble(), 0.0001)
    }

    @Test
    fun tempoSummaryFoldsHalfTimeIntoANaturalLock() {
        val summary = MusicMixItPlanner.describeTempoMatch(
            outTiming = FakeTiming(bpm = 120.0),
            inTiming = FakeTiming(bpm = 60.0),
            mode = MusicMixItBeatMatchMode.AUTO,
        )
        assertEquals(MusicMixItTempoDirection.NATURAL_LOCK, summary.direction)
        assertTrue(summary.isLocked)
        assertEquals(120f, summary.syncedBpm!!, 0.0001f)
    }

    @Test
    fun tempoSummaryReportsIncomingSpeedUpForASlightlySlowerSong() {
        val summary = MusicMixItPlanner.describeTempoMatch(
            outTiming = FakeTiming(bpm = 120.0),
            inTiming = FakeTiming(bpm = 110.0),
            mode = MusicMixItBeatMatchMode.AUTO,
        )
        assertEquals(MusicMixItTempoDirection.SONG2_TO_SONG1, summary.direction)
        assertEquals(120.0 / 110.0, summary.inSpeed.toDouble(), 0.001)
    }

    @Test
    fun tempoSummaryFreeTimesWhenTheGapIsTooWide() {
        val summary = MusicMixItPlanner.describeTempoMatch(
            outTiming = FakeTiming(bpm = 120.0),
            inTiming = FakeTiming(bpm = 100.0),
            mode = MusicMixItBeatMatchMode.AUTO,
        )
        assertEquals(MusicMixItTempoDirection.GAP, summary.direction)
        assertFalse(summary.isLocked)
    }

    @Test
    fun tempoSummaryIsNoneWhenBeatMatchingIsOff() {
        val summary = MusicMixItPlanner.describeTempoMatch(
            outTiming = FakeTiming(bpm = 120.0),
            inTiming = FakeTiming(bpm = 120.0),
            mode = MusicMixItBeatMatchMode.OFF,
        )
        assertEquals(MusicMixItTempoDirection.NONE, summary.direction)
    }

    @Test
    fun defaultDraftUsesLeadingSilenceAndCapsTheEntryPoint() {
        val draft = MusicMixItPlanner.defaultDraft(
            fromSongId = "a",
            toSongId = "b",
            outDurationMs = 200_000L,
            inTiming = FakeTiming(bpm = null, leadingSilenceEndMs = 50_000L),
        )
        assertEquals(MusicMixItLimits.DefaultDurationMs, draft.durationMs)
        assertEquals(190_000L, draft.outStartMs)
        assertEquals(30_000L, draft.inStartMs)
    }

    @Test
    fun defaultDraftShrinksTheWindowForShortSongs() {
        val draft = MusicMixItPlanner.defaultDraft(
            fromSongId = "a",
            toSongId = "b",
            outDurationMs = 15_000L,
            inTiming = null,
        )
        assertEquals(5_250L, draft.durationMs)
        assertEquals(0L, draft.inStartMs)
    }

    @Test
    fun snapToNearestBeatOnlyWithinTheSnapRadius() {
        val timing = FakeTiming(bpm = 120.0, grid = MusicMixItBeatGrid(firstBeatMs = 0.0, periodMs = 500.0))
        assertEquals(1_000L, MusicMixItPlanner.snapToNearestBeat(1_020L, timing))
        assertEquals(1_300L, MusicMixItPlanner.snapToNearestBeat(1_300L, timing))
        assertEquals(1_300L, MusicMixItPlanner.snapToNearestBeat(1_300L, null))
    }

    @Test
    fun snapDurationRoundsToAMusicalBeatCount() {
        val timing = FakeTiming(bpm = 120.0)
        assertEquals(8_000L, MusicMixItPlanner.snapDurationToBeats(7_600L, timing))
    }

    @Test
    fun transitionNameFollowsPresetThenEffectThenBassSwap() {
        assertEquals(
            MusicMixItName.Preset(MusicMixItPreset.SMOOTH_BLEND),
            MusicMixItPlanner.nameFor(transition(presetName = "Smooth Blend")),
        )
        assertEquals(
            MusicMixItName.Stored("Mystery"),
            MusicMixItPlanner.nameFor(transition(presetName = "Mystery")),
        )
        assertEquals(
            MusicMixItName.Effect(MusicMixItEffect.ECHO),
            MusicMixItPlanner.nameFor(transition(outEffect = MusicMixItEffect.ECHO)),
        )
        assertEquals(MusicMixItName.BassSwap, MusicMixItPlanner.nameFor(transition(bassSwap = true)))
        assertEquals(MusicMixItName.CustomFade, MusicMixItPlanner.nameFor(transition(bassSwap = false)))
    }

    @Test
    fun formatDurationShowsWholeOrOneDecimalSeconds() {
        assertEquals("8s", MusicMixItPlanner.formatDuration(8_000L))
        assertEquals("7.5s", MusicMixItPlanner.formatDuration(7_500L))
        assertEquals("8s", MusicMixItPlanner.formatDuration(8_100L))
    }

    @Test
    fun effectOptionsRespectDirection() {
        assertTrue(MusicMixItEffect.outgoingOptions.contains(MusicMixItEffect.BACKSPIN))
        assertFalse(MusicMixItEffect.incomingOptions.contains(MusicMixItEffect.BACKSPIN))
        assertFalse(MusicMixItEffect.incomingOptions.contains(MusicMixItEffect.DUB_ECHO))
    }
}
