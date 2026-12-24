package com.nuvio.app.music

import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicStatsComputeTest {
    private val minute = 60_000L
    private val hourMs = 3_600_000L
    private val dayMs = MusicListeningDays.DAY_MS
    private val utc: ZoneId = ZoneOffset.UTC

    // 2024-01-01 is day 19723, a Monday. Day 19729 is the Sunday after it.
    private val monday = 19_723L
    private val today = 19_729L
    private val now = today * dayMs + 12 * hourMs

    private fun at(day: Long, hour: Int, minuteOfHour: Int = 0): Long =
        day * dayMs + hour * hourMs + minuteOfHour * minute

    private fun event(
        day: Long,
        hour: Int,
        id: String = "a",
        artist: String = "Artist A",
        title: String = "Song $id",
        heard: Long = 3 * minute,
        minuteOfHour: Int = 0,
    ) = MusicListenEvent(at(day, hour, minuteOfHour), id, artist, title, heard)

    private fun listened(day: Long, plays: Int, heard: Long) =
        MusicDayListen(day, plays = plays, estimatedMs = heard, heardMs = heard)

    private fun track(id: String, artist: String, plays: Int, last: Long = 0L) =
        MusicTrackListen(videoId = id, title = "Song $id", artist = artist, plays = plays, lastPlayedMs = last)

    private fun artistTotal(name: String, plays: Int, last: Long = 0L) =
        MusicArtistListen(
            normalized = MusicFilters.normalizeArtistName(name),
            name = name,
            plays = plays,
            lastPlayedMs = last
        )

    private fun compute(
        period: MusicStatsPeriod,
        events: List<MusicListenEvent> = emptyList(),
        days: List<MusicDayListen> = emptyList(),
        tracks: List<MusicTrackListen> = emptyList(),
        artists: List<MusicArtistListen> = emptyList(),
        totalPlays: Int = days.sumOf { it.plays },
        zone: ZoneId = utc,
        nowMs: Long = now,
    ) = MusicStatsCompute.compute(
        period = period,
        events = events,
        days = days,
        tracks = tracks,
        artists = artists,
        totalPlays = totalPlays,
        nowMs = nowMs,
        zone = zone
    )

    @Test
    fun periodsStartTheRightNumberOfDaysBack() {
        assertEquals(today - 6, compute(MusicStatsPeriod.WEEK).startDay)
        assertEquals(today - 29, compute(MusicStatsPeriod.MONTH).startDay)
        assertEquals(today - 90, compute(MusicStatsPeriod.THREE_MONTHS).startDay)
        assertEquals(today - 181, compute(MusicStatsPeriod.SIX_MONTHS).startDay)
        assertEquals(today - 364, compute(MusicStatsPeriod.YEAR).startDay)
        assertNull(compute(MusicStatsPeriod.ALL).startDay)
        assertEquals(today, compute(MusicStatsPeriod.WEEK).endDay)
    }

    @Test
    fun theFirstAndLastDayOfAPeriodCountAndTheDayOutsideDoesNot() {
        val days = listOf(
            listened(today - 7, 1, 40 * minute),
            listened(today - 6, 2, 10 * minute),
            listened(today, 1, 5 * minute),
            listened(today - 30, 4, 100 * minute),
            listened(today - 29, 3, 20 * minute),
        )
        val week = compute(MusicStatsPeriod.WEEK, days = days)
        assertEquals(3, week.totals.plays)
        assertEquals(15 * minute, week.totals.ms)

        val month = compute(MusicStatsPeriod.MONTH, days = days)
        assertEquals(1 + 2 + 1 + 3, month.totals.plays)
        assertEquals((40 + 10 + 5 + 20) * minute, month.totals.ms)

        val all = compute(MusicStatsPeriod.ALL, days = days)
        assertEquals(11, all.totals.plays)
        assertEquals(175 * minute, all.totals.ms)
    }

    @Test
    fun eventsOutsideThePeriodAreLeftOut() {
        val events = listOf(
            event(today - 7, 10, id = "old"),
            event(today - 6, 10, id = "edge"),
            event(today, 9, id = "now"),
            event(today + 1, 9, id = "future"),
        )
        val week = compute(MusicStatsPeriod.WEEK, events = events)
        assertEquals(setOf("edge", "now"), week.topSongs.map { it.videoId }.toSet())
        assertEquals(2, week.totals.songCount)
        val month = compute(MusicStatsPeriod.MONTH, events = events)
        assertEquals(3, month.totals.songCount)
    }

    @Test
    fun comparisonIsPercentUpOrDownAgainstThePreviousPeriod() {
        val up = compute(
            MusicStatsPeriod.WEEK,
            days = listOf(listened(today, 3, 60 * minute), listened(today - 7, 2, 30 * minute))
        )
        assertEquals(100, up.comparison?.percent)
        assertEquals(30 * minute, up.previousTotals?.ms)
        assertEquals(2, up.previousTotals?.plays)
        // The first recorded day is inside the previous week, so earlier days are missing.
        assertEquals(true, up.comparison?.previousPartial)

        val down = compute(
            MusicStatsPeriod.WEEK,
            days = listOf(listened(today, 1, 30 * minute), listened(today - 13, 5, 60 * minute))
        )
        assertEquals(-50, down.comparison?.percent)
        // History reaches back to the first day of the previous week.
        assertEquals(false, down.comparison?.previousPartial)
    }

    @Test
    fun comparisonRoundsToTheNearestPercent() {
        val stats = compute(
            MusicStatsPeriod.WEEK,
            days = listOf(listened(today, 1, 40 * minute), listened(today - 8, 1, 30 * minute))
        )
        // 40 against 30 is 33.3 percent more.
        assertEquals(33, stats.comparison?.percent)
    }

    @Test
    fun noComparisonWithoutDataInThePreviousPeriod() {
        val stats = compute(MusicStatsPeriod.WEEK, days = listOf(listened(today, 3, 60 * minute)))
        assertNull(stats.comparison)
        assertNull(stats.previousTotals)

        // Data two periods back is not the previous period.
        val gap = compute(
            MusicStatsPeriod.WEEK,
            days = listOf(listened(today, 3, 60 * minute), listened(today - 20, 3, 60 * minute))
        )
        assertNull(gap.comparison)
    }

    @Test
    fun allTimeHasNoPreviousPeriod() {
        val stats = compute(
            MusicStatsPeriod.ALL,
            days = listOf(listened(today, 3, 60 * minute), listened(today - 400, 3, 60 * minute))
        )
        assertNull(stats.previousTotals)
        assertNull(stats.comparison)
        assertNull(stats.newFinds)
    }

    @Test
    fun emptyDataGivesAnEmptyButCompleteResult() {
        MusicStatsPeriod.entries.forEach { period ->
            val stats = compute(period)
            assertTrue(stats.isEmpty)
            assertEquals(0, stats.totals.plays)
            assertEquals(0L, stats.totals.ms)
            assertEquals(7, stats.weekdayMs.size)
            assertEquals(24, stats.hourMs.size)
            assertTrue(stats.weekdayMs.all { it == 0L })
            assertTrue(stats.hourMs.all { it == 0L })
            assertNull(stats.peakHour())
            assertNull(stats.peakWeekday())
            assertNull(stats.repeat)
            assertNull(stats.comparison)
            assertTrue(stats.topArtists.isEmpty())
            assertTrue(stats.topSongs.isEmpty())
            assertFalse(stats.detailPartial)
            assertEquals(0, stats.habits.activeDays)
            assertEquals(0, stats.habits.longestStreak)
            if (period != MusicStatsPeriod.ALL) {
                val finds = stats.newFinds
                assertNotNull(finds)
                assertTrue(finds!!.isEmpty)
            }
        }
    }

    @Test
    fun hourAndDayDependOnTheTimeZone() {
        // 2024-01-01 23:30 UTC.
        val moment = at(monday, 23, 30)
        assertEquals(23, MusicStatsCompute.hourOfDay(moment, ZoneOffset.UTC))
        assertEquals(monday, MusicStatsCompute.dayNumber(moment, ZoneOffset.UTC))

        // Five hours ahead it is already 04:30 on Tuesday.
        val ahead = ZoneOffset.ofHours(5)
        assertEquals(4, MusicStatsCompute.hourOfDay(moment, ahead))
        assertEquals(monday + 1, MusicStatsCompute.dayNumber(moment, ahead))

        // Eight hours behind it is 15:30 on the same Monday.
        val behind = ZoneOffset.ofHours(-8)
        assertEquals(15, MusicStatsCompute.hourOfDay(moment, behind))
        assertEquals(monday, MusicStatsCompute.dayNumber(moment, behind))

        // A half-hour offset moves the day boundary but keeps whole hours.
        val india = ZoneOffset.ofHoursMinutes(5, 30)
        assertEquals(5, MusicStatsCompute.hourOfDay(moment, india))
        assertEquals(monday + 1, MusicStatsCompute.dayNumber(moment, india))
    }

    @Test
    fun hoursAreBucketedInTheGivenZone() {
        val moment = at(monday, 23, 30)
        val events = listOf(
            MusicListenEvent(moment, "a", "Artist A", "Song a", 4 * minute),
            MusicListenEvent(moment + 40 * minute, "b", "Artist B", "Song b", 6 * minute),
        )
        val utcStats = compute(MusicStatsPeriod.WEEK, events = events, nowMs = moment + hourMs, zone = utc)
        assertEquals(4 * minute, utcStats.hourMs[23])
        assertEquals(6 * minute, utcStats.hourMs[0])
        assertEquals(0, utcStats.peakHour())

        val ahead = compute(
            MusicStatsPeriod.WEEK,
            events = events,
            nowMs = moment + hourMs,
            zone = ZoneOffset.ofHours(5)
        )
        assertEquals(4 * minute, ahead.hourMs[4])
        assertEquals(6 * minute, ahead.hourMs[5])
        assertEquals(0L, ahead.hourMs[23])
        assertEquals(5, ahead.peakHour())
    }

    @Test
    fun weekdayFiguresComeFromTheDayNumbers() {
        assertEquals(3, MusicStatsCompute.weekdayIndex(0L)) // 1 January 1970 was a Thursday
        assertEquals(0, MusicStatsCompute.weekdayIndex(monday))
        assertEquals(6, MusicStatsCompute.weekdayIndex(today))
        assertEquals(2, MusicStatsCompute.weekdayIndex(-1L)) // Wednesday

        val stats = compute(
            MusicStatsPeriod.WEEK,
            days = listOf(listened(monday, 1, 10 * minute), listened(today, 2, 20 * minute))
        )
        assertEquals(10 * minute, stats.weekdayMs[0])
        assertEquals(20 * minute, stats.weekdayMs[6])
        assertEquals(6, stats.peakWeekday())
        assertEquals(0L, stats.weekdayMs[3])
    }

    @Test
    fun theBusiestRepeatDayIsASongPlayedThreeTimesOrMoreInOneDay() {
        val events = listOf(
            event(today, 8, id = "a", minuteOfHour = 0),
            event(today, 9, id = "a", minuteOfHour = 5),
            event(today, 10, id = "a", minuteOfHour = 10),
            event(today, 11, id = "b"),
            event(today, 12, id = "b"),
            event(today - 1, 8, id = "a"),
            event(today - 1, 9, id = "a"),
        )
        val stats = compute(MusicStatsPeriod.WEEK, events = events)
        val repeat = stats.repeat
        assertNotNull(repeat)
        assertEquals("a", repeat!!.song.videoId)
        assertEquals(3, repeat.plays)
        assertEquals(today, repeat.day)
    }

    @Test
    fun aSongPlayedLessThanThreeTimesADayIsNotOnRepeat() {
        val events = listOf(
            event(today, 8, id = "a"),
            event(today, 9, id = "a"),
            event(today - 1, 8, id = "a"),
            event(today - 1, 9, id = "a"),
        )
        assertNull(compute(MusicStatsPeriod.WEEK, events = events).repeat)
    }

    @Test
    fun theHigherRepeatCountWinsAndTiesGoToTheLaterDay() {
        val events = listOf(
            event(today - 2, 8, id = "x"), event(today - 2, 9, id = "x"), event(today - 2, 10, id = "x"),
            event(today - 1, 8, id = "y"), event(today - 1, 9, id = "y"), event(today - 1, 10, id = "y"),
        )
        val tie = compute(MusicStatsPeriod.WEEK, events = events).repeat
        assertEquals("y", tie?.song?.videoId)

        val more = events + event(today - 2, 11, id = "x")
        val stats = compute(MusicStatsPeriod.WEEK, events = more).repeat
        assertEquals("x", stats?.song?.videoId)
        assertEquals(4, stats?.plays)
    }

    @Test
    fun newFindsAreSongsAndArtistsFirstHeardInsideThePeriod() {
        val events = listOf(
            // First heard this week and never before: new song, new artist.
            event(today - 1, 10, id = "new1", artist = "Fresh Band"),
            event(today, 10, id = "new1", artist = "Fresh Band"),
            // The all-time total says more plays than the log holds, so it was heard before.
            event(today, 11, id = "old1", artist = "Old Band"),
            // Heard in the week before, so not new this week.
            event(today - 10, 11, id = "early1", artist = "Early Band"),
            event(today, 12, id = "early1", artist = "Early Band"),
        )
        val tracks = listOf(
            track("new1", "Fresh Band", plays = 2),
            track("old1", "Old Band", plays = 5),
            track("early1", "Early Band", plays = 2),
        )
        val artists = listOf(
            artistTotal("Fresh Band", plays = 2),
            artistTotal("Old Band", plays = 9),
            artistTotal("Early Band", plays = 2),
        )
        val week = compute(MusicStatsPeriod.WEEK, events = events, tracks = tracks, artists = artists)
        val finds = week.newFinds
        assertNotNull(finds)
        assertEquals(1, finds!!.songCount)
        assertEquals(1, finds.artistCount)
        assertEquals("new1", finds.topSongs.first().videoId)
        assertEquals("Fresh Band", finds.topArtists.first().name)
        // Two of the four plays this week were the new song.
        assertEquals(50, finds.sharePercent)

        // Over a month the early song was first heard inside the period too.
        val month = compute(MusicStatsPeriod.MONTH, events = events, tracks = tracks, artists = artists)
        assertEquals(setOf("new1", "early1"), month.newFinds!!.topSongs.map { it.videoId }.toSet())
        assertEquals(2, month.newFinds!!.songCount)
        assertEquals(2, month.newFinds!!.artistCount)
    }

    @Test
    fun aSongTheTotalsNoLongerHoldIsNotCalledNew() {
        val events = listOf(event(today, 10, id = "gone", artist = "Ghost"))
        val stats = compute(MusicStatsPeriod.WEEK, events = events)
        assertEquals(0, stats.newFinds!!.songCount)
        assertEquals(0, stats.newFinds!!.artistCount)
    }

    @Test
    fun topListsForAPeriodCountThePlaysInTheLog() {
        val events = listOf(
            event(today, 8, id = "a", artist = "Artist A"),
            event(today, 9, id = "a", artist = "Artist A"),
            event(today, 10, id = "a", artist = "Artist A"),
            event(today, 11, id = "b", artist = "Artist B"),
            event(today - 1, 11, id = "c", artist = "Artist B"),
        )
        val stats = compute(MusicStatsPeriod.WEEK, events = events)
        assertEquals(setOf("a", "b", "c"), stats.topSongs.map { it.videoId }.toSet())
        assertEquals("a", stats.topSongs.first().videoId)
        assertEquals(3, stats.topSongs.first().plays)
        assertEquals("Artist A", stats.topArtists.first().name)
        assertEquals("a", stats.topArtists.first().topVideoId)
        assertEquals(2, stats.topArtists[1].plays)
        assertEquals(2, stats.totals.artistCount)
        assertEquals(3, stats.totals.songCount)
    }

    @Test
    fun allTimeUsesTheKeptTotalsAndCreditsPlaysFromBeforeTheDayHistory() {
        val days = listOf(listened(today, 4, 12 * minute))
        val stats = compute(
            MusicStatsPeriod.ALL,
            days = days,
            tracks = listOf(track("x", "Artist X", plays = 10), track("y", "Artist Y", plays = 4)),
            artists = listOf(artistTotal("Artist X", 10), artistTotal("Artist Y", 4)),
            totalPlays = 20,
            events = listOf(event(today, 8, id = "z", artist = "Artist Z"))
        )
        assertEquals("x", stats.topSongs.first().videoId)
        assertEquals(10, stats.topSongs.first().plays)
        assertEquals("Artist X", stats.topArtists.first().name)
        assertEquals("x", stats.topArtists.first().topVideoId)
        assertEquals(20, stats.totals.plays)
        assertEquals(12 * minute + 16 * MusicListeningDays.DEFAULT_TRACK_MS, stats.totals.ms)
        assertTrue(stats.totals.approximate)
        assertEquals(2, stats.totals.artistCount)
        assertEquals(2, stats.totals.songCount)
        assertTrue(stats.detailPartial)
    }

    @Test
    fun hoursOnlyCoverThePeriodFromTheFirstLoggedDay() {
        val days = listOf(listened(today - 3, 2, 8 * minute), listened(today, 1, 4 * minute))

        // The log starts today, so the three days before it have no hours.
        val partial = compute(
            MusicStatsPeriod.WEEK,
            days = days,
            events = listOf(event(today, 8, id = "a"))
        )
        assertTrue(partial.detailPartial)
        assertEquals(today, partial.detailSinceDay)
        assertEquals(3 * minute, partial.hourMs.sum())

        // A log that reaches back over every recorded day is complete.
        val full = compute(
            MusicStatsPeriod.WEEK,
            days = days,
            events = listOf(event(today - 3, 8, id = "a"), event(today - 3, 9, id = "b"), event(today, 8, id = "c"))
        )
        assertFalse(full.detailPartial)
        assertNull(full.detailSinceDay)

        // Nothing logged at all: partial, with no start day to show.
        val none = compute(MusicStatsPeriod.WEEK, days = days)
        assertTrue(none.detailPartial)
        assertNull(none.detailSinceDay)
        assertTrue(none.hourMs.all { it == 0L })
    }

    @Test
    fun habitsSplitTheDayAndTheWeek() {
        val events = listOf(
            event(today, 4, id = "a", heard = 1 * minute),
            event(today, 5, id = "a", heard = 2 * minute),
            event(today, 11, id = "a", heard = 3 * minute),
            event(today, 12, id = "a", heard = 4 * minute),
            event(today, 16, id = "a", heard = 5 * minute),
            event(today, 17, id = "a", heard = 6 * minute),
            event(today, 21, id = "a", heard = 7 * minute),
            event(today, 22, id = "a", heard = 8 * minute),
            event(today, 0, id = "a", heard = 9 * minute),
        )
        val habits = compute(MusicStatsPeriod.WEEK, events = events).habits
        assertEquals((2 + 3) * minute, habits.morningMs)
        assertEquals((4 + 5) * minute, habits.afternoonMs)
        assertEquals((6 + 7) * minute, habits.eveningMs)
        assertEquals((1 + 8 + 9) * minute, habits.nightMs)
        assertEquals(45 * minute, habits.dayPartTotalMs)
        assertEquals(habits.nightMs, habits.msOf(MusicDayPart.NIGHT))
    }

    @Test
    fun weekdaysWeekendActiveDaysAndStreak() {
        // Monday, then Thursday to Saturday, then Sunday: the longest run is Thursday to Sunday.
        val days = listOf(
            listened(monday, 1, 10 * minute),
            listened(monday + 3, 1, 4 * minute),
            listened(monday + 4, 1, 4 * minute),
            listened(monday + 5, 1, 6 * minute),
            listened(monday + 6, 1, 8 * minute),
        )
        val habits = compute(MusicStatsPeriod.WEEK, days = days).habits
        assertEquals((10 + 4 + 4) * minute, habits.weekdayMs)
        assertEquals((6 + 8) * minute, habits.weekendMs)
        assertEquals(5, habits.activeDays)
        assertEquals(7, habits.spanDays)
        assertEquals(4, habits.longestStreak)
    }

    @Test
    fun allTimeSpansFromTheFirstActiveDay() {
        val habits = compute(
            MusicStatsPeriod.ALL,
            days = listOf(listened(today - 9, 1, 5 * minute), listened(today, 1, 5 * minute))
        ).habits
        assertEquals(10, habits.spanDays)
        assertEquals(2, habits.activeDays)
        assertEquals(1, habits.longestStreak)
    }

    @Test
    fun streakCountsConsecutiveDayNumbers() {
        assertEquals(0, MusicStatsCompute.longestStreak(emptyList()))
        assertEquals(1, MusicStatsCompute.longestStreak(listOf(5L)))
        assertEquals(3, MusicStatsCompute.longestStreak(listOf(7L, 5L, 6L, 9L, 5L)))
        assertEquals(2, MusicStatsCompute.longestStreak(listOf(1L, 2L, 4L, 6L, 7L)))
    }

    @Test
    fun peaksPickTheBiggestValue() {
        val stats = compute(
            MusicStatsPeriod.WEEK,
            events = listOf(
                event(today, 7, id = "a", heard = 1 * minute),
                event(today, 20, id = "b", heard = 9 * minute),
            ),
            days = listOf(listened(today, 2, 10 * minute))
        )
        assertEquals(20, stats.peakHour())
        assertEquals(6, stats.peakWeekday())
    }

    @Test
    fun dayPartsFollowTheHour() {
        assertEquals(MusicDayPart.NIGHT, MusicDayPart.ofHour(4))
        assertEquals(MusicDayPart.MORNING, MusicDayPart.ofHour(5))
        assertEquals(MusicDayPart.MORNING, MusicDayPart.ofHour(11))
        assertEquals(MusicDayPart.AFTERNOON, MusicDayPart.ofHour(12))
        assertEquals(MusicDayPart.AFTERNOON, MusicDayPart.ofHour(16))
        assertEquals(MusicDayPart.EVENING, MusicDayPart.ofHour(17))
        assertEquals(MusicDayPart.EVENING, MusicDayPart.ofHour(21))
        assertEquals(MusicDayPart.NIGHT, MusicDayPart.ofHour(22))
        assertEquals(MusicDayPart.NIGHT, MusicDayPart.ofHour(0))
    }
}
