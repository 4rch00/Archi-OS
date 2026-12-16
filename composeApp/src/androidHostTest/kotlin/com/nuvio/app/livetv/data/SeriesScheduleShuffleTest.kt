package com.nuvio.app.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SeriesScheduleShuffleTest {

    private val anchor = 1_700_000_000_000L
    private val episodes = (1..6).map { i ->
        SeriesEpisode(
            videoId = "s1:$i",
            season = 1,
            episode = i,
            title = "Episode $i",
            durationMs = i * 60_000L,
            parentType = "series",
            parentId = "tt1",
            parentTitle = "Show"
        )
    }

    @Test
    fun `in-order schedule is unchanged`() {
        val schedule = SeriesSchedule(anchor, episodes)
        val slot = schedule.at(anchor + 61_000L)!!

        // Episode 1 runs 60s, so 61s in is episode 2, one second past its start.
        assertEquals(2, slot.episode.episode)
        assertEquals(1_000L, slot.offsetMs)
        assertEquals(anchor + 60_000L, slot.startsMs)
    }

    @Test
    fun `shuffle bag covers every episode once per pass and agrees with itself`() {
        val schedule = SeriesSchedule(anchor, episodes, shuffle = true, seed = 42L)
        val rebuilt = SeriesSchedule(anchor, episodes, shuffle = true, seed = 42L)

        val firstPass = schedule.programsInWindow(anchor, anchor + schedule.totalMs, "Show")
        assertEquals(episodes.size, firstPass.size)
        assertEquals(episodes.map { "Episode ${it.episode}" }.toSet(), firstPass.map { it.description }.toSet())
        // A fresh instance with the same seed computes the same order at the same moment.
        val mid = anchor + schedule.totalMs / 2
        assertEquals(schedule.at(mid)?.episode, rebuilt.at(mid)?.episode)
        assertEquals(schedule.at(mid)?.startsMs, rebuilt.at(mid)?.startsMs)
    }

    @Test
    fun `shuffle still joins mid-episode at the right offset`() {
        val schedule = SeriesSchedule(anchor, episodes, shuffle = true, seed = 7L)
        val slot = schedule.at(anchor + 30_000L)!!

        // The first item of the bag starts at the anchor, so 30s in is inside it.
        assertEquals(anchor, slot.startsMs)
        assertEquals(30_000L, slot.offsetMs)
        assertTrue(slot.episode.durationMs > slot.offsetMs)
    }

    @Test
    fun `schedule file v2 round-trips parents and shuffle`() {
        val schedule = SeriesSchedule(anchor, episodes, language = "en", shuffle = true, seed = 99L)
        val file = File.createTempFile("schedule", ".series")
        try {
            SeriesChannels.writeSchedule(file, schedule)
            val read = SeriesChannels.readSchedule(file)

            assertEquals(schedule.anchorMs, read?.anchorMs)
            assertEquals(schedule.language, read?.language)
            assertEquals(true, read?.shuffle)
            assertEquals(99L, read?.seed)
            assertEquals(episodes, read?.episodes)
            // And the read-back schedule plays the same slot order as the original.
            val probe = anchor + 123_456L
            assertEquals(schedule.at(probe)?.episode?.videoId, read?.at(probe)?.episode?.videoId)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `shuffle survives a blank language, and broken headers still read as shuffle`() {
        // Custom channels have no language: the header is anchor||shuffle|seed.
        val schedule = SeriesSchedule(anchor, episodes, language = "", shuffle = true, seed = 5L)
        val file = File.createTempFile("schedule-blank-lang", ".series")
        try {
            SeriesChannels.writeSchedule(file, schedule)
            val read = SeriesChannels.readSchedule(file)
            assertEquals(true, read?.shuffle)
            assertEquals("", read?.language)
            assertEquals(5L, read?.seed)
            assertEquals(episodes, read?.episodes)

            // The old broken shape (flag in the language slot) reads back as shuffle too.
            file.writeText(
                "$anchor|shuffle|5\n" +
                    episodes.joinToString("\n") { ep ->
                        listOf(ep.videoId, ep.season.toString(), ep.episode.toString(), ep.durationMs.toString(), ep.title)
                            .joinToString("\t")
                    } + "\n",
                Charsets.UTF_8
            )
            val legacy = SeriesChannels.readSchedule(file)
            assertEquals(true, legacy?.shuffle)
            assertEquals(5L, legacy?.seed)
            assertEquals("", legacy?.language)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `legacy schedule files still read as plain order`() {
        val file = File.createTempFile("schedule-legacy", ".series")
        try {
            file.writeText(
                "$anchor|en\n" +
                    "s1:1\t1\t1\t60000\tEpisode 1\n" +
                    "s1:2\t1\t2\t120000\tEpisode 2\n",
                Charsets.UTF_8
            )
            val read = SeriesChannels.readSchedule(file)

            assertEquals(false, read?.shuffle)
            assertEquals(2, read?.episodes?.size)
            assertEquals("", read?.episodes?.first()?.parentId)
            assertEquals(2, read?.at(anchor + 61_000L)?.episode?.episode)
        } finally {
            file.delete()
        }
    }
}
