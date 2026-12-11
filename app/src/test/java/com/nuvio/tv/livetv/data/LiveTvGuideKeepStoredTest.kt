package com.nuvio.tv.livetv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A guide file whose listings have not arrived yet must never replace the guide already stored:
 * that is what left a provider's guide empty, and re-reading the same incomplete file kept it
 * empty. The guard only fires on a collapse of a big-enough guide, counts downloads of the
 * same-shaped file, and accepts a guide that really did shrink on the third such download.
 */
class LiveTvGuideKeepStoredTest {

    private fun collapsed(before: Int, after: Int, seen: Int = 1) =
        LiveTvRepository.guideReadCollapsed(before, after, seen)

    @Test
    fun `a guide read that loses almost everything is refused while downloads are fresh`() {
        // The report this was written for: 2303 guide channels, 28 with listings kept, 29 matched,
        // against a guide that had been feeding far more channels before.
        assertTrue(collapsed(before = 1188, after = 29, seen = 1))
        assertTrue(collapsed(before = 1188, after = 29, seen = 2))
        assertTrue(collapsed(before = 500, after = 2, seen = 1))
        assertTrue(collapsed(before = 120, after = 1, seen = 2))
    }

    @Test
    fun `a guide that really shrank is accepted on the third download in a row`() {
        assertFalse(collapsed(before = 1188, after = 29, seen = 3))
        assertFalse(collapsed(before = 1188, after = 29, seen = 4))
        assertFalse(collapsed(before = 50, after = 24, seen = 3))
    }

    @Test
    fun `a file that is still filling in, but has passed half, is stored`() {
        // Not a collapse: the file is filling in but most of it has arrived, so taking the newer
        // read is better than freezing on the old one forever.
        assertFalse(collapsed(before = 100, after = 50))
        assertFalse(collapsed(before = 100, after = 51))
    }

    @Test
    fun `normal changes are stored`() {
        // More channels, no change, and the small movements any real update makes.
        assertFalse(collapsed(before = 100, after = 140))
        assertFalse(collapsed(before = 100, after = 100))
        assertFalse(collapsed(before = 100, after = 90))
        assertFalse(collapsed(before = 4914, after = 4900))
    }

    @Test
    fun `a guide with almost no matches cannot freeze updates`() {
        // Below the 50-channel floor the guard never fires: a playlist that never had much of a
        // guide must still be able to take a new one, and a guide being removed takes its
        // channels away rather than being kept.
        assertFalse(collapsed(before = 0, after = 0))
        assertFalse(collapsed(before = 1, after = 0))
        assertFalse(collapsed(before = 49, after = 0))
        assertFalse(collapsed(before = 0, after = 5))
        assertTrue(collapsed(before = 50, after = 24))
    }

    @Test
    fun `the first guide ever matched is always stored`() {
        assertFalse(collapsed(before = 0, after = 900))
    }
}
