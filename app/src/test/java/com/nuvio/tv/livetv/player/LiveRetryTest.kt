package com.nuvio.tv.livetv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRetryTest {
    @Test
    fun theWaitGrowsAndThenItOnlyLooksNowAndThen() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L), (1..6).map { LiveRetry.delayMs(it, 0.5) })
        assertEquals(60_000L, LiveRetry.delayMs(LiveRetry.QUICK_TRIES + 1, 0.5))
        assertTrue((1..40).all { LiveRetry.delayMs(it) in 800L..72_000L })
    }
}
