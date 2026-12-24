package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a source module is paused, for how long, and what brings it back. Driven by a clock the test moves. */
class MusicModuleSourceHealthTest {
    private var now = 1_000_000L
    private val health = MusicModuleSourceHealth { now }

    private fun fail(id: String = "m", failure: MusicSourceFailure = MusicSourceFailure.HTTP_ERROR, detail: String? = null, retryAfter: Long? = null) =
        health.recordFailure(id, failure, detail, retryAfter)

    @Test
    fun aFreshModuleIsNotPaused() {
        assertFalse(health.isPaused("m"))
        assertNull(health.pausedUntil("m"))
        assertNull(health.snapshot("m").lastAnswerAt)
    }

    @Test
    fun twoFailuresDoNotPauseButThreeInARowDo() {
        fail()
        fail()
        assertFalse(health.isPaused("m"))
        fail()
        assertTrue(health.isPaused("m"))
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS[0], health.pausedUntil("m"))
        assertEquals(MusicSourceFailure.HTTP_ERROR, health.snapshot("m").pauseReason)
    }

    @Test
    fun aSuccessInBetweenStartsTheCountOver() {
        fail()
        fail()
        health.recordSuccess("m")
        fail()
        fail()
        assertFalse(health.isPaused("m"))
        assertEquals(2, health.snapshot("m").consecutiveFailures)
    }

    @Test
    fun thePauseEndsOnItsOwnAndTheNextFailureIsPausedLonger() {
        repeat(3) { fail() }
        val first = health.pausedUntil("m")!!
        now = first + 1
        assertFalse(health.isPaused("m"))
        // back from a pause and failing again pauses at once, for longer
        fail()
        assertTrue(health.isPaused("m"))
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS[1], health.pausedUntil("m"))
        now = health.pausedUntil("m")!! + 1
        fail()
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS[2], health.pausedUntil("m"))
        now = health.pausedUntil("m")!! + 1
        fail()
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS[3], health.pausedUntil("m"))
        // the longest pause repeats
        now = health.pausedUntil("m")!! + 1
        fail()
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS.last(), health.pausedUntil("m"))
    }

    @Test
    fun aSuccessClearsEverythingIncludingTheEscalation() {
        repeat(3) { fail() }
        now = health.pausedUntil("m")!! + 1
        health.recordSuccess("m")
        val snap = health.snapshot("m")
        assertEquals(0, snap.consecutiveFailures)
        assertEquals(0, snap.pauseCount)
        assertNull(snap.pausedUntil)
        assertEquals(now, snap.lastAnswerAt)
        repeat(3) { fail() }
        assertEquals(now + MusicModuleSourceHealth.PAUSE_STEPS_MS[0], health.pausedUntil("m"))
    }

    @Test
    fun askingForForbiddenThingsPausesAtOnce() {
        fail(failure = MusicSourceFailure.BLOCKED_REQUEST, detail = "NOT_DECLARED")
        assertTrue(health.isPaused("m"))
        fail("n", MusicSourceFailure.REDIRECT_REFUSED)
        assertTrue(health.isPaused("n"))
    }

    @Test
    fun aRateLimitPausesForAsLongAsTheServiceAsked() {
        fail(failure = MusicSourceFailure.RATE_LIMITED, retryAfter = 90_000L)
        assertEquals(now + 90_000L, health.pausedUntil("m"))
        // no ask: a minute; a huge ask: no more than an hour; a tiny one: at least a second
        fail("a", MusicSourceFailure.RATE_LIMITED)
        assertEquals(now + 60_000L, health.pausedUntil("a"))
        fail("b", MusicSourceFailure.RATE_LIMITED, retryAfter = 999L * 24 * 60 * 60 * 1000)
        assertEquals(now + MusicModuleSourceHealth.MAX_RETRY_AFTER_MS, health.pausedUntil("b"))
        fail("c", MusicSourceFailure.RATE_LIMITED, retryAfter = 1L)
        assertEquals(now + MusicModuleSourceHealth.MIN_RETRY_AFTER_MS, health.pausedUntil("c"))
    }

    @Test
    fun tryAgainNowEndsThePause() {
        repeat(3) { fail() }
        assertTrue(health.isPaused("m"))
        health.resume("m")
        assertFalse(health.isPaused("m"))
        assertEquals(0, health.snapshot("m").consecutiveFailures)
        // the last problem stays on show
        assertEquals(MusicSourceFailure.HTTP_ERROR, health.snapshot("m").lastFailure)
    }

    @Test
    fun theLastProblemIsRememberedAndTheDetailIsCleaned() {
        now = 5_000L
        fail(detail = "  bad\u0007 thing\n" + "x".repeat(300))
        val snap = health.snapshot("m")
        assertEquals(5_000L, snap.lastFailureAt)
        assertEquals(MusicSourceFailure.HTTP_ERROR, snap.lastFailure)
        val detail = snap.lastDetail
        assertNotNull(detail)
        assertTrue(detail!!.length <= MusicModuleSourceHealth.MAX_DETAIL)
        assertTrue(detail.none { it.isISOControl() })
        assertTrue(detail.startsWith("bad"))
    }

    @Test
    fun modulesAreTrackedApartAndCanBeForgotten() {
        repeat(3) { fail("a") }
        assertTrue(health.isPaused("a"))
        assertFalse(health.isPaused("b"))
        health.forget("a")
        assertFalse(health.isPaused("a"))
        assertNull(health.snapshot("a").lastFailure)
    }

    @Test
    fun everyChangeBumpsTheCounterScreensWatch() {
        val before = health.changes.value
        health.recordSuccess("m")
        fail()
        health.resume("m")
        assertEquals(before + 3, health.changes.value)
    }
}
