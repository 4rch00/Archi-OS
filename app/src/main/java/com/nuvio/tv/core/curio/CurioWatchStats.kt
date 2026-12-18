package com.nuvio.tv.core.curio

import com.nuvio.tv.domain.model.SavedLibraryItem
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem

/** A genre's slice of the Taste DNA: how many watched titles carry it, and its share of every genre tag. */
data class CurioGenreShare(
    val genre: String,
    val titles: Int,
    val share: Float,
    /** Some of the watched titles in this genre, for the drill-down under the Taste DNA. May be empty. */
    val examples: List<CurioGenreTitle> = emptyList(),
)

/** One watched title shown under a genre: its name and its poster, when known. */
data class CurioGenreTitle(val name: String, val poster: String?)

/**
 * What the Watch stats page shows about this profile's viewing.
 *
 * It is worked out from the profile's own watch history, so it is per profile like the rest of Curio.
 * Watch time uses the mobile Profile Insights formula, so the same synced profile history shows
 * the same total on phone and TV: per activity the larger of tracked played time and the watched
 * item's estimated runtime, with a title watched twice counting once.
 */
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

    /** Total XP needed to reach the current level, and to reach the next one. */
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
 * XP and levels. Watching earns XP, and each level costs more than the one before, so early levels come
 * quickly and later ones take a longer run of viewing.
 */
internal object CurioLevels {
    /** Every minute played is worth one XP. */
    const val XP_PER_MINUTE = 1L

    /** Each finished film or episode adds this much on top of its minutes. */
    const val XP_PER_FINISHED_TITLE = 25L

    /** Total XP needed to reach [level]. Level 1 needs none, and each level costs 200 more than the last. */
    fun xpToReach(level: Int): Long = if (level <= 1) 0L else 100L * (level - 1) * level

    /** The level the given XP has reached. */
    fun levelFor(xp: Long): Int {
        var level = 1
        while (xpToReach(level + 1) <= xp) level++
        return level
    }
}

/**
 * The levels at which a new title is unlocked, lowest first. A profile holds the title of the highest
 * level it has reached. The UI keeps one name for each of these, so the two lists must stay the same length.
 */
internal val CURIO_LEVEL_TITLE_STARTS: List<Int> = listOf(1, 3, 5, 10, 15, 20, 30, 40, 50)

/** Total XP needed to reach [level], for the ladder's "XP to go". */
internal fun curioXpToReach(level: Int): Long = CurioLevels.xpToReach(level)

/** Index into [CURIO_LEVEL_TITLE_STARTS] of the title held at [level]. */
internal fun curioLevelTitleIndex(level: Int): Int =
    CURIO_LEVEL_TITLE_STARTS.indexOfLast { level >= it }.coerceAtLeast(0)

/** A title counts as watched once this much of it has played. This is the same bar Curio uses for taste. */
internal const val CURIO_STATS_WATCHED_FRACTION = 0.8f

/** How many titles are kept under each genre for the drill-down. */
private const val GENRE_EXAMPLES = 12

/** How many genres get their own slice before the rest are folded into Others. */
private const val CURIO_STATS_GENRE_SLICES = 7

/**
 * Known facts for one title: genres for the Taste DNA and runtimes for valuing watched items
 * that have no progress row. Keyed in maps as "movie:<id>" / "series:<id>".
 */
internal data class CurioTitleRuntimes(
    val movieRuntimeMinutes: Int? = null,
    val episodeRuntimeMinutes: Map<Pair<Int, Int>, Int> = emptyMap(),
    val genres: List<String> = emptyList(),
    /** The title's poster from its meta, used when no history or library row carries one. */
    val poster: String? = null,
)

/**
 * Builds the stats page from a profile's watch history.
 *
 * Watch time follows the mobile Profile Insights formula exactly, so the same synced profile
 * history shows the same total on phone and TV: per activity (movie, or one episode) the tracked
 * time is the larger of the progress row's played time and the watched item's estimated runtime.
 * A completed activity counts its full effective duration; a title with no known duration falls
 * back to 115 minutes (film) or 42 minutes (episode).
 *
 * [genresById] maps a lowercased content id to its genres, taken from the catalogues already loaded, used
 * only when neither the library nor title facts know a title's genres. A title with no genres anywhere
 * still counts toward watch time and XP, but adds nothing to the Taste DNA.
 * [runtimesByTitleKey] maps "movie:<id>" / "series:<id>" to known facts for watched items.
 * [libraryItems] supplies library genres and [fullyWatchedSeriesIds] the fully-watched series markers,
 * both as mobile uses them for its type balance.
 */
internal fun buildCurioWatchStats(
    progress: List<WatchProgress>,
    genresById: Map<String, List<String>>,
    watchedItems: List<WatchedItem> = emptyList(),
    runtimesByTitleKey: Map<String, CurioTitleRuntimes> = emptyMap(),
    libraryItems: List<SavedLibraryItem> = emptyList(),
    fullyWatchedSeriesIds: Set<String> = emptySet(),
): CurioWatchStats {
    val entries = curioProfileEntries(progress)
    val (movieMs, seriesMs) = curioMobileWatchTime(entries, watchedItems, runtimesByTitleKey)

    val watched = entries.filter { it.progressPercentage >= CURIO_STATS_WATCHED_FRACTION }
    val typeBalance = curioTypeBalance(entries, watchedItems, fullyWatchedSeriesIds)
    val profileWatchedItems = watchedItems.filter { it.isCurioProfileContent() }
    val episodesWatched = profileWatchedItems
        .filter { curioContentKind(it.contentType) == "series" && it.season != null && it.episode != null }
        .mapTo(HashSet()) { Triple(it.contentId.trim(), it.season, it.episode) }
        .size

    // Taste segments run over the type-balance titles, as mobile does: library genres first, then
    // hydrated title facts, then the catalogues already loaded. Each title adds one to every genre
    // it carries, so a film that is both drama and comedy counts for both.
    val libraryGenresByKey = HashMap<String, List<String>>()
    libraryItems.forEach { item ->
        val kind = curioContentKind(item.type) ?: return@forEach
        if (item.id.isCurioUrlLike() || item.name.isCurioUrlLike()) return@forEach
        val genres = curioCleanGenres(item.genres)
        if (genres.isNotEmpty()) libraryGenresByKey["$kind:${item.id.trim()}"] = genres
    }
    // Names and posters for the titles behind each genre, from whatever knows them.
    val nameAndPoster = HashMap<String, CurioGenreTitle>()
    // The first source to know a title names it, but any source that has its poster may supply it: progress
    // rows often carry no poster while the watched list or the library does.
    fun note(key: String, name: String, poster: String?) {
        val art = poster?.takeIf { it.isNotBlank() }
        val known = nameAndPoster[key]
        when {
            known == null -> nameAndPoster[key] = CurioGenreTitle(name, art)
            known.poster == null && art != null -> nameAndPoster[key] = known.copy(poster = art)
        }
    }
    progress.forEach { p ->
        val kind = curioContentKind(p.contentType) ?: return@forEach
        if (p.name.isNotBlank()) note("$kind:${p.contentId.trim()}", p.name, p.poster)
    }
    watchedItems.forEach { w ->
        val kind = curioContentKind(w.contentType) ?: return@forEach
        if (w.title.isNotBlank()) note("$kind:${w.contentId.trim()}", w.title, w.poster)
    }
    libraryItems.forEach { item ->
        val kind = curioContentKind(item.type) ?: return@forEach
        if (item.name.isNotBlank()) note("$kind:${item.id.trim()}", item.name, item.poster)
    }
    // Last resort: the poster on the title's own meta, for titles no history or library row has art for.
    for ((key, facts) in runtimesByTitleKey) {
        val known = nameAndPoster[key] ?: continue
        val art = facts.poster?.takeIf { it.isNotBlank() } ?: continue
        if (known.poster == null) nameAndPoster[key] = known.copy(poster = art)
    }
    val tags = HashMap<String, Int>()
    val keysByGenre = HashMap<String, MutableList<String>>()
    var titlesWithGenres = 0
    for (key in typeBalance.titleKeys) {
        val genres = libraryGenresByKey[key]
            ?: runtimesByTitleKey[key]?.genres?.takeIf { it.isNotEmpty() }
            ?: genresById[key.substringAfter(':').lowercase()]?.let(::curioCleanGenres)
            ?: continue
        if (genres.isEmpty()) continue
        titlesWithGenres++
        for (genre in genres) {
            tags[genre] = (tags[genre] ?: 0) + 1
            keysByGenre.getOrPut(genre) { ArrayList() } += key
        }
    }
    val totalTags = tags.values.sum()
    val ranked = tags.entries.sortedWith(
        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
    )
    val top = if (totalTags == 0) emptyList<CurioGenreShare>() else ranked
        .take(CURIO_STATS_GENRE_SLICES)
        .map { (genre, titles) ->
            CurioGenreShare(
                genre = genre,
                titles = titles,
                share = titles.toFloat() / totalTags,
                examples = keysByGenre[genre].orEmpty().mapNotNull { nameAndPoster[it] }.sortedBy { it.poster == null }.take(GENRE_EXAMPLES),
            )
        }
    val othersShare = if (totalTags == 0) 0f else (1f - top.sumOf { it.share.toDouble() }.toFloat()).coerceAtLeast(0f)

    val minutes = (movieMs + seriesMs) / 60_000L
    val xp = minutes * CurioLevels.XP_PER_MINUTE + watched.size.toLong() * CurioLevels.XP_PER_FINISHED_TITLE

    return CurioWatchStats(
        movieWatchedMs = movieMs,
        seriesWatchedMs = seriesMs,
        titlesWatched = typeBalance.titleTotal,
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

/** The traits this viewing earns, most telling first. At most three are shown, so the chips fit on one row. */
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

private const val CURIO_STATS_MINUTE_MS = 60_000L
private const val CURIO_STATS_FALLBACK_MOVIE_MINUTES = 115L
private const val CURIO_STATS_FALLBACK_EPISODE_MINUTES = 42L

/** The mobile profile-insights content kind, or null for live TV and anything unrecognised. */
internal fun curioContentKind(type: String?): String? = when (type?.trim()?.lowercase()) {
    "movie", "film" -> "movie"
    "series", "show", "tv", "tvshow", "anime" -> "series"
    else -> null
}

/** URL-like ids and titles belong to live channels, which profile watch time leaves out. */
private fun String?.isCurioUrlLike(): Boolean {
    val value = this?.trim()?.lowercase().orEmpty()
    return value.startsWith("http://") || value.startsWith("https://") ||
        value.startsWith("rtmp://") || value.startsWith("rtsp://") ||
        value.endsWith(".m3u") || value.endsWith(".m3u8")
}

private fun WatchProgress.curioActivityKey(): String? {
    val kind = curioContentKind(contentType) ?: return null
    if (!(kind == "movie" || (kind == "series" && season != null && episode != null))) return null
    val id = contentId.trim().takeIf { it.isNotBlank() } ?: return null
    return "$kind:$id:${season ?: -1}:${episode ?: -1}"
}

private fun WatchedItem.curioActivityKey(): String? {
    val kind = curioContentKind(contentType) ?: return null
    if (!(kind == "movie" || (kind == "series" && season != null && episode != null))) return null
    val id = contentId.trim().takeIf { it.isNotBlank() } ?: return null
    return "$kind:$id:${season ?: -1}:${episode ?: -1}"
}

private fun curioFallbackDurationMs(kind: String?, isEpisode: Boolean): Long = when {
    kind == "movie" && !isEpisode -> CURIO_STATS_FALLBACK_MOVIE_MINUTES * CURIO_STATS_MINUTE_MS
    kind == "series" && isEpisode -> CURIO_STATS_FALLBACK_EPISODE_MINUTES * CURIO_STATS_MINUTE_MS
    else -> 0L
}

/**
 * One progress row's tracked time, the mobile way: the full effective duration once completed,
 * otherwise the position clamped to the duration, otherwise the explicit percentage of it. A row
 * with no duration at all counts the fallback duration, and with neither, just its position.
 */
private fun WatchProgress.curioTrackedDurationMs(): Long {
    val isEpisode = season != null && episode != null
    val effectiveDurationMs = if (duration > 0L) duration else curioFallbackDurationMs(curioContentKind(contentType), isEpisode)
    if (effectiveDurationMs <= 0L) return position.coerceAtLeast(0L)
    if (isCompleted()) return effectiveDurationMs
    if (position > 0L) return position.coerceIn(0L, effectiveDurationMs)
    val explicitPercent = progressPercent?.coerceIn(0f, 100f) ?: return 0L
    return (effectiveDurationMs * (explicitPercent / 100f)).toLong().coerceIn(0L, effectiveDurationMs)
}

/** A watched item's estimated full runtime from known title facts, else the mobile fallbacks. */
private fun WatchedItem.curioEstimatedDurationMs(runtimesByTitleKey: Map<String, CurioTitleRuntimes>): Long {
    val kind = curioContentKind(contentType) ?: return 0L
    val facts = runtimesByTitleKey["$kind:${contentId.trim()}"]
    val minutes = when {
        kind == "movie" && season == null && episode == null ->
            facts?.movieRuntimeMinutes?.toLong() ?: CURIO_STATS_FALLBACK_MOVIE_MINUTES
        kind == "series" && season != null && episode != null ->
            facts?.episodeRuntimeMinutes?.get(season to episode)?.toLong() ?: CURIO_STATS_FALLBACK_EPISODE_MINUTES
        else -> return 0L
    }
    return minutes * CURIO_STATS_MINUTE_MS
}

/** Mobile's profile-insights entry filter, plus its duplicate-row collapse, in TV terms. */
internal fun curioProfileEntries(progress: List<WatchProgress>): List<WatchProgress> = progress
    .filter { curioContentKind(it.contentType) != null && !it.contentId.isCurioUrlLike() && !it.name.isCurioUrlLike() }
    .distinctBy { listOf(it.contentType, it.contentId, it.videoId, it.season, it.episode).joinToString("|") }

/** Watched items mobile counts as profile content: a known kind, and no live-channel markers. */
private fun WatchedItem.isCurioProfileContent(): Boolean =
    curioContentKind(contentType) != null && !contentId.isCurioUrlLike() && !title.isCurioUrlLike()

/** Mobile's engaged-titles balance: watched/completed films, plus series with real engagement. */
internal data class CurioTypeBalance(
    val movieTitleIds: Set<String>,
    val seriesTitleIds: Set<String>,
) {
    val titleTotal: Int get() = movieTitleIds.size + seriesTitleIds.size

    val titleKeys: List<String> =
        movieTitleIds.map { id -> "movie:$id" } + seriesTitleIds.map { id -> "series:$id" }
}

private const val CURIO_SERIES_MIN_ENGAGED_EPISODES = 2

/** Mobile's type balance over already-filtered progress entries and this profile's watched items. */
internal fun curioTypeBalance(
    entries: List<WatchProgress>,
    watchedItems: List<WatchedItem>,
    fullyWatchedSeriesIds: Set<String>,
): CurioTypeBalance {
    val watchedMovieIds = mutableSetOf<String>()
    val completedSeriesIds = mutableSetOf<String>()
    val engagedEpisodesBySeries = mutableMapOf<String, MutableSet<String>>()

    watchedItems.filter { it.isCurioProfileContent() }.forEach { item ->
        val id = item.contentId.trim().takeIf { it.isNotBlank() } ?: return@forEach
        when (curioContentKind(item.contentType)) {
            "movie" -> if (item.season == null && item.episode == null) watchedMovieIds += id
            "series" -> {
                if (item.season != null && item.episode != null) {
                    engagedEpisodesBySeries.getOrPut(id) { mutableSetOf() } += "${item.season}:${item.episode}"
                } else if (!item.contentType.equals("tv", ignoreCase = true)) {
                    completedSeriesIds += id
                }
                if (id in fullyWatchedSeriesIds) completedSeriesIds += id
            }
        }
    }
    entries.forEach { entry ->
        val id = entry.contentId.trim().takeIf { it.isNotBlank() } ?: return@forEach
        when (curioContentKind(entry.contentType)) {
            "movie" -> if (entry.isCompleted()) watchedMovieIds += id
            "series" -> {
                val season = entry.season
                val episode = entry.episode
                if (season != null && episode != null && entry.curioTrackedDurationMs() > 0L) {
                    engagedEpisodesBySeries.getOrPut(id) { mutableSetOf() } += "$season:$episode"
                }
            }
        }
    }

    val engagedSeriesIds = completedSeriesIds + engagedEpisodesBySeries
        .filterValues { episodes -> episodes.size >= CURIO_SERIES_MIN_ENGAGED_EPISODES }
        .keys
    return CurioTypeBalance(watchedMovieIds.toSet(), engagedSeriesIds.toSet())
}

/** The balance title keys for a profile's pools, for deciding which title facts to hydrate. */
internal fun curioTypeBalanceTitleKeys(
    progress: List<WatchProgress>,
    watchedItems: List<WatchedItem>,
    fullyWatchedSeriesIds: Set<String>,
): List<String> = curioTypeBalance(curioProfileEntries(progress), watchedItems, fullyWatchedSeriesIds).titleKeys

/**
 * Mobile genre cleaning: combined genres split on '&' ("Action & Adventure" counts as both),
 * Sci-Fi spellings folded to "Science Fiction", blank and duplicate (case-insensitive) dropped.
 */
internal fun curioCleanGenres(genres: List<String>): List<String> = genres
    .flatMap { genre -> genre.split('&') }
    .map { genre -> genre.trim() }
    .filter { genre -> genre.isNotBlank() }
    .map { genre -> CURIO_GENRE_ALIASES[genre.lowercase()] ?: genre }
    .distinctBy { genre -> genre.lowercase() }

private val CURIO_GENRE_ALIASES = mapOf(
    "sci-fi" to "Science Fiction",
    "sci fi" to "Science Fiction",
    "scifi" to "Science Fiction",
    "science-fiction" to "Science Fiction",
    "science fiction" to "Science Fiction",
)

/**
 * Mobile watch time: progress rows and watched items are merged per activity (one film, or one
 * episode), keeping the larger value, then summed into movie and series totals.
 */
private fun curioMobileWatchTime(
    entries: List<WatchProgress>,
    watchedItems: List<WatchedItem>,
    runtimesByTitleKey: Map<String, CurioTitleRuntimes>,
): Pair<Long, Long> {
    val durationByKey = HashMap<String, Long>()
    entries
        .forEach { entry ->
            val key = entry.curioActivityKey() ?: return@forEach
            val durationMs = entry.curioTrackedDurationMs()
            if (durationMs > (durationByKey[key] ?: 0L)) durationByKey[key] = durationMs
        }
    val seenWatchedKeys = HashSet<String>()
    watchedItems
        .filter { curioContentKind(it.contentType) != null && !it.contentId.isCurioUrlLike() && !it.title.isCurioUrlLike() }
        .forEach { item ->
            val key = item.curioActivityKey() ?: return@forEach
            if (!seenWatchedKeys.add(key)) return@forEach
            val durationMs = item.curioEstimatedDurationMs(runtimesByTitleKey)
            if (durationMs > (durationByKey[key] ?: 0L)) durationByKey[key] = durationMs
        }
    var movieMs = 0L
    var seriesMs = 0L
    durationByKey.forEach { (key, durationMs) ->
        when (key.substringBefore(':')) {
            "movie" -> movieMs += durationMs
            "series" -> seriesMs += durationMs
        }
    }
    return movieMs to seriesMs
}

/** Parses a meta runtime string ("115", "115 min", "1h 55m", "1:55") into minutes, as mobile does. */
internal fun parseCurioRuntimeMinutes(value: String?): Int? {
    val runtime = value?.trim()?.takeIf { it.isNotBlank() } ?: return null
    CURIO_RUNTIME_COLON_REGEX.matchEntire(runtime)?.let { match ->
        val hours = match.groupValues[1].toIntOrNull() ?: return null
        val minutes = match.groupValues[2].toIntOrNull() ?: return null
        return ((hours * 60) + minutes).coerceAtLeast(0)
    }
    val hoursToken = CURIO_RUNTIME_HOURS_REGEX.find(runtime)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val minutesToken = CURIO_RUNTIME_MINUTES_REGEX.find(runtime)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (hoursToken != null || minutesToken != null) {
        return (((hoursToken ?: 0).coerceAtLeast(0) * 60) + (minutesToken ?: 0).coerceAtLeast(0))
    }
    return CURIO_RUNTIME_DIGITS_REGEX.matchEntire(runtime)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0)
}

private val CURIO_RUNTIME_HOURS_REGEX = Regex("""(?i)(\d+)\s*h(?:ours?)?""")
private val CURIO_RUNTIME_MINUTES_REGEX = Regex("""(?i)(\d+)\s*m(?:in(?:ute)?s?)?""")
private val CURIO_RUNTIME_COLON_REGEX = Regex("""^\s*(\d+)\s*:\s*(\d{1,2})\s*$""")
private val CURIO_RUNTIME_DIGITS_REGEX = Regex("""^\s*(\d+)\s*$""")
