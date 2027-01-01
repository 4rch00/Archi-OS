package com.nuvio.app.features.tmdb

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object TmdbService {
    private val log = Logger.withTag("TmdbService")
    private val json = Json { ignoreUnknownKeys = true }
    private val imdbToTmdbCache = linkedMapOf<String, String>()
    private val tmdbToImdbCache = linkedMapOf<String, String>()
    private val cacheMutex = Mutex()

    suspend fun ensureTmdbId(videoId: String, mediaType: String, fallbackImdbId: String? = null): String? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()

        val normalized = videoId
            .removePrefix("tmdb:")
            .removePrefix("movie:")
            .removePrefix("series:")
            .substringBefore(':')
            .substringBefore('/')
            .trim()

        if (normalized.isBlank()) return null
        if (normalized.all(Char::isDigit)) return normalized
        if (normalized.startsWith("tt", ignoreCase = true)) {
            return imdbToTmdb(imdbId = normalized, mediaType = mediaType, apiKey = apiKey)
        }

        // Fallback: use the IMDB ID supplied by the addon's meta response
        val normalizedFallback = fallbackImdbId
            ?.trim()
            ?.substringBefore(':')
            ?.takeIf { it.startsWith("tt", ignoreCase = true) }
        if (normalizedFallback != null) {
            return imdbToTmdb(imdbId = normalizedFallback, mediaType = mediaType, apiKey = apiKey)
        }

        return null
    }

    suspend fun tmdbToImdb(tmdbId: Int, mediaType: String): String? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()

        val cacheKey = "$tmdbId:${normalizeMediaType(mediaType)}"
        cacheMutex.withLock {
            tmdbToImdbCache[cacheKey]?.let { return it }
        }

        val endpoint = when (normalizeMediaType(mediaType)) {
            "tv" -> "tv/$tmdbId/external_ids"
            else -> "movie/$tmdbId/external_ids"
        }
        val body = fetch<TmdbExternalIdsResponse>(endpoint = endpoint, apiKey = apiKey) ?: return null
        val imdbId = body.imdbId?.trim()?.takeIf(String::isNotBlank) ?: return null

        cacheMutex.withLock {
            tmdbToImdbCache[cacheKey] = imdbId
            imdbToTmdbCache["$imdbId:${normalizeMediaType(mediaType)}"] = tmdbId.toString()
        }
        return imdbId
    }

    /** What TMDB knows about a title found by name (for On Demand cards without provider metadata). */
    suspend fun searchTitle(title: String, mediaType: String, year: Int? = null): TmdbTitleHit? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()
        if (apiKey.isBlank() || title.isBlank()) return null
        val type = if (normalizeMediaType(mediaType) == "tv") "tv" else "movie"
        val query = linkedMapOf<String, String>("query" to title)
        if (year != null) {
            if (type == "tv") query["first_air_date_year"] = year.toString() else query["year"] = year.toString()
        }
        val body = fetch<TmdbSearchResponse>(
            endpoint = "search/$type",
            apiKey = apiKey,
            query = query.mapValues { encodeQueryValue(it.value) },
        ) ?: return null
        val result = body.results.firstOrNull { it.id > 0 } ?: return null
        return result.toHit(type)
    }

    /** What TMDB knows about a title it already has an id for. */
    suspend fun titleDetails(tmdbId: Int, mediaType: String): TmdbTitleHit? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()
        if (apiKey.isBlank() || tmdbId <= 0) return null
        val type = if (normalizeMediaType(mediaType) == "tv") "tv" else "movie"
        val body = fetch<TmdbTitleResult>(endpoint = "$type/$tmdbId", apiKey = apiKey) ?: return null
        return body.toHit(type)
    }

    private suspend fun imdbToTmdb(imdbId: String, mediaType: String, apiKey: String): String? {
        val normalizedType = normalizeMediaType(mediaType)
        val cacheKey = "$imdbId:$normalizedType"
        cacheMutex.withLock {
            imdbToTmdbCache[cacheKey]?.let { return it }
        }

        if (apiKey.isBlank()) return WikidataNumbers.tmdb(imdbId, normalizedType)?.also { number -> cacheMutex.withLock { imdbToTmdbCache[cacheKey] = number } }

        val body = fetch<TmdbFindResponse>(
            endpoint = "find/$imdbId",
            apiKey = apiKey,
            query = mapOf("external_source" to "imdb_id"),
        ) ?: return null

        val resultId = when (normalizedType) {
            "movie" -> body.movieResults.firstOrNull()?.id
            "tv" -> body.tvResults.firstOrNull()?.id
            else -> body.movieResults.firstOrNull()?.id ?: body.tvResults.firstOrNull()?.id
        }?.takeIf { it > 0 }?.toString()

        if (resultId != null) {
            cacheMutex.withLock {
                imdbToTmdbCache[cacheKey] = resultId
                tmdbToImdbCache["$resultId:$normalizedType"] = imdbId
            }
        } else {
            log.d { "No TMDB ID found for $imdbId ($normalizedType)" }
        }

        return resultId
    }

    private suspend inline fun <reified T> fetch(
        endpoint: String,
        apiKey: String,
        query: Map<String, String> = emptyMap(),
    ): T? {
        val url = buildTmdbUrl(endpoint = endpoint, apiKey = apiKey, query = query)
        return runCatching {
            json.decodeFromString<T>(httpGetText(url))
        }.onFailure { error ->
            log.w { "TMDB request failed for $endpoint: ${error.message}" }
        }.getOrNull()
    }

    internal fun normalizeMediaType(mediaType: String): String =
        when (mediaType.trim().lowercase()) {
            "movie", "film" -> "movie"
            "tv", "series", "show", "tvshow" -> "tv"
            else -> mediaType.trim().lowercase()
        }
}

internal fun buildTmdbUrl(
    endpoint: String,
    apiKey: String,
    query: Map<String, String> = emptyMap(),
): String {
    val params = linkedMapOf("api_key" to apiKey)
    query.forEach { (key, value) ->
        if (value.isNotBlank()) {
            params[key] = value
        }
    }
    return buildString {
        append("https://api.themoviedb.org/3/")
        append(endpoint.removePrefix("/"))
        if (params.isNotEmpty()) {
            append("?")
            append(params.entries.joinToString("&") { (key, value) -> "$key=$value" })
        }
    }
}

/** One title as TMDB reports it, with picture addresses ready to show. */
data class TmdbTitleHit(
    val id: Int,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
)

private fun encodeQueryValue(value: String): String =
    java.net.URLEncoder.encode(value, "UTF-8")

private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/"

@Serializable
private data class TmdbSearchResponse(
    val results: List<TmdbTitleResult> = emptyList(),
)

@Serializable
private data class TmdbTitleResult(
    val id: Int = 0,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
) {
    fun toHit(type: String): TmdbTitleHit = TmdbTitleHit(
        id = id,
        posterUrl = posterPath?.takeIf { it.isNotBlank() }?.let { "${TMDB_IMAGE_BASE}w500$it" },
        backdropUrl = backdropPath?.takeIf { it.isNotBlank() }?.let { "${TMDB_IMAGE_BASE}w780$it" },
        overview = overview?.trim()?.ifBlank { null },
        year = (if (type == "tv") firstAirDate else releaseDate)
            ?.take(4)?.takeIf { it.all(Char::isDigit) }?.toIntOrNull(),
        rating = voteAverage?.takeIf { it > 0.0 },
    )
}

@Serializable
private data class TmdbFindResponse(
    @SerialName("movie_results") val movieResults: List<TmdbExternalResult> = emptyList(),
    @SerialName("tv_results") val tvResults: List<TmdbExternalResult> = emptyList(),
)

@Serializable
private data class TmdbExternalResult(
    val id: Int,
)

@Serializable
private data class TmdbExternalIdsResponse(
    @SerialName("imdb_id") val imdbId: String? = null,
)
