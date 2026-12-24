package com.nuvio.app.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The glyphs drawn in the phone mockup, with the same paths: round-capped 2 dp strokes, and solid
 * shapes for the transport. Painted black; tint them through Icon.
 */
internal object NpIcons {
    val Prev: ImageVector by lazy {
        filled(
            "NpPrev",
            "M21 5.5c0-.9-1-1.4-1.7-.9l-8 6.5c-.6.5-.6 1.3 0 1.8l8 6.5c.7.5 1.7 0 1.7-.9zM12.5 5.5c0-.9-1-1.4-1.7-.9l-8 6.5c-.6.5-.6 1.3 0 1.8l8 6.5c.7.5 1.7 0 1.7-.9z"
        )
    }
    val Next: ImageVector by lazy {
        filled(
            "NpNext",
            "M3 5.5c0-.9 1-1.4 1.7-.9l8 6.5c.6.5.6 1.3 0 1.8l-8 6.5C4 19.9 3 19.4 3 18.5zM11.5 5.5c0-.9 1-1.4 1.7-.9l8 6.5c.6.5.6 1.3 0 1.8l-8 6.5c-.7.5-1.7 0-1.7-.9z"
        )
    }
    val Play: ImageVector by lazy {
        filled("NpPlay", "M8 4.8c0-1 1-1.5 1.8-1l10 7.2c.8.6.8 1.6 0 2.2l-10 7.2c-.8.5-1.8 0-1.8-1z")
    }
    val Pause: ImageVector by lazy {
        filled("NpPause", roundedRect(6f, 4f, 4.6f, 16f, 1.6f) + roundedRect(13.4f, 4f, 4.6f, 16f, 1.6f))
    }
    val Heart: ImageVector by lazy {
        stroked(
            "NpHeart",
            "M12 20s-7.5-4.6-9-9.5C2 7 4.5 4.5 7.5 4.5c2 0 3.5 1 4.5 2.5 1-1.5 2.5-2.5 4.5-2.5 3 0 5.5 2.5 4.5 6C19.5 15.4 12 20 12 20z"
        )
    }
    val HeartFilled: ImageVector by lazy {
        filled(
            "NpHeartFilled",
            "M12 20s-7.5-4.6-9-9.5C2 7 4.5 4.5 7.5 4.5c2 0 3.5 1 4.5 2.5 1-1.5 2.5-2.5 4.5-2.5 3 0 5.5 2.5 4.5 6C19.5 15.4 12 20 12 20z"
        )
    }
    val Down: ImageVector by lazy { stroked("NpDown", "M6 9l6 6 6-6") }
    val Back: ImageVector by lazy { stroked("NpBack", "M15 5l-7 7 7 7") }
    val Chevron: ImageVector by lazy { stroked("NpChevron", "M9 6l6 6-6 6") }
    val More: ImageVector by lazy {
        filled("NpMore", circle(5f, 12f, 1.7f) + circle(12f, 12f, 1.7f) + circle(19f, 12f, 1.7f))
    }
    val Radio: ImageVector by lazy {
        stroked(
            "NpRadio",
            circle(12f, 12f, 2f) +
                "M7.5 7.5a6.4 6.4 0 0 0 0 9M16.5 7.5a6.4 6.4 0 0 1 0 9M4.5 4.5a10.6 10.6 0 0 0 0 15M19.5 4.5a10.6 10.6 0 0 1 0 15"
        )
    }
    val Plus: ImageVector by lazy { stroked("NpPlus", "M12 5v14M5 12h14") }
    val Queue: ImageVector by lazy { stroked("NpQueue", "M4 7h12M4 12h12M4 17h8M18 14v6l4-3z") }
    val Mix: ImageVector by lazy { stroked("NpMix", "M3 8c4 0 5 8 9 8s5-8 9-8M3 16c4 0 5-8 9-8s5 8 9 8") }
    val Info: ImageVector by lazy { stroked("NpInfo", circle(12f, 12f, 9f) + "M12 11v6M12 7.5v.01") }
    val Share: ImageVector by lazy {
        stroked("NpShare", "M12 15V3M8 7l4-4 4 4M5 12v7a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-7")
    }
    val Shield: ImageVector by lazy { stroked("NpShield", "M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z") }
    val Translate: ImageVector by lazy {
        stroked("NpTranslate", "M4 5h9M8.5 3v2M6 5c.5 3.5 3 6 6.5 7.5M12 5c-.5 3-3 6-7 8M13 20l4-10 4 10M14.5 16.5h5")
    }
    val Clock: ImageVector by lazy { stroked("NpClock", circle(12f, 12f, 9f) + "M12 7v5l3 2") }
    val Wave: ImageVector by lazy { stroked("NpWave", "M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2") }
    val Grip: ImageVector by lazy {
        filled(
            "NpGrip",
            circle(9f, 6f, 1.5f) + circle(15f, 6f, 1.5f) + circle(9f, 12f, 1.5f) +
                circle(15f, 12f, 1.5f) + circle(9f, 18f, 1.5f) + circle(15f, 18f, 1.5f)
        )
    }
    val Shuffle: ImageVector by lazy {
        stroked("NpShuffle", "M3 7h3c5 0 5 10 10 10h5M3 17h3c1.6 0 2.7-.7 3.6-1.8M21 7h-5c-1.6 0-2.7.7-3.6 1.8M18 4l3 3-3 3M18 14l3 3-3 3")
    }
    val Retry: ImageVector by lazy {
        stroked("NpRetry", "M4 12a8 8 0 0 1 14-5.3M20 4v4h-4M20 12a8 8 0 0 1-14 5.3M4 20v-4h4")
    }
    val Remove: ImageVector by lazy { stroked("NpRemove", "M6 6l12 12M18 6L6 18") }
}

private fun circle(cx: Float, cy: Float, r: Float): String =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

private fun roundedRect(x: Float, y: Float, w: Float, h: Float, r: Float): String =
    "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r $r" +
        "v${h - 2 * r}a$r $r 0 0 1 ${-r} $r" +
        "h${-(w - 2 * r)}a$r $r 0 0 1 ${-r} ${-r}" +
        "v${-(h - 2 * r)}a$r $r 0 0 1 $r ${-r}z"

private fun builder(name: String): ImageVector.Builder =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    )

private fun filled(name: String, path: String): ImageVector =
    builder(name).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        fill = SolidColor(Color.Black)
    ).build()

private fun stroked(name: String, path: String): ImageVector =
    builder(name).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
