package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val MusicStatsPeriod.labelRes: Int
    get() = when (this) {
        MusicStatsPeriod.WEEK -> R.string.music_stats_week
        MusicStatsPeriod.MONTH -> R.string.music_stats_month
        MusicStatsPeriod.THREE_MONTHS -> R.string.music_stats_three_months
        MusicStatsPeriod.SIX_MONTHS -> R.string.music_stats_six_months
        MusicStatsPeriod.YEAR -> R.string.music_stats_year
        MusicStatsPeriod.ALL -> R.string.music_stats_all
    }

/** What was played on this TV over a period: time, top songs and artists, and when. */
@Composable
internal fun MusicStatsPage(
    known: Map<String, Song>,
    onPlay: (List<Song>, Int) -> Unit,
    onClose: () -> Unit
) {
    MusicOverlayDialog(onDismiss = onClose) {
        BackHandler(onBack = onClose)
        var period by remember { mutableStateOf(MusicStatsPeriod.MONTH) }
        val revision by MusicListeningStore.revision.collectAsState()
        val stats by produceState<MusicPeriodStats?>(null, period, revision) {
            // The log can hold tens of thousands of plays, so it is counted off the main thread.
            value = withContext(Dispatchers.Default) {
                MusicStatsCompute.compute(
                    period = period,
                    events = MusicListeningStore.listenEvents(),
                    days = MusicListeningStore.dayHistory(),
                    tracks = MusicListeningStore.allTracks(),
                    artists = MusicListeningStore.allArtists(),
                    totalPlays = MusicListeningStore.totalPlays,
                    nowMs = System.currentTimeMillis(),
                    zone = ZoneId.systemDefault(),
                    songLimit = 10
                )
            }
        }
        val firstFocus = remember { FocusRequester() }
        val windowInfo = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
        Column(
            Modifier
                .fillMaxSize()
                .background(MusicPalette.background)
                .padding(start = StageFrameX, end = StageFrameX, top = 56.mpx)
        ) {
            Text(
                text = stringResource(R.string.music_stats_title),
                color = StageInk,
                fontFamily = MusicDisplay,
                fontSize = 52.msp,
                fontWeight = FontWeight.ExtraBold
            )
            Row(
                Modifier.padding(top = 20.mpx, bottom = 24.mpx),
                horizontalArrangement = Arrangement.spacedBy(14.mpx)
            ) {
                MusicStatsPeriod.entries.forEach { entry ->
                    StageButton(
                        label = stringResource(entry.labelRes),
                        icon = null,
                        primary = entry == period,
                        modifier = if (entry == MusicStatsPeriod.MONTH) Modifier.focusRequester(firstFocus) else Modifier,
                        onClick = { period = entry }
                    )
                }
            }
            val shown = stats ?: return@Column
            if (shown.isEmpty) {
                Text(stringResource(R.string.music_stats_empty), color = StageInk2, fontSize = 28.msp)
                return@Column
            }
            val songs = remember(shown, known) {
                shown.topSongs.map { song ->
                    known[song.videoId] ?: Song(
                        videoId = song.videoId,
                        title = song.title,
                        artist = song.artist,
                        thumbnailUrl = fallbackHomeCover(song.videoId)
                    )
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 80.mpx),
                verticalArrangement = Arrangement.spacedBy(10.mpx)
            ) {
                item(key = "totals") { StatsTotals(shown) }
                if (songs.isNotEmpty()) {
                    item(key = "songs-label") { StatsHeading(stringResource(R.string.music_stats_top_songs)) }
                    itemsIndexed(songs, key = { _, song -> "song-${song.videoId}" }) { index, song ->
                        StageTrackRow(
                            title = "${index + 1}. ${song.title}",
                            artist = song.artist,
                            artUrl = song.thumbnailUrl,
                            right = playCount(shown.topSongs[index].plays),
                            onClick = { onPlay(songs, index) }
                        )
                    }
                }
                if (shown.topArtists.isNotEmpty()) {
                    item(key = "artists") {
                        StatsPanel(stringResource(R.string.music_stats_top_artists)) {
                            shown.topArtists.forEachIndexed { index, artist ->
                                StatsLine("${index + 1}. ${artist.name}", playCount(artist.plays))
                            }
                        }
                    }
                }
                item(key = "days") {
                    StatsPanel(stringResource(R.string.music_stats_by_day)) {
                        StatsBars(
                            values = shown.weekdayMs,
                            label = { DayOfWeek.of(it + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
                        )
                    }
                }
                if (shown.hourMs.any { it > 0L }) {
                    item(key = "hours") {
                        StatsPanel(stringResource(R.string.music_stats_by_hour)) {
                            StatsBars(values = shown.hourMs, label = { if (it % 3 == 0) "$it:00" else "" })
                            if (shown.detailPartial) {
                                Text(stringResource(R.string.music_stats_partial), color = StageInk3, fontSize = 22.msp)
                            }
                        }
                    }
                }
                item(key = "habits") {
                    StatsPanel(stringResource(R.string.music_stats_habits)) {
                        StatsNote(stringResource(R.string.music_stats_active_days, shown.habits.activeDays, shown.habits.spanDays))
                        StatsNote(stringResource(R.string.music_stats_streak, shown.habits.longestStreak))
                        shown.repeat?.let {
                            StatsNote(stringResource(R.string.music_stats_repeat, it.song.title, it.plays))
                        }
                        shown.newFinds?.takeUnless { it.isEmpty }?.let {
                            StatsNote(stringResource(R.string.music_stats_new_finds, it.songCount, it.artistCount))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun playCount(plays: Int) = pluralStringResource(R.plurals.music_stats_play_count, plays, plays)

@Composable
private fun StatsTotals(stats: MusicPeriodStats) {
    val minutes = stats.totals.ms / 60_000L
    val time = if (minutes >= 60) stringResource(R.string.music_stats_hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())
    else stringResource(R.string.music_stats_minutes, minutes.toInt())
    StatsPanel(null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(60.mpx)) {
            StatsNumber(
                if (stats.totals.approximate) stringResource(R.string.music_stats_about, time) else time,
                stringResource(R.string.music_stats_listened)
            )
            StatsNumber(stats.totals.plays.toString(), stringResource(R.string.music_stats_plays))
            StatsNumber(stats.totals.songCount.toString(), stringResource(R.string.music_stats_songs))
            StatsNumber(stats.totals.artistCount.toString(), stringResource(R.string.music_stats_artists))
        }
        stats.comparison?.let {
            StatsNote(
                when {
                    it.percent > 0 -> stringResource(R.string.music_stats_more, it.percent)
                    it.percent < 0 -> stringResource(R.string.music_stats_less, -it.percent)
                    else -> stringResource(R.string.music_stats_same)
                }
            )
        }
    }
}

@Composable
private fun StatsNumber(value: String, label: String) {
    Column {
        Text(value, color = StageInk, fontFamily = MusicDisplay, fontSize = 44.msp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = StageInk2, fontSize = 24.msp)
    }
}

/** A block of figures. It takes the focus only so the remote can scroll the page to it. */
@Composable
private fun StatsPanel(title: String?, content: @Composable ColumnScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.mpx))
            .background(Color.White.copy(alpha = if (focused) 0.13f else 0.06f))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(28.mpx),
        verticalArrangement = Arrangement.spacedBy(10.mpx)
    ) {
        if (title != null) StatsHeading(title)
        content()
    }
}

@Composable
private fun StatsHeading(text: String) {
    Text(text, color = StageInk, fontFamily = MusicDisplay, fontSize = 32.msp, fontWeight = FontWeight.Bold)
}

@Composable
private fun StatsNote(text: String) {
    Text(text, color = StageInk2, fontSize = 26.msp)
}

@Composable
private fun StatsLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = StageInk, fontSize = 27.msp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(value, color = StageInk2, fontSize = 25.msp)
    }
}

@Composable
private fun StatsBars(values: List<Long>, label: (Int) -> String) {
    val most = values.maxOrNull()?.takeIf { it > 0L } ?: return
    Row(
        Modifier.fillMaxWidth().height(190.mpx),
        horizontalArrangement = Arrangement.spacedBy(8.mpx)
    ) {
        values.forEachIndexed { index, value ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((value.toFloat() / most).coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(topStart = 8.mpx, topEnd = 8.mpx))
                            .background(if (value == most) MusicPalette.accent else MusicPalette.accent.copy(alpha = 0.45f))
                    )
                }
                Spacer(Modifier.height(6.mpx))
                Text(label(index), color = StageInk3, fontSize = 20.msp, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
            }
        }
    }
}
