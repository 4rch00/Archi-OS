package com.nuvio.tv.ui.components.fourcorners

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class FourCornersTimelineTest {
    @Test
    fun `smoothstep clamps outside range and matches source curve`() {
        assertEquals(0f, FourCornersTimeline.smooth(1f, 2f, 0.5f), 0f)
        assertEquals(0f, FourCornersTimeline.smooth(1f, 2f, 1f), 0f)
        assertEquals(0.5f, FourCornersTimeline.smooth(1f, 2f, 1.5f), 1e-6f)
        assertEquals(1f, FourCornersTimeline.smooth(1f, 2f, 2f), 0f)
        assertEquals(1f, FourCornersTimeline.smooth(1f, 2f, 9f), 0f)
    }

    @Test
    fun `glyphs start offscreen at four corners and fly inward`() {
        val t0 = listOf(0, 1, 2, 3).map { FourCornersTimeline.flight(it, 0f) }
        assertTrue(t0[0].x < 0f && t0[0].y < 0f) // top-left
        assertTrue(t0[1].x > 1920f && t0[1].y < 0f) // top-right
        assertTrue(t0[2].x > 1920f && t0[2].y > 1080f) // bottom-right (music n=2)
        assertTrue(t0[3].x < 0f && t0[3].y > 1080f) // bottom-left (play tile n=3)

        val at81 = listOf(0, 1, 2, 3).associateWith { FourCornersTimeline.flight(it, 0.81f) }
        // flight and point are continuous at the 0.81s handoff.
        listOf(0, 1, 2, 3).forEach { n ->
            val p = FourCornersTimeline.point(n, 0.81f)
            assertEquals(at81.getValue(n).x, p.x, 0.05f)
            assertEquals(at81.getValue(n).y, p.y, 0.05f)
        }
        // Radius shrinks from 433/290 toward the 124 aperture during 0.81..1.88s.
        val orbitMid = FourCornersTimeline.point(0, 1.55f)
        val dx = orbitMid.x - 960f
        val dy = orbitMid.y - 540f
        assertTrue(hypot(dx.toDouble(), dy.toDouble()) < 433.0)
        val orbitEnd = FourCornersTimeline.point(0, 1.9f)
        assertEquals(124f, hypot((orbitEnd.x - 960f).toDouble(), (orbitEnd.y - 540f).toDouble()).toFloat(), 0.2f)
    }

    @Test
    fun `glyph scale shrinks between 1_05 and 1_56 seconds`() {
        assertEquals(1f, FourCornersTimeline.glyphScale(0f), 0f)
        assertEquals(1f, FourCornersTimeline.glyphScale(1.05f), 0f)
        assertEquals(0.5f, FourCornersTimeline.glyphScale(1.305f), 1e-4f)
        assertEquals(0f, FourCornersTimeline.glyphScale(1.56f), 0f)
        assertEquals(0f, FourCornersTimeline.glyphScale(2f), 0f)
    }

    @Test
    fun `mark settles left while aperture resolves and play triangle appears`() {
        assertEquals(960f, FourCornersTimeline.markCenterX(1.5f), 0.01f)
        assertEquals(551f, FourCornersTimeline.markCenterX(3f), 0.01f)
        assertEquals(0f, FourCornersTimeline.markAlpha(1.47f), 0f)
        assertEquals(1f, FourCornersTimeline.markAlpha(1.88f), 0f)
        assertEquals(64f, FourCornersTimeline.markSplit(1.42f), 0f)
        assertEquals(0f, FourCornersTimeline.markSplit(1.93f), 0f)
        assertEquals(0f, FourCornersTimeline.markPlay(1.72f), 0f)
        assertEquals(1f, FourCornersTimeline.smooth(1.72f, 2.02f, 2.02f), 1e-6f)
        assertTrue(FourCornersTimeline.markPlay(2.02f) > 1f)
        assertTrue(FourCornersTimeline.markPlay(2.0f) > 0.9f)
        assertEquals(0f, FourCornersTimeline.markRotation(2.05f), 0f)
    }

    @Test
    fun `wordmark trace stagger and fill windows match source timings`() {
        assertEquals(2.035f, FourCornersTimeline.wordmarkTraceStart(0), 1e-6f)
        assertEquals(2.035f + 5 * 0.056f, FourCornersTimeline.wordmarkTraceStart(5), 1e-6f)
        assertEquals(0f, FourCornersTimeline.wordmarkTraceProgress(0, 2.035f), 0f)
        assertEquals(1f, FourCornersTimeline.wordmarkTraceProgress(0, 2.455f), 1e-6f)
        assertEquals(0f, FourCornersTimeline.wordmarkTraceProgress(5, 2.0f), 0f)
        assertTrue(FourCornersTimeline.wordmarkTraceProgress(5, 2.6f) > 0f)
        assertTrue(FourCornersTimeline.wordmarkTraceProgress(5, 2.7f) < 1f)

        assertEquals(0f, FourCornersTimeline.wordmarkFill(0, 2.71f), 0f)
        assertEquals(1f, FourCornersTimeline.wordmarkFill(0, 3.015f), 1e-6f)
        assertEquals(0f, FourCornersTimeline.wordmarkFill(5, 2.92f), 0f)
        assertTrue(FourCornersTimeline.wordmarkFill(5, 3.1f) in 0.1f..0.9f)
        assertEquals(1f, FourCornersTimeline.wordmarkFill(5, 3.015f + 5 * 0.042f), 1e-6f)
    }

    @Test
    fun `tagline fades and lifts between 3_02 and 3_51 and motion never loops`() {
        assertEquals(0f, FourCornersTimeline.taglineAlpha(3.02f), 0f)
        assertTrue(FourCornersTimeline.taglineAlpha(3.25f) in 0.1f..0.9f)
        assertEquals(1f, FourCornersTimeline.taglineAlpha(3.51f), 1e-6f)
        assertEquals(1f, FourCornersTimeline.taglineAlpha(4f), 1e-6f)
        assertEquals(1f, FourCornersTimeline.taglineAlpha(40f), 1e-6f)
        // The timeline is non-repeating: once the hold frame is reached, later frames clamp.
        val finalA = FourCornersTimeline.settle(4f)
        val finalB = FourCornersTimeline.settle(400f)
        assertEquals(finalA, finalB, 0f)
        assertFalse(FourCornersTimeline.wordmarkFill(0, 3.5f) < 1f)
    }
}
