package com.nuvio.tv.ui.components.fourcorners

import com.nuvio.tv.domain.model.AppIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FourCornersPaletteTest {
    @Test
    fun `six launcher colors use the approved themes js values`() {
        val expected = listOf(
            AppIconOption.ORIGINAL to emptyList<Int>(),
            AppIconOption.ARCTIC_BLUE to listOf(0x4be5f8, 0x38a7eb, 0x4766e3, 0x4c5ff4, 0x060b1a, 0x163f98, 0x214ec1),
            AppIconOption.EMERALD to listOf(0x6afa7f, 0x44eb71, 0x29cc6a, 0x1ee690, 0x041310, 0x056b47, 0x0b7f57),
            AppIconOption.ROSE_GOLD to listOf(0xcd38f2, 0xdc45c8, 0xe5687c, 0xf3827d, 0x150817, 0x902547, 0x9d3178),
            AppIconOption.COPPER to listOf(0xbc4d3e, 0xc35f3d, 0xe09d5b, 0xeeb162, 0x130b0b, 0x883a19, 0xaf5e23),
            AppIconOption.GRAPHITE to listOf(0xebebeb, 0xc9c9c9, 0xa3a3a3, 0x9d9d9d, 0x08090b, 0x43454c, 0x62646a)
        )
        val actual = AppIconOption.entries.map { option ->
            option to FourCornersPalettes.forOption(option).rawHex
        }
        assertEquals(expected, actual)
        assertEquals(6, AppIconOption.entries.size)
        FourCornersPalettes.forOption(null).let { assertEquals(AppIconOption.ORIGINAL, it.option) }
    }

    @Test
    fun `original fallback uses the built-in backdrop glows mark and glyph palettes`() {
        val p = FourCornersPalettes.forOption(AppIconOption.ORIGINAL)
        assertEquals(FourCornersRgb(0x07, 0x09, 0x1b), p.background)
        assertEquals(FourCornersRgb(85, 16, 178), p.glowWide)
        assertEquals(FourCornersRgb(33, 33, 156), p.glowInner)
        assertEquals(FourCornersRgb(82, 52, 240), p.markGlow)
        assertEquals(
            listOf(FourCornersRgb(0, 238, 255), FourCornersRgb(46, 128, 255), FourCornersRgb(255, 12, 207), FourCornersRgb(143, 79, 255)),
            p.glyphColors
        )
        assertEquals(
            listOf(
                listOf(FourCornersRgb(6, 255, 251), FourCornersRgb(0, 196, 255), FourCornersRgb(0, 91, 238)),
                listOf(FourCornersRgb(0, 155, 255), FourCornersRgb(3, 69, 249), FourCornersRgb(24, 19, 151)),
                listOf(FourCornersRgb(255, 0, 250), FourCornersRgb(238, 0, 216), FourCornersRgb(132, 0, 136)),
                listOf(FourCornersRgb(141, 83, 255), FourCornersRgb(98, 49, 250), FourCornersRgb(32, 24, 189))
            ),
            p.markStops
        )
        assertEquals(
            listOf(FourCornersRgb(192, 255, 255), FourCornersRgb(187, 235, 255), FourCornersRgb(255, 209, 255), FourCornersRgb(232, 212, 255)),
            p.inkStarts
        )
        assertEquals(
            listOf(FourCornersRgb(0, 235, 255), FourCornersRgb(63, 145, 255), FourCornersRgb(255, 56, 203), FourCornersRgb(150, 92, 255)),
            p.inkEnds
        )
        assertEquals(
            listOf(FourCornersRgb(44, 255, 255), FourCornersRgb(84, 174, 255), FourCornersRgb(165, 122, 255), FourCornersRgb(255, 72, 218)),
            p.traceStops
        )
        assertEquals(
            listOf(
                FourCornersRgb(0, 207, 255), FourCornersRgb(0, 207, 255), FourCornersRgb(60, 131, 255),
                FourCornersRgb(109, 83, 255), FourCornersRgb(144, 70, 255), FourCornersRgb(235, 38, 255)
            ),
            p.traceShadows
        )
        assertNull(p.typeTintLeft)
        assertNull(p.typeTintRight)
    }

    @Test
    fun `arctic blue derives tones ink mark trace and type capsule tints exactly`() {
        val p = FourCornersPalettes.forOption(AppIconOption.ARCTIC_BLUE)
        assertEquals(FourCornersRgb(0x06, 0x0b, 0x1a), p.background)
        assertEquals(FourCornersRgb(0x16, 0x3f, 0x98), p.glowWide)
        assertEquals(FourCornersRgb(0x21, 0x4e, 0xc1), p.glowInner)
        assertEquals(FourCornersRgb(0x21, 0x4e, 0xc1), p.markGlow)
        assertEquals(listOf(rgb(0x4be5f8), rgb(0x38a7eb), rgb(0x4c5ff4), rgb(0x4766e3)), p.glyphColors)
        assertEquals(listOf(rgb(187, 245, 252), rgb(179, 222, 247), rgb(187, 194, 251), rgb(185, 197, 244)), p.inkStarts)
        assertEquals(p.glyphColors, p.inkEnds)
        assertEquals(
            listOf(rgb(93, 232, 249), rgb(75, 229, 248), rgb(49, 149, 161)),
            p.markStops[0]
        )
        assertEquals(
            listOf(rgb(109, 234, 249), rgb(94, 184, 239), rgb(106, 131, 232), rgb(110, 125, 246)),
            p.traceStops
        )
        assertEquals(
            listOf(
                rgb(75, 229, 248), rgb(75, 229, 248), rgb(56, 167, 235),
                rgb(71, 102, 227), rgb(71, 102, 227), rgb(76, 95, 244)
            ),
            p.traceShadows
        )
        assertEquals(rgb(41, 126, 136), p.typeTintLeft)
        assertEquals(rgb(49, 61, 156), p.typeTintRight)
    }

    @Test
    fun `all five non-original palettes have distinct backdrops and tinted wordmark capsules`() {
        val nonOriginal = AppIconOption.entries.filter { it != AppIconOption.ORIGINAL }
        assertEquals(5, nonOriginal.size)
        assertEquals(5, nonOriginal.map { FourCornersPalettes.forOption(it).background }.toSet().size)
        nonOriginal.forEach { option ->
            val p = FourCornersPalettes.forOption(option)
            assertEquals(option, p.option)
            assertEquals(7, p.rawHex.size)
            assertNotNull(p.typeTintLeft)
            assertNotNull(p.typeTintRight)
            assertEquals(p.glyphColors, p.inkEnds)
            assertEquals(4, p.markStops.size)
            assertEquals(6, p.traceShadows.size)
            assertEquals(4, p.traceStops.size)
        }
    }

    @Test
    fun `tint matches themes js rounding for positive and negative amounts`() {
        assertEquals(rgb(187, 245, 252), tintRgb(0x4be5f8, 0.62f))
        assertEquals(rgb(41, 126, 136), tintRgb(0x4be5f8, -0.45f))
        assertEquals(rgb(255, 255, 255), tintRgb(0x112233, 1f))
        assertEquals(rgb(0, 0, 0), tintRgb(0x112233, -1f))
        assertEquals(rgb(0x11, 0x22, 0x33), tintRgb(0x112233, 0f))
    }

    private fun rgb(r: Int, g: Int, b: Int) = FourCornersRgb(r, g, b)
    private fun rgb(hex: Int) = rgb((hex shr 16) and 0xFF, (hex shr 8) and 0xFF, hex and 0xFF)
}
