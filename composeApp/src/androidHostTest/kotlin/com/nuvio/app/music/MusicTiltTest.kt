package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicTiltTest {
    @Test
    fun aReadingIsMeasuredAgainstHowThePhoneHasBeenHeld() {
        assertEquals(0f, MusicTilt.relative(0.4f, 0.4f), 0.0001f)
        assertEquals(0.5f, MusicTilt.relative(0.12f, 0f), 0.0001f)
        assertEquals(-0.5f, MusicTilt.relative(0.28f, 0.40f), 0.0001f)
    }

    @Test
    fun theMovementStopsAtTheFullTilt() {
        assertEquals(1f, MusicTilt.relative(1f, 0f), 0.0001f)
        assertEquals(-1f, MusicTilt.relative(-1f, 0f), 0.0001f)
    }
}
