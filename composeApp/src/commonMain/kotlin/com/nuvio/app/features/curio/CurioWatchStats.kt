package com.nuvio.app.features.curio

import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry

/**
 * The Watch stats page, ported from the TV app (core/curio/CurioWatchStats.kt). Worked out from the profile's own
 * watch progress, so it is per profile like the rest of Curio. Watch time is how far each title was played: a title
 * watched twice counts once.
 */

/** One progress entry as the stats engine reads it. */
data class CurioWatchEntry(
    val contentId: String,
    val contentType: String,
    val season: Int?,
    val episode: Int?,
    val positionMs: Long,
    val durationMs: Long,
    /** Share of the title watched, 0..1. */
    val fraction: Float,
)

/** A genre's slice of the Taste DNA: how many watched titles carry it, and its share of every genre tag. */
data class CurioGenreShare(
    val genre: String,
    val titles: Int,
    val share: Float,
)

data class CurioWatchStats(
    val movieWatchedMs: Long,
    val seriesWatchedMs: Long,
    /** Films and shows with enough of them played to count as watched. */
    val titlesWatched: Int,
    /** Distinct episodes watched across every show. */
    val episodesWatched: Int,
    /** The largest genres, biggest first. Every other genre is folded into [othersShare]. */
    val genres: List<CurioGenreShare>,
    val othersShare: Float,
    /** Watched titles whose genres are known from the catalogues Curio can see. */
    val titlesWithGenres: Int,
    val xp: Long,
    val level: Int,
) {
    val totalWatchedMs: Long get() = movieWatchedMs + seriesWatchedMs

    /** Share of watch time that went to films, from 0 to 1. */
    val movieShare: Float
        get() = if (totalWatchedMs <= 0L) 0f else movieWatchedMs.toFloat() / totalWatchedMs

    /** Share of watch time that went to series, from 0 to 1. */
    val seriesShare: Float
        get() = if (totalWatchedMs <= 0L) 0f else seriesWatchedMs.toFloat() / totalWatchedMs

    val levelFloorXp: Long get() = CurioLevels.xpToReach(level)
    val nextLevelXp: Long get() = CurioLevels.xpToReach(level + 1)

    /** How far through the current level the XP is, from 0 to 1. */
    val levelProgress: Float
        get() {
            val span = nextLevelXp - levelFloorXp
            return if (span <= 0L) 0f else ((xp - levelFloorXp).toFloat() / span).coerceIn(0f, 1f)
        }
}

/**
 * XP and levels. Watching earns XP, and each level costs more than the one before, so early levels come quickly.
 */
internal object CurioLevels {
    /** Every minute played is worth one XP. */
    const val XP_PER_MINUTE = 1L

    /** Each finished film or episode adds this much on top of its minutes. */
    const val XP_PER_FINISHED_TITLE = 25L

    /** Total XP needed to reach [level]. Level 1 needs none, and each level costs more than the last. */
    fun xpToReach(level: Int): Long = if (level <= 1) 0L else 100L * (level - 1) * level

    /** The level the given XP has reached. */
    fun levelFor(xp: Long): Int {
        var level = 1
        while (xpToReach(level + 1) <= xp) level++
        return level
    }
}

/** The levels at which a new title is unlocked, lowest first. */
internal val CURIO_LEVEL_TITLE_STARTS: List<Int> = listOf(1, 3, 5, 10, 15, 20, 30, 40, 50)

/** Index into [CURIO_LEVEL_TITLE_STARTS] of the title held at [level]. */
internal fun curioLevelTitleIndex(level: Int): Int =
    CURIO_LEVEL_TITLE_STARTS.indexOfLast { level >= it }.coerceAtLeast(0)

/** A title counts as watched once this much of it has played. The same bar Curio uses for taste. */
internal const val CURIO_STATS_WATCHED_FRACTION = 0.8f

/** How many genres get their own slice before the rest are folded into Others. */
private const val CURIO_STATS_GENRE_SLICES = 7

/**
 * Builds the stats page from a profile's watch progress. [genresById] maps a lowercased content id to its genres,
 * taken from the catalogues already loaded.
 */
internal fun buildCurioWatchStats(
    entries: List<CurioWatchEntry>,
    genresById: Map<String, List<String>>,
    watchedItems: List<WatchedItem> = emptyList(),
    ratedKeys: Set<String> = emptySet(),
): CurioWatchStats {
    val movieMs = entries.filterNot { it.isSeriesEntry() }.sumOf { it.playedMs() }
    val seriesMs = entries.filter { it.isSeriesEntry() }.sumOf { it.playedMs() }

    val watched = entries.filter { it.fraction >= CURIO_STATS_WATCHED_FRACTION }
    // Watched counts also credit the synced watched history and this profile's own ratings,
    // as on TV: a finished title's progress entry can be absent from the merged list, and a
    // Love/Like rating is the profile saying it watched and judged the title.
    val historyTitleKeys = watched.mapTo(HashSet()) { it.titleKey() }
    val historyEpisodeKeys = watched
        .filter { it.isSeriesEntry() }
        .mapTo(HashSet()) { Triple(it.contentId.trim().lowercase(), it.season, it.episode) }
    watchedItems.forEach { item ->
        val kind = if (item.season != null || item.episode != null ||
            item.type.equals("series", ignoreCase = true)
        ) "series" else "movie"
        historyTitleKeys += "$kind:${item.id.trim().lowercase()}"
        if (item.season != null && item.episode != null) {
            historyEpisodeKeys += Triple(item.id.trim().lowercase(), item.season, item.episode)
        }
    }
    historyTitleKeys += ratedKeys
    val episodesWatched = historyEpisodeKeys.size

    // Each watched title adds one to every genre it carries, so a film that is both drama and comedy counts for both.
    val tags = HashMap<String, Int>()
    var titlesWithGenres = 0
    for (key in historyTitleKeys) {
        val genres = genresById[key.substringAfter(':')].orEmpty()
            .map(::normalizeGenre)
            .filter { it.isNotBlank() }
            .distinct()
        if (genres.isEmpty()) continue
        titlesWithGenres++
        for (genre in genres) tags[genre] = (tags[genre] ?: 0) + 1
    }
    val totalTags = tags.values.sum()
    val ranked = tags.entries.sortedWith(
        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key },
    )
    val top = if (totalTags == 0) emptyList() else ranked
        .take(CURIO_STATS_GENRE_SLICES)
        .map { (genre, titles) -> CurioGenreShare(genre = genre, titles = titles, share = titles.toFloat() / totalTags) }
    val othersShare = if (totalTags == 0) 0f else (1f - top.sumOf { it.share.toDouble() }.toFloat()).coerceAtLeast(0f)

    val minutes = (movieMs + seriesMs) / 60_000L
    val xp = minutes * CurioLevels.XP_PER_MINUTE + watched.size.toLong() * CurioLevels.XP_PER_FINISHED_TITLE

    return CurioWatchStats(
        movieWatchedMs = movieMs,
        seriesWatchedMs = seriesMs,
        titlesWatched = historyTitleKeys.size,
        episodesWatched = episodesWatched,
        genres = top,
        othersShare = othersShare,
        titlesWithGenres = titlesWithGenres,
        xp = xp,
        level = CurioLevels.levelFor(xp),
    )
}

/** A short label for how a viewing leans, shown as a chip beside the Taste DNA. */
internal enum class CurioTrait { Balanced, FilmFan, SeriesDevotee, BingeReady, WideTaste }

/** The traits this viewing earns, most telling first. At most three are shown. */
internal fun curioTraitsOf(stats: CurioWatchStats): List<CurioTrait> = buildList {
    if (stats.totalWatchedMs > 0L) {
        when {
            stats.movieShare >= 0.7f -> add(CurioTrait.FilmFan)
            stats.seriesShare >= 0.7f -> add(CurioTrait.SeriesDevotee)
            stats.movieShare in 0.35f..0.65f -> add(CurioTrait.Balanced)
        }
    }
    if (stats.episodesWatched >= 10) add(CurioTrait.BingeReady)
    if (stats.genres.size >= 5) add(CurioTrait.WideTaste)
}.take(3)

/** The genre spelling the Taste DNA groups by, so "Sci-Fi" and "sci fi" are one slice. */
internal fun normalizeGenre(genre: String): String = genre.lowercase().trim().replace("-", " ")

private fun CurioWatchEntry.isSeriesEntry(): Boolean =
    season != null || contentType.equals("series", ignoreCase = true)

/** How long was played, in ms. Falls back to the percentage of the duration when the position is missing. */
private fun CurioWatchEntry.playedMs(): Long {
    if (positionMs > 0L) return positionMs
    return (fraction * durationMs.coerceAtLeast(0L)).toLong()
}

private fun CurioWatchEntry.titleKey(): String =
    "${if (isSeriesEntry()) "series" else "movie"}:${contentId.trim().lowercase()}"

/** The stats input from the phone's progress entries. */
internal fun curioWatchEntriesOf(entries: List<WatchProgressEntry>): List<CurioWatchEntry> =
    entries.map { entry ->
        val percent = entry.progressPercent
        CurioWatchEntry(
            contentId = entry.parentMetaId,
            contentType = entry.parentMetaType.ifBlank { entry.contentType },
            season = entry.seasonNumber,
            episode = entry.episodeNumber,
            positionMs = entry.lastPositionMs,
            durationMs = entry.durationMs,
            fraction = when {
                entry.isCompleted -> 1f
                percent != null -> (percent / 100f).coerceIn(0f, 1f)
                entry.durationMs > 0L -> (entry.lastPositionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            },
        )
    }
