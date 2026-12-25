package com.nuvio.tv.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchProgressTest {

    @Test
    fun `resolveResumePosition returns position when duration and position are both valid`() {
        val wp = watchProgress(
            position = 60000,
            duration = 180000
        )
        val result = wp.resolveResumePosition(actualDuration = 200000)
        assertEquals(60000, result)
    }

    @Test
    fun `resolveResumePosition clamps position to actualDuration`() {
        val wp = watchProgress(
            position = 300000,
            duration = 180000
        )
        val result = wp.resolveResumePosition(actualDuration = 200000)
        assertEquals(200000, result)
    }

    @Test
    fun `resolveResumePosition returns position when duration is zero`() {
        // Regression test for #2580: resume-after-pause bug
        // When saved duration is 0 but position is valid, position must be honored.
        val wp = watchProgress(
            position = 60000,
            duration = 0
        )
        val result = wp.resolveResumePosition(actualDuration = 200000)
        assertEquals(60000, result)
    }

    @Test
    fun `resolveResumePosition returns position when duration is zero and progressPercent is set`() {
        // Regression test for #2580: exact bug scenario
        // When exiting while paused, getEffectiveDuration returns 0,
        // saveWatchProgressInternal sets fallbackPercent = 5f.
        // Position must take priority over progressPercent.
        val wp = watchProgress(
            position = 60000,
            duration = 0,
            progressPercent = 5f
        )
        val result = wp.resolveResumePosition(actualDuration = 200000)
        // Should use position (60000), not 5% of 200000 (= 10000)
        assertEquals(60000, result)
    }

    @Test
    fun `resolveResumePosition uses progressPercent when position is zero`() {
        val wp = watchProgress(
            position = 0,
            duration = 0,
            progressPercent = 50f
        )
        val result = wp.resolveResumePosition(actualDuration = 200000)
        assertEquals(100000, result) // 50% of 200000
    }

    @Test
    fun `resolveResumePosition returns position when actualDuration is zero`() {
        val wp = watchProgress(
            position = 60000,
            duration = 0
        )
        val result = wp.resolveResumePosition(actualDuration = 0)
        assertEquals(60000, result)
    }

    @Test
    fun `resolveResumePosition returns zero when everything is zero`() {
        val wp = watchProgress(
            position = 0,
            duration = 0
        )
        val result = wp.resolveResumePosition(actualDuration = 0)
        assertEquals(0, result)
    }

    @Test
    fun `non finite explicit percent is ignored for completion and resume`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { badPercent ->
            val wp = watchProgress(
                position = 864_000,
                duration = 7_200_000,
                progressPercent = badPercent
            )
            assertEquals(0.12f, wp.progressPercentage, 0.001f)
            assertEquals(false, wp.isCompleted())
            assertEquals(864_000L, wp.resolveResumePosition(actualDuration = 7_200_000))
        }
    }

    @Test
    fun `early progress is resumable while true completion crosses the threshold`() {
        val early = watchProgress(position = 864_000, duration = 7_200_000)
        assertEquals(false, early.isCompleted())
        assertEquals(true, early.isInProgress())
        assertEquals(864_000L, early.resolveResumePosition(actualDuration = 7_200_000))

        val quarter = watchProgress(position = 1_800_000, duration = 7_200_000)
        assertEquals(false, quarter.isCompleted())
        assertEquals(1_800_000L, quarter.resolveResumePosition(actualDuration = 7_200_000))

        val completed = watchProgress(position = 7_200_000, duration = 7_200_000)
        assertEquals(true, completed.isCompleted())
        assertEquals(false, completed.isInProgress())
    }

    @Test
    fun `position with unknown duration is resumable but never completed or given a percent`() {
        val wp = watchProgress(position = 864_000, duration = 0, progressPercent = null)

        assertEquals(0f, wp.progressPercentage, 0f)
        assertEquals(false, wp.isCompleted())
        assertEquals(true, wp.isInProgress())
        assertEquals(864_000L, wp.resolveResumePosition(actualDuration = 7_200_000))
        assertEquals(864_000L, wp.resolveResumePosition(actualDuration = 0))
    }

    @Test
    fun `effective completion threshold helper keeps provider and override policies`() {
        assertEquals(0.90f, WatchProgress.completionThresholdFor(), 0.0001f)
        assertEquals(0.80f, WatchProgress.completionThresholdFor(WatchProgress.SOURCE_SIMKL_PLAYBACK), 0.0001f)
        assertEquals(0.96f, WatchProgress.completionThresholdFor(completionThresholdOverride = 0.96f), 0.0001f)
        assertEquals(0.90f, WatchProgress.completionThresholdFor(completionThresholdOverride = Float.NaN), 0.0001f)
    }

    @Test
    fun `completion thresholds remain unchanged for local Simkl and overrides`() {
        val nearDefault = watchProgress(position = 6_500_000, duration = 7_200_000)
        assertEquals(true, nearDefault.isCompleted())

        val simklPlayback = watchProgress(position = 5_800_000, duration = 7_200_000).copy(
            source = WatchProgress.SOURCE_SIMKL_PLAYBACK
        )
        assertEquals(true, simklPlayback.isCompleted())

        val overridden = watchProgress(position = 6_840_000, duration = 7_200_000).copy(
            completionThresholdOverride = 0.96f
        )
        assertEquals(false, overridden.isCompleted())

        val invalidOverride = watchProgress(position = 6_500_000, duration = 7_200_000).copy(
            completionThresholdOverride = Float.NaN
        )
        assertEquals(true, invalidOverride.isCompleted())
    }

    private fun watchProgress(
        position: Long,
        duration: Long,
        progressPercent: Float? = null
    ): WatchProgress {
        return WatchProgress(
            contentId = "tt1234567",
            contentType = "movie",
            name = "Test",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "tt1234567",
            season = null,
            episode = null,
            episodeTitle = null,
            position = position,
            duration = duration,
            lastWatched = 1000L,
            progressPercent = progressPercent
        )
    }
}
