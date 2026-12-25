package com.nuvio.tv.ui.components.fourcorners

import com.nuvio.tv.domain.model.AppIconOption
import kotlin.math.roundToInt

data class FourCornersRgb(val r: Int, val g: Int, val b: Int) {
    fun argb(alpha: Float = 1f): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun opaqueArgb(): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/** Mirrors the themes.js `tint(h, a)` helper: blend toward white for a > 0, darken for a < 0. */
internal fun tintRgb(hex: Int, amount: Float): FourCornersRgb {
    fun channel(v: Int): Int {
        val base = if (amount > 0f) 255f - v else v.toFloat()
        return Math.round(v + base * amount).coerceIn(0, 255)
    }
    return FourCornersRgb(
        channel((hex shr 16) and 0xFF),
        channel((hex shr 8) and 0xFF),
        channel(hex and 0xFF)
    )
}

internal fun rgbFromHex(hex: Int): FourCornersRgb = FourCornersRgb(
    (hex shr 16) and 0xFF,
    (hex shr 8) and 0xFF,
    hex and 0xFF
)

data class FourCornersPalette(
    val option: AppIconOption,
    /** Original palette values in themes.js order [primary, secondary, tertiary, highlight, bg, glow1, glow2]. Empty for Original fallback. */
    val rawHex: List<Int>,
    val background: FourCornersRgb,
    val glowWide: FourCornersRgb,
    val glowInner: FourCornersRgb,
    val markGlow: FourCornersRgb,
    /** Trail/glow colors by glyph index n: [primary, secondary, highlight(p3), tertiary(p2)] / Original defaults. */
    val glyphColors: List<FourCornersRgb>,
    val inkStarts: List<FourCornersRgb>,
    val inkEnds: List<FourCornersRgb>,
    val markStops: List<List<FourCornersRgb>>,
    val traceStops: List<FourCornersRgb>,
    val traceShadows: List<FourCornersRgb>,
    val typeTintLeft: FourCornersRgb?,
    val typeTintRight: FourCornersRgb?
)

object FourCornersPalettes {
    private val themeHex: Map<AppIconOption, List<Int>?> = mapOf(
        AppIconOption.ORIGINAL to null,
        AppIconOption.ARCTIC_BLUE to listOf(0x4be5f8, 0x38a7eb, 0x4766e3, 0x4c5ff4, 0x060b1a, 0x163f98, 0x214ec1),
        AppIconOption.EMERALD to listOf(0x6afa7f, 0x44eb71, 0x29cc6a, 0x1ee690, 0x041310, 0x056b47, 0x0b7f57),
        AppIconOption.ROSE_GOLD to listOf(0xcd38f2, 0xdc45c8, 0xe5687c, 0xf3827d, 0x150817, 0x902547, 0x9d3178),
        AppIconOption.COPPER to listOf(0xbc4d3e, 0xc35f3d, 0xe09d5b, 0xeeb162, 0x130b0b, 0x883a19, 0xaf5e23),
        AppIconOption.GRAPHITE to listOf(0xebebeb, 0xc9c9c9, 0xa3a3a3, 0x9d9d9d, 0x08090b, 0x43454c, 0x62646a)
    )

    private val palettes: Map<AppIconOption, FourCornersPalette> =
        AppIconOption.entries.associateWith { option -> build(option, themeHex[option]) }

    fun forOption(option: AppIconOption?): FourCornersPalette =
        palettes[option] ?: palettes.getValue(AppIconOption.ORIGINAL)

    private fun build(option: AppIconOption, hex: List<Int>?): FourCornersPalette {
        if (hex == null) {
            val tones = listOf(0x00EEFF, 0x2E80FF, 0xFF0CCF, 0x8F4FFF).map(::rgbFromHex)
            val markStops = listOf(
                listOf(0x06FFFB, 0x00C4FF, 0x005BEE),
                listOf(0x009BFF, 0x0345F9, 0x181397),
                listOf(0xFF00FA, 0xEE00D8, 0x840088),
                listOf(0x8D53FF, 0x6231FA, 0x2018BD)
            ).map { stops -> stops.map(::rgbFromHex) }
            return FourCornersPalette(
                option = option,
                rawHex = emptyList(),
                background = rgbFromHex(0x07091B),
                glowWide = FourCornersRgb(85, 16, 178),
                glowInner = FourCornersRgb(33, 33, 156),
                markGlow = FourCornersRgb(82, 52, 240),
                glyphColors = tones,
                inkStarts = listOf(0xC0FFFF, 0xBBEBFF, 0xFFD1FF, 0xE8D4FF).map(::rgbFromHex),
                inkEnds = listOf(0x00EBFF, 0x3F91FF, 0xFF38CB, 0x965CFF).map(::rgbFromHex),
                markStops = markStops,
                traceStops = listOf(0x2CFFFF, 0x54AEFF, 0xA57AFF, 0xFF48DA).map(::rgbFromHex),
                traceShadows = listOf(0x00CFFF, 0x00CFFF, 0x3C83FF, 0x6D53FF, 0x9046FF, 0xEB26FF).map(::rgbFromHex),
                typeTintLeft = null,
                typeTintRight = null
            )
        }
        // themes.js `tones = [p[0], p[1], p[3], p[2]]`
        val toneHex = listOf(hex[0], hex[1], hex[3], hex[2])
        val tones = toneHex.map(::rgbFromHex)
        val markStops = toneHex.map { raw ->
            listOf(tintRgb(raw, 0.1f), rgbFromHex(raw), tintRgb(raw, -0.35f))
        }
        val traceShadowIndex = intArrayOf(0, 0, 1, 2, 2, 3)
        return FourCornersPalette(
            option = option,
            rawHex = hex,
            background = rgbFromHex(hex[4]),
            glowWide = rgbFromHex(hex[5]),
            glowInner = rgbFromHex(hex[6]),
            markGlow = rgbFromHex(hex[6]),
            glyphColors = tones,
            inkStarts = toneHex.map { tintRgb(it, 0.62f) },
            inkEnds = tones,
            markStops = markStops,
            traceStops = hex.subList(0, 4).map { tintRgb(it, 0.19f) },
            traceShadows = traceShadowIndex.map { rgbFromHex(hex[it]) },
            typeTintLeft = tintRgb(hex[0], -0.45f),
            typeTintRight = tintRgb(hex[3], -0.36f)
        )
    }
}
