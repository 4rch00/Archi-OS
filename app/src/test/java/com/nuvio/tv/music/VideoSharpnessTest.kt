package com.nuvio.tv.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSharpnessTest {
    @Test
    fun `the small file is upgraded straight away`() {
        assertTrue(VideoSharpness().wantsBetter(0L, shownHeight = 360, bestHeight = 0, playing = true))
    }

    @Test
    fun `a picture that dropped is upgraded only when it stays small`() {
        val sharpness = VideoSharpness(patienceMs = 6_000L)
        assertFalse(sharpness.wantsBetter(0L, 360, 2160, playing = true))
        assertFalse(sharpness.wantsBetter(4_000L, 144, 2160, playing = true))
        assertTrue(sharpness.wantsBetter(6_000L, 144, 2160, playing = true))
    }

    @Test
    fun `one that recovers or pauses starts over`() {
        val sharpness = VideoSharpness(patienceMs = 6_000L)
        assertFalse(sharpness.wantsBetter(0L, 360, 2160, playing = true))
        assertFalse(sharpness.wantsBetter(5_000L, 1080, 2160, playing = true))
        assertFalse(sharpness.wantsBetter(7_000L, 360, 2160, playing = true))
        assertFalse(sharpness.wantsBetter(8_000L, 360, 2160, playing = false))
        assertFalse(sharpness.wantsBetter(13_500L, 360, 2160, playing = true))
    }

    @Test
    fun `an old video with nothing taller is left alone`() {
        val sharpness = VideoSharpness(patienceMs = 0L)
        assertFalse(sharpness.wantsBetter(0L, 360, 480, playing = true))
        assertFalse(sharpness.wantsBetter(9_000L, 360, 480, playing = true))
    }
}
