package com.nuvio.tv.core.curio

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbRecommendationResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TMDB's own recommendations for the titles a profile watched most recently, offered to Curio as candidates.
 *
 * Each result is returned under the watched title it came from, keyed by that title's name, so the shelf can say why
 * it is there. Only the [SEEDS] most recent watched titles are asked about, and each answer is kept for a day.
 * Genres come from TMDB's genre lists, because the mood rules only accept titles that carry a genre.
 */
@Singleton
class CurioTmdbRecommendations @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService,
) {
    private class Kept(val at: Long, val items: List<MetaPreview>)

    // Written from the parallel seed lookups.
    private val kept = java.util.concurrent.ConcurrentHashMap<String, Kept>()
    private val genreNames = java.util.concurrent.ConcurrentHashMap<String, Map<Int, String>>()

    /** Watched title name -> TMDB's recommendations for it, for the most recently watched titles. */
    suspend fun forHistory(history: List<WatchProgress>): Map<String, List<MetaPreview>> {
        val key = BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return emptyMap()
        val seeds = history
            .groupBy { it.contentId }
            .map { (_, items) -> items.maxBy { it.lastWatched } }
            .sortedByDescending { it.lastWatched }
            .take(SEEDS)
        val now = System.currentTimeMillis()
        // The seeds are independent: ask about all of them at once. Sequential lookups made the
        // first Curio visit wait for five titles' worth of id lookup, genre list and recommendations.
        val fetched = coroutineScope {
            seeds.map { seed ->
                async {
                    val mediaType = if (seed.contentType.equals("movie", ignoreCase = true)) "movie" else "series"
                    val cacheKey = "${seed.contentId}:$mediaType"
                    val cached = kept[cacheKey]?.takeIf { now - it.at < DAY_MS }
                    val items = cached?.items
                        ?: fetch(seed.contentId, mediaType, key)?.also { kept[cacheKey] = Kept(now, it) }
                        ?: return@async null
                    items.takeIf { it.isNotEmpty() }?.let { seed.name to it }
                }
            }.map { it.await() }
        }
        val out = LinkedHashMap<String, List<MetaPreview>>()
        fetched.filterNotNull().forEach { (name, items) -> out[name] = items }
        return out
    }

    /** TMDB's recommendations for one watched title, or null when they could not be had. */
    private suspend fun fetch(contentId: String, mediaType: String, key: String): List<MetaPreview>? = try {
        val tmdbId = tmdbService.ensureTmdbId(contentId, mediaType)?.toIntOrNull() ?: return null
        val names = genres(mediaType, key)
        val results = if (mediaType == "movie") {
            tmdbApi.getMovieRecommendations(tmdbId, key).body()?.results
        } else {
            tmdbApi.getTvRecommendations(tmdbId, key).body()?.results
        }
        results.orEmpty().take(PER_SEED).map { it.toPreview(mediaType, names) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** TMDB's genre names by id for one kind of title, fetched once and kept for the session. */
    private suspend fun genres(mediaType: String, key: String): Map<Int, String> {
        genreNames[mediaType]?.let { return it }
        val list = if (mediaType == "movie") {
            tmdbApi.getMovieGenres(key).body()?.genres
        } else {
            tmdbApi.getTvGenres(key).body()?.genres
        }
        val map = list.orEmpty().associate { it.id to it.name }
        if (map.isNotEmpty()) genreNames[mediaType] = map
        return map
    }

    private fun TmdbRecommendationResult.toPreview(mediaType: String, names: Map<Int, String>): MetaPreview {
        val movie = mediaType == "movie"
        return MetaPreview(
            id = "tmdb:$id",
            type = if (movie) ContentType.MOVIE else ContentType.SERIES,
            name = (if (movie) title else name) ?: originalTitle ?: originalName ?: "",
            poster = posterPath?.let { "https://image.tmdb.org/t/p/w342$it" },
            posterShape = PosterShape.POSTER,
            // Landscape cards are 256dp wide, so w780 is enough and loads far faster than w1280.
            background = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" },
            logo = null,
            description = overview?.takeIf { it.isNotBlank() },
            releaseInfo = (releaseDate ?: firstAirDate)?.take(4),
            imdbRating = voteAverage?.toFloat(),
            voteCount = voteCount,
            genres = genreIds.orEmpty().mapNotNull { names[it] },
        )
    }

    private companion object {
        const val SEEDS = 5
        const val PER_SEED = 12
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
