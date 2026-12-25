package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.WatchProgress
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressSamplesTest {
    @Test
    fun `12 percent and 25 percent samples stay resumable and are not completed`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L

        listOf(864_000L, 1_800_000L).forEach { position ->
            val resolution = tracker.observe(key, position, duration)
            assertFalse(resolution.rejectedCurrentSample)
            val sample = resolution.sample
            assertNotNull(sample)
            val saved = progress(sample!!.positionMs, sample.durationMs)

            assertFalse(saved.isCompleted())
            assertTrue(saved.isInProgress())
            assertEquals(position, saved.resolveResumePosition(duration))
            assertEquals(position.toFloat() / duration.toFloat(), saved.progressPercentage, 0.001f)
        }
    }

    @Test
    fun `true completion still crosses the completion threshold`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        val resolution = tracker.observe(key, duration, duration, allowOverrun = true)
        val sample = resolution.sample!!

        assertTrue(progress(sample.positionMs, sample.durationMs).isCompleted())
        assertEquals(duration, progress(sample.positionMs, sample.durationMs).resolveResumePosition(duration))
    }

    @Test
    fun `invalid duration at exit reuses the last valid duration and position`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, 864_000L, duration)

        val zeroDuration = tracker.observe(key, 900_000L, 0L)
        assertTrue(zeroDuration.rejectedCurrentSample)
        assertEquals(900_000L, zeroDuration.sample?.positionMs)
        assertEquals(duration, zeroDuration.sample?.durationMs)
        val zeroProgress = progress(zeroDuration.sample!!.positionMs, zeroDuration.sample!!.durationMs)
        assertFalse(zeroProgress.isCompleted())
        assertEquals(900_000L, zeroProgress.resolveResumePosition(duration))

        // A truncated duration would have claimed ~96% completion at 12% playback.
        val shrunkDuration = tracker.observe(key, 864_000L, 900_000L)
        assertTrue(shrunkDuration.rejectedCurrentSample)
        assertEquals(duration, shrunkDuration.sample?.durationMs)
        assertFalse(progress(shrunkDuration.sample!!.positionMs, shrunkDuration.sample!!.durationMs).isCompleted())
    }

    @Test
    fun `invalid sample with no trusted record is rejected instead of creating fake progress`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"

        val zeroDuration = tracker.observe(key, 864_000L, 0L)
        assertTrue(zeroDuration.rejectedCurrentSample)
        assertNull(zeroDuration.sample)

        val positionAfterDuration = tracker.observe(key, 900_000L, 864_000L)
        assertTrue(positionAfterDuration.rejectedCurrentSample)
        assertNull(positionAfterDuration.sample)

        val negativePosition = tracker.observe(key, -1L, 7_200_000L)
        assertTrue(negativePosition.rejectedCurrentSample)
        assertNull(negativePosition.sample)
    }

    @Test
    fun `intentional backward seek replaces the latest sample and does not keep highest ever position`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, duration / 2, duration)
        tracker.observe(key, 864_000L, duration)

        val fallback = tracker.observe(key, 900_000L, 0L).sample!!
        assertEquals(900_000L, fallback.positionMs)
        assertEquals(duration, fallback.durationMs)
        assertFalse(progress(fallback.positionMs, fallback.durationMs).isCompleted())
    }

    @Test
    fun `switching media discards the previous item sample and blocked completion is session scoped`() {
        val tracker = PlaybackProgressSampleTracker()
        tracker.observe("movie-a", 864_000L, 7_200_000L)
        tracker.switchMedia("episode-b")

        val rejectedForNewItem = tracker.observe("episode-b", 500_000L, 0L)
        assertTrue(rejectedForNewItem.rejectedCurrentSample)
        assertNull(rejectedForNewItem.sample)

        val coordinator = PlaybackProgressWriteCoordinator()
        coordinator.markCompletionRecorded("session-1|item")
        assertTrue(coordinator.isCompletionRecorded("session-1|item"))
        assertFalse(coordinator.isCompletionRecorded("session-2|item"))
    }

    @Test
    fun `early ended at 14 24 and 30 00 with known two hour duration is rejected`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L

        listOf(864_000L, 1_800_000L).forEach { position ->
            tracker.startSession(key)
            tracker.observe(key, position, duration)
            val terminal = tracker.resolveTerminalSample(key, position, duration)
            val decision = decideNaturalPlaybackEnd(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                reportedPositionMs = position,
                reportedDurationMs = duration,
                terminalSample = terminal,
                trustedDurationMs = tracker.trustedDurationMs(key)
            )

            assertFalse(decision.accepted)
            assertEquals(NaturalPlaybackEndRejection.EARLY_END, decision.rejection)
            assertEquals(position, decision.positionMs)
            assertEquals(duration, decision.durationMs)
            assertFalse(progress(decision.positionMs, decision.durationMs).isCompleted())
            assertTrue(progress(decision.positionMs, decision.durationMs).isInProgress())
        }
    }

    @Test
    fun `transient shorter final duration cannot manufacture completion`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, 864_000L, duration)

        // The rejected terminal reading is clamped near a shorter 1h50m duration and would be
        // ~92% of the trusted two-hour duration if paired with it.
        val rejectedDuration = 6_600_000L
        val terminal = tracker.resolveTerminalSample(key, rejectedDuration, rejectedDuration)
        assertEquals(864_000L, terminal?.positionMs)
        assertEquals(duration, terminal?.durationMs)

        val decision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = rejectedDuration,
            reportedDurationMs = rejectedDuration,
            terminalSample = terminal,
            trustedDurationMs = tracker.trustedDurationMs(key)
        )
        assertFalse(decision.accepted)
        assertEquals(NaturalPlaybackEndRejection.EARLY_END, decision.rejection)

        val observation = tracker.observe(key, rejectedDuration, rejectedDuration)
        assertTrue(observation.rejectedCurrentSample)
        assertEquals(864_000L, observation.sample?.positionMs)
        assertEquals(864_000L, tracker.trustedSample(key)?.positionMs)
        assertFalse(progress(observation.sample!!.positionMs, observation.sample!!.durationMs).isCompleted())
    }

    @Test
    fun `missing final duration keeps the last trustworthy session sample`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, 864_000L, duration)

        val terminal = tracker.resolveTerminalSample(key, 900_000L, 0L)
        val earlyDecision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = 900_000L,
            reportedDurationMs = 0L,
            terminalSample = terminal,
            trustedDurationMs = tracker.trustedDurationMs(key)
        )
        assertFalse(earlyDecision.accepted)
        assertEquals(NaturalPlaybackEndRejection.EARLY_END, earlyDecision.rejection)
        assertEquals(864_000L, earlyDecision.positionMs)
        assertEquals(duration, earlyDecision.durationMs)

        // A genuine near-end playback is still accepted when the final duration reading is missing.
        tracker.observe(key, 7_150_000L, duration)
        val nearEndTerminal = tracker.resolveTerminalSample(key, 7_150_000L, 0L)
        val genuineDecision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = 7_150_000L,
            reportedDurationMs = 0L,
            terminalSample = nearEndTerminal,
            trustedDurationMs = tracker.trustedDurationMs(key)
        )
        assertTrue(genuineDecision.accepted)
        assertEquals(7_150_000L, genuineDecision.positionMs)
        assertEquals(duration, genuineDecision.durationMs)
    }

    @Test
    fun `genuine end of a two hour movie is accepted using effective threshold`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, 7_150_000L, duration)

        val terminal = tracker.resolveTerminalSample(key, duration, duration)
        val decision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = duration,
            reportedDurationMs = duration,
            terminalSample = terminal,
            trustedDurationMs = tracker.trustedDurationMs(key)
        )
        assertTrue(decision.accepted)
        assertEquals(duration, decision.positionMs)
        assertTrue(progress(decision.positionMs, decision.durationMs).isCompleted())

        val beforeThreshold = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = 6_400_000L,
            reportedDurationMs = duration,
            terminalSample = PlaybackProgressSample(6_400_000L, duration),
            trustedDurationMs = duration
        )
        assertFalse(beforeThreshold.accepted)
        assertEquals(NaturalPlaybackEndRejection.EARLY_END, beforeThreshold.rejection)
    }

    @Test
    fun `missing duration alone is never completion evidence`() {
        val decision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = 600_000L,
            reportedDurationMs = 0L,
            terminalSample = null,
            trustedDurationMs = 0L
        )
        assertFalse(decision.accepted)
        assertEquals(NaturalPlaybackEndRejection.MISSING_EVIDENCE, decision.rejection)
    }

    @Test
    fun `same title restart clears stale session samples`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L
        tracker.observe(key, 7_150_000L, duration)
        assertEquals(7_150_000L, tracker.trustedSample(key)?.positionMs)

        tracker.startSession(key)

        assertNull(tracker.trustedSample(key))
        assertEquals(0L, tracker.trustedDurationMs(key))
        assertNull(tracker.resolveTerminalSample(key, 864_000L, 0L))
        val decision = decideNaturalPlaybackEnd(
            hasRenderedFirstFrame = true,
            hasFatalError = false,
            reportedPositionMs = 864_000L,
            reportedDurationMs = 0L,
            terminalSample = tracker.resolveTerminalSample(key, 864_000L, 0L),
            trustedDurationMs = tracker.trustedDurationMs(key)
        )
        assertFalse(decision.accepted)
        assertEquals(NaturalPlaybackEndRejection.MISSING_EVIDENCE, decision.rejection)
    }

    @Test
    fun `position with unknown duration is preserved for local resume without completion`() {
        val tracker = PlaybackProgressSampleTracker()
        val key = "profile|movie|movie|video|null|null"
        val duration = 7_200_000L

        val first = tracker.observe(key, 120_000L, 0L)
        assertTrue(first.rejectedCurrentSample)
        assertNull(first.sample)
        assertEquals(120_000L, first.positionOnly?.positionMs)
        assertEquals(0L, first.positionOnly?.durationMs)
        val positionOnly = progress(first.positionOnly!!.positionMs, first.positionOnly!!.durationMs)
        assertTrue(positionOnly.isInProgress())
        assertFalse(positionOnly.isCompleted())
        assertEquals(0f, positionOnly.progressPercentage, 0f)
        assertEquals(120_000L, positionOnly.resolveResumePosition(actualDuration = duration))
        assertEquals(120_000L, positionOnly.resolveResumePosition(actualDuration = 0L))

        // Backward seek replaces the position-only reading; it is not highest-ever.
        val backward = tracker.observe(key, 60_000L, 0L)
        assertEquals(60_000L, backward.positionOnly?.positionMs)

        // A later valid duration becomes the trusted sample.
        val valid = tracker.observe(key, 90_000L, duration)
        assertFalse(valid.rejectedCurrentSample)
        assertNull(valid.positionOnly)
        assertEquals(90_000L, valid.sample?.positionMs)
        assertEquals(duration, valid.sample?.durationMs)
        assertEquals(90_000L, tracker.trustedSample(key)?.positionMs)
        assertEquals(duration, tracker.trustedDurationMs(key))

        // Switching to another title starts from a clean session.
        tracker.startSession("profile|movie|movie|other|null|null")
        assertNull(tracker.trustedSample("profile|movie|movie|other|null|null"))
        val other = tracker.observe("profile|movie|movie|other|null|null", 15_000L, 0L)
        assertEquals(15_000L, other.positionOnly?.positionMs)
        assertNull(other.sample)
    }

    @Test
    fun `same item writes run in enqueue order even when the first write suspends`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = PlaybackProgressWriteCoordinator()
            val firstEntered = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val order = mutableListOf<Int>()

            val first = coordinator.enqueue(scope, "profile|item") {
                order += 1
                firstEntered.complete(Unit)
                releaseFirst.await()
                order += 1
            }
            val second = coordinator.enqueue(scope, "profile|item") {
                order += 2
            }

            firstEntered.await()
            assertEquals(listOf(1), order)
            releaseFirst.complete(Unit)
            first.join()
            second.join()
            assertEquals(listOf(1, 1, 2), order)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `failed completion leaves the guard clear so later valid progress still saves`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = PlaybackProgressWriteCoordinator()
            val guardKey = "session-1|profile|item"
            var savedAfterFailure = false
            var completionAttempted = false

            coordinator.enqueue(scope, "profile|item") {
                completionAttempted = true
                try {
                    throw IOException("write failed")
                } catch (_: IOException) {
                    // The controller logs this and does not record the completion guard.
                }
            }.join()
            assertTrue(completionAttempted)
            assertFalse(coordinator.isCompletionRecorded(guardKey))

            coordinator.enqueue(scope, "profile|item") {
                if (!coordinator.isCompletionRecorded(guardKey)) {
                    savedAfterFailure = true
                }
            }.join()
            assertTrue(savedAfterFailure)

            coordinator.enqueue(scope, "profile|item") {
                if (!coordinator.isCompletionRecorded(guardKey)) {
                    coordinator.markCompletionRecorded(guardKey)
                }
            }.join()
            assertTrue(coordinator.isCompletionRecorded(guardKey))
            assertFalse(coordinator.isCompletionRecorded("session-2|profile|item"))
        } finally {
            scope.cancel()
        }
    }

    private fun progress(position: Long, duration: Long) = WatchProgress(
        contentId = "tt0000001",
        contentType = "movie",
        name = "Movie",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "tt0000001",
        season = null,
        episode = null,
        episodeTitle = null,
        position = position,
        duration = duration,
        lastWatched = 100L
    )
}
