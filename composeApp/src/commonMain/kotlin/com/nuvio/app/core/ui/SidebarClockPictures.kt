package com.nuvio.app.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** One shape of a picture, 56 wide and 50 high; [line] 0 fills it. */
private class Piece(val path: String, val color: Long, val line: Float = 0f)

/** Clocks made of a picture, with the middle of the time at ([x], [y]). */
internal enum class PictureClock(
    private val x: Float, private val y: Float, private val high: Float, private val weight: Int, private val ink: Long,
    private vararg val pieces: Piece,
) {
    BLOOD(
        28f, 21f, 12.5f, 700, 0xFFFFFFFF,
        Piece("M15.3 30V39A1.7 1.7 0 0 0 18.7 39V30Z", 0xFFC1121F),
        Piece("M21.3 34V46.5A1.7 1.7 0 0 0 24.7 46.5V34Z", 0xFFC1121F),
        Piece("M29.3 34V41A1.7 1.7 0 0 0 32.7 41V34Z", 0xFFC1121F),
        Piece("M36.8 30V41A1.7 1.7 0 0 0 40.2 41V30Z", 0xFFC1121F),
        Piece("M8.5 21A19.5 19.5 0 1 1 47.5 21A19.5 19.5 0 1 1 8.5 21Z", 0xFFC1121F),
        Piece("M10.399999999999999 21A17.6 17.6 0 1 1 45.6 21A17.6 17.6 0 1 1 10.399999999999999 21Z", 0xFF6D0C16),
        Piece("M17.4 11A2.6 2.6 0 1 1 22.6 11A2.6 2.6 0 1 1 17.4 11Z", 0xFF580811),
        Piece("M33.7 8.8A1.8 1.8 0 1 1 37.3 8.8A1.8 1.8 0 1 1 33.7 8.8Z", 0xFF580811),
        Piece("M34.7 32A2.3 2.3 0 1 1 39.3 32A2.3 2.3 0 1 1 34.7 32Z", 0xFF580811),
        Piece("M7 11.0Q4.6 8.3 1.0 10.1Q2.2 5.6 5.8 7.1L6.2 5.5L7 6.7L7.8 5.5L8.2 7.1Q11.8 5.6 13.0 10.1Q9.4 8.3 7 11.0Z", 0xFF9A9AA5),
        Piece("M49.5 13.4Q47.6 11.2 44.7 12.7Q45.7 9.1 48.5 10.3L48.8 9.0L49.5 9.9L50.2 9.0L50.5 10.3Q53.3 9.1 54.3 12.7Q51.4 11.2 49.5 13.4Z", 0xFF9A9AA5),
    ),
    FANGS(
        28f, 37f, 11f, 700, 0xFFFFFFFF,
        Piece("M3 17C10 6 22 4 28 9C34 4 46 6 53 17C50 40 40 47 28 47C16 47 6 40 3 17Z", 0xFF14060A),
        Piece("M11 7H45V14.5Q42 17 39.5 14.5Q36.8 17 34 14.5Q31 17 28 14.5Q25 17 22 14.5Q19.2 17 16.5 14.5Q14 17 11 14.5Z", 0xFFDDD8D2),
        Piece("M12.5 8H20.5Q20 19.5 16.5 26.5Q13 19.5 12.5 8Z", 0xFFFFFFFF),
        Piece("M35.5 8H43.5Q43 19.5 39.5 26.5Q36 19.5 35.5 8Z", 0xFFFFFFFF),
        Piece("M39.5 24.5Q42 29 39.5 30.2Q37 29 39.5 24.5Z", 0xFFC1121F),
        Piece("M3 17C10 6 22 4 28 9C34 4 46 6 53 17C50 40 40 47 28 47C16 47 6 40 3 17Z", 0xFFC1121F, 2.6f),
    ),
    FILM(
        28f, 34.5f, 15f, 700, 0xFFFFFFFF,
        Piece("M7 21H49Q52 21 52 24V45Q52 48 49 48H7Q4 48 4 45V24Q4 21 7 21Z", 0xFF22222A),
        Piece("M7 21H49Q52 21 52 24V45Q52 48 49 48H7Q4 48 4 45V24Q4 21 7 21Z", 0xFFF2F2F5, 1.5f),
        Piece("M4.5 12L49.5 2.5L51 9.3L6 18.8Z", 0xFFF2F2F5),
        Piece("M14 10.0L20 8.7L17.5 16.4L11.5 17.6Z", 0xFF22222A),
        Piece("M26 7.5L32 6.2L29.5 13.8L23.5 15.1Z", 0xFF22222A),
        Piece("M38 4.9L44 3.7L41.5 11.3L35.5 12.6Z", 0xFF22222A),
    ),
    SERIES(
        28f, 19.5f, 15f, 700, 0xFFFFFFFF,
        Piece("M20 47H36M28 41V47", 0xFF8D8D96, 2f),
        Piece("M7 5H49Q53 5 53 9V37Q53 41 49 41H7Q3 41 3 37V9Q3 5 7 5Z", 0xFF0B1622),
        Piece("M7 5H49Q53 5 53 9V37Q53 41 49 41H7Q3 41 3 37V9Q3 5 7 5Z", 0xFF59D8FF, 1.5f),
        Piece("M11 33.5H45", 0xFF33465A, 1.8f),
        Piece("M11 33.5H31", 0xFF59D8FF, 1.8f),
        Piece("M28.9 33.5A2.1 2.1 0 1 1 33.1 33.5A2.1 2.1 0 1 1 28.9 33.5Z", 0xFFFFFFFF),
    ),
    SPORT(
        28f, 35f, 15f, 700, 0xFFFFFFFF,
        Piece("M6 22H50Q53 22 53 25V45Q53 48 50 48H6Q3 48 3 45V25Q3 22 6 22Z", 0xFF0F5A33),
        Piece("M19 35A9 9 0 1 1 37 35A9 9 0 1 1 19 35Z", 0xFF2C7B50, 1f),
        Piece("M28 22V26M28 44V48", 0xFF2C7B50, 1f),
        Piece("M6 22H50Q53 22 53 25V45Q53 48 50 48H6Q3 48 3 45V25Q3 22 6 22Z", 0xFFF2F2F5, 1.5f),
        Piece("M18.5 10.5A9.5 9.5 0 1 1 37.5 10.5A9.5 9.5 0 1 1 18.5 10.5Z", 0xFFF4F4F6),
        Piece("M28.0 7.0L31.3 9.4L30.1 13.3L25.9 13.3L24.7 9.4Z", 0xFF17171C),
        Piece("M28.0 7.0L28.0 3.3", 0xFF17171C, 0.9f),
        Piece("M31.3 9.4L34.8 8.3", 0xFF17171C, 0.9f),
        Piece("M30.1 13.3L32.2 16.3", 0xFF17171C, 0.9f),
        Piece("M25.9 13.3L23.8 16.3", 0xFF17171C, 0.9f),
        Piece("M24.7 9.4L21.2 8.3", 0xFF17171C, 0.9f),
        Piece("M28.0 4.2L26.3 3.0L26.9 0.9L29.1 0.9L29.7 3.0Z", 0xFF17171C),
        Piece("M34.0 8.6L34.6 6.5L36.8 6.5L37.4 8.6L35.7 9.8Z", 0xFF17171C),
        Piece("M31.7 15.6L33.8 15.6L34.5 17.6L32.8 18.9L31.0 17.6Z", 0xFF17171C),
        Piece("M24.3 15.6L25.0 17.6L23.2 18.9L21.5 17.6L22.2 15.6Z", 0xFF17171C),
        Piece("M22.0 8.6L20.3 9.8L18.6 8.6L19.2 6.5L21.4 6.5Z", 0xFF17171C),
    ),
    COMIC(
        28f, 25f, 13.5f, 900, 0xFF14141A,
        Piece("M32.3 3.5L36.7 11.5L44.0 11.0L45.1 17.2L55.2 19.1L48.6 25.9L52.1 31.4L46.0 34.8L48.1 43.5L38.2 41.2L33.9 46.2L27.7 42.9L19.4 48.1L17.8 39.4L10.6 38.1L11.6 31.9L2.6 27.6L11.2 22.7L9.5 16.5L16.6 14.7L17.3 5.9L26.1 10.5Z", 0xFFFF3B5C),
        Piece("M30.7 1.9L35.1 9.9L42.4 9.4L43.5 15.6L53.6 17.5L47.0 24.3L50.5 29.8L44.4 33.2L46.5 41.9L36.6 39.6L32.3 44.6L26.1 41.3L17.8 46.5L16.2 37.8L9.0 36.5L10.0 30.3L1.0 26.0L9.6 21.1L7.9 14.9L15.0 13.1L15.7 4.3L24.5 8.9Z", 0xFFFFD60A),
        Piece("M30.7 1.9L35.1 9.9L42.4 9.4L43.5 15.6L53.6 17.5L47.0 24.3L50.5 29.8L44.4 33.2L46.5 41.9L36.6 39.6L32.3 44.6L26.1 41.3L17.8 46.5L16.2 37.8L9.0 36.5L10.0 30.3L1.0 26.0L9.6 21.1L7.9 14.9L15.0 13.1L15.7 4.3L24.5 8.9Z", 0xFF14141A, 1.4f),
    ),
    ANIME(
        28f, 42.5f, 12f, 700, 0xFFFF9AD5,
        Piece("M8.0 17A8.5 10.5 0 1 1 25.0 17A8.5 10.5 0 1 1 8.0 17Z", 0xFFFFFFFF),
        Piece("M9.9 18A6.6 9 0 1 1 23.1 18A6.6 9 0 1 1 9.9 18Z", 0xFF5B3FD6),
        Piece("M11.5 21.5A5 5.2 0 1 1 21.5 21.5A5 5.2 0 1 1 11.5 21.5Z", 0xFFFF7AC6),
        Piece("M13.1 17.5A3.4 5 0 1 1 19.9 17.5A3.4 5 0 1 1 13.1 17.5Z", 0xFF140A2E),
        Piece("M11.7 13A2.4 2.9 0 1 1 16.5 13A2.4 2.9 0 1 1 11.7 13Z", 0xFFFFFFFF),
        Piece("M17.8 21.6A1.3 1.5 0 1 1 20.400000000000002 21.6A1.3 1.5 0 1 1 17.8 21.6Z", 0xFFFFFFFF),
        Piece("M7.0 13Q10.5 4.6 16.5 5Q22.5 4.6 26.0 13", 0xFF14141A, 4.4f),
        Piece("M7.0 13Q10.5 4.6 16.5 5Q22.5 4.6 26.0 13", 0xFFF2F2F5, 2.2f),
        Piece("M31.0 17A8.5 10.5 0 1 1 48.0 17A8.5 10.5 0 1 1 31.0 17Z", 0xFFFFFFFF),
        Piece("M32.9 18A6.6 9 0 1 1 46.1 18A6.6 9 0 1 1 32.9 18Z", 0xFF5B3FD6),
        Piece("M34.5 21.5A5 5.2 0 1 1 44.5 21.5A5 5.2 0 1 1 34.5 21.5Z", 0xFFFF7AC6),
        Piece("M36.1 17.5A3.4 5 0 1 1 42.9 17.5A3.4 5 0 1 1 36.1 17.5Z", 0xFF140A2E),
        Piece("M34.7 13A2.4 2.9 0 1 1 39.5 13A2.4 2.9 0 1 1 34.7 13Z", 0xFFFFFFFF),
        Piece("M40.800000000000004 21.6A1.3 1.5 0 1 1 43.4 21.6A1.3 1.5 0 1 1 40.800000000000004 21.6Z", 0xFFFFFFFF),
        Piece("M30.0 13Q33.5 4.6 39.5 5Q45.5 4.6 49.0 13", 0xFF14141A, 4.4f),
        Piece("M30.0 13Q33.5 4.6 39.5 5Q45.5 4.6 49.0 13", 0xFFF2F2F5, 2.2f),
        Piece("M7 30.5L5.6 33M11 30.5L9.6 33M46.4 30.5L45 33M50.4 30.5L49 33", 0xFFFF7AC6, 1.2f),
        Piece("M26 31Q28 33 30 31", 0xFFF2F2F5, 1.3f),
    ),
    PLANET(
        28f, 42.5f, 13f, 700, 0xFFFFFFFF,
        Piece("M4.2 24.7A25 6 -18 0 1 51.8 9.3", 0xFF59D8FF, 1.6f),
        Piece("M15.5 17A12.5 12.5 0 1 1 40.5 17A12.5 12.5 0 1 1 15.5 17Z", 0xFF5B3FD6),
        Piece("M17.5 10.2A12.5 12.5 0 0 1 38.4 10.2Q28 14.5 17.5 10.2Z", 0xFF8E78FF),
        Piece("M16.4 21.6Q28 27 39.6 21.6A12.5 12.5 0 0 1 16.4 21.6Z", 0xFF4329B0),
        Piece("M4.2 24.7A25 6 -18 0 0 51.8 9.3", 0xFF59D8FF, 1.6f),
        Piece("M10.4 8A1.6 1.6 0 1 1 13.6 8A1.6 1.6 0 1 1 10.4 8Z", 0xFFFF7AC6),
        Piece("M48 24.4Q48 27 50.6 27Q48 27 48 29.6Q48 27 45.4 27Q48 27 48 24.4Z", 0xFFFFFFFF),
        Piece("M7 12.2Q7 14 8.8 14Q7 14 7 15.8Q7 14 5.2 14Q7 14 7 12.2Z", 0xFFFFFFFF),
    );

    @Composable
    fun Face(time: String) {
        val paths = remember(this) { pieces.map { PathParser().parsePathString(it.path).toPath() } }
        val written = rememberTime(time, high, weight)
        Canvas(Modifier.size(56.dp, 50.dp)) {
            scale(density, Offset.Zero) {
                pieces.forEachIndexed { i, piece ->
                    drawPath(paths[i], Color(piece.color), style = if (piece.line == 0f) Fill else Stroke(piece.line, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            drawTime(written, Offset(x, y), Color(ink))
        }
    }
}

@Composable
internal fun rememberTime(time: String, high: Float, weight: Int): TextLayoutResult {
    val measurer = rememberTextMeasurer(2)
    val family = MaterialTheme.typography.titleMedium.fontFamily
    val size = with(LocalDensity.current) { high.dp.toSp() }
    return remember(time, high, weight, family, size) {
        measurer.measure(time, TextStyle(fontFamily = family, fontSize = size, fontWeight = FontWeight(weight)), softWrap = false, maxLines = 1)
    }
}

/** Puts the middle of the digits themselves on [middle] (in dp), not the middle of their line. */
internal fun DrawScope.drawTime(time: TextLayoutResult, middle: Offset, color: Color) {
    val digits = time.layoutInput.style.fontSize.toPx() * DIGIT_HEIGHT
    drawText(time, color, Offset(middle.x * density - time.size.width / 2f, middle.y * density + digits / 2 - time.firstBaseline))
}

private const val DIGIT_HEIGHT = 0.727f
