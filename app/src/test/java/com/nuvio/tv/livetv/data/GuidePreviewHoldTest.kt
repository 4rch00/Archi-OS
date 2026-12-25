package com.nuvio.tv.livetv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidePreviewHoldTest {
    private val hold = GuidePreviewHold(maxHoldMs = 1_000)

    @Test fun `a playing preview holds the guide when one is already shown`() {
        assertTrue(hold.holds(playing = true, guideShown = true, nowMs = 0))
        assertFalse(hold.holds(playing = false, guideShown = true, nowMs = 10))
    }

    @Test fun `the first guide is never held`() {
        assertFalse(hold.holds(playing = true, guideShown = false, nowMs = 0))
    }

    @Test fun `changing channel does not restart the hold`() {
        assertTrue(hold.holds(playing = true, guideShown = true, nowMs = 0))
        hold.holds(playing = false, guideShown = true, nowMs = 500)
        assertTrue(hold.holds(playing = true, guideShown = true, nowMs = 999))
        assertFalse(hold.holds(playing = true, guideShown = true, nowMs = 1_000))
    }

    @Test fun `a finished guide gives the next update a full hold`() {
        hold.holds(playing = true, guideShown = true, nowMs = 0)
        assertFalse(hold.holds(playing = true, guideShown = true, nowMs = 5_000))
        hold.finished()
        assertTrue(hold.holds(playing = true, guideShown = true, nowMs = 5_001))
    }
}
