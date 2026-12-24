package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLyricsShareTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val yellow = 0xFFFFFF00.toInt()

    /** Every character is 10 px wide, so widths in the tests read as character counts. */
    private val tenPerChar: (String) -> Float = { it.length * 10f }

    @Test
    fun cleanLinesTrimsAndDropsGapLines() {
        val cleaned = LyricsShareText.cleanLines(listOf("  first line ", "", "   ", "second"))
        assertEquals(listOf("first line", "second"), cleaned)
    }

    @Test
    fun toggleSelectionCapsAtSixAndKeepsOneLine() {
        var selected = setOf(0)
        for (index in 1..5) selected = LyricsShareText.toggleSelection(selected, index)
        assertEquals(6, selected.size)

        // A seventh line is refused while six are picked.
        assertEquals(selected, LyricsShareText.toggleSelection(selected, 6))

        // Removing a line works, but the last remaining line cannot be removed.
        assertEquals(setOf(0, 1, 2, 3, 4), LyricsShareText.toggleSelection(selected, 5))
        assertEquals(setOf(0), LyricsShareText.toggleSelection(setOf(0), 0))
    }

    @Test
    fun wrapKeepsShortTextOnOneRow() {
        assertEquals(listOf("hello"), LyricsShareText.wrap("hello", 100f, 3, tenPerChar))
        assertEquals(emptyList<String>(), LyricsShareText.wrap("   ", 100f, 3, tenPerChar))
    }

    @Test
    fun wrapBreaksOnWordBoundaries() {
        // Ten characters per row: "the quick" fits, "brown" starts the next row.
        val rows = LyricsShareText.wrap("the quick brown fox", 100f, 4, tenPerChar)
        assertEquals(listOf("the quick", "brown fox"), rows)
    }

    @Test
    fun wrapSplitsWordsWiderThanARow() {
        val rows = LyricsShareText.wrap("abcdefghij", 40f, 10, tenPerChar)
        assertEquals(listOf("abcd", "efgh", "ij"), rows)
    }

    @Test
    fun wrapEndsTheLastRowWithAnEllipsisWhenCut() {
        val rows = LyricsShareText.wrap("aaaa bbbb cccc", 40f, 2, tenPerChar)
        assertEquals(listOf("aaaa", "bbb…"), rows)
    }

    @Test
    fun wrapNeverExceedsTheWidthOrTheRowLimit() {
        val text = "Every row of a long lyric has to stay inside the card and never run past its edge"
        val rows = LyricsShareText.wrap(text, 150f, 3, tenPerChar)
        assertTrue(rows.size <= 3)
        rows.forEach { assertTrue(tenPerChar(it) <= 150f) }
    }

    @Test
    fun layoutPicksTheLargestSizeThatFits() {
        val layout = LyricsShareText.layoutLyrics(
            lines = listOf("short"),
            maxWidth = 1000f,
            maxHeight = 1000f,
            sizes = listOf(84f, 40f),
            maxRowsPerLine = 4,
        ) { text, size -> text.length * size * 0.5f }
        assertEquals(84f, layout.textSize, 0f)
        assertEquals(listOf(listOf("short")), layout.groups)
    }

    @Test
    fun layoutCutsLinesThatDoNotFitAndMarksTheCut() {
        // At 40 px one row is 52 px tall, so only one of the three lines fits in 100 px.
        val layout = LyricsShareText.layoutLyrics(
            lines = listOf("x", "y", "z"),
            maxWidth = 1000f,
            maxHeight = 100f,
            sizes = listOf(40f),
            maxRowsPerLine = 4,
        ) { text, size -> text.length * size * 0.5f }
        assertEquals(1, layout.groups.size)
        assertTrue(layout.groups.single().single().endsWith("…"))
        assertTrue(LyricsShareText.blockHeight(layout.groups, layout.textSize) <= 100f)
    }

    @Test
    fun contrastOfBlackAndWhiteIsTwentyOne() {
        assertEquals(21.0, LyricsShareColor.contrast(white, black), 0.01)
    }

    @Test
    fun darkenUntilReadableReachesTheRequestedRatio() {
        val background = LyricsShareColor.darkenUntilReadable(white, white, 4.5)
        assertTrue(LyricsShareColor.contrast(white, background) >= 4.5)
        // A background already readable is left alone.
        assertEquals(black, LyricsShareColor.darkenUntilReadable(black, white, 4.5))
    }

    @Test
    fun plainStylesUseReadableTextOnTheirBackground() {
        val dark = LyricsSharePalette.resolve(LyricsShareStyle.DarkPlain, null)
        assertTrue(LyricsShareColor.contrast(dark.primary, dark.backgroundTop) >= 7.0)
        assertTrue(LyricsShareColor.contrast(dark.secondary, dark.backgroundTop) >= 4.5)

        val light = LyricsSharePalette.resolve(LyricsShareStyle.LightPlain, null)
        assertTrue(LyricsShareColor.contrast(light.primary, light.backgroundTop) >= 7.0)
        assertTrue(LyricsShareColor.contrast(light.secondary, light.backgroundTop) >= 4.5)
    }

    @Test
    fun coverStylesFallBackToDarkWithoutACover() {
        val gradient = LyricsSharePalette.resolve(LyricsShareStyle.CoverGradient, null)
        val blurred = LyricsSharePalette.resolve(LyricsShareStyle.BlurredCover, null)
        val dark = LyricsSharePalette.resolve(LyricsShareStyle.DarkPlain, null)
        assertEquals(dark, gradient)
        assertEquals(dark, blurred)
        assertFalse(gradient.blurCover)
    }

    @Test
    fun brightCoverGradientStaysReadable() {
        // Bright covers are the hard case: the tint must be pushed dark enough for the text.
        val palette = LyricsSharePalette.resolve(LyricsShareStyle.CoverGradient, yellow to white)
        assertTrue(LyricsShareColor.contrast(palette.secondary, palette.backgroundTop) >= 4.5)
        assertTrue(LyricsShareColor.contrast(palette.secondary, palette.backgroundBottom) >= 4.5)
        assertTrue(LyricsShareColor.contrast(palette.primary, palette.backgroundBottom) >= 4.5)
    }

    @Test
    fun blurredCoverStaysReadableEvenWhenTheCoverIsWhite() {
        // The scrim keeps 30 percent of the cover's light, so white is the worst case.
        val palette = LyricsSharePalette.resolve(LyricsShareStyle.BlurredCover, white to white)
        assertTrue(palette.blurCover)
        val worstCase = LyricsShareColor.scale(white, 0.3)
        assertTrue(LyricsShareColor.contrast(palette.secondary, worstCase) >= 4.5)
        assertTrue(LyricsShareColor.contrast(palette.primary, worstCase) >= 4.5)
    }
}
