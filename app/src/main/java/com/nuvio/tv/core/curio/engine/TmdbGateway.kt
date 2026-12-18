package com.nuvio.tv.core.curio.engine

import android.util.Log
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbFullResponse
import com.nuvio.tv.data.remote.api.TmdbRecommendationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/** A title as a discover or recommendations page describes it: enough to score roughly, not to tag moods. */
data class PartialTitle(
    val tmdbId: Int,
    val kind: TitleKind,
    val name: String,
    val year: Int?,
    val genres: List<Int>,
    val voteAverage: Float,
    val voteCount: Int,
    val popularity: Float,
    val language: String?,
    val poster: String?,
    val backdrop: String?,
    val overview: String?,
    val adult: Boolean,
) {
    fun toFacts(): TitleFacts = TitleFacts(
        key = TitleKeys.tmdbKey(kind, tmdbId),
        kind = kind,
        tmdbId = tmdbId,
        name = name,
        year = year,
        genres = Genres.normalize(genres),
        originalLanguage = language,
        voteAverage = voteAverage,
        voteCount = voteCount,
        popularity = popularity,
        poster = poster,
        backdrop = backdrop,
        overview = overview,
        adult = adult,
        partial = true,
    )
}

/** One discover page. Every field is optional; [genres] and [keywords] match any of the ids listed. */
data class DiscoverQuery(
    val genres: List<Int> = emptyList(),
    val allGenres: Boolean = false,
    val keywords: List<Int> = emptyList(),
    val people: List<Int> = emptyList(),
    val language: String? = null,
    val fromDate: String? = null,
    val toDate: String? = null,
    val minVotes: Int? = null,
    val minRating: Float? = null,
    val withoutGenres: List<Int> = emptyList(),
    val sortBy: String = "vote_average.desc",
    val page: Int = 1,
) {
    /** A stable text for caching a page. */
    fun cacheKey(kind: TitleKind): String =
        "d:${kind.key}:g${genres.joinToString(",")}${if (allGenres) "&" else "|"}k${keywords.joinToString(",")}" +
            ":p${people.joinToString(",")}:l$language:f$fromDate:t$toDate:v$minVotes:r$minRating:w${withoutGenres.joinToString(",")}:s$sortBy:n$page"
}

/** What the candidate search needs from TMDB. Faked in tests with recorded responses. */
interface TmdbGateway {
    suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts?
    suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle>
    suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle>
    suspend fun trending(kind: TitleKind): List<PartialTitle>
    suspend fun keywordId(name: String): Int?
}

/**
 * TMDB over the app's existing client. At most four requests at once and about 30 a second, so a build
 * never starves playback or trips TMDB's limits.
 */
@Singleton
class TmdbGatewayImpl @Inject constructor(
    private val api: TmdbApi,
    private val tmdb: TmdbService,
) : TmdbGateway {
    private val permits = Semaphore(MAX_PARALLEL)
    private val spacing = Mutex()
    private var lastCallAt = 0L
    private var failures = 0

    private suspend fun <T> limited(block: suspend () -> T?): T? = permits.withPermit {
        spacing.withLock {
            val wait = lastCallAt + MIN_GAP_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            lastCallAt = System.currentTimeMillis()
        }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failures++ < 8) Log.w("CurioTmdb", "TMDB call failed: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }

    override suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts? = limited {
        val response = if (kind == TitleKind.Movie) api.getMovieFull(tmdbId, tmdb.apiKey()) else api.getTvFull(tmdbId, tmdb.apiKey())
        response.ok("full")?.let { toFacts(kind, it) }
    }

    override suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle> = limited {
        val r = if (kind == TitleKind.Movie) api.getMovieRecommendations(tmdbId, tmdb.apiKey()) else api.getTvRecommendations(tmdbId, tmdb.apiKey())
        r.ok("tmdb")?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    } ?: emptyList()

    override suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle> = limited {
        val genres = (if (kind == TitleKind.Series) query.genres.map(::tvGenre) else query.genres).distinct()
        val without = (if (kind == TitleKind.Series) query.withoutGenres.map(::tvGenre) else query.withoutGenres).distinct()
        val joinGenres = genres.joinToString(if (query.allGenres) "," else "|").ifBlank { null }
        val keywords = query.keywords.joinToString("|").ifBlank { null }
        val key = tmdb.apiKey()
        val r = if (kind == TitleKind.Movie) {
            api.discoverMovies(
                apiKey = key, page = query.page, sortBy = query.sortBy, voteCountGte = query.minVotes,
                withGenres = joinGenres, releaseDateGte = query.fromDate, releaseDateLte = query.toDate,
                voteAverageGte = query.minRating?.toDouble(), withOriginalLanguage = query.language,
                withKeywords = keywords, withoutGenres = without.joinToString(",").ifBlank { null },
                withPeople = query.people.joinToString("|").ifBlank { null },
            )
        } else {
            api.discoverTv(
                apiKey = key, page = query.page, sortBy = query.sortBy, voteCountGte = query.minVotes,
                withGenres = joinGenres, firstAirDateGte = query.fromDate, firstAirDateLte = query.toDate,
                voteAverageGte = query.minRating?.toDouble(), withOriginalLanguage = query.language,
                withKeywords = keywords, withoutGenres = without.joinToString(",").ifBlank { null },
            )
        }
        r.ok("tmdb")?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    } ?: emptyList()

    override suspend fun trending(kind: TitleKind): List<PartialTitle> = limited {
        val r = api.getTrending(if (kind == TitleKind.Movie) "movie" else "tv", tmdb.apiKey())
        r.ok("tmdb")?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    } ?: emptyList()

    override suspend fun keywordId(name: String): Int? = limited {
        val r = api.searchKeywords(tmdb.apiKey(), name)
        val rows = r.ok("tmdb")?.results.orEmpty()
        (rows.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: rows.firstOrNull())?.id
    }

    /** The body of a successful response, or null, noting the first few failures in the log. */
    private fun <T> retrofit2.Response<T>.ok(what: String): T? {
        if (!isSuccessful && failures++ < 8) Log.w("CurioTmdb", "$what: HTTP ${code()}")
        return body()?.takeIf { isSuccessful }
    }

    private fun tvGenre(id: Int): Int = when (id) {
        Genres.SCIFI, Genres.FANTASY -> 10765
        Genres.ACTION, Genres.ADVENTURE -> 10759
        Genres.WAR -> 10768
        else -> id
    }

    private fun TmdbDiscoverResult.toPartial(kind: TitleKind): PartialTitle? {
        val name = (if (kind == TitleKind.Movie) title else this.name) ?: originalTitle ?: originalName ?: return null
        return PartialTitle(
            tmdbId = id, kind = kind, name = name,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            genres = genreIds.orEmpty(), voteAverage = (voteAverage ?: 0.0).toFloat(), voteCount = voteCount ?: 0,
            popularity = (popularity ?: 0.0).toFloat(), language = originalLanguage,
            poster = posterPath, backdrop = backdropPath, overview = overview, adult = adult ?: false,
        )
    }

    private fun TmdbRecommendationResult.toPartial(kind: TitleKind): PartialTitle? {
        val name = (if (kind == TitleKind.Movie) title else this.name) ?: originalTitle ?: originalName ?: return null
        return PartialTitle(
            tmdbId = id, kind = kind, name = name,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            genres = genreIds.orEmpty(), voteAverage = (voteAverage ?: 0.0).toFloat(), voteCount = voteCount ?: 0,
            popularity = 0f, language = originalLanguage,
            poster = posterPath, backdrop = backdropPath, overview = overview, adult = false,
        )
    }

    private fun toFacts(kind: TitleKind, r: TmdbFullResponse): TitleFacts {
        val imdb = r.externalIds?.imdbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val ref = TitleRef(kind, imdb = imdb, tmdb = r.id)
        val kw = (r.keywords?.keywords ?: r.keywords?.results).orEmpty().take(30)
        fun person(id: Int?, name: String?, path: String?) =
            if (id != null && !name.isNullOrBlank()) FactPerson(id, name, Art.person(path)) else null

        val directors: List<FactPerson>
        val writers: List<FactPerson>
        val cast: List<FactPerson>
        if (kind == TitleKind.Movie) {
            val crew = r.credits?.crew.orEmpty()
            directors = crew.filter { it.job == "Director" }.mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = crew.filter { it.job == "Screenplay" || it.job == "Writer" }.mapNotNull { person(it.id, it.name, it.profilePath) }.distinctBy { it.id }.take(2)
            cast = r.credits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        } else {
            directors = r.createdBy.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = emptyList()
            cast = r.aggregateCredits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        }
        val cert = if (kind == TitleKind.Movie) {
            val byCountry = r.releaseDates?.results.orEmpty()
            val us = byCountry.firstOrNull { it.iso31661 == "US" }
            (us ?: byCountry.firstOrNull())?.releaseDates.orEmpty().firstOrNull { !it.certification.isNullOrBlank() }?.certification
        } else {
            val byCountry = r.contentRatings?.results.orEmpty()
            (byCountry.firstOrNull { it.iso31661 == "US" } ?: byCountry.firstOrNull())?.rating?.takeIf { it.isNotBlank() }
        }
        return TitleFacts(
            key = ref.key, kind = kind, tmdbId = r.id, imdbId = imdb,
            name = (if (kind == TitleKind.Movie) r.title else r.name) ?: "",
            year = (r.releaseDate ?: r.firstAirDate)?.take(4)?.toIntOrNull(),
            genres = Genres.normalize(r.genres.orEmpty().map { it.id }),
            keywordIds = kw.map { it.id }, keywordNames = kw.map { it.name.orEmpty().lowercase() },
            directors = directors, writers = writers, cast = cast,
            originalLanguage = r.originalLanguage,
            countries = (r.productionCountries.orEmpty().mapNotNull { it.iso31661 } + r.originCountry.orEmpty()).distinct(),
            runtimeMinutes = if (kind == TitleKind.Movie) r.runtime else r.episodeRunTime?.firstOrNull(),
            voteAverage = (r.voteAverage ?: 0.0).toFloat(), voteCount = r.voteCount ?: 0,
            popularity = (r.popularity ?: 0.0).toFloat(),
            certification = cert, collectionId = r.belongsToCollection?.id,
            poster = r.posterPath, backdrop = r.backdropPath, overview = r.overview,
            adult = r.adult ?: false, partial = false,
        )
    }

    private companion object {
        const val MAX_PARALLEL = 4
        const val MIN_GAP_MS = 33L
    }
}
