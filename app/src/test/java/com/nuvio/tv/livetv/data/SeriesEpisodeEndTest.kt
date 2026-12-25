package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesEpisodeEndTest {
    private val halfHour = 30 * 60_000L

    @Test
    fun `moves on five seconds before the end, not at 99 percent`() {
        assertFalse(SeriesPlaybackPolicy.episodeEnding(halfHour - 18_000L, halfHour))
        assertFalse(SeriesPlaybackPolicy.episodeEnding(halfHour - 6_000L, halfHour))
        assertTrue(SeriesPlaybackPolicy.episodeEnding(halfHour - 5_000L, halfHour))
        assertTrue(SeriesPlaybackPolicy.episodeEnding(halfHour, halfHour))
    }

    @Test
    fun `an unknown length or an impossible position is no ending`() {
        assertFalse(SeriesPlaybackPolicy.episodeEnding(1_000L, 0L))
        assertFalse(SeriesPlaybackPolicy.episodeEnding(-1L, halfHour))
        assertFalse(SeriesPlaybackPolicy.episodeEnding(halfHour + 60_000L, halfHour))
    }

    @Test
    fun `an ending past the scheduled time is played out, a long rest is not`() {
        assertTrue(SeriesPlaybackPolicy.playOut(halfHour - 40_000L, halfHour))
        assertFalse(SeriesPlaybackPolicy.playOut(halfHour - 20 * 60_000L, halfHour))
        assertFalse(SeriesPlaybackPolicy.playOut(1_000L, 0L))
    }

    @Test
    fun `a slightly late channel starts the next episode at its beginning`() {
        val start = 1_000_000L
        val end = start + halfHour
        assertEquals(start, SeriesPlaybackPolicy.startOf(start - 5_000L, start, end))
        assertEquals(start, SeriesPlaybackPolicy.startOf(start + 40_000L, start, end))
        val veryLate = start + 10 * 60_000L
        assertEquals(veryLate, SeriesPlaybackPolicy.startOf(veryLate, start, end))
        // an episode that is already over is never gone back to
        assertEquals(start + 60_000L, SeriesPlaybackPolicy.startOf(start + 60_000L, start, start + 30_000L))
    }

    @Test
    fun `the next episode is queued in the last minute, unless it would have to start partway in`() {
        val now = 1_000_000L
        fun due(left: Long, nextStart: Long) =
            SeriesPlaybackPolicy.queueNext(halfHour - left, halfHour, now, nextStart, nextStart + halfHour)
        assertFalse(due(left = 90_000L, nextStart = now + 90_000L))
        assertTrue(due(left = 50_000L, nextStart = now + 50_000L))
        assertTrue(due(left = 50_000L, nextStart = now - 30_000L))
        assertFalse(due(left = 50_000L, nextStart = now - 10 * 60_000L))
        assertFalse(SeriesPlaybackPolicy.queueNext(1_000L, 0L, now, now, now + halfHour))
    }
}
