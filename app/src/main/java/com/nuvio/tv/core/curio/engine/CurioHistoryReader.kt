package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.domain.repository.WatchProgressRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Looks ids up through the app's TMDB service, which already caches both directions. */
class TmdbIdLookup(
    private val service: TmdbService,
    private val kitsu: com.nuvio.tv.core.curio.CurioKitsuTmdb? = null,
) : IdLookup {
    override suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? =
        kitsu?.idsFor(kitsuId, if (kind == TitleKind.Movie) "movie" else "series")

    override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? =
        service.imdbToTmdb(imdb, if (kind == TitleKind.Movie) "movie" else "tv")

    override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? =
        service.tmdbToImdb(tmdb, if (kind == TitleKind.Movie) "movie" else "tv")
}

/**
 * Everything this profile has watched, one row per title: local history, Continue Watching progress, and
 * what Trakt reports as watched (a film marked watched only on Trakt arrives through the same repository).
 */
@Singleton
class CurioHistoryReader @Inject constructor(
    private val repo: WatchProgressRepository,
) {
    private class Acc(val kind: TitleKind, val id: String) {
        var progress = 0f
        var episodes = 0
        var last = 0L
    }

    suspend fun read(nowMs: Long): List<RawWatched> {
        val rows = LinkedHashMap<String, Acc>()
        fun row(kind: TitleKind, id: String) = rows.getOrPut("${kind.key}:${id.trim().lowercase()}") { Acc(kind, id) }

        val progress = runCatching { repo.allProgress.first() }.getOrDefault(emptyList())
        val finishedEpisodes = HashMap<String, HashSet<Pair<Int, Int>>>()
        for (p in progress) {
            if (p.contentId.isBlank()) continue
            val kind = when {
                p.season != null -> TitleKind.Series
                p.contentType.equals("movie", ignoreCase = true) -> TitleKind.Movie
                isSeriesLikeType(p.contentType) -> TitleKind.Series
                else -> continue
            }
            val acc = row(kind, p.contentId)
            acc.progress = maxOf(acc.progress, if (p.isCompleted() && p.progressPercentage < CurioWeights.FINISHED_FRACTION) 1f else p.progressPercentage)
            acc.last = maxOf(acc.last, p.lastWatched)
            val s = p.season
            val e = p.episode
            if (kind == TitleKind.Series && s != null && e != null && p.progressPercentage >= CurioWeights.FINISHED_FRACTION) {
                finishedEpisodes.getOrPut("${kind.key}:${p.contentId.trim().lowercase()}") { HashSet() }.add(s to e)
            }
        }
        finishedEpisodes.forEach { (key, eps) -> rows[key]?.let { it.episodes = maxOf(it.episodes, eps.size) } }

        // Trakt and other trackers: films marked watched, and the episodes watched of each show.
        val unknownAge = nowMs - CurioWeights.UNKNOWN_WATCH_AGE_DAYS * TasteProfile.DAY_MS
        runCatching { repo.observeWatchedMovieIds().first() }.getOrDefault(emptySet()).forEach { id ->
            if (id.isBlank()) return@forEach
            val acc = row(TitleKind.Movie, id)
            acc.progress = 1f
            if (acc.last == 0L) acc.last = unknownAge
        }
        runCatching { repo.getWatchedShowEpisodes() }.getOrDefault(emptyMap()).forEach { (id, eps) ->
            if (id.isBlank() || eps.isEmpty()) return@forEach
            val acc = row(TitleKind.Series, id)
            acc.episodes = maxOf(acc.episodes, eps.size)
            acc.progress = maxOf(acc.progress, 1f)
            if (acc.last == 0L) acc.last = unknownAge
        }

        return rows.values.map { RawWatched(it.kind, it.id, it.progress, it.episodes, if (it.last == 0L) unknownAge else it.last) }
    }
}
