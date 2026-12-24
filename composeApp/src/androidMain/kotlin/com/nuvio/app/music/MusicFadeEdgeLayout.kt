package com.nuvio.app.music

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.widget.FrameLayout

/**
 * Holds a view and dissolves its top and bottom edges into whatever is behind it. A video's picture is drawn on a
 * surface of its own, which Compose can't mask, so the mask is applied here, to everything this layout draws. The
 * fade is eased, so it has no visible start or end.
 */
internal class MusicFadeEdgeLayout(context: Context) : FrameLayout(context) {
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var topFade = 0f
    private var bottomFade = 0f
    private var topShader: Shader? = null
    private var bottomShader: Shader? = null

    init {
        // the layout draws nothing itself, but it has to be drawn for its children to be masked
        setWillNotDraw(false)
    }

    /** How far down from the top, and up from the bottom, the picture dissolves, in pixels. */
    fun setFades(topPx: Float, bottomPx: Float) {
        if (topPx == topFade && bottomPx == bottomFade) return
        topFade = topPx
        bottomFade = bottomPx
        rebuild()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val h = height.toFloat()
        topShader = if (topFade > 0f && h > 0f) eased(0f, minOf(topFade, h / 2f), fromTransparent = true) else null
        bottomShader = if (bottomFade > 0f && h > 0f) eased(h - minOf(bottomFade, h / 2f), h, fromTransparent = false) else null
    }

    private fun eased(startY: Float, endY: Float, fromTransparent: Boolean): Shader {
        val steps = 12
        val colors = IntArray(steps + 1)
        val positions = FloatArray(steps + 1)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val eased = t * t * (3f - 2f * t)
            val alpha = if (fromTransparent) eased else 1f - eased
            colors[i] = (alpha * 255f).toInt().coerceIn(0, 255) shl 24
            positions[i] = t
        }
        return LinearGradient(0f, startY, 0f, endY, colors, positions, Shader.TileMode.CLAMP)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val top = topShader
        val bottom = bottomShader
        if (top == null && bottom == null) {
            super.dispatchDraw(canvas)
            return
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val saved = canvas.saveLayer(0f, 0f, w, h, null)
        super.dispatchDraw(canvas)
        if (top != null) {
            maskPaint.shader = top
            canvas.drawRect(0f, 0f, w, minOf(topFade, h / 2f), maskPaint)
        }
        if (bottom != null) {
            maskPaint.shader = bottom
            canvas.drawRect(0f, h - minOf(bottomFade, h / 2f), w, h, maskPaint)
        }
        canvas.restoreToCount(saved)
    }
}
