package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackSpeedTest {
    @Test
    fun fineStepsStayOnTheGrid() {
        val range = PlaybackSpeedRange.Video
        var speed = 0.95f
        listOf(0.96f, 0.97f, 0.98f, 0.99f, 1f, 1.01f).forEach { expected ->
            speed = range.speedAt(range.tickFor(speed) + 1)
            assertEquals(expected, speed)
        }
        assertEquals(1f, range.speedAt(range.tickFor(speed) - 1))
    }

    @Test
    fun eachRangeClampsItsOwnEndpoints() {
        assertEquals(0.25f, PlaybackSpeedRange.Video.speedAt(Int.MIN_VALUE))
        assertEquals(0.20f, PlaybackSpeedRange.Music.speedAt(Int.MIN_VALUE))
        assertEquals(2f, PlaybackSpeedRange.Video.speedAt(Int.MAX_VALUE))
        assertEquals(2f, PlaybackSpeedRange.Music.speedAt(Int.MAX_VALUE))
        assertEquals(1f, PlaybackSpeedRange.Music.clamp(Float.NaN))
        assertEquals(0.83f, PlaybackSpeedRange.Music.clamp(0.83f))
    }

    @Test
    fun typedSpeedsAcceptDecimalCommaAndRespectEngineLimits() {
        assertEquals(0.83f, PlaybackSpeedRange.Music.parseInput("0,83"))
        assertEquals(1f, PlaybackSpeedRange.Music.parseInput("1"))
        assertEquals(0.20f, PlaybackSpeedRange.Music.parseInput("0.20"))
        assertNull(PlaybackSpeedRange.Video.parseInput("0.20"))
        assertNull(PlaybackSpeedRange.Music.parseInput("2.01"))
        assertNull(PlaybackSpeedRange.Music.parseInput("NaN"))
        assertNull(PlaybackSpeedRange.Music.parseInput("1,"))
    }

    @Test
    fun customValuesRoundTripAndDisplayAtMostTwoDecimals() {
        val range = PlaybackSpeedRange.Music
        assertEquals(0.85f, range.speedAt(range.tickFor(0.85f)))
        assertEquals("0.85x", formatPlaybackSpeedLabel(0.8500001f))
        assertEquals("1x", formatPlaybackSpeedLabel(1f))
        assertEquals("1.15x", formatPlaybackSpeedLabel(1.15f))
        assertEquals("0.9x", formatPlaybackSpeedLabel(0.90f))
        assertEquals("0.83x", formatPlaybackSpeedLabel(0.83f))
    }
}
