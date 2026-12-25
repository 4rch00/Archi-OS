package com.nuvio.tv.ui.components.fourcorners

import android.graphics.Bitmap
import android.graphics.Canvas
import com.nuvio.tv.domain.model.AppIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FourCornersSplashRendererTest {
    @Test fun loadingRingKeepsTheFinalPoseAndOnlyMovesTheBlades() {
        val palette = FourCornersPalettes.forOption(AppIconOption.ORIGINAL)
        val renderer = FourCornersSplashRenderer(palette,
            prepareFourCornersWordmark(RuntimeEnvironment.getApplication(), palette))
        val t = FourCornersTimeline.DURATION_SECONDS
        val expected = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(expected), 1920, 1080, t)
        val actual = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(actual)
        renderer.draw(canvas, 1920, 1080, t, separateRing = true)
        renderer.drawLoadingRing(canvas, 1920, 1080)
        assertTrue(expected.sameAs(actual))
        renderer.draw(canvas, 1920, 1080, t, separateRing = true)
        canvas.rotate(90f, FourCornersTimeline.markCenterX(t), FourCornersTimeline.markCenterY())
        renderer.drawLoadingRing(canvas, 1920, 1080)
        assertTrue(expected.getPixel(551, 420) != actual.getPixel(551, 420))
        for (x in 480..620) for (y in 495..585) {
            assertEquals(expected.getPixel(x, y), actual.getPixel(x, y))
        }
        assertEquals(expected.getPixel(900, 510), actual.getPixel(900, 510))
    }

    @Test fun cachedMotionPreservesTheFinalPose() {
        val palette = FourCornersPalettes.forOption(AppIconOption.ORIGINAL)
        val renderer = FourCornersSplashRenderer(palette,
            prepareFourCornersWordmark(RuntimeEnvironment.getApplication(), palette))
        val actual = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val expected = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(actual)
        for (t in listOf(0.5f, 2.15f, 2.6f, 3.1f, FourCornersTimeline.FINAL_POSE_SECONDS)) {
            renderer.draw(canvas, 480, 270, t, lighterTrails = true, cacheBackdrop = true)
        }
        renderer.draw(Canvas(expected), 480, 270, FourCornersTimeline.DURATION_SECONDS)
        assertTrue(expected.sameAs(actual))
    }

    @Test fun softwareCacheMatchesUncachedFramesAcrossSlideAndRestart() {
        val palette = FourCornersPalettes.forOption(AppIconOption.ORIGINAL)
        val renderer = FourCornersSplashRenderer(palette,
            prepareFourCornersWordmark(RuntimeEnvironment.getApplication(), palette))
        val actual = Bitmap.createBitmap(768, 432, Bitmap.Config.ARGB_8888)
        val expected = Bitmap.createBitmap(768, 432, Bitmap.Config.ARGB_8888)
        for (t in listOf(1.2f, 2.5f, 2.85f, 3.1f, 3.35f, 3.51f, 0.5f)) {
            renderer.draw(Canvas(actual), 768, 432, t, cacheBackdrop = true)
            renderer.draw(Canvas(expected), 768, 432, t)
            assertTrue("cached frame at $t", expected.sameAs(actual))
        }
    }

    @Test fun nativeWindowLayersMatchTheOriginalArtwork() {
        val palette = FourCornersPalettes.forOption(AppIconOption.ROSE_GOLD)
        val renderer = FourCornersSplashRenderer(palette,
            prepareFourCornersWordmark(RuntimeEnvironment.getApplication(), palette))
        val actual = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val expected = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        for (t in listOf(0.45f, 1.3f, 2.6f, 3.2f, 4f)) {
            val canvas = Canvas(actual)
            renderer.drawWindowBackground(canvas, 1920, 1080, true)
            renderer.draw(canvas, 1920, 1080, t, separateBackground = true)
            renderer.draw(Canvas(expected), 1920, 1080, t)
            assertTrue("window frame at $t", expected.sameAs(actual))
        }
    }

    private val previewTimes = listOf(0.75f, 1.55f, 2.05f, 2.73f, 3.70f)

    @Test
    fun `all six palettes render their tinted wordmark and final hold frame`() {
        val context = RuntimeEnvironment.getApplication()
        val previewDir = System.getenv("NUVIO_FOURCORNERS_PREVIEW_DIR")?.takeIf { it.isNotBlank() }
        AppIconOption.entries.forEach { option ->
            val palette = FourCornersPalettes.forOption(option)
            val wordmark = prepareFourCornersWordmark(context, palette)
            assertNotNull("wordmark bitmap for ${option.key}", wordmark)
            assertEquals(870, wordmark!!.width)
            assertEquals(234, wordmark.height)
            val renderer = FourCornersSplashRenderer(palette, wordmark)

            if (previewDir != null) {
                val dir = File(previewDir).apply { mkdirs() }
                val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                previewTimes.forEach { t ->
                    bitmap.eraseColor(0)
                    renderer.draw(canvas, 1920, 1080, t)
                    FileOutputStream(File(dir, "${option.key}-${"%.2f".format(t)}.png")).use { out ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                    }
                }
            } else {
                val bitmap = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                renderer.draw(canvas, 480, 270, 3.70f)
                assertEquals(palette.background.opaqueArgb(), bitmap.getPixel(0, 0))
                // Holding after 4 seconds must be identical to the 4-second frame.
                val held = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
                renderer.draw(Canvas(held), 480, 270, 40f, drawBackdrop = true)
                assertTrue(bitmap.sameAs(held))
            }
        }
    }

    @Test
    fun `tinted capsule changes with palette while original wordmark stays untouched`() {
        val context = RuntimeEnvironment.getApplication()
        val original = prepareFourCornersWordmark(context, FourCornersPalettes.forOption(AppIconOption.ORIGINAL))!!
        val emerald = prepareFourCornersWordmark(context, FourCornersPalettes.forOption(AppIconOption.EMERALD))!!
        // White lettering left of the capsule is identical.
        for (x in 0 until 500 step 25) {
            assertEquals(original.getPixel(x, 80), emerald.getPixel(x, 80))
        }
        // Capsule area is recolored for non-Original palettes.
        var changed = 0
        for (x in 520 until 860 step 10) {
            if (original.getPixel(x, 80) != emerald.getPixel(x, 80)) changed++
        }
        assertTrue("expected tinted capsule pixels, changed=$changed", changed > 10)
    }
}
