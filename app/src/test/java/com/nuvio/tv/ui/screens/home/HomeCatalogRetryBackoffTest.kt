package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeCatalogRetryBackoffTest {
    @Test fun `failed catalog retries back off and stop hammering`() {
        assertEquals(30_000L, failedCatalogRetryDelayMs(0))
        assertEquals(60_000L, failedCatalogRetryDelayMs(1))
        assertEquals(120_000L, failedCatalogRetryDelayMs(2))
        assertEquals(240_000L, failedCatalogRetryDelayMs(3))
        assertEquals(480_000L, failedCatalogRetryDelayMs(4))
        assertEquals(600_000L, failedCatalogRetryDelayMs(5))
        assertEquals(600_000L, failedCatalogRetryDelayMs(50))
    }
}
