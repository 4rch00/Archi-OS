package com.nuvio.tv.data.trakt

import org.junit.Assert.assertEquals
import org.junit.Test

class TraktRefreshPolicyTest {
    @Test
    fun `the progress ticker backs off after repeated failures`() {
        assertEquals(60_000L, traktTickerDelayMs(0))
        assertEquals(60_000L, traktTickerDelayMs(1))
        assertEquals(120_000L, traktTickerDelayMs(2))
        assertEquals(240_000L, traktTickerDelayMs(3))
        assertEquals(TRAKT_TICKER_MAX_BACKOFF_MS, traktTickerDelayMs(20))
    }
}
