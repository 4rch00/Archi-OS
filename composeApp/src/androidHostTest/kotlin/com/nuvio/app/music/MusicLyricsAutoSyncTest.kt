package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class MusicLyricsAutoSyncTest {

    private class SyntheticSong(
        val lines: List<MusicSungLine>,
        /** Where the singer really sings each line, before any lyric shift. */
        val sung: List<Pair<Long, Long>>,
    )

    // irregular gaps between lines, so no shift fits as well as the true one
    private fun syntheticSong(seed: Int, lineCount: Int = 40): SyntheticSong {
        val random = Random(seed)
        val lines = ArrayList<MusicSungLine>()
        val sung = ArrayList<Pair<Long, Long>>()
        var start = 2_000L
        repeat(lineCount) {
            val syllables = random.nextInt(5, 13)
            lines += MusicSungLine(startMs = start, syllables = syllables)
            val length = (syllables * 260L).coerceIn(700L, 3_000L)
            sung += start to start + length
            start += random.nextLong(3_000L, 6_000L)
        }
        return SyntheticSong(lines, sung)
    }

    // the heard envelope: voice where the singer sings, shifted by [shiftMs] from the lyric times
    private fun heardEnvelope(sung: List<Pair<Long, Long>>, shiftMs: Long, seed: Int): MusicVocalEnvelope {
        val totalMs = 240_000L
        val frames = (totalMs / LyricsFrameMs).toInt()
        val random = Random(seed)
        val presence = FloatArray(frames) { random.nextFloat() * 0.05f }
        val onsets = FloatArray(frames) { random.nextFloat() * 0.05f }
        for ((start, end) in sung) {
            val from = ((start + shiftMs) / LyricsFrameMs).toInt()
            val to = ((end + shiftMs) / LyricsFrameMs).toInt()
            for (f in max(0, from) until min(to, frames)) presence[f] = 1f
            for (d in -2..2) {
                val f = from + d
                if (f in 0 until frames) onsets[f] = max(onsets[f], 1f - abs(d) * 0.3f)
            }
        }
        return MusicVocalEnvelope(presence = presence, onsets = onsets, originMs = 0f)
    }

    @Test
    fun lyricsThatMatchTheSingingGiveNoOffset() {
        val song = syntheticSong(seed = 7)
        val estimate = MusicLyricsAligner.align(song.lines, heardEnvelope(song.sung, 0L, seed = 1), 10_000)
        assertNotNull(estimate)
        assertTrue("offset was ${estimate!!.offsetMs}", abs(estimate.offsetMs) <= 30)
    }

    @Test
    fun lyricsThatRunEarlyGetANegativeOffset() {
        // the singer comes in 600 ms after the lyric time: the lyrics must move 600 ms later
        val song = syntheticSong(seed = 7)
        val estimate = MusicLyricsAligner.align(song.lines, heardEnvelope(song.sung, 600L, seed = 2), 10_000)
        assertNotNull(estimate)
        assertTrue("offset was ${estimate!!.offsetMs}", abs(estimate.offsetMs + 600) <= 30)
        assertTrue("confidence was ${estimate.confidence}", estimate.confidence >= 0.3f)
    }

    @Test
    fun lyricsThatRunLateGetAPositiveOffset() {
        // the singer comes in 450 ms before the lyric time: the lyrics must move 450 ms earlier
        val song = syntheticSong(seed = 11)
        val estimate = MusicLyricsAligner.align(song.lines, heardEnvelope(song.sung, -450L, seed = 3), 10_000)
        assertNotNull(estimate)
        assertTrue("offset was ${estimate!!.offsetMs}", abs(estimate.offsetMs - 450) <= 30)
    }

    @Test
    fun noiseWithoutSingingIsNotASureMatch() {
        val song = syntheticSong(seed = 5)
        val random = Random(99)
        val frames = 24_000
        val noise = MusicVocalEnvelope(
            presence = FloatArray(frames) { random.nextFloat() },
            onsets = FloatArray(frames) { random.nextFloat() },
            originMs = 0f,
        )
        val estimate = MusicLyricsAligner.align(song.lines, noise, 10_000)
        assertTrue(estimate == null || estimate.confidence < 0.55f)
    }

    @Test
    fun tooFewLinesGiveNoAnswer() {
        val song = syntheticSong(seed = 3, lineCount = 3)
        assertNull(MusicLyricsAligner.align(song.lines, heardEnvelope(song.sung, 0L, seed = 4), 10_000))
    }

    @Test
    fun syllablesCountVowelGroupsAndCjkCharacters() {
        assertEquals(3, MusicLyricsAligner.syllableCount("Hello world"))
        assertEquals(2, MusicLyricsAligner.syllableCount("你好"))
        assertEquals(1, MusicLyricsAligner.syllableCount("hmm"))
    }

    @Test
    fun manualOffsetWinsOverAutomatic() {
        val automatic = MusicLyricsOffsetStore.Offsets(automaticMs = 300)
        assertEquals(300, automatic.effectiveMs)
        assertEquals(-100, MusicLyricsOffsetStore.Offsets(automaticMs = 300, manualMs = -100).effectiveMs)
        assertEquals(0, MusicLyricsOffsetStore.Offsets().effectiveMs)
    }

    @Test
    fun offsetsStayInsideTheControlRange() {
        assertEquals(10_000, clampLyricsOffsetMs(20_000))
        assertEquals(-10_000, clampLyricsOffsetMs(-25_000))
        assertEquals(450, clampLyricsOffsetMs(450))
    }
}
