package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.watched.WatchedClock
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** What a title brings along for the numbers: how long it runs and what kind it is. */
internal data class StatsTitle(val minutes: Int?, val genres: List<String>)

internal data class WatchStats(
    val minutes: Long,
    val recentMinutes: Long,
    val movies: Int,
    val episodes: Int,
    val series: Int,
    /** Most watched first. */
    val top: List<Top>,
    /** Share of the watched time, biggest first. */
    val genres: List<Pair<String, Float>>,
) {
    data class Top(val id: String, val name: String, val poster: String?, val episodes: Int, val minutes: Long)

    companion object {
        private const val RECENT_MS = 30L * 24 * 60 * 60_000

        /** Everything ticked off counts in full, and what was only begun as far as it was watched. */
        fun of(watched: List<WatchedItem>, begun: List<WatchProgressEntry>, titles: Map<String, StatsTitle>, now: Long): WatchStats {
            val seen = watched.filter { it.type == "movie" || it.season != null && it.episode != null }.distinctBy { Triple(it.id, it.season, it.episode) }
            val known = begun.filter { it.durationMs > 0 }.associate { Triple(it.parentMetaId, it.seasonNumber, it.episodeNumber) to it.durationMs / 60_000 }
            fun length(it: WatchedItem) = known[Triple(it.id, it.season, it.episode)]?.takeIf { m -> m >= 3 }
                ?: titles[it.id]?.minutes?.toLong() ?: if (it.type == "movie") 110L else 42L
            val done = seen.mapTo(HashSet()) { Triple(it.id, it.season, it.episode) }
            val open = begun.filter { Triple(it.parentMetaId, it.seasonNumber, it.episodeNumber) !in done && it.contentType in setOf("movie", "series") }
            val shows = seen.filter { it.type != "movie" }
            val timeOf = HashMap<String, Long>()
            seen.forEach { timeOf[it.id] = (timeOf[it.id] ?: 0) + length(it) }
            open.forEach { timeOf[it.parentMetaId] = (timeOf[it.parentMetaId] ?: 0) + it.lastPositionMs / 60_000 }
            val kinds = HashMap<String, Float>()
            timeOf.forEach { (id, minutes) -> titles[id]?.genres?.takeIf { it.isNotEmpty() }?.let { all -> all.forEach { kinds[it] = (kinds[it] ?: 0f) + minutes.toFloat() / all.size } } }
            val sum = kinds.values.sum().coerceAtLeast(1f)
            return WatchStats(
                minutes = timeOf.values.sum(),
                recentMinutes = seen.filter { now - it.markedAtEpochMs in 0..RECENT_MS }.sumOf(::length) + open.filter { now - it.lastUpdatedEpochMs in 0..RECENT_MS }.sumOf { it.lastPositionMs / 60_000 },
                movies = seen.size - shows.size,
                episodes = shows.size,
                series = shows.distinctBy { it.id }.size,
                top = shows.groupBy { it.id }.map { (id, all) -> Top(id, all.first().name, all.firstNotNullOfOrNull { it.poster }, all.size, timeOf.getValue(id)) }
                    .sortedByDescending { it.minutes }.take(5),
                genres = kinds.entries.sortedByDescending { it.value }.take(6).map { it.key to it.value / sum },
            )
        }

        fun span(minutes: Long): String = when {
            minutes >= 48 * 60 -> tr("{0} days {1} h", minutes / 1440, minutes % 1440 / 60)
            minutes >= 60 -> tr("{0} h {1} min", minutes / 60, minutes % 60)
            else -> tr("{0} min", minutes)
        }
    }
}

/** "1 h 52 min", "112 min" or "42m" in minutes. */
internal fun minutesOf(runtime: String?): Int? {
    val text = runtime?.lowercase() ?: return null
    val hours = Regex("""(\d+)\s*h""").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    val rest = (Regex("""(\d+)\s*m""").find(text) ?: if (hours == 0) Regex("""(\d+)""").find(text) else null)?.groupValues?.get(1)?.toInt() ?: 0
    return (hours * 60 + rest).takeIf { it in 1..1_000 }
}

private val titles = mutableStateMapOf<String, StatsTitle>()
private const val MOST_LOOKED_UP = 80

/** What this profile has watched: how long, how much, and what most of all. */
internal fun LazyListScope.statsContent(isTablet: Boolean) {
    item {
        val watched by remember { WatchedRepository.ensureLoaded(); WatchedRepository.uiState }.collectAsState()
        val begun by remember { WatchProgressRepository.ensureLoaded(); WatchProgressRepository.uiState }.collectAsState()
        // The titles with the most behind them decide the numbers; the rest is estimated.
        val wanted = remember(watched.items) { watched.items.groupBy { it.type to it.id }.entries.sortedByDescending { it.value.size }.take(MOST_LOOKED_UP).map { it.key } }
        LaunchedEffect(wanted) {
            val permits = Semaphore(3)
            coroutineScope {
                wanted.filter { it.second !in titles }.forEach { (type, id) ->
                    launch {
                        permits.withPermit {
                            try {
                                MetaDetailsRepository.fetch(type, id)?.let { titles[id] = StatsTitle(minutesOf(it.runtime), it.genres) }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            }
        }
        val stats = remember(watched.items, begun.entries, titles.size) { WatchStats.of(watched.items, begun.entries, titles.toMap(), WatchedClock.nowEpochMs()) }
        StatsView(stats, isTablet)
    }
}

@Composable
internal fun StatsView(stats: WatchStats, isTablet: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (stats.minutes == 0L) {
            Quiet(tr("Nothing here yet. As soon as you have watched something, the numbers appear."))
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Number(WatchStats.span(stats.minutes), tr("watched in all"))
            Number(stats.movies.toString(), tr("Movies"))
            if (isTablet) {
                Number(stats.episodes.toString(), tr("Episodes"))
                Number(stats.series.toString(), tr("Series"))
            }
        }
        if (!isTablet) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Number(stats.episodes.toString(), tr("Episodes"))
            Number(stats.series.toString(), tr("Series"))
        }
        Quiet(tr("The last 30 days: {0}", WatchStats.span(stats.recentMinutes)) + ". " + tr("Where the length of a title is not known, it is estimated."))
        if (stats.top.isNotEmpty()) SettingsSection(title = tr("Most watched"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                stats.top.forEachIndexed { index, top ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Text("${index + 1}", Modifier.width(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
                        NuvioAsyncImage(top.poster, null, Modifier.width(38.dp).height(56.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f)) {
                            Text(top.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
                            Quiet(tr("{0} episodes", top.episodes) + " · " + WatchStats.span(top.minutes))
                        }
                    }
                }
            }
        }
        if (stats.genres.isNotEmpty()) SettingsSection(title = tr("Genres"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val most = stats.genres.first().second
                    stats.genres.forEach { (name, share) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.width(if (isTablet) 170.dp else 110.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))) {
                                Box(Modifier.fillMaxWidth(share / most).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .75f)))
                            }
                            Text("${(share * 100).roundToInt()} %", Modifier.width(44.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Quiet(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
private fun RowScope.Number(value: String, label: String) {
    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .05f)).padding(16.dp)) {
        Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.headlineSmall)
        Quiet(label)
    }
}
