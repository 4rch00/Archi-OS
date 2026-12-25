package com.nuvio.tv.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSyncPlanTest {
    private fun step(picture: Long, song: Long, playing: Boolean = true, speed: Float = 1f, duration: Long = 200_000L) =
        VideoSyncPlan.step(picture, song, duration, playing, speed, seekLatencyMs = 800.0)

    @Test
    fun `a picture in step plays at the song's speed`() {
        assertEquals(VideoSyncStep.Rate(1f), step(10_020L, 10_000L))
        assertEquals(VideoSyncStep.Rate(1.25f), step(10_000L, 10_000L, speed = 1.25f))
    }

    @Test
    fun `a small gap closes by speed alone`() {
        assertTrue((step(10_500L, 10_000L) as VideoSyncStep.Rate).rate < 1f)
        assertTrue((step(9_500L, 10_000L) as VideoSyncStep.Rate).rate > 1f)
        assertEquals(1.12f, (step(8_900L, 10_000L) as VideoSyncStep.Rate).rate, 0.001f)
        assertEquals(VideoSyncStep.Rate(1f), step(9_500L, 10_000L, playing = false))
    }

    @Test
    fun `a large gap is a seek aimed ahead of a playing song`() {
        assertEquals(VideoSyncStep.Seek(60_800L), step(10_000L, 60_000L))
        assertEquals(VideoSyncStep.Seek(60_000L), step(10_000L, 60_000L, playing = false))
        assertEquals(VideoSyncStep.Seek(199_999L), step(10_000L, 199_900L))
    }

    @Test
    fun `past either end of the video the picture is left alone`() {
        assertEquals(VideoSyncStep.Rate(1f), step(10_000L, 230_000L))
        assertEquals(VideoSyncStep.Rate(1f), step(10_000L, -5_000L))
        assertEquals(VideoSyncStep.Rate(1f), step(10_000L, 60_000L, duration = -1L))
    }
}
