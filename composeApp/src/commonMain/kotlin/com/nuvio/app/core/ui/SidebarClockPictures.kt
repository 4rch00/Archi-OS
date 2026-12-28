package com.nuvio.app.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** One shape of a picture, 56 wide and 50 high; [line] 0 fills it. */
private class Piece(val path: String, val color: Long, val line: Float = 0f)

/** Clocks made of a picture with the time in it. */
internal enum class PictureClock(
    private val top: Float, private val high: Float, private val wide: Float, private val line: Float, private val ink: Long,
    private val places: FloatArray, private vararg val pieces: Piece,
) {
    FILM(
        25f, 12.5f, 5.6f, 2.1f, 0xFFFFFFFF, floatArrayOf(10.5f, 20f, 32f, 41.5f),
        Piece("M5 20H51V45Q51 48 48 48H8Q5 48 5 45Z", 0xFF1C1C22),
        Piece("M5 20H51V45Q51 48 48 48H8Q5 48 5 45Z", 0xFFE8E8EC, 1.4f),
        Piece("M5 11.5L49 2L50.6 8.4L6.4 18Z", 0xFFE8E8EC),
        Piece("M13 9.8L18 8.7L16 15.5L11 16.6Z", 0xFF1C1C22),
        Piece("M24 7.4L29 6.3L27 13.1L22 14.2Z", 0xFF1C1C22),
        Piece("M35 5.0L40 3.9L38 10.8L33 11.8Z", 0xFF1C1C22),
        Piece("M5.8 17.6A1.7 1.7 0 1 1 9.2 17.6A1.7 1.7 0 1 1 5.8 17.6Z", 0xFFC1121F),
        Piece("M9 41.5H47", 0xFF5C5C66, 1f),
    ),
    SERIES(
        22.5f, 12f, 4.6f, 1.8f, 0xFF9FF3FF, floatArrayOf(11f, 18.2f, 27f, 34.2f),
        Piece("M19 2L28 11L37 2", 0xFF8D8D96, 1.6f),
        Piece("M16 45L13 49M40 45L43 49", 0xFF8D8D96, 2f),
        Piece("M9 11H47Q52 11 52 16V40Q52 45 47 45H9Q4 45 4 40V16Q4 11 9 11Z", 0xFF7A4B2B),
        Piece("M11 15H38Q41 15 41 18V38Q41 41 38 41H11Q8 41 8 38V18Q8 15 11 15Z", 0xFF0D2A33),
        Piece("M11 18.5Q12 17.5 14 17.5H20", 0xFF5FA9B8, 1f),
        Piece("M44.1 20A2.4 2.4 0 1 1 48.9 20A2.4 2.4 0 1 1 44.1 20Z", 0xFFE9C46A),
        Piece("M44.1 28A2.4 2.4 0 1 1 48.9 28A2.4 2.4 0 1 1 44.1 28Z", 0xFFE9C46A),
        Piece("M44.5 35H48.5M44.5 38H48.5", 0xFFE9C46A, 1f),
    ),
    SPORT(
        29.5f, 13f, 5.8f, 2.2f, 0xFFFFFFFF, floatArrayOf(9f, 18.4f, 31.8f, 41.2f),
        Piece("M6 24H50Q53 24 53 27V45Q53 48 50 48H6Q3 48 3 45V27Q3 24 6 24Z", 0xFF0E4A2A),
        Piece("M28 24V48", 0xFF2F7A4F, 1f),
        Piece("M21 36A7 7 0 1 1 35 36A7 7 0 1 1 21 36Z", 0xFF2F7A4F, 1f),
        Piece("M6 24H50Q53 24 53 27V45Q53 48 50 48H6Q3 48 3 45V27Q3 24 6 24Z", 0xFFE8E8EC, 1.4f),
        Piece("M18 11.5A10 10 0 1 1 38 11.5A10 10 0 1 1 18 11.5Z", 0xFFF4F4F6),
        Piece("M28.0 7.7L31.6 10.3L30.2 14.6L25.8 14.6L24.4 10.3Z", 0xFF17171C),
        Piece("M28.0 7.7L28.0 3.9", 0xFF17171C, 1f),
        Piece("M31.6 10.3L35.2 9.2", 0xFF17171C, 1f),
        Piece("M30.2 14.6L32.5 17.6", 0xFF17171C, 1f),
        Piece("M25.8 14.6L23.5 17.6", 0xFF17171C, 1f),
        Piece("M24.4 10.3L20.8 9.2", 0xFF17171C, 1f),
        Piece("M28.0 4.8L26.2 3.5L26.9 1.4L29.1 1.4L29.8 3.5Z", 0xFF17171C),
        Piece("M34.4 9.4L35.1 7.3L37.3 7.3L38.0 9.4L36.2 10.7Z", 0xFF17171C),
        Piece("M31.9 16.9L34.2 16.9L34.9 19.0L33.1 20.4L31.2 19.0Z", 0xFF17171C),
        Piece("M24.1 16.9L24.8 19.0L22.9 20.4L21.1 19.0L21.8 16.9Z", 0xFF17171C),
        Piece("M21.6 9.4L19.8 10.7L18.0 9.4L18.7 7.3L20.9 7.3Z", 0xFF17171C),
    ),
    COMIC(
        19.5f, 12f, 4.6f, 2f, 0xFF14141A, floatArrayOf(13.4f, 20.8f, 30.8f, 38.2f),
        Piece("M32.3 3.5L36.6 11.9L44.0 11.0L44.7 17.4L55.2 19.1L48.1 25.9L52.1 31.4L45.6 34.6L48.1 43.5L38.0 40.8L33.9 46.2L27.8 42.4L19.4 48.1L18.1 39.1L10.6 38.1L12.1 31.7L2.6 27.6L11.6 22.8L9.5 16.5L16.9 15.0L17.3 5.9L26.2 11.0Z", 0xFFC1121F),
        Piece("M30.7 1.9L35.0 10.3L42.4 9.4L43.1 15.8L53.6 17.5L46.5 24.3L50.5 29.8L44.0 33.0L46.5 41.9L36.4 39.2L32.3 44.6L26.2 40.8L17.8 46.5L16.5 37.5L9.0 36.5L10.5 30.1L1.0 26.0L10.0 21.2L7.9 14.9L15.3 13.4L15.7 4.3L24.6 9.4Z", 0xFFFFD60A),
        Piece("M30.7 1.9L35.0 10.3L42.4 9.4L43.1 15.8L53.6 17.5L46.5 24.3L50.5 29.8L44.0 33.0L46.5 41.9L36.4 39.2L32.3 44.6L26.2 40.8L17.8 46.5L16.5 37.5L9.0 36.5L10.5 30.1L1.0 26.0L10.0 21.2L7.9 14.9L15.3 13.4L15.7 4.3L24.6 9.4Z", 0xFF14141A, 1.5f),
        Piece("M19.1 14A0.9 0.9 0 1 1 20.9 14A0.9 0.9 0 1 1 19.1 14Z", 0xFFF59E0B),
        Piece("M23.1 13A0.9 0.9 0 1 1 24.9 13A0.9 0.9 0 1 1 23.1 13Z", 0xFFF59E0B),
        Piece("M27.1 12.5A0.9 0.9 0 1 1 28.9 12.5A0.9 0.9 0 1 1 27.1 12.5Z", 0xFFF59E0B),
        Piece("M31.1 13A0.9 0.9 0 1 1 32.9 13A0.9 0.9 0 1 1 31.1 13Z", 0xFFF59E0B),
        Piece("M35.1 14A0.9 0.9 0 1 1 36.9 14A0.9 0.9 0 1 1 35.1 14Z", 0xFFF59E0B),
        Piece("M19.1 37A0.9 0.9 0 1 1 20.9 37A0.9 0.9 0 1 1 19.1 37Z", 0xFFF59E0B),
        Piece("M23.1 38A0.9 0.9 0 1 1 24.9 38A0.9 0.9 0 1 1 23.1 38Z", 0xFFF59E0B),
        Piece("M27.1 38.5A0.9 0.9 0 1 1 28.9 38.5A0.9 0.9 0 1 1 27.1 38.5Z", 0xFFF59E0B),
        Piece("M31.1 38A0.9 0.9 0 1 1 32.9 38A0.9 0.9 0 1 1 31.1 38Z", 0xFFF59E0B),
        Piece("M35.1 37A0.9 0.9 0 1 1 36.9 37A0.9 0.9 0 1 1 35.1 37Z", 0xFFF59E0B),
    ),
    ANIME(
        37.5f, 10f, 5f, 1.7f, 0xFFFF9AD5, floatArrayOf(13f, 21f, 31f, 39f),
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
    );

    @Composable
    fun Face(hour: Int, minute: Int) {
        val paths = remember(this) { pieces.map { PathParser().parsePathString(it.path).toPath() } }
        Canvas(Modifier.size(56.dp, 50.dp)) {
            scale(density, Offset.Zero) {
                pieces.forEachIndexed { i, piece ->
                    drawPath(paths[i], Color(piece.color), style = if (piece.line == 0f) Fill else Stroke(piece.line, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                listOf(hour / 10, hour % 10, minute / 10, minute % 10).forEachIndexed { i, digit ->
                    led(digit, Offset(places[i], top), wide, high, line, Color(ink), Color.Transparent)
                }
                val middle = (places[1] + wide + places[2]) / 2
                for (y in listOf(0.3f, 0.7f)) drawCircle(Color(ink), line * 0.55f, Offset(middle, top + high * y))
            }
        }
    }
}
