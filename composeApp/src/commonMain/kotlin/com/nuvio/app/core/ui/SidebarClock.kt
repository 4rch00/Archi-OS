package com.nuvio.app.core.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.settings.ThemeSettingsRepository
import kotlin.time.Clock
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.alucard
import nuvio.composeapp.generated.resources.alucard_sleeping
import nuvio.composeapp.generated.resources.clock_calendar
import nuvio.composeapp.generated.resources.clock_change
import nuvio.composeapp.generated.resources.clock_hands
import nuvio.composeapp.generated.resources.clock_ring
import nuvio.composeapp.generated.resources.clock_simple
import nuvio.composeapp.generated.resources.clock_stacked
import nuvio.composeapp.generated.resources.clock_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val MINUTE_MS = 60_000L

/** The local time, written after a pattern such as "HH:mm". */
internal expect fun formatNow(pattern: String): String

/** The clocks to choose from. [height] is the room each one needs at the bottom of the menu. */
enum class ClockStyle(val key: String, internal val label: StringResource?, internal val height: Dp, internal val word: String = "Alucard") {
    SIMPLE("simple", Res.string.clock_simple, 38.dp),
    STACKED("stacked", Res.string.clock_stacked, 56.dp),
    CALENDAR("calendar", Res.string.clock_calendar, 64.dp),
    HANDS("hands", Res.string.clock_hands, 46.dp),
    RING("ring", Res.string.clock_ring, 50.dp),
    LED("led", null, 30.dp, "Digital"),
    NEON("neon", null, 30.dp, "Neon"),
    BLOOD("blood", null, 52.dp, "Blood moon"),
    FANGS("fangs", null, 52.dp, "Vampire teeth"),
    MAGIC("magic", null, 56.dp, "Magic circle"),
    SAND("sand", null, 60.dp, "Hourglass"),
    PILOT("pilot", null, 58.dp, "Cockpit"),
    PLANET("planet", null, 52.dp, "Planet"),
    FILM("film", null, 52.dp, "Movie"),
    SERIES("series", null, 52.dp, "Series"),
    SPORT("sport", null, 52.dp, "Sports"),
    COMIC("comic", null, 52.dp, "Comic"),
    ANIME("anime", null, 52.dp, "Anime"),
    /** Upside down at any hour. */
    HANGING("hanging", null, 66.dp, "Alucard asleep"),
    /** His name needs no translation. */
    ALUCARD("alucard", null, 66.dp);

    companion object {
        fun fromKey(key: String?): ClockStyle = entries.firstOrNull { it.key == key?.substringBefore('@') } ?: ALUCARD
    }

    /** The colour the day is written in beside it; null for the clocks without one of their own. */
    internal val accent: Color? get() = when (this) {
        LED, BLOOD, FANGS, ALUCARD, HANGING -> Color(0xFFFF5A52)
        NEON -> Color(0xFF3DF5E4)
        MAGIC, PLANET -> Color(0xFFB39BFF)
        SAND -> Color(0xFFE9C46A)
        PILOT, SERIES -> Color(0xFF59D8FF)
        SPORT -> Color(0xFF5FCB8E)
        COMIC -> Color(0xFFFFD60A)
        ANIME -> Color(0xFFFF9AD5)
        else -> null
    }

    /** This clock, or the simple one where [room] is short; null when none fits. */
    internal fun fitting(room: Dp): ClockStyle? = listOf(this, SIMPLE).firstOrNull { it.height <= room }
}

/** Where the clock is: under the icons, over the profile picture, or nowhere. Kept behind the style ("ring@top"). */
enum class ClockPlace(val key: String, internal val label: String) {
    TOP("top", "At the top"),
    BOTTOM("", "At the bottom"),
    OFF("off", "Hidden");

    companion object {
        fun fromKey(key: String?): ClockPlace = entries.firstOrNull { it.key == key.orEmpty().substringAfter('@', "") } ?: BOTTOM
    }
}

private class Now(text: String) {
    private val parts = text.split('|')
    val time = parts[0]
    val hour = time.substringBefore(':').toIntOrNull() ?: 0
    val minute = time.substringAfter(':').toIntOrNull() ?: 0
    val weekday = parts[1]
    val date = parts[2]
    val day = parts[3]
    /** "So" from "So.", never longer than three letters. */
    val shortWeekday = parts[4].trimEnd('.').take(3)
}

/** Wakes up once a minute, exactly when the time changes. */
@Composable
private fun rememberNow(): Now {
    val pattern = if (Locale.current.language == "de") "HH:mm|EEEE|d. MMMM|d|EEE" else "HH:mm|EEEE|d MMMM|d|EEE"
    val now by produceState(formatNow(pattern), pattern) {
        while (true) {
            value = formatNow(pattern)
            delay(MINUTE_MS - Clock.System.now().toEpochMilliseconds() % MINUTE_MS)
        }
    }
    return remember(now) { Now(now) }
}

/**
 * The clock in the menu; the opened menu adds the day in words beside it. A click offers the other
 * clocks and places. [narrow] is the width of the closed menu. Hidden, the opened menu still offers it back.
 */
@Composable
internal fun SidebarClock(expanded: Boolean, narrow: Dp, style: ClockStyle, hidden: Boolean, modifier: Modifier = Modifier) {
    val chosen by remember { ThemeSettingsRepository.clockStyle }.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    if (hidden) {
        AnimatedVisibility(expanded, modifier, enter = fadeIn(tween(160, delayMillis = 80)), exit = fadeOut(tween(80))) {
            Text(
                tr("Show the clock"), Modifier.clickable { choosing = true }.padding(horizontal = 20.dp, vertical = 10.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.nuvio.colors.textMuted, maxLines = 1, softWrap = false,
            )
        }
        if (choosing) ClockSheet(chosen, rememberNow()) { choosing = false }
        return
    }
    val now = rememberNow()
    // Opened, clock and day are one card in the colour of the clock.
    val card by androidx.compose.animation.core.animateFloatAsState(if (expanded) 1f else 0f, tween(140), label = "clockCard")
    val ground = MaterialTheme.nuvio.colors.surfaceCard
    val accent = style.accent ?: MaterialTheme.nuvio.colors.textPrimary
    Row(
        modifier.height(style.height).then(if (expanded) Modifier.fillMaxWidth() else Modifier)
            .drawBehind {
                if (card == 0f) return@drawBehind
                val side = 8.dp.toPx()
                val over = 5.dp.toPx()
                val at = Offset(side, -over)
                val area = androidx.compose.ui.geometry.Size((size.width - side * 2).coerceAtLeast(0f), size.height + over * 2)
                val round = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx())
                drawRoundRect(ground, at, area, round, alpha = card)
                drawRoundRect(accent, at, area, round, Stroke(1.dp.toPx()), alpha = 0.28f * card)
            }
            .clickable(onClickLabel = stringResource(Res.string.clock_change)) { choosing = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(narrow), contentAlignment = Alignment.Center) { ClockFace(style, now) }
        AnimatedVisibility(expanded, enter = fadeIn(tween(160, delayMillis = 80)), exit = fadeOut(tween(80))) {
            Column(Modifier.padding(start = 4.dp, end = 14.dp)) {
                Text(now.weekday, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = accent, maxLines = 1, softWrap = false)
                // The calendar page has the day on it already: only the month is missing there.
                Text(if (style == ClockStyle.CALENDAR) now.date.substringAfter(' ') else now.date, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.nuvio.colors.textMuted, maxLines = 1, softWrap = false)
            }
        }
    }
    if (choosing) ClockSheet(chosen, now) { choosing = false }
}

/** All clocks side by side, showing the real time. The choice counts at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockSheet(chosen: ClockStyle, now: Now, onDismiss: () -> Unit) {
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(Res.string.clock_title),
            Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        )
        val place by remember { ThemeSettingsRepository.clockPlace }.collectAsStateWithLifecycle()
        Row(Modifier.padding(horizontal = 24.dp).padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ClockPlace.entries.forEach { one ->
                val on = one == place
                Text(
                    tr(one.label),
                    Modifier.clip(RoundedCornerShape(999.dp)).background(if (on) MaterialTheme.nuvio.colors.textPrimary else MaterialTheme.nuvio.colors.surfaceCard)
                        .clickable { ThemeSettingsRepository.setClockPlace(one) }.padding(horizontal = 18.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.nuvio.colors.textInverse else MaterialTheme.nuvio.colors.textPrimary, maxLines = 1,
                )
            }
        }
        ClockChoice(chosen, now)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClockChoice(chosen: ClockStyle, now: Now) {
    val colors = MaterialTheme.nuvio.colors
    FlowRow(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Alucard goes first: he used to stand in the last row, where nobody saw him.
        ClockStyle.entries.sortedBy { it != ClockStyle.ALUCARD && it != ClockStyle.HANGING }.forEach { style ->
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier.width(112.dp).clip(shape).background(colors.surfaceCard)
                    .border(2.dp, if (style == chosen) colors.textPrimary else Color.Transparent, shape)
                    .clickable { ThemeSettingsRepository.setClockStyle(style) }.padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.height(68.dp), contentAlignment = Alignment.Center) { ClockFace(style, now) }
                Text(style.label?.let { stringResource(it) } ?: tr(style.word), style = MaterialTheme.typography.labelLarge, color = colors.textPrimary, maxLines = 1)
            }
        }
    }
}

/** For the pictures of the pages: all clocks at once. */
@Composable
internal fun ClockOverview() = ClockChoice(ClockStyle.SIMPLE, rememberNow())

@Composable
private fun ClockFace(style: ClockStyle, now: Now) {
    val colors = MaterialTheme.nuvio.colors
    when (style) {
        ClockStyle.SIMPLE -> Digits(now.time, 16, colors.textPrimary)
        ClockStyle.STACKED -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Digits(now.time.substringBefore(':'), 24, colors.textPrimary, FontWeight.Bold)
            Digits(now.time.substringAfter(':'), 24, colors.textMuted, FontWeight.Light)
        }
        ClockStyle.CALENDAR -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Column(Modifier.width(38.dp).clip(RoundedCornerShape(9.dp)).background(colors.surfaceElevated), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().background(colors.textPrimary), contentAlignment = Alignment.Center) { Digits(now.shortWeekday, 9, colors.textInverse, FontWeight.Bold) }
                Digits(now.day, 19, colors.textPrimary, FontWeight.Bold)
            }
            Digits(now.time, 13, colors.textPrimary)
        }
        ClockStyle.LED -> LedClock(now.hour, now.minute, androidx.compose.ui.graphics.Color(0xFFFF3B30))
        ClockStyle.NEON -> LedClock(now.hour, now.minute, androidx.compose.ui.graphics.Color(0xFF3DF5E4))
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
        ClockStyle.SAND -> SandClock(now.time, now.minute, colors.textPrimary)
        ClockStyle.HANDS -> Canvas(Modifier.size(42.dp)) {
            val radius = size.minDimension / 2
            drawCircle(colors.surfaceElevated)
            drawCircle(colors.textMuted, radius - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            repeat(12) { mark ->
                rotate(mark * 30f) { drawLine(colors.textMuted, Offset(center.x, 4.dp.toPx()), Offset(center.x, (if (mark % 3 == 0) 7f else 5.5f) * density), 1.2.dp.toPx(), StrokeCap.Round) }
            }
            rotate((now.hour % 12 + now.minute / 60f) * 30f) { drawLine(colors.textPrimary, center, Offset(center.x, center.y - radius * 0.46f), 2.6.dp.toPx(), StrokeCap.Round) }
            rotate(now.minute * 6f) { drawLine(colors.textPrimary, center, Offset(center.x, center.y - radius * 0.7f), 1.7.dp.toPx(), StrokeCap.Round) }
            drawCircle(colors.textPrimary, 2.2.dp.toPx())
        }
        // The ring fills up over the hour.
        ClockStyle.RING -> Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(48.dp)) {
                val line = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                val inset = Offset(line.width / 2, line.width / 2)
                val area = androidx.compose.ui.geometry.Size(size.width - line.width, size.height - line.width)
                drawArc(colors.surfaceElevated, 0f, 360f, false, inset, area, style = line)
                drawArc(colors.textPrimary, -90f, now.minute * 6f, false, inset, area, style = line)
            }
            Digits(now.time, 12, colors.textPrimary)
        }
        // At night he is awake, by day he hangs asleep, as a vampire should.
        ClockStyle.HANGING, ClockStyle.ALUCARD -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val awake = style == ClockStyle.ALUCARD && (now.hour >= 18 || now.hour < 7)
            Image(painterResource(if (awake) Res.drawable.alucard else Res.drawable.alucard_sleeping), contentDescription = null, modifier = Modifier.height(44.dp))
            Digits(now.time, 13, colors.textPrimary)
        }
    }
}

/** Digits of one width, so the time does not twitch when it changes. */
@Composable
private fun Digits(text: String, size: Int, color: Color, weight: FontWeight = FontWeight.SemiBold) = Text(
    text, color = color, maxLines = 1, softWrap = false,
    style = MaterialTheme.typography.titleMedium.copy(fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = weight, fontFeatureSettings = "tnum"),
)
