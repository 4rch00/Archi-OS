package com.nuvio.tv.ui.components.fourcorners

import org.junit.Assert.assertEquals
import org.junit.Test

class IntroClockTest {
    @Test fun legacyAndConstrainedDevicesAvoidHardwareWindow() {
        assertEquals(true, softwareIntro(25, false))
        assertEquals(true, softwareIntro(28, true))
        assertEquals(false, softwareIntro(28, false))
        assertEquals(768 to 432, introBuffer(1920, 1080))
        assertEquals(768 to 432, introBuffer(1280, 720))
        assertEquals(640 to 360, introBuffer(640, 360))
    }

    @Test fun sustainedSlownessOnlyAffectsThisIntro() {
        val budget = IntroFrameBudget()
        budget.record(150_000_000L)
        budget.record(16_666_667L)
        assertEquals(false, budget.lighterTrails)
        repeat(2) { budget.record(60_000_000L) }
        assertEquals(true, budget.lighterTrails)
        assertEquals(false, IntroFrameBudget().lighterTrails)
    }

    @Test fun fullRevealAtTvRefreshRates() {
        for (fps in listOf(24, 30, 50, 60)) {
            val clock = IntroClock(0f)
            for (frame in 0..fps) {
                val actual = clock.advance(1L + frame * 1_000_000_000L / fps)
                assertEquals(frame.toFloat() / fps, actual, 0.0001f)
            }
            repeat(200) { clock.advance(2_000_000_000L + it * 50_000_000L) }
            assertEquals(FourCornersTimeline.DURATION_SECONDS, clock.seconds, 0f)
        }
    }

    @Test fun recreationAndLongGapsDoNotSkipTheReveal() {
        val clock = IntroClock(1.5f)
        assertEquals(1.5f, clock.advance(3_000_000_000L), 0f)
        assertEquals(1.6f, clock.advance(6_000_000_000L), 0.0001f)
    }
}
