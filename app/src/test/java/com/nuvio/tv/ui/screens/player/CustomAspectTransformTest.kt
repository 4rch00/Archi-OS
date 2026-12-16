package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomAspectTransformTest {

    private fun mapX(t: AspectTransform, playerWidth: Int, x: Float): Float {
        val cx = playerWidth / 2f
        return cx + t.scaleX * (x - cx) + t.translationX
    }

    private fun mapY(t: AspectTransform, playerHeight: Int, y: Float): Float {
        val cy = playerHeight / 2f
        return cy + t.scaleY * (y - cy) + t.translationY
    }

    @Test
    fun `no crop on a full-frame picture is the identity`() {
        val t = resolveCustomAspectTransform(
            crop = AspectCrop.Zero,
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 0f, videoTop = 0f, videoWidth = 1920f, videoHeight = 1080f
        )
        assertEquals(1f, t.scaleX, 0.001f)
        assertEquals(1f, t.scaleY, 0.001f)
        assertEquals(0f, t.translationX, 0.001f)
        assertEquals(0f, t.translationY, 0.001f)
    }

    @Test
    fun `symmetric top and bottom trim walks both edges toward the screen edges`() {
        // A 2.39:1 picture fitted into a 1920x1080 player.
        val videoHeight = 1920f / 2.39f
        val videoTop = (1080f - videoHeight) / 2f
        val crop = AspectCrop(top = 0.125f, bottom = 0.125f)
        val t = resolveCustomAspectTransform(
            crop = crop,
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 0f, videoTop = videoTop, videoWidth = 1920f, videoHeight = videoHeight
        )
        // Each kept edge sits its trim (12.5% of the picture height) beyond the fit edge.
        assertEquals(videoTop - 0.125f * videoHeight, mapY(t, 1080, videoTop + 0.125f * videoHeight), 0.01f)
        assertEquals(
            videoTop + videoHeight + 0.125f * videoHeight,
            mapY(t, 1080, videoTop + 0.875f * videoHeight), 0.01f
        )
        assertEquals(1.25f / 0.75f, t.scaleY, 0.001f)
        assertEquals(1f, t.scaleX, 0.001f)
    }

    @Test
    fun `a one percent trim moves the edge one percent of the picture height`() {
        val videoHeight = 1920f / 2.39f
        val videoTop = (1080f - videoHeight) / 2f
        val t = resolveCustomAspectTransform(
            crop = AspectCrop(top = 0.01f),
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 0f, videoTop = videoTop, videoWidth = 1920f, videoHeight = videoHeight
        )
        assertEquals(1.01f / 0.99f, t.scaleY, 0.001f)
        assertEquals(videoTop - 0.01f * videoHeight, mapY(t, 1080, videoTop + 0.01f * videoHeight), 0.01f)
    }

    @Test
    fun `left-only trim pushes the kept left edge off the left of the screen`() {
        val t = resolveCustomAspectTransform(
            crop = AspectCrop(left = 0.2f),
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 0f, videoTop = 0f, videoWidth = 1920f, videoHeight = 1080f
        )
        assertEquals(-0.2f * 1920f, mapX(t, 1920, 0.2f * 1920f), 0.01f)
        assertEquals(1920f, mapX(t, 1920, 1920f), 0.01f)
        assertEquals(1.5f, t.scaleX, 0.001f)
    }

    @Test
    fun `trimming both sides of a pillarboxed picture widens it to the screen edges`() {
        // A 4:3 picture fitted into a 1920x1080 player: 1440 wide, centred at x=240.
        val sixth = 1f / 6f
        val t = resolveCustomAspectTransform(
            crop = AspectCrop(left = sixth, right = sixth),
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 240f, videoTop = 0f, videoWidth = 1440f, videoHeight = 1080f
        )
        assertEquals(0f, mapX(t, 1920, 240f + sixth * 1440f), 0.01f)
        assertEquals(1920f, mapX(t, 1920, 240f + (1f - sixth) * 1440f), 0.01f)
    }

    @Test
    fun `zero crop on a pillarboxed picture is the identity`() {
        // A 4:3 picture fitted into a 1920x1080 player: 1440 wide, centred.
        val t = resolveCustomAspectTransform(
            crop = AspectCrop.Zero,
            playerWidth = 1920, playerHeight = 1080,
            videoLeft = 240f, videoTop = 0f, videoWidth = 1440f, videoHeight = 1080f
        )
        assertEquals(1f, t.scaleX, 0.001f)
        assertEquals(1f, t.scaleY, 0.001f)
        assertEquals(0f, t.translationX, 0.001f)
        assertEquals(240f, mapX(t, 1920, 240f), 0.01f)
        assertEquals(1680f, mapX(t, 1920, 240f + 1440f), 0.01f)
    }

    @Test
    fun `crop clamping caps each edge, negative trims, and each opposite pair`() {
        val c = AspectCrop(top = 0.9f, bottom = 0.9f, left = -0.1f, right = 0.9f).clamped()
        assertEquals(AspectCrop.MAX_EDGE, c.top, 0.001f)
        assertEquals(AspectCrop.MAX_PAIR - AspectCrop.MAX_EDGE, c.bottom, 0.001f)
        assertEquals(-0.1f, c.left, 0.001f)
        assertEquals(AspectCrop.MAX_EDGE, c.right, 0.001f)
        assertEquals(AspectCrop.MIN_EDGE, AspectCrop(top = -0.5f).clamped().top, 0.001f)
    }

    @Test
    fun `the preset cycle skips custom and wraps from custom`() {
        assertEquals(AspectMode.FULL_SCREEN, nextAspectMode(AspectMode.ORIGINAL))
        assertEquals(AspectMode.ORIGINAL, nextAspectMode(AspectMode.HORIZONTAL_STRETCH))
        assertEquals(AspectMode.ORIGINAL, nextAspectMode(AspectMode.CUSTOM))
    }

    @Test
    fun `custom falls back to fit while tunneling`() {
        assertEquals(AspectMode.ORIGINAL, aspectModeAppliedToExoSurface(true, AspectMode.CUSTOM))
        assertEquals(AspectMode.CUSTOM, aspectModeAppliedToExoSurface(false, AspectMode.CUSTOM))
    }
}
