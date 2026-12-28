package com.nuvio.app.core.ui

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

private val Blood = Color(0xFFC1121F)
private val DarkBlood = Color(0xFF5A0A12)
private val Glow = Color(0xFF9D7BFF)
private val Gold = Color(0xFFE9C46A)
private val Night = Color(0xFF0B0B0F)

/** Which of the seven bars are lit: top, upper right, lower right, bottom, lower left, upper left, middle. */
private val Bars = intArrayOf(0b0111111, 0b0000110, 0b1011011, 0b1001111, 0b1100110, 0b1101101, 0b1111101, 0b0000111, 0b1111111, 0b1101111)

internal fun DrawScope.led(digit: Int, at: Offset, w: Float, h: Float, line: Float, on: Color, off: Color) {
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

/** Digits that bleed, over a red moon. */
@Composable
internal fun BloodClock(hour: Int, minute: Int) = Canvas(Modifier.size(54.dp, 58.dp)) {
    val moon = Offset(size.width / 2, 24.dp.toPx())
    drawCircle(Brush.radialGradient(listOf(DarkBlood, Color.Transparent), moon, 28.dp.toPx()), 28.dp.toPx(), moon)
    drawCircle(DarkBlood, 19.dp.toPx(), moon)
    drawCircle(Color(0x33000000), 4.dp.toPx(), moon + Offset(-8.dp.toPx(), -9.dp.toPx()))
    drawCircle(Color(0x33000000), 2.5f.dp.toPx(), moon + Offset(9.dp.toPx(), -11.dp.toPx()))
    val h = 17.dp.toPx()
    val top = moon.y - h / 2 + 2.dp.toPx()
    val pale = Color(0xFFF4E9E9)
    listOf(hour / 10 to 5f, hour % 10 to 16f, minute / 10 to 31f, minute % 10 to 42f).forEachIndexed { i, (digit, x) ->
        led(digit, Offset(x.dp.toPx(), top), 7.dp.toPx(), h, 2.6f.dp.toPx(), pale, Color.Transparent)
        // Every minute the drops hang a little differently.
        val drop = (6 + (minute * 7 + i * 5) % 13).dp.toPx()
        val from = Offset((x + if (i % 2 == 0) 7f else 1.5f).dp.toPx(), top + h)
        drawLine(Blood, from, from + Offset(0f, drop), 2.2f.dp.toPx(), StrokeCap.Round)
        drawCircle(Blood, 2.1f.dp.toPx(), from + Offset(0f, drop))
    }
    for (y in listOf(0.3f, 0.7f)) drawCircle(pale, 1.4f.dp.toPx(), Offset(size.width / 2, top + h * y))
    bat(Offset(11.dp.toPx(), 6.dp.toPx()), 6.dp.toPx())
    bat(Offset(45.dp.toPx(), 9.dp.toPx()), 4.5f.dp.toPx())
}

private fun DrawScope.bat(at: Offset, half: Float) = drawPath(
    Path().apply {
        moveTo(at.x, at.y + half * 0.5f)
        quadraticTo(at.x - half * 0.4f, at.y + half * 0.05f, at.x - half, at.y + half * 0.35f)
        quadraticTo(at.x - half * 0.8f, at.y - half * 0.4f, at.x - half * 0.2f, at.y - half * 0.15f)
        lineTo(at.x - half * 0.14f, at.y - half * 0.42f)
        lineTo(at.x, at.y - half * 0.22f)
        lineTo(at.x + half * 0.14f, at.y - half * 0.42f)
        lineTo(at.x + half * 0.2f, at.y - half * 0.15f)
        quadraticTo(at.x + half * 0.8f, at.y - half * 0.4f, at.x + half, at.y + half * 0.35f)
        quadraticTo(at.x + half * 0.4f, at.y + half * 0.05f, at.x, at.y + half * 0.5f)
        close()
    },
    Color(0xFF8D8D96),
)

/** The time between a vampire's teeth. */
@Composable
internal fun FangsClock(hour: Int, minute: Int) = Canvas(Modifier.size(56.dp, 50.dp)) {
    fun x(v: Float) = v.dp.toPx()
    val mouth = Path().apply {
        moveTo(x(3f), x(17f)); cubicTo(x(10f), x(6f), x(22f), x(4f), x(28f), x(9f)); cubicTo(x(34f), x(4f), x(46f), x(6f), x(53f), x(17f))
        cubicTo(x(50f), x(40f), x(40f), x(47f), x(28f), x(47f)); cubicTo(x(16f), x(47f), x(6f), x(40f), x(3f), x(17f)); close()
    }
    drawPath(mouth, Color(0xFF16060A))
    clipTo(mouth) {
        for (i in 0 until 6) drawRoundRect(Color(0xFFE9E4DC), Offset(x(10.4f + i * 6f), x(5f)), Size(x(5.3f), x(12f)), CornerRadius(x(2f)))
        for (left in listOf(12f, 36f)) drawPath(
            Path().apply { moveTo(x(left), x(9f)); lineTo(x(left + 8f), x(9f)); quadraticTo(x(left + 7.4f), x(20f), x(left + 4f), x(27f)); quadraticTo(x(left + 0.6f), x(20f), x(left), x(9f)); close() },
            Color.White,
        )
    }
    drawPath(mouth, Blood, style = Stroke(x(3f)))
    // One drop, a little further down every minute.
    val drop = 29f + minute % 10 * 0.6f
    drawLine(Blood, Offset(x(40f), x(26f)), Offset(x(40f), x(drop)), x(1.4f), StrokeCap.Round)
    drawCircle(Blood, x(1.5f), Offset(x(40f), x(drop)))
    listOf(hour / 10 to 14.5f, hour % 10 to 21.5f, minute / 10 to 31.5f, minute % 10 to 38.5f).forEach { (digit, at) ->
        led(digit, Offset(x(at), x(31.5f)), x(4f), x(9f), x(1.5f), Color.White, Color.Transparent)
    }
    for (y in listOf(0.3f, 0.7f)) drawCircle(Color.White, x(0.8f), Offset(x(28.5f), x(31.5f + 9f * y)))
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

/** An hourglass for the hour that runs, with the time under it. */
@Composable
internal fun SandClock(hour: Int, minute: Int, text: Color) = Canvas(Modifier.size(54.dp, 60.dp)) {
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
    val h = 9.5f.dp.toPx()
    val down = 46.dp.toPx()
    listOf(hour / 10 to 12f, hour % 10 to 19.5f, minute / 10 to 30f, minute % 10 to 37.5f).forEach { (digit, at) ->
        led(digit, Offset(at.dp.toPx(), down), 4.4f.dp.toPx(), h, 1.4f.dp.toPx(), text, Color.Transparent)
    }
    for (y in listOf(0.3f, 0.7f)) drawCircle(text, 0.8f.dp.toPx(), Offset(size.width / 2, down + h * y))
}

private inline fun DrawScope.clipTo(path: Path, draw: DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipPath(path)
    draw()
    drawContext.canvas.restore()
}
