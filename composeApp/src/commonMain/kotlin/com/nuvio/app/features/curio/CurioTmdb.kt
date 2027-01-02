package com.nuvio.app.features.curio

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * The TMDB calls Curio makes, ported from the TV app (CurioMoodLists, CurioTmdbRecommendations, CurioViewModel's
 * logo and backdrop lookups). Each call returns null or an empty list when it fails, so a missing answer only
 * means a missing suggestion, never a crash.
 */
internal object CurioTmdb {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun apiKey(): String = TmdbSettingsRepository.effectiveApiKey()

    private suspend inline fun <reified T> get(endpoint: String, query: Map<String, String> = emptyMap()): T? = try {
        val url = buildTmdbUrl(endpoint = endpoint, apiKey = apiKey(), query = query)
        json.decodeFromString<T>(httpGetText(url))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** TMDB's genre names by id for films and for series. */
    suspend fun genreNames(movie: Boolean): Map<Int, String> {
        val endpoint = if (movie) "genre/movie/list" else "genre/tv/list"
        return get<GenreList>(endpoint)?.genres.orEmpty().associate { it.id to it.name }
    }

    /** One discover query, as the mood lists read it. */
    suspend fun discover(
        movie: Boolean,
        sortBy: String,
        withGenres: String?,
        withoutGenres: String?,
        voteAverageGte: Double,
        voteCountGte: Int,
        withOriginalLanguage: String?,
    ): List<TmdbResult> {
        val query = buildMap {
            put("sort_by", sortBy)
            withGenres?.let { put("with_genres", it) }
            withoutGenres?.takeIf { it.isNotBlank() }?.let { put("without_genres", it) }
            put("vote_average.gte", voteAverageGte.toString())
            put("vote_count.gte", voteCountGte.toString())
            withOriginalLanguage?.let { put("with_original_language", it) }
            put("include_adult", "false")
        }
        val endpoint = if (movie) "discover/movie" else "discover/tv"
        return get<ResultList>(endpoint, query)?.results.orEmpty()
    }

    /** TMDB's recommendations for one title, as previews keyed by TMDB id. */
    suspend fun recommendations(tmdbId: Int, movie: Boolean, names: Map<Int, String>): List<MetaPreview> {
        val endpoint = if (movie) "movie/$tmdbId/recommendations" else "tv/$tmdbId/recommendations"
        val results = get<ResultList>(endpoint)?.results.orEmpty().take(RECOMMENDATIONS_PER_SEED)
        return results.map { it.toPreview(movie, names) }
    }

    /** The IMDb id for a TMDB title, through the same cache the metadata uses. */
    suspend fun imdbIdOf(tmdbId: Int, movie: Boolean): String? =
        TmdbService.tmdbToImdb(tmdbId, if (movie) "movie" else "series")

    /** TMDB's logo for a title, English first, or null when TMDB has none. */
    suspend fun logoUrl(tmdbId: Int, movie: Boolean): String? {
        val images = images(tmdbId, movie) ?: return null
        val logos = images.logos.orEmpty()
        val pick = logos.firstOrNull { it.iso6391 == "en" } ?: logos.firstOrNull()
        return pick?.filePath?.let { "https://image.tmdb.org/t/p/w500$it" }
    }

    /** TMDB's full-width backdrop for a title, English or unlabelled first, or null. */
    suspend fun backdropUrl(tmdbId: Int, movie: Boolean): String? {
        val images = images(tmdbId, movie) ?: return null
        val backdrops = images.backdrops.orEmpty()
        val pick = backdrops.firstOrNull { it.iso6391 == null || it.iso6391 == "en" } ?: backdrops.firstOrNull()
        return pick?.filePath?.let { "https://image.tmdb.org/t/p/w1280$it" }
    }

    private suspend fun images(tmdbId: Int, movie: Boolean): ImageList? {
        val endpoint = if (movie) "movie/$tmdbId/images" else "tv/$tmdbId/images"
        return get<ImageList>(endpoint)
    }

    /** A TMDB title that is not a film is a series for Curio. */
    suspend fun tmdbIdFromTvdb(tvdbId: Int, movie: Boolean): Int? {
        val response = get<FindResponse>(
            "find/$tvdbId",
            mapOf("external_source" to "tvdb_id"),
        ) ?: return null
        return if (movie) response.movieResults.firstOrNull()?.id else response.tvResults.firstOrNull()?.id
    }

    private const val RECOMMENDATIONS_PER_SEED = 12
    private const val RECOMMENDATION_SEEDS = 5
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val recommendationCache = HashMap<String, Pair<Long, List<MetaPreview>>>()
    private val genreNameCache = HashMap<Boolean, Map<Int, String>>()

    /**
     * TMDB's recommendations for the most recently watched titles, keyed by the watched title they came from, as the
     * TV app does. Each answer is kept for a day, and only the five latest titles are asked about.
     */
    suspend fun recommendationsFor(history: List<CurioHistoryEntry>): Map<String, List<MetaPreview>> {
        val seeds = history
            .groupBy { it.contentId }
            .map { (_, items) -> items.maxBy { it.lastWatched } }
            .sortedByDescending { it.lastWatched }
            .take(RECOMMENDATION_SEEDS)
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        val out = LinkedHashMap<String, List<MetaPreview>>()
        for (seed in seeds) {
            val movie = seed.contentType.equals("movie", ignoreCase = true)
            val cacheKey = "${seed.contentId}:${if (movie) "movie" else "series"}"
            val cached = recommendationCache[cacheKey]?.takeIf { now - it.first < DAY_MS }?.second
            val items = cached ?: run {
                val tmdbId = try {
                    TmdbService.ensureTmdbId(seed.contentId, if (movie) "movie" else "series")?.toIntOrNull()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: return@run null
                val names = genreNameCache[movie] ?: genreNames(movie).also { if (it.isNotEmpty()) genreNameCache[movie] = it }
                try {
                    recommendations(tmdbId, movie, names)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }?.also { recommendationCache[cacheKey] = now to it }
            if (!items.isNullOrEmpty()) out[seed.name] = items
        }
        return out
    }

    private fun TmdbResult.toPreview(movie: Boolean, names: Map<Int, String>): MetaPreview = MetaPreview(
        id = "tmdb:$id",
        type = if (movie) "movie" else "series",
        name = (if (movie) title else name) ?: originalTitle ?: originalName ?: "",
        poster = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
        posterShape = PosterShape.Poster,
        // Landscape cards are 256dp wide, so w780 is enough and loads far faster than w1280.
        banner = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" },
        description = overview?.takeIf { it.isNotBlank() },
        releaseInfo = (releaseDate ?: firstAirDate)?.take(4),
        imdbRating = voteAverage?.let { ((it * 10).roundToInt() / 10.0).toString() },
        voteCount = voteCount,
        genres = genreIds.orEmpty().mapNotNull { names[it] },
        language = originalLanguage,
    )
}

/** One title from a TMDB list or discover answer. */
@Serializable
internal data class TmdbResult(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    @SerialName("genre_ids") val genreIds: List<Int>? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
)

@Serializable
internal data class ResultList(val results: List<TmdbResult> = emptyList())

@Serializable
internal data class GenreItem(val id: Int, val name: String)

@Serializable
internal data class GenreList(val genres: List<GenreItem> = emptyList())

@Serializable
internal data class ImagePath(
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("iso_639_1") val iso6391: String? = null,
)

@Serializable
internal data class ImageList(
    val logos: List<ImagePath>? = null,
    val backdrops: List<ImagePath>? = null,
)

@Serializable
internal data class FindMatch(val id: Int)

@Serializable
internal data class FindResponse(
    @SerialName("movie_results") val movieResults: List<FindMatch> = emptyList(),
    @SerialName("tv_results") val tvResults: List<FindMatch> = emptyList(),
)
