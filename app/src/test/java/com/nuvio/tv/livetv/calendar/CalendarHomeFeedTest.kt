package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.NextUpInfo
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CalendarHomeFeedTest {
    @Before
    fun setUp() {
        CalendarHomeFeed.setNewUpcomingRow(true)
        CalendarHomeFeed.publish(emptyList(), emptyList(), emptyList())
    }

    @After
    fun tearDown() {
        CalendarHomeFeed.publish(emptyList(), emptyList(), emptyList())
    }

    @Test
    fun `upcoming calendar card is skipped when the same episode is already in continue watching`() {
        val calendar = calendarEntry(season = 2, episode = 1, day = LocalDate.now().plusDays(1))
        CalendarHomeFeed.publish(emptyList(), listOf(calendar))
        val native = nativeNextUp(season = 2, episode = 1)

        val (main, upcoming) = CalendarHomeFeed.apply(listOf(native), emptyList())

        assertEquals(listOf(native), main)
        assertTrue(upcoming.isEmpty())
    }

    @Test
    fun `upcoming calendar card still appears when continue watching has a different episode`() {
        val calendar = calendarEntry(season = 2, episode = 2, day = LocalDate.now().plusDays(1))
        CalendarHomeFeed.publish(emptyList(), listOf(calendar))
        val native = nativeNextUp(season = 2, episode = 1)

        val (main, upcoming) = CalendarHomeFeed.apply(listOf(native), emptyList())

        assertEquals(listOf(native), main)
        assertEquals(1, upcoming.size)
        val card = upcoming.single() as ContinueWatchingItem.NextUp
        assertEquals("tt107:2:2", card.info.videoId)
    }

    @Test
    fun `expired calendar upcoming card is not shown after its release time`() {
        val calendar = calendarEntry(season = 2, episode = 1, day = LocalDate.now().minusDays(1))
        CalendarHomeFeed.publish(emptyList(), listOf(calendar))

        val (main, upcoming) = CalendarHomeFeed.apply(emptyList(), emptyList())

        assertTrue(main.isEmpty())
        assertTrue(upcoming.isEmpty())
    }

    private fun calendarEntry(season: Int, episode: Int, day: LocalDate) = CalendarEntry(
        key = "tt107:$season:$episode",
        kind = CalendarKind.EPISODE,
        contentId = "tt107",
        type = "series",
        title = "Show",
        poster = null,
        background = null,
        season = season,
        episode = episode,
        day = day
    )

    private fun nativeNextUp(season: Int, episode: Int) = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = "tt107",
            contentType = "series",
            name = "Show",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "tt107:$season:$episode",
            season = season,
            episode = episode,
            episodeTitle = null,
            thumbnail = null,
            hasAired = true,
            lastWatched = 1L,
            sortTimestamp = 1L
        )
    )
}
