package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvMemoryPolicyTest {
    @Test fun deferredGuideRetriesNeedHeadroomOnlyOnLargeSmallHeapSetups() {
        val mb = 1L shl 20
        assertTrue(LiveTvMemoryPolicy.deferGuideRetry(328 * mb, 384 * mb, 152_957))
        assertTrue(LiveTvMemoryPolicy.deferGuideRetry(288 * mb, 384 * mb, 50_000))
        assertFalse(LiveTvMemoryPolicy.deferGuideRetry(267 * mb, 384 * mb, 152_957))
        assertFalse(LiveTvMemoryPolicy.deferGuideRetry(328 * mb, 384 * mb, 49_999))
        assertFalse(LiveTvMemoryPolicy.deferGuideRetry(450 * mb, 512 * mb, 152_957))
    }

    @Test fun `normal heap keeps the full guide and image cache budgets`() {
        val limits = LiveTvMemoryPolicy.limits(512, 197_281)
        assertFalse(limits.lowHeap)
        assertFalse(limits.constrained)
        assertEquals(400, limits.guideRangeChannels)
        assertEquals(80_000, limits.guideRangePrograms)
        assertEquals(Int.MAX_VALUE, limits.backgroundGuideChannels)
        assertNull(limits.imageCachePercent)
    }

    @Test fun `low heap with a small playlist only uses the low-heap guide budget`() {
        val limits = LiveTvMemoryPolicy.limits(384, 12_000)
        assertTrue(limits.lowHeap)
        assertFalse(limits.largePlaylist)
        assertFalse(limits.constrained)
        assertEquals(64, limits.guideRangeChannels)
        assertEquals(6_000, limits.guideRangePrograms)
        assertEquals(Int.MAX_VALUE, limits.backgroundGuideChannels)
        assertEquals(0.10, limits.imageCachePercent!!, 0.0001)
    }

    @Test fun `low heap with a large playlist caps guide work and image cache`() {
        val limits = LiveTvMemoryPolicy.limits(384, LiveTvMemoryPolicy.LARGE_PLAYLIST_CHANNELS)
        assertTrue(limits.lowHeap)
        assertTrue(limits.largePlaylist)
        assertTrue(limits.constrained)
        assertEquals(64, limits.guidePrefetchChannels)
        assertEquals(64, limits.guideRangeChannels)
        assertEquals(6_000, limits.guideRangePrograms)
        assertEquals(1_024, limits.backgroundGuideChannels)
        assertEquals(0.10, limits.imageCachePercent!!, 0.0001)
    }

    @Test fun `large playlist on a big heap keeps normal budgets`() {
        val limits = LiveTvMemoryPolicy.limits(1024, 197_281)
        assertFalse(limits.lowHeap)
        assertTrue(limits.largePlaylist)
        assertFalse(limits.constrained)
        assertEquals(400, limits.guideRangeChannels)
        assertEquals(Int.MAX_VALUE, limits.backgroundGuideChannels)
    }

    @Test fun `threshold boundaries 511 and 512 MB with large playlist`() {
        val at511 = LiveTvMemoryPolicy.limits(511, 50_000)
        assertTrue(at511.lowHeap)
        assertTrue(at511.largePlaylist)
        assertTrue(at511.constrained)
        assertEquals(1_024, at511.backgroundGuideChannels)
        assertEquals(64, at511.guideRangeChannels)
        assertEquals(6_000, at511.guideRangePrograms)

        val at512 = LiveTvMemoryPolicy.limits(512, 50_000)
        assertFalse(at512.lowHeap)
        assertFalse(at512.constrained)
        assertEquals(400, at512.guideRangeChannels)
        assertEquals(Int.MAX_VALUE, at512.backgroundGuideChannels)
    }

    @Test fun `threshold boundaries 49,999 and 50,000 channels`() {
        val below = LiveTvMemoryPolicy.limits(511, 49_999)
        assertTrue(below.lowHeap)
        assertFalse(below.largePlaylist)
        assertFalse(below.constrained)
        assertEquals(Int.MAX_VALUE, below.backgroundGuideChannels)
        assertEquals(64, below.guideRangeChannels)

        val at = LiveTvMemoryPolicy.limits(511, 50_000)
        assertTrue(at.largePlaylist)
        assertTrue(at.constrained)
        assertEquals(1_024, at.backgroundGuideChannels)
        assertEquals(64, at.guideRangeChannels)
    }

    @Test fun `non positive or missing heap budget does not activate low-heap mode`() {
        for (mb in listOf(0L, -1L)) {
            val limits = LiveTvMemoryPolicy.limits(mb, 197_281)
            assertFalse("heap=$mb", limits.lowHeap)
            assertFalse(limits.constrained)
            assertEquals(Int.MAX_VALUE, limits.backgroundGuideChannels)
            assertNull(limits.imageCachePercent)
        }
    }
}
