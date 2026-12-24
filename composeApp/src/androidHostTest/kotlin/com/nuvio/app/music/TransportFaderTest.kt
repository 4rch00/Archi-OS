package com.nuvio.app.music

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The pause, resume and skip ramp, on a fake output and the test scheduler's virtual clock. A ramp is 400 ms
 * in 20 ms steps; [advance] moves the clock and lets everything that is due run.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TransportFaderTest {
    private class FakeHost : TransportFadeHost {
        override var rampOwner: Any? = Any()
        override var isPlaying: Boolean = true
        var allowed: Boolean = true

        /** Where the output is, as a share of full level. */
        var volume: Float = 1f
        val levels = mutableListOf<Float>()
        var pauses = 0
        var plays = 0
        var committed = 0
        val pendingChanges = mutableListOf<Boolean>()

        override fun fadeAllowed(): Boolean = allowed
        override fun level(): Float = volume
        override fun setLevel(level: Float) {
            volume = level
            levels += level
        }

        override fun startPlayback() {
            plays++
            isPlaying = true
        }

        override fun pausePlayback() {
            pauses++
            isPlaying = false
        }

        override fun onPendingPauseChanged(pending: Boolean) {
            pendingChanges += pending
        }

        override fun onPauseCommitted() {
            committed++
        }
    }

    private val scope = TestScope(UnconfinedTestDispatcher())
    private val host = FakeHost()
    private val fader = TransportFader(scope, host)

    private fun advance(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    // ---- pause ----

    @Test
    fun pauseRampsDownAndOnlyThenPauses() {
        assertTrue(fader.pause())
        assertTrue(fader.pausePending)
        assertTrue(fader.isRamping)

        advance(200)
        assertTrue(host.isPlaying, "still playing halfway through the fade")
        assertEquals(0, host.pauses)
        assertTrue(host.volume < 0.6f && host.volume > 0.3f, "about half level at 200 ms, was ${host.volume}")

        advance(250)
        assertEquals(1, host.pauses)
        assertEquals(1, host.committed)
        assertFalse(fader.pausePending)
        assertFalse(fader.isRamping)
        assertEquals(1f, host.volume, "a paused player is left at full level so the next play is not muted")
    }

    @Test
    fun pauseRampNeverRisesAndEndsAtSilenceBeforePausing() {
        fader.pause()
        advance(500)
        val down = host.levels.takeWhile { it != 1f }
        assertTrue(down.zipWithNext().all { (a, b) -> b <= a }, "levels only fall: $down")
        assertEquals(0f, down.last())
    }

    @Test
    fun pauseDoesNothingWhenTheFadeIsNotAllowed() {
        host.allowed = false
        assertFalse(fader.pause())
        host.isPlaying = false
        assertFalse(fader.resume())
        assertFalse(fader.pausePending)
        assertTrue(host.levels.isEmpty())
        assertEquals(0, host.pauses)
    }

    @Test
    fun pauseOfAPausedPlayerIsLeftToTheCaller() {
        host.isPlaying = false
        assertFalse(fader.pause())
        assertFalse(fader.pausePending)
    }

    // ---- rapid presses ----

    @Test
    fun secondPressDuringAPauseFadeTakesTheFirstBack() {
        fader.pause()
        advance(100)
        val levelAtSecondPress = host.volume
        assertTrue(fader.pause(), "the toggle changes its mind")

        assertFalse(fader.pausePending)
        assertEquals(listOf(true, false), host.pendingChanges)
        advance(50)
        assertTrue(host.volume > levelAtSecondPress, "it climbs back from where it was, not from zero")

        advance(500)
        assertEquals(1f, host.volume)
        assertEquals(0, host.pauses, "it never paused")
        assertTrue(host.isPlaying)
        assertFalse(fader.isRamping)
    }

    @Test
    fun rapidPressesNeverStackRamps() {
        repeat(6) {
            fader.pause()
            advance(30)
        }
        // an even number of presses: the pause was taken back every other time and nothing stacked
        advance(1_000)
        assertEquals(1f, host.volume)
        assertEquals(0, host.pauses)
        assertTrue(host.isPlaying)
    }

    @Test
    fun pressAfterTheFadeEndedPlaysAgainFromSilence() {
        fader.pause()
        advance(500)
        assertFalse(host.isPlaying)
        host.levels.clear()

        assertTrue(fader.resume())
        assertEquals(1, host.plays)
        assertEquals(0f, host.levels.first(), "starts from silence")
        advance(500)
        assertEquals(1f, host.volume)
        assertTrue(host.isPlaying)
    }

    @Test
    fun idempotentPauseDuringAPauseFadeLeavesItBe() {
        fader.pause()
        advance(100)
        assertTrue(fader.pause(idempotent = true))
        assertTrue(fader.pausePending, "a second pause request (focus loss and a button at once) is one pause")
        advance(500)
        assertEquals(1, host.pauses)
    }

    @Test
    fun resumeDuringAPauseFadeTakesThePauseBack() {
        fader.pause()
        advance(100)
        assertTrue(fader.resume())
        assertEquals(0, host.plays, "the player was never stopped, so nothing to start")
        advance(500)
        assertEquals(0, host.pauses)
        assertEquals(1f, host.volume)
    }

    // ---- cancelling mid-ramp ----

    @Test
    fun cancelMidRampWithRestoreLeavesFullLevelAndNoStrayWrites() {
        fader.pause()
        advance(100)
        assertTrue(host.volume < 1f)

        fader.cancel(restoreLevel = true)
        assertEquals(1f, host.volume)
        assertFalse(fader.pausePending)
        assertFalse(fader.isRamping)
        assertEquals(listOf(true, false), host.pendingChanges, "the screen is told the pause did not happen")

        val writes = host.levels.size
        advance(1_000)
        assertEquals(writes, host.levels.size, "the cancelled ramp wrote nothing more")
        assertEquals(0, host.pauses)
    }

    @Test
    fun cancelWithoutRestoreLeavesTheLevelToTheCaller() {
        fader.pause()
        advance(100)
        val where = host.volume
        fader.cancel()
        advance(1_000)
        assertEquals(where, host.volume)
    }

    @Test
    fun cancelAtEveryStepOfAFadeInNeverLeavesThePlayerMuted() {
        // a headset unplug, a hard pause or a new song can cut a ramp anywhere
        for (cutAt in 0L..420L step 20L) {
            val h = FakeHost().also { it.isPlaying = false }
            val f = TransportFader(scope, h)
            f.resume()
            advance(cutAt)
            f.cancel(restoreLevel = true)
            advance(1_000)
            assertEquals(1f, h.volume, "cut at $cutAt ms")
        }
    }

    @Test
    fun cancelDropsAWaitingSkip() {
        var ran = false
        fader.fadeOutThen { ran = true }
        advance(100)
        fader.cancel(restoreLevel = true)
        advance(1_000)
        assertFalse(ran, "headphones pulled out during a skip: the next song must not start on the speaker")
        assertEquals(1f, host.volume)
    }

    @Test
    fun cancelCanKeepTheFadeInOwedToASkip() {
        fader.fadeOutThen { }
        advance(500)
        // the skip ran and set up "come in from silence"; starting the song cancels the ramp bookkeeping
        fader.cancel(keepSkipRampIn = true)
        assertTrue(fader.consumeSkipRampIn())
        assertFalse(fader.consumeSkipRampIn(), "read once")
    }

    @Test
    fun aRampAbandonedByAReplacedPlayerStopsWithoutTouchingTheNewOne() {
        fader.pause()
        advance(100)
        val before = host.levels.size
        host.rampOwner = Any() // a crossfade or a new queue swapped the player
        advance(1_000)
        assertEquals(before, host.levels.size, "no writes to the replacement")
        assertEquals(0, host.pauses)
        assertFalse(fader.pausePending)
        assertEquals(false, host.pendingChanges.last())
    }

    // ---- skip ----

    @Test
    fun skipFadesOutAndThenRunsOnce() {
        var runs = 0
        assertTrue(fader.fadeOutThen { runs++ })
        advance(200)
        assertEquals(0, runs, "not before the fade-out ends")
        assertTrue(fader.skipPending)

        advance(250)
        assertEquals(1, runs)
        assertFalse(fader.skipPending)
        assertTrue(fader.skipRampInPending, "the next song comes up from silence")
        advance(2_000)
        assertEquals(1, runs)
    }

    @Test
    fun skipWithTheFadeOffLeavesItToTheCaller() {
        host.allowed = false
        var ran = false
        assertFalse(fader.fadeOutThen { ran = true })
        assertFalse(ran)
        host.allowed = true
        host.isPlaying = false
        assertFalse(fader.fadeOutThen { ran = true }, "nothing playing: nothing to fade")
    }

    @Test
    fun aSecondSkipDoesNotWaitAndBothRunInOrder() {
        val order = mutableListOf<String>()
        fader.fadeOutThen { order += "first" }
        advance(100)
        assertTrue(fader.fadeOutThen { order += "second" })
        assertEquals(listOf("first", "second"), order)
        advance(2_000)
        assertEquals(listOf("first", "second"), order, "neither ran twice")
        assertFalse(fader.isRamping)
    }

    @Test
    fun pauseDuringASkipFadeDropsTheSkip() {
        var ran = false
        fader.fadeOutThen { ran = true }
        advance(100)
        assertTrue(fader.pause())
        advance(2_000)
        assertFalse(ran)
        assertEquals(1, host.pauses)
        assertEquals(1f, host.volume)
    }

    @Test
    fun skipDuringAPauseFadeGoesAheadAndPausesNothing() {
        var ran = false
        fader.pause()
        advance(100)
        assertTrue(fader.fadeOutThen { ran = true })
        assertTrue(ran)
        assertFalse(fader.pausePending)
        advance(2_000)
        assertEquals(0, host.pauses, "the pause was replaced by the newer skip")
    }

    @Test
    fun skipDuringAFadeInFadesBackOutFromWhereTheLevelIs() {
        host.isPlaying = false
        fader.resume()
        advance(100)
        val at = host.volume
        assertTrue(at < 0.7f)
        host.levels.clear()

        assertTrue(fader.fadeOutThen { })
        assertTrue(host.levels.first() <= at, "not a jump to full level: ${host.levels.first()} vs $at")
    }

    @Test
    fun rampInFromSilenceEndsAtFullLevel() {
        fader.rampInFromSilence()
        assertEquals(0f, host.levels.first())
        advance(500)
        assertEquals(1f, host.volume)
        assertFalse(fader.isRamping)
    }

    // ---- never muted ----

    @Test
    fun anyMixOfPressesSettlesAtFullLevel() {
        val gaps = listOf(0L, 20L, 130L, 399L, 401L, 7L, 250L, 60L, 399L, 1L)
        for (start in listOf(true, false)) {
            val h = FakeHost().also { it.isPlaying = start }
            val f = TransportFader(scope, h)
            for (gap in gaps) {
                // the in-app toggle: pause when playing, otherwise resume
                if (h.isPlaying) {
                    if (!f.pause()) h.pausePlayback()
                } else if (!f.resume()) {
                    h.startPlayback()
                }
                advance(gap)
            }
            advance(2_000)
            assertEquals(1f, h.volume, "started playing=$start")
            assertFalse(f.isRamping)
            assertFalse(f.pausePending)
        }
    }

    @Test
    fun aFinishedPauseIsNotFollowedByAnythingThatChangesTheLevel() {
        fader.pause()
        advance(450)
        val writes = host.levels.size
        advance(5_000)
        assertEquals(writes, host.levels.size)
        assertNotNull(host.levels.lastOrNull())
        assertNotEquals(0f, host.volume)
    }
}
