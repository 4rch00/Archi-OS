package com.nuvio.tv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// The drawn clocks. They stand still between two minutes, so they cost nothing.

private val Beam = Color(0xFF59D8FF)
private val Glow = Color(0xFF9D7BFF)
private val Gold = Color(0xFFE9C46A)
private val Night = Color(0xFF0B0B0F)

/** Which of the seven bars are lit: top, upper right, lower right, bottom, lower left, upper left, middle. */
private val Bars = intArrayOf(0b0111111, 0b0000110, 0b1011011, 0b1001111, 0b1100110, 0b1101101, 0b1111101, 0b0000111, 0b1111111, 0b1101111)

private fun DrawScope.led(digit: Int, at: Offset, w: Float, h: Float, line: Float, on: Color, off: Color) {
    val gap = line * 0.62f
    val m = h / 2
    val ends = listOf(
        Offset(gap, 0f) to Offset(w - gap, 0f), Offset(w, gap) to Offset(w, m - gap), Offset(w, m + gap) to Offset(w, h - gap),
        Offset(gap, h) to Offset(w - gap, h), Offset(0f, m + gap) to Offset(0f, h - gap), Offset(0f, gap) to Offset(0f, m - gap),
        Offset(gap, m) to Offset(w - gap, m),
    )
    // The dark bars first, so the lit ones lie on top.
    for (lit in listOf(false, true)) ends.forEachIndexed { bar, (from, to) ->
        if ((Bars[digit] shr bar and 1 == 1) == lit) drawLine(if (lit) on else off, at + from, at + to, line, StrokeCap.Round)
    }
}

/** Four digits in one row, as on an old alarm clock. */
@Composable
internal fun LedClock(hour: Int, minute: Int, on: Color) = Canvas(Modifier.size(54.dp, 28.dp)) {
    drawRoundRect(Night, cornerRadius = CornerRadius(6.dp.toPx()))
    val w = 6.5f.dp.toPx()
    val h = 15.dp.toPx()
    val top = (size.height - h) / 2
    val line = 2.1f.dp.toPx()
    listOf(hour / 10 to 6f, hour % 10 to 16f, minute / 10 to 31.5f, minute % 10 to 41.5f).forEach { (digit, x) ->
        led(digit, Offset(x.dp.toPx(), top), w, h, line, on, on.copy(alpha = 0.09f))
    }
    for (y in listOf(0.3f, 0.7f)) drawCircle(on, 1.2f.dp.toPx(), Offset(size.width / 2, top + h * y))
}

/** A magic circle: the long hand is a beam, the short one a star. */
@Composable
internal fun MagicClock(hour: Int, minute: Int) = Canvas(Modifier.size(54.dp)) {
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(Glow.copy(alpha = 0.45f), Color.Transparent), center, r), r)
    drawCircle(Glow, r - 2.dp.toPx(), style = Stroke(1.2f.dp.toPx()))
    drawCircle(Glow.copy(alpha = 0.6f), r - 7.dp.toPx(), style = Stroke(0.8f.dp.toPx()))
    // A star with seven points in one stroke, turning on with the hours.
    val inner = r - 7.dp.toPx()
    val star = Path().apply {
        repeat(7) { k ->
            val angle = k * 3 * 2 * PI.toFloat() / 7
            val x = center.x + inner * sin(angle)
            val y = center.y - inner * cos(angle)
            if (k == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    rotate(hour * 30f) { drawPath(star, Glow.copy(alpha = 0.5f), style = Stroke(0.9f.dp.toPx())) }
    repeat(12) { mark ->
        rotate(mark * 30f) { drawCircle(if (mark == hour % 12) Gold else Glow, (if (mark % 3 == 0) 1.4f else 0.8f).dp.toPx(), Offset(center.x, 4.5f.dp.toPx())) }
    }
    rotate(minute * 6f) {
        val tip = Offset(center.x, 8.dp.toPx())
        drawLine(Glow.copy(alpha = 0.4f), center, tip, 4.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White, center, tip, 1.4f.dp.toPx(), StrokeCap.Round)
    }
    rotate((hour % 12 + minute / 60f) * 30f) {
        val tip = Offset(center.x, center.y - r * 0.44f)
        drawLine(Gold, center, tip, 2.dp.toPx(), StrokeCap.Round)
        star(tip, 4.2f.dp.toPx(), Gold)
    }
    drawCircle(Color.White, 1.8f.dp.toPx())
}

private fun DrawScope.star(at: Offset, r: Float, color: Color) = drawPath(
    Path().apply {
        moveTo(at.x, at.y - r)
        quadraticTo(at.x, at.y, at.x + r, at.y)
        quadraticTo(at.x, at.y, at.x, at.y + r)
        quadraticTo(at.x, at.y, at.x - r, at.y)
        quadraticTo(at.x, at.y, at.x, at.y - r)
        close()
    },
    color,
)

/** The view of a pilot: the bright arc fills up over the hour. */
@Composable
internal fun PilotClock(time: String, minute: Int) {
    val written = rememberTime(time, 12f, 600)
    Canvas(Modifier.size(56.dp)) {
        val r = size.minDimension / 2
        fun arc(radius: Float, from: Float, by: Float, width: Float, color: Color) =
            drawArc(color, from, by, false, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2), style = Stroke(width.dp.toPx(), cap = StrokeCap.Butt))
        drawCircle(Brush.radialGradient(listOf(Beam.copy(alpha = 0.22f), Color.Transparent), center, r), r)
        for (from in listOf(-80f, 10f, 100f, 190f)) arc(r - 1.5f.dp.toPx(), from, 70f, 1.6f, Beam.copy(alpha = 0.55f))
        repeat(60) { mark ->
            val on = mark <= minute
            rotate(mark * 6f) { drawLine(if (on) Beam else Beam.copy(alpha = 0.2f), Offset(center.x, 4.5f.dp.toPx()), Offset(center.x, 7.5f.dp.toPx()), 1.dp.toPx()) }
        }
        rotate(minute * 6f) { drawCircle(Color.White, 1.7f.dp.toPx(), Offset(center.x, 6.dp.toPx())) }
        for (from in listOf(-40f, 140f)) arc(r - 10.dp.toPx(), from, 80f, 1f, Beam.copy(alpha = 0.7f))
        drawTime(written, Offset(28f, 28f), Color.White)
    }
}

/** An hourglass for the hour that runs, with the time under it. */
@Composable
internal fun SandClock(time: String, minute: Int, text: Color) {
    val written = rememberTime(time, 12.5f, 600)
    Canvas(Modifier.size(54.dp, 58.dp)) {
    val x = size.width / 2
    val top = 3.dp.toPx()
    val end = 37.dp.toPx()
    val mid = (top + end) / 2
    val w = 11.dp.toPx()
    val glass = Path().apply {
        moveTo(x - w, top); cubicTo(x - w, mid - 4.dp.toPx(), x - 1.5f.dp.toPx(), mid - 4.dp.toPx(), x - 1.5f.dp.toPx(), mid)
        cubicTo(x - 1.5f.dp.toPx(), mid + 4.dp.toPx(), x - w, mid + 4.dp.toPx(), x - w, end); lineTo(x + w, end)
        cubicTo(x + w, mid + 4.dp.toPx(), x + 1.5f.dp.toPx(), mid + 4.dp.toPx(), x + 1.5f.dp.toPx(), mid)
        cubicTo(x + 1.5f.dp.toPx(), mid - 4.dp.toPx(), x + w, mid - 4.dp.toPx(), x + w, top); close()
    }
    val gone = minute / 60f
    val sand = Brush.verticalGradient(listOf(Gold, Glow), top, end)
    clipTo(glass) {
        val upper = top + 3.dp.toPx() + (mid - top - 3.dp.toPx()) * gone
        drawRect(sand, Offset(0f, upper), Size(size.width, mid - upper))
        val lower = end - (end - mid - 4.dp.toPx()) * (0.12f + 0.88f * gone)
        drawRect(sand, Offset(0f, lower), Size(size.width, end - lower))
    }
    drawLine(Gold, Offset(x, mid), Offset(x, end - 2.dp.toPx()), 1.dp.toPx())
    drawPath(glass, Color(0x88FFFFFF), style = Stroke(1.1f.dp.toPx()))
    for (y in listOf(top, end)) drawLine(Gold, Offset(x - w - 2.dp.toPx(), y), Offset(x + w + 2.dp.toPx(), y), 2.4f.dp.toPx(), StrokeCap.Round)
    star(Offset(7.dp.toPx(), 12.dp.toPx()), 3.4f.dp.toPx(), Glow)
    star(Offset(47.dp.toPx(), 27.dp.toPx()), 2.8f.dp.toPx(), Gold)
    drawTime(written, Offset(27f, 50f), text)
    }
}

private inline fun DrawScope.clipTo(path: Path, draw: DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipPath(path)
    draw()
    drawContext.canvas.restore()
}
