package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFloatingLyricsTest {

    private val lineTimes = listOf(1_000L, 4_000L, 4_000L, 9_000L)

    @Test
    fun currentLineIsNegativeBeforeTheFirstLine() {
        assertEquals(-1, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 999L))
    }

    @Test
    fun currentLineIsTheLastLineThatHasStarted() {
        assertEquals(0, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 1_000L))
        assertEquals(0, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 3_999L))
        // two lines share a start time: the later one wins
        assertEquals(2, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 4_000L))
        assertEquals(2, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 8_999L))
        assertEquals(3, MusicFloatingLyricsLogic.currentLineIndex(lineTimes, 60_000L))
    }

    @Test
    fun currentLineHandlesNoLines() {
        assertEquals(-1, MusicFloatingLyricsLogic.currentLineIndex(emptyList(), 5_000L))
    }

    @Test
    fun playheadIsCarriedOnOnlyWhilePlayingAndNotPastTheCap() {
        assertEquals(5_000L, MusicFloatingLyricsLogic.estimatePositionMs(5_000L, 100L, 300L, playing = false))
        assertEquals(5_200L, MusicFloatingLyricsLogic.estimatePositionMs(5_000L, 100L, 300L, playing = true))
        // a long gap between reports is capped, so a stalled player doesn't run ahead
        assertEquals(
            5_000L + MusicFloatingLyricsLogic.MaxExtrapolationMs,
            MusicFloatingLyricsLogic.estimatePositionMs(5_000L, 0L, 60_000L, playing = true),
        )
        // a clock that went backwards never moves the playhead back
        assertEquals(5_000L, MusicFloatingLyricsLogic.estimatePositionMs(5_000L, 500L, 300L, playing = true))
    }

    @Test
    fun pillSnapsToTheNearerEdge() {
        // a 200 px pill starting at x = 100 on a 1000 px screen is nearer the left
        assertFalse(MusicFloatingLyricsLogic.dockEndFor(x = 100, width = 200, screenWidth = 1_000))
        // starting at x = 700 its centre is past the middle
        assertTrue(MusicFloatingLyricsLogic.dockEndFor(x = 700, width = 200, screenWidth = 1_000))
        assertEquals(16, MusicFloatingLyricsLogic.anchoredX(dockEnd = false, width = 200, screenWidth = 1_000, gap = 16))
        assertEquals(784, MusicFloatingLyricsLogic.anchoredX(dockEnd = true, width = 200, screenWidth = 1_000, gap = 16))
    }

    @Test
    fun anchoredXNeverGoesNegativeForAWidePill() {
        assertEquals(0, MusicFloatingLyricsLogic.anchoredX(dockEnd = true, width = 1_200, screenWidth = 1_000, gap = 16))
    }

    @Test
    fun yIsKeptBetweenTheBars() {
        // screen 2000 tall, 300 px top bar, 100 px bottom bar, 80 px pill
        assertEquals(300, MusicFloatingLyricsLogic.clampY(-50, height = 80, screenHeight = 2_000, topInset = 300, bottomInset = 100))
        assertEquals(1_820, MusicFloatingLyricsLogic.clampY(5_000, height = 80, screenHeight = 2_000, topInset = 300, bottomInset = 100))
        assertEquals(900, MusicFloatingLyricsLogic.clampY(900, height = 80, screenHeight = 2_000, topInset = 300, bottomInset = 100))
        // a pill taller than the free space stays at the top rather than going negative
        assertEquals(300, MusicFloatingLyricsLogic.clampY(900, height = 2_000, screenHeight = 2_000, topInset = 300, bottomInset = 100))
    }

    @Test
    fun pillShowsTheLyricLineWhenThereIsOne() {
        val text = MusicFloatingLyricsLogic.pillText("  Hello there  ", "Song", "Artist")
        assertEquals("Hello there", text.primary)
        assertNull(text.secondary)
    }

    @Test
    fun pillFallsBackToTitleAndArtistWithoutALine() {
        val noLine = MusicFloatingLyricsLogic.pillText(null, "Song", " Artist ")
        assertEquals("Song", noLine.primary)
        assertEquals("Artist", noLine.secondary)

        val gap = MusicFloatingLyricsLogic.pillText("   ", "Song", "")
        assertEquals("Song", gap.primary)
        assertNull(gap.secondary)
    }

    @Test
    fun pillOnlyShowsWhenEverythingAllowsIt() {
        assertTrue(MusicFloatingLyricsLogic.shouldShow(enabled = true, overlayAllowed = true, hasSong = true, appInForeground = false, dismissed = false))
        assertFalse(MusicFloatingLyricsLogic.shouldShow(enabled = false, overlayAllowed = true, hasSong = true, appInForeground = false, dismissed = false))
        assertFalse(MusicFloatingLyricsLogic.shouldShow(enabled = true, overlayAllowed = false, hasSong = true, appInForeground = false, dismissed = false))
        assertFalse(MusicFloatingLyricsLogic.shouldShow(enabled = true, overlayAllowed = true, hasSong = false, appInForeground = false, dismissed = false))
        assertFalse(MusicFloatingLyricsLogic.shouldShow(enabled = true, overlayAllowed = true, hasSong = true, appInForeground = true, dismissed = false))
        assertFalse(MusicFloatingLyricsLogic.shouldShow(enabled = true, overlayAllowed = true, hasSong = true, appInForeground = false, dismissed = true))
    }

    @Test
    fun explicitFilterHidesLyricsOfUnknownOrExplicitSongs() {
        assertTrue(MusicFloatingLyricsLogic.hiddenForExplicit(filterOn = true, isExplicit = true))
        assertTrue(MusicFloatingLyricsLogic.hiddenForExplicit(filterOn = true, isExplicit = null))
        assertFalse(MusicFloatingLyricsLogic.hiddenForExplicit(filterOn = true, isExplicit = false))
        assertFalse(MusicFloatingLyricsLogic.hiddenForExplicit(filterOn = false, isExplicit = true))
    }
}
