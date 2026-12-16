package com.nuvio.tv.data.local

import com.nuvio.tv.ui.screens.player.secondLineBottomFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecondSubtitleStyleTest {

    @Test
    fun resolveScalesMainSizeAndKeepsOwnColor() {
        val main = SubtitleStyleSettings(size = 120, textColor = 0xFFFFFFFF.toInt())
        val resolved = SecondSubtitleStyle(sizePercent = 85).resolve(main, isHdrVideo = false)
        assertEquals(102, resolved.size)
        assertEquals(SecondSubtitleStyle.SOFT_YELLOW, resolved.textColor)
    }

    @Test
    fun resolveNullColorFollowsMain() {
        val main = SubtitleStyleSettings(size = 100, textColor = 0xFF112233.toInt())
        val resolved = SecondSubtitleStyle(textColor = null).resolve(main, isHdrVideo = false)
        assertEquals(0xFF112233.toInt(), resolved.textColor)
    }

    @Test
    fun resolveSizeIsClamped() {
        val main = SubtitleStyleSettings(size = 200)
        val resolved = SecondSubtitleStyle(sizePercent = 150).resolve(main, isHdrVideo = false)
        assertEquals(200, resolved.size)
    }

    @Test
    fun codecRoundTripsNullAsSameAsMain() {
        val style = SecondSubtitleStyle(
            sizePercent = 100,
            textColor = null,
            backgroundColor = 0x80000000.toInt(),
            outlineEnabled = false,
            position = SecondSubtitlePosition.TOP
        )
        val decoded = SecondSubtitleStyle.decode(style.encode())
        assertEquals(style, decoded)
        assertNull(decoded.textColor)
    }

    @Test
    fun codecDefaultsOnGarbage() {
        assertEquals(SecondSubtitleStyle(), SecondSubtitleStyle.decode(null))
        assertEquals(SecondSubtitleStyle(), SecondSubtitleStyle.decode("not|valid|at|all|here"))
    }

    @Test
    fun secondLineSitsAboveMainBlock() {
        // Main bottom at 700px, block 100px, gap 10px on a 1000px view -> 0.81.
        val fraction = secondLineBottomFraction(700f, 100f, 10f, 1000f)
        assertEquals(0.81f, fraction, 0.0001f)
    }

    @Test
    fun secondLineFractionClampedAndZeroHeightSafe() {
        assertEquals(0.9f, secondLineBottomFraction(900f, 500f, 100f, 1000f), 0.0001f)
        assertEquals(0f, secondLineBottomFraction(10f, 10f, 10f, 0f), 0.0001f)
    }
}
