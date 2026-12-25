package com.nuvio.tv.livetv.data

import org.junit.Assert.*
import org.junit.Test

class PlaylistRetryPolicyTest {
    @Test fun retryWindowExpiresAndHandlesClockRollback() {
        val gaps = generateSequence(0, PlaylistRetryPolicy::nextMinutes).drop(1).take(6).toList()
        assertEquals(listOf(5, 10, 20, 40, 60, 60), gaps)
        assertFalse(PlaylistRetryPolicy.active(1000L, 5, 999L))
        assertFalse(PlaylistRetryPolicy.active(0L, 5, 100L))
        assertTrue(PlaylistRetryPolicy.active(1000L, 5, 300999L))
        assertFalse(PlaylistRetryPolicy.active(1000L, 5, 301000L))
    }

    @Test fun hostScanAvoidsDecodingPathsAndReusesConsecutiveHosts() {
        val previous = "tv.invalid"
        val raw = "https://user:pass@TV.INVALID:1234/"
        val link = object : CharSequence {
            override val length = raw.length + 200
            override fun get(index: Int) = raw[index]
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = error("decoded path")
            override fun toString(): String = error("decoded path")
        }
        assertSame(previous, ForkDns.providerHost(link, previous))
        assertEquals("[::1]", ForkDns.providerHost("http://[::1]:8080/live"))
        assertEquals("tv.invalid", ForkDns.providerHost("https://tv.invalid?test=1"))
        assertNull(ForkDns.providerHost("series-ref:local"))
    }
}
