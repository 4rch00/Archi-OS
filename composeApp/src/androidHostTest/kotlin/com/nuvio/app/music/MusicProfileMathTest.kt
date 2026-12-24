package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicProfileMathTest {
    private val minute = 60_000L
    private val today = 20_000L

    private fun day(offset: Long, plays: Int = 0, estimatedMs: Long = 0L, heardMs: Long = 0L) =
        MusicDayListen(today - offset, plays, estimatedMs, heardMs)

    @Test
    fun theWeekHasSevenDaysEndingToday() {
        val summary = MusicProfileMath.summarize(emptyList(), today, totalPlays = 0)
        assertEquals(7, summary.week.size)
        assertEquals((today - 6..today).toList(), summary.week.map { it.day })
        assertTrue(summary.week.last().isToday)
        assertEquals(1, summary.week.count { it.isToday })
        assertEquals(0L, summary.weekMs)
        assertEquals(0L, summary.allTimeMs)
        assertNull(summary.bestDay)
    }

    @Test
    fun weekTimeSumsTheLastSevenDaysOnly() {
        val days = listOf(
            day(8, plays = 1, heardMs = 50 * minute),
            day(6, plays = 1, heardMs = 10 * minute),
            day(0, plays = 2, heardMs = 20 * minute),
        )
        val summary = MusicProfileMath.summarize(days, today, totalPlays = 4)
        assertEquals(30 * minute, summary.weekMs)
        assertEquals(80 * minute, summary.allTimeMs)
        assertEquals(20 * minute, summary.bestDay?.ms)
        assertTrue(summary.bestDay?.isToday == true)
        assertEquals(10 * minute, summary.week.first().ms)
    }

    @Test
    fun heardTimeBeatsTheEstimateForTheSameDay() {
        val entry = MusicDayListen(today, plays = 3, estimatedMs = 9 * minute, heardMs = 5 * minute)
        assertEquals(5 * minute, MusicListeningDays.effectiveMs(entry))
        val estimateOnly = entry.copy(heardMs = 0L)
        assertEquals(9 * minute, MusicListeningDays.effectiveMs(estimateOnly))
    }

    @Test
    fun estimatedDaysMakeTheTotalsApproximate() {
        val measured = MusicProfileMath.summarize(
            listOf(day(0, plays = 1, estimatedMs = 3 * minute, heardMs = 3 * minute)), today, totalPlays = 1
        )
        assertFalse(measured.weekApproximate)
        assertFalse(measured.allTimeApproximate)

        val estimated = MusicProfileMath.summarize(
            listOf(day(0, plays = 1, estimatedMs = 3 * minute)), today, totalPlays = 1
        )
        assertTrue(estimated.weekApproximate)
        assertTrue(estimated.allTimeApproximate)
    }

    @Test
    fun playsFromBeforeDaysWereKeptAreCreditedWithAnAverageSong() {
        val summary = MusicProfileMath.summarize(
            listOf(day(0, plays = 2, heardMs = 6 * minute)), today, totalPlays = 12
        )
        assertEquals(6 * minute + 10 * MusicListeningDays.DEFAULT_TRACK_MS, summary.allTimeMs)
        assertTrue(summary.allTimeApproximate)
        assertFalse(summary.weekApproximate)
        assertEquals(6 * minute, summary.weekMs)
    }

    @Test
    fun durationsRoundToTheNearestMinute() {
        assertEquals(MusicDuration(0, 0, false), MusicProfileMath.splitDuration(0L))
        assertEquals(MusicDuration(0, 0, true), MusicProfileMath.splitDuration(20_000L))
        assertEquals(MusicDuration(0, 1, false), MusicProfileMath.splitDuration(30_000L))
        assertEquals(MusicDuration(0, 59, false), MusicProfileMath.splitDuration(59 * minute))
        assertEquals(MusicDuration(1, 5, false), MusicProfileMath.splitDuration(65 * minute))
        assertEquals(MusicDuration(26, 0, false), MusicProfileMath.splitDuration(26 * 60 * minute))
        assertTrue(MusicProfileMath.splitDuration(-5L).isZero)
    }

    @Test
    fun barFractionIsRelativeToTheTallestDay() {
        assertEquals(1f, MusicProfileMath.barFraction(40, 40), 0f)
        assertEquals(0.5f, MusicProfileMath.barFraction(20, 40), 0f)
        assertEquals(0f, MusicProfileMath.barFraction(0, 40), 0f)
        assertEquals(0f, MusicProfileMath.barFraction(10, 0), 0f)
    }

    @Test
    fun avatarInitialIsTheFirstLetterUpperCased() {
        assertEquals("S", MusicProfileMath.avatarInitial("  sam d"))
        assertEquals("5", MusicProfileMath.avatarInitial("5th Avenue"))
        assertEquals("É", MusicProfileMath.avatarInitial("...élan"))
        assertNull(MusicProfileMath.avatarInitial(""))
        assertNull(MusicProfileMath.avatarInitial("  "))
        assertNull(MusicProfileMath.avatarInitial(null))
    }

    @Test
    fun weekdayLabelsFollowTheDayNumber() {
        // Day 0 is Thursday 1 January 1970.
        assertEquals("Thu", MusicProfileMath.weekdayLabel(0L, java.util.Locale.US))
        assertEquals("Fri", MusicProfileMath.weekdayLabel(1L, java.util.Locale.US))
        assertEquals("Wed", MusicProfileMath.weekdayLabel(-1L, java.util.Locale.US))
    }

    private fun track(id: String, artist: String, plays: Int, last: Long = 0L) =
        MusicTrackListen(videoId = id, title = "Title $id", artist = artist, plays = plays, lastPlayedMs = last)

    @Test
    fun topSongsAreOrderedByPlaysThenRecency() {
        val tracks = listOf(
            track("a", "X", plays = 2, last = 5),
            track("b", "X", plays = 9, last = 1),
            track("c", "X", plays = 2, last = 8),
        )
        val songs = MusicProfileMath.topSongs(tracks, emptyMap(), limit = 2)
        assertEquals(listOf("b", "c"), songs.map { it.videoId })
        assertEquals(9, songs.first().plays)
    }

    @Test
    fun aSongUsesTheLibraryCoverOrFallsBackToItsVideoThumbnail() {
        val tracks = listOf(track("a", "X", 3), track("b", "X", 2))
        val songs = MusicProfileMath.topSongs(tracks, mapOf("a" to "https://example.test/a.jpg"), limit = 5)
        assertEquals("https://example.test/a.jpg", songs[0].coverUrl)
        assertEquals("https://i.ytimg.com/vi/b/hqdefault.jpg", songs[1].coverUrl)
        assertNull(MusicProfileMath.fallbackCover(" "))
    }

    @Test
    fun topArtistsTakeTheCoverOfTheirMostPlayedTrack() {
        val key = MusicFilters.normalizeArtistName("Mira")
        val other = MusicFilters.normalizeArtistName("Nox")
        val artists = listOf(
            MusicArtistListen(normalized = other, name = "Nox", plays = 3),
            MusicArtistListen(normalized = key, name = "Mira", plays = 7),
        )
        val tracks = listOf(
            track("n1", "Nox", 3),
            track("m1", "Mira", 2),
            track("m2", "Mira", 5),
        )
        val result = MusicProfileMath.topArtists(
            artists, tracks, mapOf("m2" to "https://example.test/m2.jpg"), limit = 5
        )
        assertEquals(listOf("Mira", "Nox"), result.map { it.name })
        assertEquals("https://example.test/m2.jpg", result[0].coverUrl)
        assertEquals("https://i.ytimg.com/vi/n1/hqdefault.jpg", result[1].coverUrl)
    }

    @Test
    fun anArtistWithoutAKnownTrackHasNoCover() {
        val artists = listOf(MusicArtistListen(normalized = "ghost", name = "Ghost", plays = 1))
        val result = MusicProfileMath.topArtists(artists, emptyList(), emptyMap(), limit = 3)
        assertNull(result.single().coverUrl)
    }

    @Test
    fun theLibraryCoverIndexKeepsTheFirstCoverSeen() {
        val songs = listOf(
            StoredSong("a", "A", "X", thumbnailUrl = "first"),
            StoredSong("a", "A", "X", thumbnailUrl = "second"),
            StoredSong("b", "B", "X", thumbnailUrl = null),
            StoredSong("c", "C", "X", thumbnailUrl = " "),
        )
        assertEquals(mapOf("a" to "first"), MusicProfileMath.coverIndex(songs))
    }

    // Per-day history in the listening store

    @Test
    fun dayNumbersFollowTheLocalZone() {
        val oneAmUtc = 25 * 3_600_000L
        assertEquals(1L, MusicListeningDays.dayNumber(oneAmUtc, 0))
        // Five hours behind UTC it is still the first day.
        assertEquals(0L, MusicListeningDays.dayNumber(oneAmUtc, -5 * 3_600_000))
        assertEquals(-1L, MusicListeningDays.dayNumber(-1L, 0))
    }

    @Test
    fun addingToADayMergesItAndKeepsTheListSorted() {
        var days = emptyList<MusicDayListen>()
        days = MusicListeningDays.add(days, day = 12, plays = 1, estimatedMs = 100, heardMs = 0)
        days = MusicListeningDays.add(days, day = 10, plays = 1, estimatedMs = 50, heardMs = 0)
        days = MusicListeningDays.add(days, day = 12, plays = 2, estimatedMs = 30, heardMs = 40)
        assertEquals(listOf(10L, 12L), days.map { it.day })
        assertEquals(MusicDayListen(12, plays = 3, estimatedMs = 130, heardMs = 40), days.last())
    }

    @Test
    fun negativeAmountsAreIgnoredWhenAdding() {
        val days = MusicListeningDays.add(emptyList(), day = 1, plays = -2, estimatedMs = -5, heardMs = -7)
        assertEquals(MusicDayListen(1, 0, 0, 0), days.single())
    }

    @Test
    fun oldDaysAreDroppedFromTheHistory() {
        var days = listOf(MusicDayListen(1, plays = 1, estimatedMs = 10))
        days = MusicListeningDays.add(days, day = 500, plays = 1, estimatedMs = 10, heardMs = 0, keepDays = 400)
        assertEquals(listOf(500L), days.map { it.day })
        days = MusicListeningDays.add(days, day = 101, plays = 1, estimatedMs = 10, heardMs = 0, keepDays = 400)
        assertEquals(listOf(101L, 500L), days.map { it.day })
    }

    @Test
    fun aPlayIsCreditedWithItsTrackLengthOrAnAverage() {
        assertEquals(200_000L, MusicListeningDays.estimateFor(200_000L))
        assertEquals(MusicListeningDays.DEFAULT_TRACK_MS, MusicListeningDays.estimateFor(0L))
        assertEquals(MusicListeningDays.MAX_TRACK_MS, MusicListeningDays.estimateFor(3 * 3_600_000L))
    }
}
