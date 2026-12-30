package com.nuvio.tv.ui.components

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L

/** Where the menu comes in on this TV: a list on the left, or a bar at the top. */
object MenuPlace {
    private var top by mutableStateOf<Boolean?>(null)
    private fun store(context: Context) = context.getSharedPreferences("menu_place", Context.MODE_PRIVATE)
    fun atTop(context: Context): Boolean = top ?: store(context).getBoolean("top", false)
    fun setTop(context: Context, on: Boolean) {
        top = on
        store(context).edit().putBoolean("top", on).apply()
    }
}

/** The clocks to choose from, the same as on the PC. */
enum class ClockStyle(@param:StringRes val label: Int?, internal val word: String = "Alucard") {
    SIMPLE(R.string.clock_simple),
    STACKED(R.string.clock_stacked),
    CALENDAR(R.string.clock_calendar),
    HANDS(R.string.clock_hands),
    RING(R.string.clock_ring),
    LED(null, "Digital"),
    NEON(null, "Neon"),
    BLOOD(null, "Blood moon"),
    FANGS(null, "Vampire teeth"),
    MAGIC(null, "Magic circle"),
    SAND(null, "Hourglass"),
    PILOT(null, "Cockpit"),
    PLANET(null, "Planet"),
    FILM(null, "Movie"),
    SERIES(null, "Series"),
    SPORT(null, "Sports"),
    COMIC(null, "Comic"),
    ANIME(null, "Anime"),
    /** Upside down at any hour. */
    HANGING(null, "Alucard asleep"),
    /** His name needs no translation. */
    ALUCARD(null);

    companion object {
        private fun store(context: Context) = context.getSharedPreferences("home_clock", Context.MODE_PRIVATE)
        private var now by mutableStateOf<ClockStyle?>(null)

        /** Everything that shows it follows a change at once. */
        fun chosen(context: Context): ClockStyle = now ?: (store(context).getString("style", null).let { name -> entries.firstOrNull { it.name == name } } ?: ALUCARD)
        fun choose(context: Context, style: ClockStyle) {
            now = style
            store(context).edit().putString("style", style.name).apply()
        }

        /** The next one, for switching with a single press. */
        fun next(context: Context) = choose(context, entries[(chosen(context).ordinal + 1) % entries.size])
    }
}

private class Now(at: LocalDateTime, day24: Boolean) {
    val hour = at.hour
    val minute = at.minute
    val hours: String = at.format(DateTimeFormatter.ofPattern(if (day24) "HH" else "h"))
    val minutes: String = at.format(DateTimeFormatter.ofPattern("mm"))
    val time = "$hours:$minutes"
    val shownHour = hours.toIntOrNull() ?: hour
    val day = at.dayOfMonth.toString()
    val weekday: String = at.format(DateTimeFormatter.ofPattern("EEE")).trimEnd('.').take(3)
}

/** Wakes up once a minute, exactly when the time changes. */
@Composable
private fun rememberNow(): Now {
    val context = LocalContext.current
    val now by produceState(Now(LocalDateTime.now(), DateFormat.is24HourFormat(context)), context) {
        while (true) {
            delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS)
            value = Now(LocalDateTime.now(), DateFormat.is24HourFormat(context))
        }
    }
    return now
}

/** The clock in the corner of the start page. */
@Composable
fun HomeClock(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // The bar at the top brings its own clock.
    if (MenuPlace.atTop(context) && com.nuvio.tv.LocalSidebarExpanded.current) return
    // Dark ground, so it can be read on a bright picture too.
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xD9140D11), Color(0xE60B080A))), shape)
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) { ClockFace(ClockStyle.chosen(context)) }
}

/** One clock with the real time. */
@Composable
internal fun ClockFace(style: ClockStyle) {
    val now = rememberNow()
    val strong = NuvioTheme.colors.TextPrimary
    val soft = NuvioTheme.colors.TextSecondary
    val ground = NuvioTheme.colors.BackgroundCard
    when (style) {
        ClockStyle.SIMPLE -> Digits(now.time, 18, strong)
        ClockStyle.STACKED -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Digits(now.hours, 26, strong, FontWeight.Bold)
            Digits(now.minutes, 26, soft, FontWeight.Light)
        }
        ClockStyle.CALENDAR -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Digits(now.time, 18, strong)
            Column(Modifier.width(38.dp).clip(RoundedCornerShape(9.dp)).background(ground), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().background(strong), contentAlignment = Alignment.Center) { Digits(now.weekday, 9, NuvioTheme.colors.Background, FontWeight.Bold) }
                Digits(now.day, 19, strong, FontWeight.Bold)
            }
        }
        ClockStyle.HANDS -> Canvas(Modifier.size(46.dp)) {
            val radius = size.minDimension / 2
            drawCircle(ground)
            drawCircle(soft, radius - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            repeat(12) { mark ->
                rotate(mark * 30f) { drawLine(soft, Offset(center.x, 4.dp.toPx()), Offset(center.x, (if (mark % 3 == 0) 7f else 5.5f) * density), 1.2.dp.toPx(), StrokeCap.Round) }
            }
            rotate((now.hour % 12 + now.minute / 60f) * 30f) { drawLine(strong, center, Offset(center.x, center.y - radius * 0.46f), 2.6.dp.toPx(), StrokeCap.Round) }
            rotate(now.minute * 6f) { drawLine(strong, center, Offset(center.x, center.y - radius * 0.7f), 1.7.dp.toPx(), StrokeCap.Round) }
            drawCircle(strong, 2.2.dp.toPx())
        }
        // The ring fills up over the hour.
        ClockStyle.RING -> Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(54.dp)) {
                val line = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                val inset = Offset(line.width / 2, line.width / 2)
                val area = Size(size.width - line.width, size.height - line.width)
                drawArc(ground, 0f, 360f, false, inset, area, style = line)
                drawArc(strong, -90f, now.minute * 6f, false, inset, area, style = line)
            }
            Digits(now.time, 13, strong)
        }
        ClockStyle.LED -> LedClock(now.shownHour, now.minute, Color(0xFFFF3B30))
        ClockStyle.NEON -> LedClock(now.shownHour, now.minute, Color(0xFF3DF5E4))
        ClockStyle.BLOOD -> PictureClock.BLOOD.Face(now.time)
        ClockStyle.FANGS -> PictureClock.FANGS.Face(now.time)
        ClockStyle.FILM -> PictureClock.FILM.Face(now.time)
        ClockStyle.SERIES -> PictureClock.SERIES.Face(now.time)
        ClockStyle.SPORT -> PictureClock.SPORT.Face(now.time)
        ClockStyle.COMIC -> PictureClock.COMIC.Face(now.time)
        ClockStyle.ANIME -> PictureClock.ANIME.Face(now.time)
        ClockStyle.PLANET -> PictureClock.PLANET.Face(now.time)
        ClockStyle.PILOT -> PilotClock(now.time, now.minute)
        ClockStyle.MAGIC -> MagicClock(now.hour, now.minute)
        ClockStyle.SAND -> SandClock(now.time, now.minute, strong)
        ClockStyle.HANGING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AlucardByTheClock(12, height = 42.dp)
            Digits(now.time, 18, strong)
        }
        ClockStyle.ALUCARD -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AlucardByTheClock(now.hour, height = 42.dp)
            Digits(now.time, 18, strong)
        }
    }
}

/** Digits of one width, so the time does not twitch when it changes. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Digits(text: String, size: Int, color: Color, weight: FontWeight = FontWeight.SemiBold) = Text(
    text, color = color, maxLines = 1, softWrap = false,
    style = MaterialTheme.typography.titleMedium.copy(fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = weight, fontFeatureSettings = "tnum"),
)
