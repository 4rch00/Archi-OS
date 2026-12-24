package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMixItPlanChoiceTest {
    private class FakeTiming(
        override val bpm: Double?,
        override val isBeatReliable: Boolean = true,
        override val leadingSilenceEndMs: Long = 0L,
    ) : MusicMixItTrackTiming {
        override fun gridAt(ms: Long): MusicMixItBeatGrid? =
            bpm?.let { MusicMixItBeatGrid(firstBeatMs = 0.0, periodMs = 60_000.0 / it) }
    }

    private val outDuration = 200_000L
    private val inDuration = 180_000L

    private fun transition(
        outStartMs: Long = 60_000L,
        durationMs: Long = 8_000L,
        outEffect: MusicMixItEffect = MusicMixItEffect.CROSSFADE,
        mode: MusicMixItBeatMatchMode = MusicMixItBeatMatchMode.AUTO,
    ) = MusicMixItTransition(
        fromSongId = "a",
        toSongId = "b",
        outStartMs = outStartMs,
        inStartMs = 10_000L,
        durationMs = durationMs,
        outEffect = outEffect,
        beatMatchMode = mode,
    )

    private fun choose(
        transition: MusicMixItTransition?,
        out: MusicMixItTrackTiming? = FakeTiming(120.0),
        into: MusicMixItTrackTiming? = FakeTiming(120.0),
        outDurationMs: Long = outDuration,
        inDurationMs: Long = inDuration,
    ) = chooseMixItPlan(transition, outDurationMs, inDurationMs, out, into)

    // ---- what plays: the saved mix or the usual transition ----

    @Test
    fun noSavedMixLeavesTheUsualTransition() {
        assertNull(choose(null))
    }

    @Test
    fun aSavedMixBecomesAPlanWithItsStartPointLengthAndEffects() {
        val plan = choose(transition(outStartMs = 60_000L, durationMs = 8_000L, outEffect = MusicMixItEffect.ECHO))

        assertNotNull(plan)
        plan!!
        assertEquals(60_000L, plan.outStartMs)
        assertEquals(16, plan.lengthBeats)
        assertEquals(500.0, plan.outBeatMs, 0.0001)
        assertEquals(MusicMixItEffect.ECHO, plan.spec.outEffect)
        assertEquals(10, plan.tailBeats)
        assertTrue(plan.spec.bassSwap)
    }

    @Test
    fun theIncomingSongStartsWhereTheListenerPlacedItWhenTheBeatsAlreadyLine() {
        val plan = choose(transition())!!

        assertTrue(plan.beatMatched)
        assertEquals(1f, plan.inSpeed, 0.0001f)
        assertEquals(1f, plan.outSpeed, 0.0001f)
        assertEquals(10_000L, plan.inBlendStartMs)
        // the swap beat sits half way through 16 beats of 500 ms
        assertEquals(10_000L + 8 * 500L, plan.inCueMs)
    }

    @Test
    fun closeTemposAreLockedByBringingTheOutgoingSongToTheIncomingOne() {
        // 120 BPM into 125 BPM: the slower outgoing song is sped up for the window
        val plan = choose(transition(), into = FakeTiming(125.0))!!

        assertTrue(plan.beatMatched)
        assertEquals(1f, plan.inSpeed, 0.0001f)
        assertEquals(1.0417f, plan.outSpeed, 0.001f)
        // its beats are shorter on the clock, so the window is too
        assertTrue(kotlin.math.abs(plan.blendRealMs(1f) - 7_680L) <= 3L)
    }

    @Test
    fun beatMatchingOffKeepsBothSongsAtTheirOwnSpeed() {
        val plan = choose(transition(mode = MusicMixItBeatMatchMode.OFF), into = FakeTiming(125.0))!!

        assertFalse(plan.beatMatched)
        assertEquals(1f, plan.inSpeed, 0f)
        assertEquals(1f, plan.outSpeed, 0f)
    }

    @Test
    fun withoutTempoDataTheMixStillPlaysAtAnEvenBeat() {
        val plan = choose(transition(), out = null, into = null)!!

        assertFalse(plan.beatMatched)
        assertEquals(500.0, plan.outBeatMs, 0.0001)
        assertEquals(16, plan.lengthBeats)
        assertEquals(10_000L, plan.inBlendStartMs)
    }

    @Test
    fun aStartPointBeyondTheSongFallsBackToTheUsualTransition() {
        // saved against a longer version of the song: the window would start past its end
        assertNull(choose(transition(outStartMs = 199_800L)))
        assertNull(choose(transition(outStartMs = 250_000L)))
    }

    @Test
    fun songsTooShortToHoldAMixFallBackToTheUsualTransition() {
        assertNull(choose(transition(outStartMs = 0L), outDurationMs = 1_500L))
        assertNull(choose(transition(), inDurationMs = 1_000L))
    }

    @Test
    fun anUnknownLengthDoesNotStopAMix() {
        assertNotNull(choose(transition(), outDurationMs = 0L, inDurationMs = 0L))
    }

    @Test
    fun theWindowIsShortenedToFitWhatIsLeftOfTheSong() {
        val plan = choose(transition(outStartMs = 195_000L, durationMs = 8_000L))!!

        // 200 s song, window opens at 195 s: under 5 s remain, not the 8 s asked for
        assertTrue(plan.lengthBeats < 16)
        assertTrue(plan.outMediaAt(plan.exactLengthBeats) <= outDuration)
    }

    // ---- the real length of the window ----

    @Test
    fun theWindowLastsItsLengthOnTheClockAtTheListenersSpeed() {
        val plan = choose(transition())!!

        assertEquals(8_000L, plan.blendRealMs(1f))
        assertEquals(4_000L, plan.blendRealMs(2f))
        assertEquals(16_000L, plan.blendRealMs(0.5f))
    }

    // ---- the fade shapes the player follows ----

    @Test
    fun outgoingFallsAndIncomingRisesAcrossTheWindow() {
        val plan = choose(transition())!!
        val scratch = MusicMixItFxParams()
        val length = plan.exactLengthBeats

        assertEquals(1f, plan.levelAt(MusicMixItRole.Outgoing, 0f, scratch), 0.0001f)
        assertEquals(0f, plan.levelAt(MusicMixItRole.Incoming, 0f, scratch), 0.0001f)
        assertEquals(0f, plan.levelAt(MusicMixItRole.Outgoing, length, scratch), 0.0001f)
        assertEquals(1f, plan.levelAt(MusicMixItRole.Incoming, length, scratch), 0.0001f)

        var previousOut = 1f
        var previousIn = 0f
        for (step in 1..32) {
            val beat = length * step / 32f
            val out = plan.levelAt(MusicMixItRole.Outgoing, beat, scratch)
            val into = plan.levelAt(MusicMixItRole.Incoming, beat, scratch)
            assertTrue("outgoing falls at step $step", out <= previousOut + 1e-4f)
            assertTrue("incoming rises at step $step", into >= previousIn - 1e-4f)
            previousOut = out
            previousIn = into
        }
    }

    @Test
    fun theOutgoingSongIsSilentOnceItsFadeEnds() {
        val plan = choose(transition(outEffect = MusicMixItEffect.ECHO).copy(outFadeEnd = 0.6f))!!
        val scratch = MusicMixItFxParams()

        assertEquals(0f, plan.levelAt(MusicMixItRole.Outgoing, plan.exactLengthBeats * 0.7f, scratch), 0.0001f)
    }

    @Test
    fun aChangedSavedMixMakesADifferentPlan() {
        val first = choose(transition(durationMs = 8_000L))!!
        val second = choose(transition(durationMs = 12_000L))!!

        assertEquals(16, first.lengthBeats)
        assertEquals(24, second.lengthBeats)
        assertFalse(transition(durationMs = 8_000L) == transition(durationMs = 12_000L))
    }

    // ---- when a saved mix may play at all ----

    @Test
    fun aSavedMixPlaysWithFadeCrossmixAndGaplessWhenPreloadIsOn() {
        for (mode in listOf(MusicTransitionMode.FADE, MusicTransitionMode.CROSSMIX, MusicTransitionMode.GAPLESS)) {
            assertEquals(
                MusicMixItAvailability.AVAILABLE,
                mixItAvailability(mode, preloadNext = true, usbDirect = false),
            )
        }
    }

    @Test
    fun aSavedMixDoesNotPlayWithTransitionsOffUsbDirectOrPreloadOff() {
        assertEquals(
            MusicMixItAvailability.TRANSITIONS_OFF,
            mixItAvailability(MusicTransitionMode.OFF, preloadNext = true, usbDirect = false),
        )
        assertEquals(
            MusicMixItAvailability.NEEDS_PRELOAD,
            mixItAvailability(MusicTransitionMode.CROSSMIX, preloadNext = false, usbDirect = false),
        )
        assertEquals(
            MusicMixItAvailability.USB_DIRECT,
            mixItAvailability(MusicTransitionMode.CROSSMIX, preloadNext = true, usbDirect = true),
        )
        // USB direct is named first when several things are in the way
        assertEquals(
            MusicMixItAvailability.USB_DIRECT,
            mixItAvailability(MusicTransitionMode.OFF, preloadNext = false, usbDirect = true),
        )
    }

    // ---- which song comes next ----

    @Test
    fun theNextSongFollowsTheQueueTheWayThePlayerMovesOn() {
        val queue = listOf("a", "b", "c")

        assertEquals("b", mixItNextSong(queue, 0, RepeatMode.OFF))
        assertEquals("c", mixItNextSong(queue, 1, RepeatMode.ALL))
        assertNull(mixItNextSong(queue, 2, RepeatMode.OFF))
        assertEquals("a", mixItNextSong(queue, 2, RepeatMode.ALL))
        assertNull(mixItNextSong(queue, 0, RepeatMode.ONE))
        assertNull(mixItNextSong(queue, -1, RepeatMode.OFF))
        assertNull(mixItNextSong(queue, 3, RepeatMode.ALL))
        assertNull(mixItNextSong(listOf("only"), 0, RepeatMode.ALL))
        assertNull(mixItNextSong(emptyList<String>(), 0, RepeatMode.OFF))
    }
}
