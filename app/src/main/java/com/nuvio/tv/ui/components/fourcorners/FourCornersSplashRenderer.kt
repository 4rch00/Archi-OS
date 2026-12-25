package com.nuvio.tv.ui.components.fourcorners

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt

/** Draws one frame of the Archi OS start-up animation. See [FourCornersTimeline] for the timing. */
class FourCornersSplashRenderer(private val word: Bitmap) {
    private val flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    private val lightPaint = Paint(flags).apply { color = LIGHT }
    private val greyPaint = Paint(flags).apply { color = GREY }
    private val wordPaint = Paint(flags)
    private val ringPaint = Paint(flags).apply {
        color = GREY
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }
    private val wordRect = RectF()
    private val ringRect = RectF(-RING, -RING, RING, RING)

    // The two walls of the mark, on the 100 x 100 grid of docs/brand/archi-os-mark.svg.
    private val lightWall = Path().apply {
        moveTo(41f, 12f); lineTo(59f, 12f); lineTo(31f, 88f); lineTo(13f, 88f); close()
    }
    private val greyWall = Path().apply {
        moveTo(59f, 12f); lineTo(87f, 88f); lineTo(69f, 88f); lineTo(50f, 36.43f); close()
    }

    @Synchronized
    internal fun drawWindowBackground(canvas: Canvas, width: Int, height: Int, opaque: Boolean) {
        if (opaque) canvas.drawColor(BACKGROUND)
    }

    // Serialize the rare surface teardown / fallback overlap.
    @Suppress("UNUSED_PARAMETER")
    @Synchronized
    fun draw(
        canvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        timeSeconds: Float,
        drawBackdrop: Boolean = true,
        lighterTrails: Boolean = false,
        cacheBackdrop: Boolean = false,
        separateBackground: Boolean = false,
        separateRing: Boolean = false
    ) {
        val t = timeSeconds.coerceAtLeast(0f)
        if (drawBackdrop && !separateBackground) canvas.drawColor(BACKGROUND)
        canvas.save()
        fitDesign(canvas, widthPx, heightPx)

        val markWidth = 74f * SCALE
        val wordWidth = WORD_HEIGHT * word.width / word.height
        val total = markWidth + GAP + wordWidth
        val settledLeft = (FourCornersTimeline.DESIGN_WIDTH - total) / 2f
        val aloneLeft = (FourCornersTimeline.DESIGN_WIDTH - markWidth) / 2f
        val left = aloneLeft + (settledLeft - aloneLeft) * FourCornersTimeline.settle(t)

        canvas.save()
        canvas.translate(left - 13f * SCALE, FourCornersTimeline.DESIGN_HEIGHT / 2f - 50f * SCALE)
        canvas.scale(SCALE, SCALE)

        // The grey wall turns around its foot until its top rests against the light one.
        greyPaint.alpha = alpha(FourCornersTimeline.greyAlpha(t))
        if (greyPaint.alpha > 0) {
            canvas.save()
            canvas.rotate(-FourCornersTimeline.leanDegrees(t), 87f, 88f)
            canvas.drawPath(greyWall, greyPaint)
            canvas.restore()
        }
        lightPaint.alpha = alpha(FourCornersTimeline.lightAlpha(t))
        if (lightPaint.alpha > 0) {
            val offset = FourCornersTimeline.lightOffset(t)
            canvas.save()
            canvas.translate(28f * offset, -76f * offset)
            canvas.drawPath(lightWall, lightPaint)
            canvas.restore()
        }
        canvas.restore()

        wordPaint.alpha = alpha(FourCornersTimeline.wordAlpha(t))
        if (wordPaint.alpha > 0) {
            val x = left + markWidth + GAP
            val top = (FourCornersTimeline.DESIGN_HEIGHT - WORD_HEIGHT) / 2f
            wordRect.set(x, top, x + wordWidth, top + WORD_HEIGHT)
            canvas.drawBitmap(word, null, wordRect, wordPaint)
        }
        canvas.restore()
    }

    /** Only shown when the app is still loading after the animation; the caller turns the layer. */
    fun drawLoadingRing(canvas: Canvas, width: Int, height: Int) {
        canvas.save()
        fitDesign(canvas, width, height)
        canvas.translate(
            FourCornersTimeline.markCenterX(FourCornersTimeline.DURATION_SECONDS),
            FourCornersTimeline.markCenterY()
        )
        canvas.drawArc(ringRect, 0f, 270f, false, ringPaint)
        canvas.restore()
    }

    private fun alpha(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt()

    private fun fitDesign(canvas: Canvas, width: Int, height: Int) {
        val scale = min(width / FourCornersTimeline.DESIGN_WIDTH, height / FourCornersTimeline.DESIGN_HEIGHT)
        val safe = if (scale > 0f) scale else 1f
        canvas.translate(
            (width - FourCornersTimeline.DESIGN_WIDTH * safe) / 2f,
            (height - FourCornersTimeline.DESIGN_HEIGHT * safe) / 2f
        )
        canvas.scale(safe, safe)
    }

    private companion object {
        // The system's own splash uses the same black, so there is no flash between the two.
        const val BACKGROUND = 0xFF0D0D0D.toInt()
        const val LIGHT = 0xFFECECEA.toInt()
        const val GREY = 0xFF8C8C8A.toInt()
        const val SCALE = 2.5f
        const val GAP = 70f
        const val WORD_HEIGHT = 176f
        const val RING = 20f
    }
}
