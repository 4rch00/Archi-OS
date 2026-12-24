package com.nuvio.app.music

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The row of period pills at the top of the stats. One is white (selected). */
@Composable
internal fun MusicStatsPeriodPills(
    selected: MusicStatsPeriod,
    onSelect: (MusicStatsPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groupDescription = stringResource(Res.string.music_stats_period_row_description)
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .semantics { contentDescription = groupDescription }
            .padding(horizontal = 18.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicStatsPeriod.entries.forEach { period ->
            MusicStatsPill(
                label = musicStatsPeriodName(period),
                selected = period == selected,
                onClick = { onSelect(period) }
            )
        }
    }
}

@Composable
private fun MusicStatsPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        targetValue = if (selected) Color.White else MusicPalette.surfaceRaised,
        animationSpec = motionTween<Color>(200),
        label = "statsPillBackground"
    )
    val content by animateColorAsState(
        targetValue = if (selected) Color.Black else MusicPalette.text,
        animationSpec = motionTween<Color>(200),
        label = "statsPillContent"
    )
    // The touch target is 44 dp tall; the pill itself is 40 dp, like the mood pills on Home.
    Box(
        Modifier
            .height(44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(RoundedCornerShape(musicCorner(22.dp)))
            .semantics {
                role = Role.Button
                this.selected = selected
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(musicCorner(20.dp)))
                .background(background)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = content,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun musicStatsPeriodName(period: MusicStatsPeriod): String = stringResource(
    when (period) {
        MusicStatsPeriod.WEEK -> Res.string.music_stats_period_week
        MusicStatsPeriod.MONTH -> Res.string.music_stats_period_month
        MusicStatsPeriod.THREE_MONTHS -> Res.string.music_stats_period_three_months
        MusicStatsPeriod.SIX_MONTHS -> Res.string.music_stats_period_six_months
        MusicStatsPeriod.YEAR -> Res.string.music_stats_period_year
        MusicStatsPeriod.ALL -> Res.string.music_stats_period_all
    }
)

@Composable
private fun musicStatsRangeName(period: MusicStatsPeriod): String = stringResource(
    when (period) {
        MusicStatsPeriod.WEEK -> Res.string.music_stats_range_week
        MusicStatsPeriod.MONTH -> Res.string.music_stats_range_month
        MusicStatsPeriod.THREE_MONTHS -> Res.string.music_stats_range_three_months
        MusicStatsPeriod.SIX_MONTHS -> Res.string.music_stats_range_six_months
        MusicStatsPeriod.YEAR -> Res.string.music_stats_range_year
        MusicStatsPeriod.ALL -> Res.string.music_stats_range_all
    }
)

@Composable
private fun musicStatsPreviousName(period: MusicStatsPeriod): String = stringResource(
    when (period) {
        MusicStatsPeriod.WEEK -> Res.string.music_stats_previous_week
        MusicStatsPeriod.MONTH -> Res.string.music_stats_previous_month
        MusicStatsPeriod.THREE_MONTHS -> Res.string.music_stats_previous_three_months
        MusicStatsPeriod.SIX_MONTHS -> Res.string.music_stats_previous_six_months
        MusicStatsPeriod.YEAR -> Res.string.music_stats_previous_year
        MusicStatsPeriod.ALL -> Res.string.music_stats_range_all
    }
)

/**
 * Every card for one period. Genre is left out on purpose: neither [com.nuvio.app.music.engine.data.model.Song]
 * nor the YouTube Music rows read into it carry a genre, so there is nothing true to show.
 */
@Composable
internal fun MusicStatsCards(
    stats: MusicPeriodStats,
    covers: Map<String, String>,
    weekSummary: MusicListeningSummary,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        if (stats.isEmpty) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                MusicStateCard(
                    icon = Icons.Default.GraphicEq,
                    title = stringResource(Res.string.music_stats_empty_period_title),
                    body = stringResource(Res.string.music_stats_empty_period_body)
                )
            }
        } else {
            MusicStatsTotalCard(stats)
            MusicStatsDetailNote(stats)

            if (stats.period == MusicStatsPeriod.WEEK) {
                ProfileSectionTitle(stringResource(Res.string.music_profile_last_7_days))
                ProfileWeekChart(weekSummary)
            }

            ProfileSectionTitle(stringResource(Res.string.music_profile_top_artists))
            if (stats.topArtists.isNotEmpty()) {
                ProfileArtistRow(
                    stats.topArtists.map { artist ->
                        MusicProfileArtist(
                            name = artist.name,
                            plays = artist.plays,
                            coverUrl = artist.topVideoId?.let { covers[it] ?: MusicProfileMath.fallbackCover(it) }
                        )
                    }
                )
            } else {
                MusicStatsEmptyLine(stringResource(Res.string.music_stats_top_artists_empty))
            }

            ProfileSectionTitle(stringResource(Res.string.music_profile_top_songs))
            if (stats.topSongs.isNotEmpty()) {
                ProfileSongList(
                    stats.topSongs.map { song ->
                        MusicProfileSong(
                            videoId = song.videoId,
                            title = song.title,
                            artist = song.artist,
                            plays = song.plays,
                            coverUrl = covers[song.videoId] ?: MusicProfileMath.fallbackCover(song.videoId)
                        )
                    }
                )
            } else {
                MusicStatsEmptyLine(stringResource(Res.string.music_stats_top_songs_empty))
            }

            Spacer(Modifier.height(10.dp))
            MusicStatsRepeatCard(stats, covers)
            if (stats.newFinds != null) MusicStatsNewFindsCard(stats.newFinds, covers)

            ProfileSectionTitle(stringResource(Res.string.music_stats_section_when))
            MusicStatsWeekdayCard(stats)
            MusicStatsHourCard(stats)
            MusicStatsHabitsCard(stats)
        }
    }
}

// --- shared pieces -----------------------------------------------------------------------------

@Composable
private fun MusicStatsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surface)
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        content()
    }
}

@Composable
private fun MusicStatsCardTitle(text: String) {
    Text(
        text = text,
        color = MusicPalette.textSecondary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun MusicStatsBigText(text: String, size: Int = 30) {
    Text(
        text = text,
        color = MusicPalette.text,
        fontFamily = MusicDisplay,
        fontSize = size.sp,
        lineHeight = (size + 4).sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-1).sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun MusicStatsMutedText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = MusicPalette.textSecondary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = modifier
    )
}

@Composable
private fun MusicStatsEmptyLine(text: String) {
    Text(
        text = text,
        color = MusicPalette.textMuted,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp)
    )
}

@Composable
private fun MusicStatsDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.07f))
    )
}

/** A bar grows from nothing the first time its numbers appear; with animation off it is just there. */
@Composable
private fun rememberMusicStatsGrow(key: Any?): State<Float> {
    val scale = LocalMotionScale.current
    val spec = motionTween<Float>(700)
    val grow = remember(key, scale <= 0f) { Animatable(if (scale <= 0f) 1f else 0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, spec) }
    return grow.asState()
}

private fun musicStatsDateText(day: Long): String =
    LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private fun musicStatsPercent(part: Long, total: Long): Int =
    if (total <= 0L) 0 else (part * 100.0 / total).roundToInt()

private fun musicStatsHourFormatter(locale: Locale): DateTimeFormatter = runCatching {
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "j"), locale)
}.getOrElse { DateTimeFormatter.ofPattern("HH:00", locale) }

private fun musicStatsHourLabel(hour: Int, formatter: DateTimeFormatter): String =
    runCatching { LocalTime.of(hour.coerceIn(0, 23), 0).format(formatter) }
        .getOrElse { hour.coerceIn(0, 23).toString().padStart(2, '0') + ":00" }

// --- total -------------------------------------------------------------------------------------

@Composable
private fun MusicStatsTotalCard(stats: MusicPeriodStats) {
    val time = listeningDurationText(stats.totals.ms)
    val shown = if (stats.totals.approximate && stats.totals.ms > 0L) {
        stringResource(Res.string.music_profile_about, time)
    } else {
        time
    }
    MusicStatsCard {
        MusicStatsCardTitle(stringResource(Res.string.music_stats_total_title))
        Text(
            text = musicStatsRangeName(stats.period),
            color = MusicPalette.textMuted,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        MusicStatsBigText(shown, size = 40)
        MusicStatsComparisonLine(stats)
        Spacer(Modifier.height(14.dp))
        MusicStatsDivider()
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicStatsFact(stats.totals.plays.toString(), stringResource(Res.string.music_stats_fact_plays))
            MusicStatsFact(stats.totals.artistCount.toString(), stringResource(Res.string.music_stats_fact_artists))
            MusicStatsFact(stats.totals.songCount.toString(), stringResource(Res.string.music_stats_fact_songs))
        }
    }
}

@Composable
private fun RowScope.MusicStatsFact(value: String, label: String) {
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
        Text(
            text = value,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 22.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp,
            maxLines = 1
        )
        Text(text = label, color = MusicPalette.textSecondary, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun MusicStatsComparisonLine(stats: MusicPeriodStats) {
    val comparison = stats.comparison
    if (comparison != null) {
        val previous = musicStatsPreviousName(stats.period)
        val percent = comparison.percent
        val text = when {
            percent >= 3 -> stringResource(Res.string.music_stats_compare_more, "$percent%", previous)
            percent <= -3 -> stringResource(Res.string.music_stats_compare_less, "${-percent}%", previous)
            else -> stringResource(Res.string.music_stats_compare_same, previous)
        }
        Text(
            text = text,
            color = if (percent >= 3) MusicPalette.accent else MusicPalette.textSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (comparison.previousPartial) {
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_compare_partial),
                Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun MusicStatsDetailNote(stats: MusicPeriodStats) {
    if (!stats.detailPartial) return
    val since = stats.detailSinceDay
    val text = if (since != null) {
        stringResource(Res.string.music_stats_since_note, musicStatsDateText(since))
    } else {
        stringResource(Res.string.music_stats_no_detail_note)
    }
    Text(
        text = text,
        color = MusicPalette.textMuted,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 6.dp)
    )
}

// --- charts ------------------------------------------------------------------------------------

/**
 * Bars on a Canvas, one per value. The [selected] bar is the accent colour; tapping a bar selects it.
 * A bar with no listening still shows a small stub so the row always reads as a chart.
 */
@Composable
private fun MusicStatsBarChart(
    values: List<Long>,
    selected: Int,
    barMaxWidth: Dp,
    height: Dp,
    description: String,
    onSelect: (Int) -> Unit,
) {
    val grow = rememberMusicStatsGrow(values)
    val accent = MusicPalette.accent
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics {
                role = Role.Image
                contentDescription = description
            }
            .pointerInput(values.size) {
                detectTapGestures { offset ->
                    if (values.isNotEmpty()) {
                        val slotWidth = size.width.toFloat() / values.size
                        onSelect((offset.x / slotWidth).toInt().coerceIn(0, values.size - 1))
                    }
                }
            }
    ) {
        if (values.isEmpty()) return@Canvas
        val growValue = grow.value
        val maxValue = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
        val slot = size.width / values.size
        val barWidth = minOf(slot * 0.62f, barMaxWidth.toPx())
        val stub = 3.dp.toPx()
        val radius = minOf(barWidth / 2f, 6.dp.toPx())
        values.forEachIndexed { index, value ->
            val fraction = if (value > 0L) value / maxValue else 0f
            val barHeight = stub + (size.height - stub) * fraction * growValue
            val color = when {
                index == selected -> accent
                value > 0L -> Color.White.copy(alpha = 0.34f)
                else -> Color.White.copy(alpha = 0.10f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(slot * index + (slot - barWidth) / 2f, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

// --- weekday -----------------------------------------------------------------------------------

@Composable
private fun MusicStatsWeekdayCard(stats: MusicPeriodStats) {
    val locale = Locale.getDefault()
    val fullNames = remember(locale) {
        DayOfWeek.values().map { it.getDisplayName(TextStyle.FULL, locale) }
    }
    val shortNames = remember(locale) {
        DayOfWeek.values().map { it.getDisplayName(TextStyle.SHORT, locale) }
    }
    val peak = stats.peakWeekday()
    var picked by remember(stats) { mutableIntStateOf(-1) }
    MusicStatsCard {
        MusicStatsCardTitle(stringResource(Res.string.music_stats_weekday_title))
        if (peak == null) {
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_weekday_empty),
                Modifier.padding(top = 6.dp)
            )
        } else {
            val shown = if (picked in 0..6) picked else peak
            val lines = stats.weekdayMs.mapIndexed { index, ms ->
                stringResource(Res.string.music_stats_chart_item, fullNames[index], listeningDurationText(ms))
            }
            MusicStatsBigText(fullNames[peak])
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_weekday_total, listeningDurationText(stats.weekdayMs[peak]))
            )
            Spacer(Modifier.height(16.dp))
            MusicStatsBarChart(
                values = stats.weekdayMs,
                selected = shown,
                barMaxWidth = 26.dp,
                height = 120.dp,
                description = stringResource(
                    Res.string.music_stats_weekday_chart_description,
                    lines.joinToString(", ")
                ),
                onSelect = { picked = it }
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                shortNames.forEachIndexed { index, name ->
                    Text(
                        text = name,
                        color = if (index == shown) MusicPalette.text else MusicPalette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (index == shown) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(
                    Res.string.music_stats_chart_item,
                    fullNames[shown],
                    listeningDurationText(stats.weekdayMs[shown])
                ),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp
            )
        }
    }
}

// --- hour of day -------------------------------------------------------------------------------

@Composable
private fun MusicStatsHourCard(stats: MusicPeriodStats) {
    val locale = Locale.getDefault()
    val formatter = remember(locale) { musicStatsHourFormatter(locale) }
    val peak = stats.peakHour()
    var picked by remember(stats) { mutableIntStateOf(-1) }
    MusicStatsCard {
        if (peak == null) {
            MusicStatsCardTitle(stringResource(Res.string.music_stats_hour_title))
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_hour_empty),
                Modifier.padding(top = 6.dp)
            )
        } else {
            val shown = if (picked in 0..23) picked else peak
            val title = when (MusicDayPart.ofHour(peak)) {
                MusicDayPart.MORNING -> stringResource(Res.string.music_stats_hour_peak_morning)
                MusicDayPart.AFTERNOON -> stringResource(Res.string.music_stats_hour_peak_afternoon)
                MusicDayPart.EVENING -> stringResource(Res.string.music_stats_hour_peak_evening)
                MusicDayPart.NIGHT -> stringResource(Res.string.music_stats_hour_peak_night)
            }
            val lines = stats.hourMs.mapIndexedNotNull { hour, ms ->
                if (ms <= 0L) {
                    null
                } else {
                    stringResource(
                        Res.string.music_stats_chart_item,
                        musicStatsHourLabel(hour, formatter),
                        listeningDurationText(ms)
                    )
                }
            }
            MusicStatsCardTitle(title)
            MusicStatsBigText(musicStatsHourLabel(peak, formatter))
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_hour_total, listeningDurationText(stats.hourMs[peak]))
            )
            Spacer(Modifier.height(16.dp))
            MusicStatsBarChart(
                values = stats.hourMs,
                selected = shown,
                barMaxWidth = 10.dp,
                height = 110.dp,
                description = stringResource(
                    Res.string.music_stats_hour_chart_description,
                    lines.joinToString(", ")
                ),
                onSelect = { picked = it }
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                listOf(0, 6, 12, 18).forEach { hour ->
                    Text(
                        text = musicStatsHourLabel(hour, formatter),
                        color = MusicPalette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(
                    Res.string.music_stats_chart_item,
                    musicStatsHourLabel(shown, formatter),
                    listeningDurationText(stats.hourMs[shown])
                ),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp
            )
            val since = stats.detailSinceDay
            if (stats.detailPartial && since != null) {
                MusicStatsMutedText(
                    stringResource(Res.string.music_stats_hour_since, musicStatsDateText(since)),
                    Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

// --- repeat and new finds ----------------------------------------------------------------------

@Composable
private fun MusicStatsRepeatCard(stats: MusicPeriodStats, covers: Map<String, String>) {
    val repeat = stats.repeat
    MusicStatsCard {
        MusicStatsCardTitle(stringResource(Res.string.music_stats_repeat_title))
        if (repeat == null) {
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_repeat_empty),
                Modifier.padding(top = 6.dp)
            )
        } else {
            val when_ = stringResource(
                Res.string.music_stats_repeat_times,
                repeat.plays,
                musicStatsDateText(repeat.day)
            )
            Row(
                Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MusicArtwork(
                    url = covers[repeat.song.videoId] ?: MusicProfileMath.fallbackCover(repeat.song.videoId),
                    modifier = Modifier.size(64.dp),
                    cornerRadius = 12.dp,
                    iconSize = 26.dp
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = repeat.song.title,
                        color = MusicPalette.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = repeat.song.artist.withoutMusicServiceBrand().withoutChannelHandles(),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when_,
                        color = MusicPalette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicStatsNewFindsCard(finds: MusicStatsNewFinds, covers: Map<String, String>) {
    MusicStatsCard {
        MusicStatsCardTitle(stringResource(Res.string.music_stats_new_title))
        if (finds.isEmpty) {
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_new_empty),
                Modifier.padding(top = 6.dp)
            )
        } else {
            if (finds.songCount > 0) {
                MusicStatsBigText(
                    if (finds.songCount == 1) {
                        stringResource(Res.string.music_stats_new_songs_one)
                    } else {
                        stringResource(Res.string.music_stats_new_songs_many, finds.songCount)
                    }
                )
            }
            if (finds.artistCount > 0) {
                val artists = if (finds.artistCount == 1) {
                    stringResource(Res.string.music_stats_new_artists_one)
                } else {
                    stringResource(Res.string.music_stats_new_artists_many, finds.artistCount)
                }
                if (finds.songCount > 0) {
                    Text(
                        text = artists,
                        color = MusicPalette.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                } else {
                    MusicStatsBigText(artists)
                }
            }
            if (finds.songCount > 0) {
                MusicStatsMutedText(
                    stringResource(Res.string.music_stats_new_share, "${finds.sharePercent}%"),
                    Modifier.padding(top = 6.dp)
                )
            }
            val best = finds.topSongs.firstOrNull()
            if (best != null) {
                Spacer(Modifier.height(14.dp))
                MusicStatsDivider()
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MusicArtwork(
                        url = covers[best.videoId] ?: MusicProfileMath.fallbackCover(best.videoId),
                        modifier = Modifier.size(48.dp),
                        cornerRadius = 10.dp,
                        iconSize = 22.dp
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.music_stats_new_best),
                            color = MusicPalette.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = best.title,
                            color = MusicPalette.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = best.artist.withoutMusicServiceBrand(),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

// --- habits ------------------------------------------------------------------------------------

private fun musicStatsPartColor(part: MusicDayPart): Color = when (part) {
    MusicDayPart.MORNING -> MusicPalette.accentTeal
    MusicDayPart.AFTERNOON -> MusicPalette.accent
    MusicDayPart.EVENING -> MusicPalette.accentCoral
    MusicDayPart.NIGHT -> MusicPalette.accentPurple
}

@Composable
private fun musicStatsPartName(part: MusicDayPart): String = stringResource(
    when (part) {
        MusicDayPart.MORNING -> Res.string.music_stats_part_morning
        MusicDayPart.AFTERNOON -> Res.string.music_stats_part_afternoon
        MusicDayPart.EVENING -> Res.string.music_stats_part_evening
        MusicDayPart.NIGHT -> Res.string.music_stats_part_night
    }
)

@Composable
private fun MusicStatsHabitsCard(stats: MusicPeriodStats) {
    val habits = stats.habits
    MusicStatsCard {
        MusicStatsCardTitle(stringResource(Res.string.music_stats_habits_title))
        if (habits.activeDays == 0) {
            MusicStatsMutedText(
                stringResource(Res.string.music_stats_habits_empty),
                Modifier.padding(top = 6.dp)
            )
        } else {
            Spacer(Modifier.height(12.dp))
            val partTotal = habits.dayPartTotalMs
            if (partTotal > 0L) {
                MusicStatsDayParts(habits)
            } else {
                MusicStatsMutedText(stringResource(Res.string.music_stats_habits_parts_empty))
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatsHabitTile(
                    label = stringResource(Res.string.music_stats_habit_active_days),
                    value = stringResource(
                        Res.string.music_stats_habit_active_days_value,
                        habits.activeDays,
                        habits.spanDays.coerceAtLeast(habits.activeDays)
                    )
                )
                MusicStatsHabitTile(
                    label = stringResource(Res.string.music_stats_habit_streak),
                    value = if (habits.longestStreak == 1) {
                        stringResource(Res.string.music_stats_habit_day_one)
                    } else {
                        stringResource(Res.string.music_stats_habit_day_many, habits.longestStreak)
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatsHabitTile(
                    label = stringResource(Res.string.music_stats_habit_weekdays),
                    value = listeningDurationText(habits.weekdayMs)
                )
                MusicStatsHabitTile(
                    label = stringResource(Res.string.music_stats_habit_weekend),
                    value = listeningDurationText(habits.weekendMs)
                )
            }
        }
    }
}

/** One bar split by time of day, with every part named and given its share underneath. */
@Composable
private fun MusicStatsDayParts(habits: MusicStatsHabits) {
    val grow = rememberMusicStatsGrow(habits)
    val total = habits.dayPartTotalMs
    val parts = MusicDayPart.entries.filter { habits.msOf(it) > 0L }
    val shares = MusicDayPart.entries.map { part ->
        stringResource(
            Res.string.music_stats_part_share,
            musicStatsPartName(part),
            "${musicStatsPercent(habits.msOf(part), total)}%"
        )
    }
    val description = stringResource(Res.string.music_stats_parts_description, shares.joinToString(", "))
    MusicStatsCardTitle(stringResource(Res.string.music_stats_habits_parts_title))
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(CircleShape)
            .clearAndSetSemantics {
                role = Role.Image
                contentDescription = description
            }
    ) {
        parts.forEach { part ->
            Box(
                Modifier
                    .weight(habits.msOf(part).toFloat())
                    .fillMaxHeight()
                    .background(musicStatsPartColor(part).copy(alpha = 0.35f + 0.65f * grow.value))
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Column(
        Modifier.clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MusicDayPart.entries.forEachIndexed { index, part ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(musicStatsPartColor(part))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = shares[index],
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun RowScope.MusicStatsHabitTile(label: String, value: String) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .background(MusicPalette.surfaceRaised)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { }
    ) {
        Text(
            text = label,
            color = MusicPalette.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 20.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.6).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
