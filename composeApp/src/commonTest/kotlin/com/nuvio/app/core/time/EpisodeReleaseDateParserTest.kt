package com.nuvio.app.core.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeReleaseDateParserTest {
    @Test
    fun zonedTimestampUsesViewerLocalCalendarDate() {
        assertEquals(
            "2026-07-15",
            parseEpisodeReleaseLocalDate("2026-07-16T02:00:00.000Z") { "2026-07-15" },
        )
    }

    @Test
    fun utcMidnightTimestampKeepsEncodedCalendarDate() {
        assertEquals(
            "2026-12-18",
            parseEpisodeReleaseLocalDate("2026-12-18T00:00:00.000Z") {
                error("a date-only UTC-midnight value must not be shifted by timezone")
            },
        )
        val localMidnight = 5_000L
        val local: (String) -> Long? = { if (it == "2026-12-18T00:00:00.000") localMidnight else null }
        assertEquals(localMidnight, parseEpisodeReleaseEpochMs("2026-12-18T00:00:00.000Z", local))
        assertFalse(isEpisodeReleaseAired("2026-12-18T00:00:00.000Z", localMidnight - 1L, local)!!)
        assertTrue(isEpisodeReleaseAired("2026-12-18T00:00:00.000Z", localMidnight, local)!!)
    }

    @Test
    fun plainDateIsPreservedWithoutViewerTimezoneConversion() {
        assertEquals(
            "2026-07-16",
            parseEpisodeReleaseLocalDate("2026-07-16") { "should-not-be-used" },
        )
    }

    @Test
    fun zonedReleaseStaysUnavailableUntilExactInstant() {
        val exact = requireNotNull(parseEpisodeReleaseEpochMs("2026-07-15T15:00:00Z"))

        assertFalse(isEpisodeReleaseAired("2026-07-15T15:00:00Z", exact - 1L)!!)
        assertTrue(isEpisodeReleaseAired("2026-07-15T15:00:00Z", exact)!!)
    }

    @Test
    fun dateOnlyReleaseStartsAtViewerLocalMidnight() {
        val localMidnight = 1_000_000L
        val local: (String) -> Long? = { if (it == "2026-07-15T00:00:00.000") localMidnight else null }

        assertEquals(localMidnight, parseEpisodeReleaseEpochMs("2026-07-15", local))
        assertEquals(localMidnight, parseEpisodeReleaseEpochMs("Airs 2026-07-15", local))
        assertFalse(isEpisodeReleaseAired("2026-07-15", localMidnight - 1L, local)!!)
        assertTrue(isEpisodeReleaseAired("2026-07-15", localMidnight, local)!!)
    }

    @Test
    fun offsetTimestampResolvesToSameInstant() {
        assertEquals(
            parseEpisodeReleaseEpochMs("2026-07-15T23:00:00Z"),
            parseEpisodeReleaseEpochMs("2026-07-16T01:00:00+02:00"),
        )
    }

    @Test
    fun invalidAndMissingValuesRemainUnknown() {
        assertNull(parseEpisodeReleaseLocalDate("not-a-date"))
        assertNull(parseEpisodeReleaseEpochMs(null))
        assertNull(isEpisodeReleaseAired("not-a-date"))
    }

    @Test
    fun countdownUsesViewerLocalDateForZonedTimestamp() {
        assertEquals(
            0,
            daysUntilEpisodeRelease("2026-07-15", "2026-07-16T02:00:00Z") { "2026-07-15" },
        )
    }
}
