package com.nuvio.app.music

import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicLyricsTapsTest {
    @Test
    fun aTapIsStampedJustBeforeThePressAndNeverBeforeTheLineBefore() {
        assertEquals(820L, LyricsTapMath.stamp(1_000L, null))
        assertEquals(0L, LyricsTapMath.stamp(100L, null))
        // a double press a few milliseconds after the last tap still moves on
        assertEquals(1_080L, LyricsTapMath.stamp(1_100L, 1_000L))
        assertEquals(5_000L, LyricsTapMath.stamp(5_180L, 1_000L))
    }

    @Test
    fun tappedLinesPairEachTextWithItsTime() {
        val lines = LyricsTapMath.toLines(listOf("one", "two", "three"), listOf(1_000L, 4_000L))
        assertEquals(listOf("one", "two"), lines.map { it.text })
        assertEquals(listOf(1_000L, 4_000L), lines.map { it.timeMs })
    }

    @Test
    fun timesReadAsMinutesSecondsAndTenths() {
        assertEquals("0:00.0", LyricsTapMath.clock(0L))
        assertEquals("0:12.3", LyricsTapMath.clock(12_345L))
        assertEquals("1:05.0", LyricsTapMath.clock(65_000L))
        assertEquals("0:00.0", LyricsTapMath.clock(-5L))
    }

    @Test
    fun savedLinesComeBackExactlyAsTheyWentIn() {
        val lines = listOf(
            LyricLine(timeMs = 1_200L, text = "Girl, you're flawless"),
            LyricLine(timeMs = 4_800L, text = "like the \"diamonds\" in my timepiece"),
        )
        val back = MusicLyricsTapStore.decode(MusicLyricsTapStore.encode(lines))
        assertEquals(lines.map { it.timeMs to it.text }, back?.map { it.timeMs to it.text })
        assertTrue(back!!.first().timeMs > 0L)
    }

    @Test
    fun aBrokenSaveIsNoLyrics() {
        assertNull(MusicLyricsTapStore.decode("not json"))
        assertNull(MusicLyricsTapStore.decode("[]"))
        assertNull(MusicLyricsTapStore.decode("[{\"x\":\"no time\"}]"))
    }
}
