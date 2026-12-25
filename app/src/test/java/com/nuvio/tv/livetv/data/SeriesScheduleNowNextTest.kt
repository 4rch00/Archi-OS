package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesScheduleNowNextTest {
    private fun ep(title: String, minutes: Long, season: Int? = null, episode: Int? = null) =
        SeriesEpisode("v:$title", season, episode, title, minutes * 60_000L)

    private fun schedule(vararg episodes: SeriesEpisode, anchor: Long = 0L) =
        SeriesSchedule(anchor, episodes.toList())

    @Test fun `baseline returns only current and next without building a day`() {
        val s = schedule(ep("one", 60), ep("two", 120), ep("three", 30))
        val at30 = s.nowNextAt(30 * 60_000L, "Channel")
        assertEquals(2, at30.size)
        assertEquals(listOf(0L, 60 * 60_000L), at30.map { it.startMs })
        assertEquals(listOf("Channel", "Channel"), at30.map { it.title })
        // The first retained event is the one actually on now, not an already-ended item from
        // the previous day/window that would make the cache look due on every tick.
        assertTrue(at30.first().startMs <= 30 * 60_000L && at30.first().stopMs > 30 * 60_000L)
        assertTrue("baseline is bounded to two events", at30.size <= 2)
    }

    @Test fun `exact boundaries move to the next showing and wrap across the cycle`() {
        val s = schedule(ep("one", 60), ep("two", 60))
        val at60 = s.nowNextAt(60 * 60_000L, "Channel")
        assertEquals(listOf(60 * 60_000L, 120 * 60_000L), at60.map { it.startMs })

        val wrapped = s.nowNextAt(120 * 60_000L, "Channel")
        assertEquals(listOf(120 * 60_000L, 180 * 60_000L), wrapped.map { it.startMs })
        assertEquals(wrapped.first().title, wrapped.last().title)
    }

    @Test fun `shows retain episode labels and parent title descriptions`() {
        val ep = SeriesEpisode("v", 1, 2, "Pilot", 30 * 60_000L, parentType = "series", parentTitle = "Show")
        val s = schedule(ep)
        val pair = s.nowNextAt(0L, "Channel")
        assertEquals("Show", pair.first().title)
        assertEquals("Pilot", pair.first().description)
        assertEquals("S01E02", pair.first().episode)
        assertEquals(listOf(0L, 30 * 60_000L), pair.map { it.startMs })
    }

    @Test fun `empty schedule and non-positive total produce nothing`() {
        assertTrue(SeriesSchedule(0L, emptyList()).nowNextAt(0L, "Channel").isEmpty())
        val zero = SeriesSchedule(0L, listOf(SeriesEpisode("v", null, null, "Zero", 0L)))
        assertTrue(zero.nowNextAt(0L, "Channel").isEmpty())
    }

    @Test fun `window generation still supports explicit browsing`() {
        val s = schedule(ep("one", 60), ep("two", 60))
        val window = s.programsInWindow(0L, 200 * 60_000L, "Channel")
        assertEquals(listOf(0L, 3_600_000L, 7_200_000L, 10_800_000L), window.map { it.startMs })
        val pair = s.nowNextAt(3_600_000L, "Channel")
        assertEquals(listOf(3_600_000L, 7_200_000L), pair.map { it.startMs })
        assertEquals("two", pair.first().description)
        assertEquals("one", pair.last().description)
    }
}
