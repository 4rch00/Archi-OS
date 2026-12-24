package com.nuvio.app.music

import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicVideoModeLyricsTest {

    private fun word(start: Long, end: Long, text: String) = LyricWord(startMs = start, endMs = end, text = text)

    private fun line(time: Long, text: String, words: List<LyricWord> = emptyList(), sungUntil: Long? = null) =
        LyricLine(timeMs = time, text = text, words = words, sungUntilMs = sungUntil)

    private val helloWorld = line(
        time = 0L,
        text = "Hello world",
        words = listOf(word(0L, 500L, "Hello"), word(500L, 1_000L, "world")),
    )

    @Test
    fun wordSweepFollowsTheWordTimings() {
        assertEquals(0f, videoLyricsSweep(helloWorld, 0L)!!, 1e-4f)
        // 250 ms into "Hello": 2.5 of its 5 characters, out of 11 in the line
        assertEquals(2.5f / 11f, videoLyricsSweep(helloWorld, 250L)!!, 1e-4f)
        // 250 ms into "world": 8.5 characters sung
        assertEquals(8.5f / 11f, videoLyricsSweep(helloWorld, 750L)!!, 1e-4f)
        assertEquals(1f, videoLyricsSweep(helloWorld, 5_000L)!!, 1e-4f)
    }

    @Test
    fun lineSweepUsesTheStatedEndOnly() {
        val stated = line(time = 1_000L, text = "abcd", sungUntil = 3_000L)
        assertEquals(0f, videoLyricsSweep(stated, 500L)!!, 1e-4f)
        assertEquals(0.5f, videoLyricsSweep(stated, 2_000L)!!, 1e-4f)
        assertEquals(1f, videoLyricsSweep(stated, 4_000L)!!, 1e-4f)
        // no word timing and no stated end: nothing to sweep over, so no sweep
        assertNull(videoLyricsSweep(line(time = 1_000L, text = "abcd"), 2_000L))
        // a blank line has nothing to sing
        assertNull(videoLyricsSweep(line(time = 1_000L, text = ""), 2_000L))
    }

    @Test
    fun currentSlotIsTheSungLineThenItsBreak() {
        val a = line(time = 1_000L, text = "a", words = listOf(word(1_000L, 3_000L, "a")))
        val b = line(time = 10_000L, text = "b")
        val lines = listOf(a, b)
        val gaps = videoLyricsGaps(lines)
        assertEquals(listOf(VideoLyricsGap(afterIndex = 0, startMs = 3_000L, endMs = 10_000L)), gaps)

        assertEquals(VideoLyricsSlot.Line(0), videoLyricsSlot(lines, gaps, 500L))
        assertEquals(VideoLyricsSlot.Line(0), videoLyricsSlot(lines, gaps, 2_000L))
        assertEquals(VideoLyricsSlot.Break(gaps[0]), videoLyricsSlot(lines, gaps, 5_000L))
        assertEquals(VideoLyricsSlot.Line(1), videoLyricsSlot(lines, gaps, 10_000L))
    }

    @Test
    fun introBeforeAFirstLineIsABreakWhenItIsLong() {
        val lines = listOf(line(time = 6_000L, text = "c"))
        val gaps = videoLyricsGaps(lines)
        assertEquals(listOf(VideoLyricsGap(afterIndex = -1, startMs = 0L, endMs = 6_000L)), gaps)
        assertEquals(VideoLyricsSlot.Break(gaps[0]), videoLyricsSlot(lines, gaps, 1_000L))
        assertEquals(VideoLyricsSlot.Line(0), videoLyricsSlot(lines, gaps, 6_000L))
    }

    @Test
    fun shortBreathsAreNotBreaks() {
        val a = line(time = 1_000L, text = "a", words = listOf(word(1_000L, 2_000L, "a")))
        val b = line(time = 4_000L, text = "b")
        assertEquals(emptyList<VideoLyricsGap>(), videoLyricsGaps(listOf(a, b)))
        // a short intro is no break either
        assertEquals(emptyList<VideoLyricsGap>(), videoLyricsGaps(listOf(line(time = 2_000L, text = "x"))))
    }

    @Test
    fun aBlankLineMarksTheBreakAndIsNotARow() {
        val a = line(time = 1_000L, text = "a", words = listOf(word(1_000L, 2_000L, "a")))
        val blank = line(time = 5_000L, text = "")
        val b = line(time = 9_000L, text = "b")
        val lines = listOf(a, blank, b)
        val gaps = videoLyricsGaps(lines)
        assertEquals(listOf(VideoLyricsGap(afterIndex = 0, startMs = 5_000L, endMs = 9_000L)), gaps)
        assertEquals(VideoLyricsSlot.Break(gaps[0]), videoLyricsSlot(lines, gaps, 6_000L))
        assertEquals(VideoLyricsSlot.Line(0), videoLyricsSlot(lines, gaps, 3_000L))
        assertEquals(
            listOf(VideoLyricsRow.Line(0), VideoLyricsRow.Break(gaps[0]), VideoLyricsRow.Line(2)),
            videoLyricsRows(lines, gaps),
        )
    }

    @Test
    fun lineSyncedLinesWithoutAnEndDoNotInventABreak() {
        val lines = listOf(line(time = 1_000L, text = "a"), line(time = 20_000L, text = "b"))
        assertEquals(emptyList<VideoLyricsGap>(), videoLyricsGaps(lines))
        assertEquals(VideoLyricsSlot.Line(0), videoLyricsSlot(lines, emptyList(), 10_000L))
    }

    @Test
    fun anchorStaysOnALineWhoseWordsAreStillRunning() {
        val a = line(time = 1_000L, text = "a", words = listOf(word(1_000L, 5_000L, "a")))
        val b = line(time = 3_000L, text = "b")
        val lines = listOf(a, b)
        // "a" is still being sung when "b" has started, so the pane rests on "a"
        assertEquals(0, videoLyricsAnchor(lines, 3_500L))
        assertEquals(1, videoLyricsAnchor(lines, 6_000L))
        assertEquals(0, videoLyricsAnchor(lines, 500L))
        assertEquals(-1, videoLyricsAnchor(emptyList(), 500L))
    }

    @Test
    fun emptyLyricsHaveNoSlot() {
        assertEquals(VideoLyricsSlot.None, videoLyricsSlot(emptyList(), emptyList(), 1_000L))
        assertEquals(VideoLyricsSlot.None, videoLyricsSlot(listOf(line(0L, "")), emptyList(), 1_000L))
    }

    @Test
    fun breakProgressAndDotsLightInTurn() {
        val gap = VideoLyricsGap(afterIndex = 0, startMs = 1_000L, endMs = 5_000L)
        assertEquals(0.5f, videoLyricsBreakProgress(gap, 3_000L), 1e-4f)
        assertEquals(0f, videoLyricsBreakProgress(gap, 0L), 1e-4f)
        assertEquals(1f, videoLyricsBreakProgress(gap, 9_000L), 1e-4f)

        assertEquals(0f, videoLyricsDotLit(0f, 0), 1e-4f)
        assertEquals(1f, videoLyricsDotLit(1f, 2), 1e-4f)
        // the second dot has not started at the first dot's end
        assertEquals(0f, videoLyricsDotLit(0.3f, 1), 1e-4f)
    }

    @Test
    fun lineStatesAroundTheSungLine() {
        assertEquals(VideoLyricsLineState.ACTIVE, videoLyricsLineState(2, activeLine = 2, anchor = 2))
        assertEquals(VideoLyricsLineState.PAST, videoLyricsLineState(1, activeLine = 2, anchor = 2))
        assertEquals(VideoLyricsLineState.UPCOMING, videoLyricsLineState(3, activeLine = 2, anchor = 2))
        // in a break the line before it is past, not active
        assertEquals(VideoLyricsLineState.PAST, videoLyricsLineState(2, activeLine = -1, anchor = 2))
    }
}
