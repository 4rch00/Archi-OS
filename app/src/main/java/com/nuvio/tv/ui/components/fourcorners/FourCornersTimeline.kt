package com.nuvio.tv.ui.components.fourcorners

/**
 * Clock of the Archi OS start-up animation, in a 1920 x 1080 design space: the light wall of the
 * mark slides in, the grey one leans against it, then the name appears beside them.
 *
 * The package keeps its upstream name, so changes from Nuvio One stay easy to merge.
 */
object FourCornersTimeline {
    const val DURATION_SECONDS = 1.9f
    const val FINAL_POSE_SECONDS = 1.4f
    const val DESIGN_WIDTH = 1920f
    const val DESIGN_HEIGHT = 1080f

    private fun progress(a: Float, b: Float, t: Float): Float = ((t - a) / (b - a)).coerceIn(0f, 1f)

    private fun smooth(a: Float, b: Float, t: Float): Float {
        val k = progress(a, b, t)
        return k * k * (3f - 2f * k)
    }

    private fun easeOut(a: Float, b: Float, t: Float): Float {
        val k = 1f - progress(a, b, t)
        return 1f - k * k * k
    }

    /** Distance the light wall still has to slide down its own slope: 1 at the start, 0 in place. */
    fun lightOffset(t: Float): Float = 1f - easeOut(0.05f, 0.60f, t)
    fun lightAlpha(t: Float): Float = smooth(0.05f, 0.30f, t)

    /** Degrees the grey wall still stands away from the light one. */
    fun leanDegrees(t: Float): Float = -20f * (1f - easeOut(0.40f, 0.92f, t))
    fun greyAlpha(t: Float): Float = smooth(0.40f, 0.62f, t)

    /** 0: the mark stands alone in the middle. 1: it has made room for the name. */
    fun settle(t: Float): Float = smooth(0.85f, 1.30f, t)
    fun wordAlpha(t: Float): Float = smooth(1.02f, FINAL_POSE_SECONDS, t)

    /** Centre of the ring shown below the logo while the app is still loading. */
    @Suppress("UNUSED_PARAMETER")
    fun markCenterX(t: Float): Float = DESIGN_WIDTH / 2f
    fun markCenterY(): Float = 800f
}
