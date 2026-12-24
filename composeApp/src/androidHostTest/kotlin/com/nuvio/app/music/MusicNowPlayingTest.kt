package com.nuvio.app.music

import com.nuvio.app.music.engine.data.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicNowPlayingTest {

    private fun assertRgb(expected: FloatArray, actual: FloatArray) {
        for (i in 0..2) assertEquals(expected[i], actual[i], 0.01f)
    }

    // ---- colours ----

    @Test
    fun primaryHuesConvertToPrimaryColours() {
        assertRgb(floatArrayOf(1f, 0f, 0f), hslToRgb(0f, 1f, 0.5f))
        assertRgb(floatArrayOf(0f, 1f, 0f), hslToRgb(120f, 1f, 0.5f))
        assertRgb(floatArrayOf(0f, 0f, 1f), hslToRgb(240f, 1f, 0.5f))
    }

    @Test
    fun noSaturationGivesAGreyOfTheSameLightness() {
        assertRgb(floatArrayOf(0.4f, 0.4f, 0.4f), hslToRgb(200f, 0f, 0.4f))
    }

    @Test
    fun hueWrapsAroundTheCircle() {
        assertRgb(hslToRgb(10f, 0.8f, 0.5f), hslToRgb(370f, 0.8f, 0.5f))
        assertRgb(hslToRgb(350f, 0.8f, 0.5f), hslToRgb(-10f, 0.8f, 0.5f))
    }

    @Test
    fun hueSurvivesAColourRoundTrip() {
        for (hue in listOf(0f, 42f, 165f, 215f, 268f, 330f)) {
            val rgb = hslToRgb(hue, 0.85f, 0.6f)
            assertEquals(hue, rgbToHue(rgb[0], rgb[1], rgb[2]), 1f)
        }
    }

    @Test
    fun aGreyHasNoHueSoItGetsTheNeutralOne() {
        assertEquals(220f, rgbToHue(0.5f, 0.5f, 0.5f), 0f)
        assertEquals(10f, rgbToHue(0.3f, 0.3f, 0.3f, neutralHue = 10f), 0f)
    }

    // ---- layout ----

    @Test
    fun anUprightScreenIsNotWideWhateverItsSize() {
        assertFalse(isWideLayout(390f, 844f))
        assertFalse(isWideLayout(599f, 900f))
        assertFalse(isWideLayout(800f, 1280f))
    }

    @Test
    fun aSidewaysScreenIsWide() {
        assertTrue(isWideLayout(844f, 390f))
        assertTrue(isWideLayout(1280f, 800f))
    }

    @Test
    fun theArtworkIs560DpOnATallScreenAndShrinksOnAShortOne() {
        assertEquals(560f, nowPlayingArtHeightDp(1000f), 0.01f)
        assertEquals(560f, nowPlayingArtHeightDp(828f), 1f)
        assertEquals(0.676f * 600f, nowPlayingArtHeightDp(600f), 0.01f)
    }

    // ---- the offset, as the timing sheet shows it ----

    @Test
    fun theOffsetShowsItsSign() {
        assertEquals("+300", signedOffsetText(300))
        assertEquals("-100", signedOffsetText(-100))
        assertEquals("0", signedOffsetText(0))
    }

    // ---- the lyric card ----

    @Test
    fun theCardBrightensWholeWords() {
        val text = "Headlights paint the empty road"
        assertEquals(0, previewSungLength(text, 0f))
        assertEquals(text.length, previewSungLength(text, 1f))
        // 40 percent lands inside "paint": the whole word counts as sung
        assertEquals("Headlights paint".length, previewSungLength(text, 0.4f))
        // 5 percent lands inside the first word
        assertEquals("Headlights".length, previewSungLength(text, 0.05f))
    }

    @Test
    fun anEmptyLineHasNothingSung() {
        assertEquals(0, previewSungLength("", 0.5f))
    }

    @Test
    fun aLineSweepsAcrossItsOwnSlot() {
        val line = LyricLine(timeMs = 1_000L, text = "hello world", sungUntilMs = 3_000L)
        assertEquals(0f, lineRevealFraction(line, nextLineTimeMs = 5_000L, positionMs = 1_000L), 0.001f)
        assertEquals(0.5f, lineRevealFraction(line, nextLineTimeMs = 5_000L, positionMs = 2_000L), 0.001f)
        assertEquals(1f, lineRevealFraction(line, nextLineTimeMs = 5_000L, positionMs = 9_000L), 0.001f)
    }

    @Test
    fun aLineWithoutAnEndSweepsUpToTheNextLine() {
        val line = LyricLine(timeMs = 1_000L, text = "hello world")
        assertEquals(0.25f, lineRevealFraction(line, nextLineTimeMs = 5_000L, positionMs = 2_000L), 0.001f)
    }

    // ---- the queue ----

    @Test
    fun eachTransitionModeHasItsOwnJoinLine() {
        assertEquals(NpJoinKind.BLEND to 8, npJoinKind(MusicTransitionMode.CROSSMIX, 8, 6))
        assertEquals(NpJoinKind.BLEND_AUTO to 0, npJoinKind(MusicTransitionMode.CROSSMIX, 0, 6))
        assertEquals(NpJoinKind.FADE to 4, npJoinKind(MusicTransitionMode.FADE, 8, 4))
        assertEquals(NpJoinKind.GAPLESS to 0, npJoinKind(MusicTransitionMode.FADE, 8, 0))
        assertEquals(NpJoinKind.GAPLESS to 0, npJoinKind(MusicTransitionMode.GAPLESS, 8, 6))
        assertEquals(NpJoinKind.NONE to 0, npJoinKind(MusicTransitionMode.OFF, 8, 6))
    }

    @Test
    fun aRemovedSongGoesBackToItsPlaceOrTheEnd() {
        assertEquals(2, restoredQueuePlace(oldIndex = 2, upcomingCount = 5))
        assertEquals(3, restoredQueuePlace(oldIndex = 9, upcomingCount = 3))
        assertEquals(0, restoredQueuePlace(oldIndex = -1, upcomingCount = 3))
        assertEquals(0, restoredQueuePlace(oldIndex = 4, upcomingCount = 0))
    }
}
