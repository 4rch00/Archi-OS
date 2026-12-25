package com.nuvio.tv.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSeekRowTest {
    @Test
    fun aPressMovesFiveSecondsAndHoldingMovesFaster() {
        assertEquals(65_000L, seekStep(60_000L, 240_000L, forward = true, repeats = 0))
        assertEquals(55_000L, seekStep(60_000L, 240_000L, forward = false, repeats = 0))
        assertEquals(70_000L, seekStep(60_000L, 240_000L, forward = true, repeats = 30))
    }

    @Test
    fun itStaysInsideTheSong() {
        assertEquals(0L, seekStep(2_000L, 240_000L, forward = false, repeats = 0))
        assertEquals(239_000L, seekStep(238_000L, 240_000L, forward = true, repeats = 0))
        assertEquals(0L, seekStep(0L, 0L, forward = true, repeats = 0))
    }

    @Test
    fun lyricsFadeOnlyNearTheEdges() {
        assertEquals(0f, lyricFadeAt(-0.1f))
        assertEquals(0.5f, lyricFadeAt(0.07f), 0.01f)
        assertEquals(1f, lyricFadeAt(0.5f))
        assertEquals(0.5f, lyricFadeAt(0.9f), 0.01f)
        assertEquals(0f, lyricFadeAt(1.2f))
    }
}
