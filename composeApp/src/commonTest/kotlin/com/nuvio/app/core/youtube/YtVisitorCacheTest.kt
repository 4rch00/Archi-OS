package com.nuvio.app.core.youtube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class YtVisitorCacheTest {
    private val dayMs = 24L * 60 * 60 * 1000

    @Test
    fun `encoded visitor entry round-trips while within the 30 day ttl`() {
        val fetchedAt = 1_700_000_000_000L
        val raw = YtPlayerClient.encodeVisitorEntry("CgVisitorValue123", fetchedAt)

        assertEquals("CgVisitorValue123", YtPlayerClient.decodeVisitorEntryValue(raw, fetchedAt))
        assertEquals("CgVisitorValue123", YtPlayerClient.decodeVisitorEntryValue(raw, fetchedAt + 29 * dayMs))
        assertEquals("CgVisitorValue123", YtPlayerClient.decodeVisitorEntryValue(raw, fetchedAt + 30 * dayMs - 1))
    }

    @Test
    fun `visitor entries expire after 30 days and malformed entries are ignored`() {
        val fetchedAt = 1_700_000_000_000L
        val raw = YtPlayerClient.encodeVisitorEntry("CgVisitorValue123", fetchedAt)

        assertNull(YtPlayerClient.decodeVisitorEntryValue(raw, fetchedAt + 30 * dayMs))
        assertNull(YtPlayerClient.decodeVisitorEntryValue(null, fetchedAt))
        assertNull(YtPlayerClient.decodeVisitorEntryValue("", fetchedAt))
        assertNull(YtPlayerClient.decodeVisitorEntryValue("no-timestamp", fetchedAt))
        assertNull(YtPlayerClient.decodeVisitorEntryValue("visitor|not-a-number", fetchedAt))
        assertNull(YtPlayerClient.decodeVisitorEntryValue("|123", fetchedAt))
        assertNull(YtPlayerClient.decodeVisitorEntryValue("   |123", fetchedAt))
    }

    @Test
    fun `a visitor with a pipe in its value keeps the trailing timestamp`() {
        val fetchedAt = 1_700_000_000_000L
        val raw = YtPlayerClient.encodeVisitorEntry("visitor|part", fetchedAt)

        assertEquals("visitor|part", YtPlayerClient.decodeVisitorEntryValue(raw, fetchedAt))
    }
}
