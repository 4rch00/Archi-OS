package com.nuvio.app.music

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MusicVideoLetterboxTest {
    private val size = VideoFrameSamplePx

    private fun gray(level: Int): Int = (0xFF shl 24) or (level shl 16) or (level shl 8) or level

    // a square frame: black where the margins say, [picture] level everywhere else
    private fun frame(top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0, picture: Int = 128): IntArray {
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val black = y < top || y >= size - bottom || x < left || x >= size - right
                pixels[y * size + x] = gray(if (black) 0 else picture)
            }
        }
        return pixels
    }

    private fun read(pixels: IntArray) = VideoBarDetector.analyze(pixels, size, size)

    private fun insetOf(axis: VideoAxisReading): Float = (axis as? VideoAxisReading.Inset)?.inset ?: -1f

    private fun assertNear(expected: Float, actual: Float, tolerance: Float = 0.01f) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= tolerance)
    }

    private fun inset(value: Float) = VideoAxisReading.Inset(value)

    @Test
    fun letterboxBarsAreDetectedOnTopAndBottomOnly() {
        val reading = read(frame(top = 12, bottom = 12))
        // twelve bar lines plus the one extra line the crop takes
        assertNear(13f / size, insetOf(reading.vertical))
        assertEquals(0f, insetOf(reading.horizontal), 0f)
    }

    @Test
    fun pillarboxBarsAreDetectedOnLeftAndRightOnly() {
        val reading = read(frame(left = 10, right = 10))
        assertNear(11f / size, insetOf(reading.horizontal))
        assertEquals(0f, insetOf(reading.vertical), 0f)
    }

    @Test
    fun fullPictureHasNoBars() {
        val reading = read(frame())
        assertEquals(0f, insetOf(reading.vertical), 0f)
        assertEquals(0f, insetOf(reading.horizontal), 0f)
    }

    @Test
    fun darkFrameIsUnknownNotBars() {
        val reading = read(frame(picture = 0))
        assertTrue(reading.vertical is VideoAxisReading.Unknown)
        assertTrue(reading.horizontal is VideoAxisReading.Unknown)
    }

    @Test
    fun asymmetricBarsAreUnknown() {
        val reading = read(frame(top = 20, bottom = 2))
        assertTrue(reading.vertical is VideoAxisReading.Unknown)
    }

    @Test
    fun aSingleOddFrameDoesNotMoveTheCrop() {
        val stabilizer = VideoBarStabilizer()
        repeat(3) { i -> stabilizer.offer(inset(0.18f), i * 100L) }
        assertNear(0.18f, stabilizer.inset, 0.001f)

        // one scene with a much taller bar, then the usual bars again
        assertFalse(stabilizer.offer(inset(0.30f), 1_000L))
        assertFalse(stabilizer.offer(inset(0.18f), 1_100L))
        assertNear(0.18f, stabilizer.inset, 0.001f)
    }

    @Test
    fun barsMustAgreeOverSeveralSamplesBeforeTheZoomMoves() {
        val stabilizer = VideoBarStabilizer()
        assertFalse(stabilizer.offer(inset(0.18f), 0L))
        assertFalse(stabilizer.offer(inset(0.30f), 100L))
        assertFalse(stabilizer.offer(inset(0.18f), 200L))
        assertEquals(0f, stabilizer.inset, 0f)

        assertFalse(stabilizer.offer(inset(0.18f), 300L))
        assertTrue(stabilizer.offer(inset(0.18f), 400L))
        assertNear(0.18f, stabilizer.inset, 0.001f)
    }

    @Test
    fun zoomBacksOutOnceTheBarsAreGone() {
        val stabilizer = VideoBarStabilizer()
        repeat(3) { i -> stabilizer.offer(inset(0.18f), i * 100L) }
        assertNear(0.18f, stabilizer.inset, 0.001f)

        assertFalse(stabilizer.offer(inset(0f), 300L))
        assertTrue(stabilizer.offer(inset(0f), 400L))
        assertEquals(0f, stabilizer.inset, 0f)
    }

    @Test
    fun unknownReadingsAreSkipped() {
        val stabilizer = VideoBarStabilizer()
        repeat(2) { i -> stabilizer.offer(inset(0.18f), i * 100L) }
        assertFalse(stabilizer.offer(VideoAxisReading.Unknown, 200L))
        assertTrue(stabilizer.offer(inset(0.18f), 300L))
        assertNear(0.18f, stabilizer.inset, 0.001f)
    }

    @Test
    fun wideVideoFillsALandscapeViewWithoutLoss() {
        val fit = videoCropFit(
            viewWidth = 2400f,
            viewHeight = 1080f,
            videoAspect = 16f / 9f,
            insetX = 0f,
            insetY = 0f,
            maxLoss = VideoFillMaxLoss,
        )
        assertTrue(fit.fillsScreen)
        assertNear(1f, fit.scaleX)
        assertNear(1.25f, fit.scaleY)
        assertNear(-0.125f, fit.translateYFraction)
        assertNear(0f, fit.translateXFraction)
    }

    @Test
    fun uprightVideoIsNotCutByMoreThanTheFillCap() {
        val fit = videoCropFit(
            viewWidth = 1080f,
            viewHeight = 2400f,
            videoAspect = 4f / 3f,
            insetX = 0f,
            insetY = 0f,
            maxLoss = VideoFillMaxLoss,
        )
        assertFalse(fit.fillsScreen)
        // the share of the picture still on screen across the width is the cap's 70 per cent
        assertNear(1f - VideoFillMaxLoss, 1f / fit.scaleX)
    }

    @Test
    fun wholeModeShowsTheWholePicture() {
        val fit = videoCropFit(
            viewWidth = 2400f,
            viewHeight = 1080f,
            videoAspect = 16f / 9f,
            insetX = 0f,
            insetY = 0f,
            maxLoss = 0f,
        )
        assertFalse(fit.fillsScreen)
        assertNear(0.8f, fit.scaleX)
        assertNear(1f, fit.scaleY)
        assertNear(0.1f, fit.translateXFraction)
        assertNear(0f, fit.translateYFraction)
    }

    @Test
    fun barInsetsAreCroppedOutOfTheFit() {
        // no cap, so the picture fills the square view; the bars cut from top and bottom grow the frame by 1 / 0.6
        val fit = videoCropFit(
            viewWidth = 1000f,
            viewHeight = 1000f,
            videoAspect = 1f,
            insetX = 0f,
            insetY = 0.2f,
            maxLoss = 1f,
        )
        assertNear(1f / 0.6f, fit.scaleY, 0.01f)
        assertNear(1f / 0.6f, fit.scaleX, 0.01f)
        assertNear(-0.5f * (1f / 0.6f - 1f), fit.translateXFraction, 0.01f)
        assertNear(-0.5f * (1f / 0.6f - 1f), fit.translateYFraction, 0.01f)
    }

    @Test
    fun edgeStripsReadEachSideOfThePicture() {
        val pixels = IntArray(size * size) { 0xFF00FF00.toInt() }
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (x < 8) pixels[y * size + x] = 0xFFFF0000.toInt()
                if (x >= size - 8) pixels[y * size + x] = 0xFF0000FF.toInt()
            }
        }
        val edges = videoEdgeStrips(pixels, size, insetX = 0f, insetY = 0f)
        assertNear(1f, edges.left.red)
        assertNear(0f, edges.left.blue)
        assertNear(1f, edges.right.blue)
        assertNear(0f, edges.right.red)
    }

    @Test
    fun calmToneClampsLightnessIntoTheDarkRange() {
        assertNear(0.16f, calmEdgeTone(Color.White, 0.16f).red)
        assertNear(0.06f, calmEdgeTone(Color.Black, 0.16f).red)
    }

    @Test
    fun calmToneKeepsTheHueOfAColour() {
        val calm = calmEdgeTone(Color.Red, 0.16f)
        assertTrue(calm.red > calm.green + 0.1f)
        assertNear(calm.green, calm.blue, 0.001f)
    }
}
