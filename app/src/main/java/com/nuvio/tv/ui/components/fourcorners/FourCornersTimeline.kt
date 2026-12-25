package com.nuvio.tv.ui.components.fourcorners

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class FourCornersPoint(val x: Float, val y: Float)

/**
 * Timeline and path geometry ported from corners-all.cjs / themes.js.
 * The T=0..4s clock is monotonic; all easing uses the source smoothstep helper.
 */
object FourCornersTimeline {
    const val DURATION_SECONDS = 4f
    const val DESIGN_WIDTH = 1920f
    const val DESIGN_HEIGHT = 1080f

    private const val PI_F = PI.toFloat()

    fun smooth(a: Float, b: Float, t: Float): Float {
        val k = ((t - a) / (b - a)).coerceIn(0f, 1f)
        return k * k * (3f - 2f * k)
    }

    private fun lerp(a: Double, b: Double, u: Double): Double = a + (b - a) * u

    /** corners-all.cjs flight(n, t): offscreen corner (or inner lower corner) opening flight. */
    fun flight(n: Int, time: Float): FourCornersPoint {
        val u = (time / 0.81f).coerceIn(0f, 1f).toDouble()
        val v = 1.0 - Math.pow(1.0 - u, 3.0) * (1.0 + 2.0 * u)
        val a = (-0.75 + 0.5 * n) * PI
        val b = a - 0.12 * 4.0 * v * (1.0 - v)
        val x = 960.0 + cos(b) * lerp(1510.0, 433.0, v)
        val y = 540.0 + sin(b) * lerp(955.0, 290.0, v)
        return FourCornersPoint(x.toFloat(), y.toFloat())
    }

    /** corners-all.cjs point(n, t): flight into the inward orbit around the aperture. */
    fun point(n: Int, time: Float): FourCornersPoint {
        if (time < 0.81f) return flight(n, time)
        val u = smooth(0.94f, 1.88f, time).toDouble()
        val spin = smooth(0.81f, 1.93f, time).toDouble()
        val angle = (-0.75 + 0.5 * n) * PI + spin * PI * 0.64
        val x = 960.0 + cos(angle) * lerp(433.0, 124.0, u)
        val y = 540.0 + sin(angle) * lerp(290.0, 124.0, u)
        return FourCornersPoint(x.toFloat(), y.toFloat())
    }

    fun glyphReduce(t: Float): Float = smooth(1.05f, 1.56f, t)
    fun glyphScale(t: Float): Float = 1f - glyphReduce(t)

    fun settle(t: Float): Float = smooth(2.02f, 2.85f, t)
    fun markCenterX(t: Float): Float = 960f - 409f * settle(t)
    fun markCenterY(): Float = 540f
    fun markAlpha(t: Float): Float = smooth(1.47f, 1.88f, t)
    fun markHit(t: Float): Float = sin(PI * smooth(1.65f, 2.25f, t)).toFloat()
    fun markScale(t: Float): Float = 1f + 0.10f * markHit(t) - 0.06f * settle(t)
    fun markSplit(t: Float): Float = 64f * (1f - smooth(1.42f, 1.93f, t))
    fun markRotation(t: Float): Float =
        0.64f * PI_F * smooth(0.81f, 1.93f, t) * (1f - smooth(1.61f, 2.05f, t))
    fun markPlay(t: Float): Float =
        smooth(1.72f, 2.02f, t) + 0.13f * sin(PI * smooth(1.85f, 2.14f, t)).toFloat()

    fun wordmarkTraceStart(i: Int): Float = 2.035f + 0.056f * i
    fun wordmarkTraceProgress(i: Int, t: Float): Float {
        val start = wordmarkTraceStart(i)
        return smooth(start, start + 0.42f, t)
    }
    fun wordmarkFill(i: Int, t: Float): Float =
        smooth(2.71f + 0.042f * i, 3.015f + 0.042f * i, t)
    const val FINAL_POSE_SECONDS = 3.51f
    fun taglineAlpha(t: Float): Float = smooth(3.02f, FINAL_POSE_SECONDS, t)

    fun glyphGlowAlpha(t: Float): Float = 0.13f * (1f - smooth(1.48f, 2.1f, t))
    fun glyphTrailFade(t: Float): Float = (1f - smooth(0.36f, 0.84f, t)).coerceIn(0f, 1f)
    fun convergentTrailAlpha(t: Float): Float =
        ((1f - smooth(1.51f, 2.07f, t)) * smooth(0.94f, 1.35f, t)).coerceIn(0f, 1f)
}
