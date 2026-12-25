package com.nuvio.tv.livetv.data

/**
 * Keeps heavy guide work out of the way of a channel playing in the preview window. Only while
 * there is a guide to show meanwhile, and only for [maxHoldMs]: the preview can stay on all day,
 * and the guide still has to be brought up to date.
 */
internal class GuidePreviewHold(private val maxHoldMs: Long = 10 * 60_000L) {
    private var heldSinceMs: Long? = null

    @Synchronized
    fun holds(playing: Boolean, guideShown: Boolean, nowMs: Long): Boolean {
        if (!playing || !guideShown) return false
        // Not restarted by changing channel, or browsing with the preview on would hold it for good.
        val since = heldSinceMs ?: nowMs.also { heldSinceMs = it }
        return nowMs - since < maxHoldMs
    }

    /** The guide is up to date: the next update gets a full hold again. */
    @Synchronized
    fun finished() {
        heldSinceMs = null
    }
}
