package com.nuvio.app.features.player

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerSpeedPopupPositionTest {
    @Test
    fun watchPagePopupFitsBelowTopRightButtonAndTracksKeyboard() {
        var visibleHeight: Int? = null
        val provider = AboveAnchorPositionProvider(8) { visibleHeight }
        fun position() = provider.calculatePosition(
            IntRect(644, 4, 692, 52),
            IntSize(800, 360),
            LayoutDirection.Ltr,
            IntSize(320, 180),
        )

        val closed = position()
        assertEquals(472, closed.x)
        assertEquals(60, closed.y)
        visibleHeight = 200
        assertEquals(20, position().y)
        visibleHeight = null
        assertEquals(closed, position())
    }

    @Test
    fun popupMovesWithKeyboardEvenWhenAnchorAndContentStayTheSame() {
        var visibleHeight: Int? = null
        val provider = AboveAnchorPositionProvider(8) { visibleHeight }
        val anchor = IntRect(620, 280, 660, 320)
        val popupSize = IntSize(320, 120)
        val window = IntSize(800, 360)
        fun position() = provider.calculatePosition(anchor, window, LayoutDirection.Ltr, popupSize)

        val closed = position()
        visibleHeight = 160
        assertEquals(40, position().y)
        assertEquals(closed.x, position().x)

        visibleHeight = null
        assertEquals(closed, position())
    }

    @Test
    fun popupUsesTheSmallerHeightWhenWindowIsAlreadyClipped() {
        val provider = AboveAnchorPositionProvider(8) { 160 }
        val position = provider.calculatePosition(
            IntRect(620, 280, 660, 320),
            IntSize(800, 150),
            LayoutDirection.Ltr,
            IntSize(320, 120),
        )

        assertEquals(30, position.y)
    }
}
