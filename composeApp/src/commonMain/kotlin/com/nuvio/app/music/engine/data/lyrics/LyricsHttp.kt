package com.nuvio.app.music.engine.data.lyrics

import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Shared plumbing for the lyric providers.
 *
 * They are all raced against each other by [LyricsRepository], so a provider
 * that hangs holds up the whole lookup. [LYRICS_TIMEOUT_SECONDS] is deliberately
 * short: a lyric that arrives after the second chorus is of no use to anyone,
 * and the fallbacks behind it are the better answer.
 */
private const val LYRICS_TIMEOUT_SECONDS = 6L

internal const val LYRICS_AGENT = "BitChord (https://github.com/bitchord)"

val lyricsJson = Json { ignoreUnknownKeys = true; isLenient = true }

private val client by lazy {
    HttpClient(createMusicHttpClientEngine()) {
        install(HttpTimeout) {
            requestTimeoutMillis = LYRICS_TIMEOUT_SECONDS * 1_000
            connectTimeoutMillis = 3_000
            socketTimeoutMillis = LYRICS_TIMEOUT_SECONDS * 1_000
        }
    }
}

// PaxSenix's authenticated routes often have to query an upstream catalogue
// before answering. Keep the fast deadline for the ordinary providers, but
// match PaxSenix's own client timeout here so valid requests are not discarded
// while its backend is still resolving a track.
private val authenticatedClient by lazy {
    HttpClient(createMusicHttpClientEngine()) {
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
    }
}

/** Body of a successful GET, or null for any failure at all. */
internal suspend fun lyricsGet(url: String): String? =
    httpGet(client, url, "User-Agent" to LYRICS_AGENT, "Accept" to "application/json")

/** Body of an authenticated provider GET without service-specific browser headers. */
internal suspend fun lyricsGetBearer(url: String, bearer: String): String? {
    if (bearer.isBlank()) return null
    return httpGet(
        authenticatedClient,
        url,
        "User-Agent" to LYRICS_AGENT,
        "Accept" to "application/json, text/plain, */*",
        "Authorization" to "Bearer $bearer",
    )
}

/**
 * [lyricsGet], with a bearer token and the headers Apple's own web player
 * sends alongside one — `amp-api.music.apple.com` answers a token with no
 * `Origin` at all the same way it answers a wrong one, with a 403.
 */
internal suspend fun lyricsGetAuthorized(url: String, bearer: String): String? =
    httpGet(
        client,
        url,
        "User-Agent" to LYRICS_AGENT,
        "Accept" to "application/json",
        "Authorization" to "Bearer $bearer",
        "Origin" to "https://music.apple.com",
        "Referer" to "https://music.apple.com/",
    )

private suspend fun httpGet(
    http: HttpClient,
    url: String,
    vararg headers: Pair<String, String>,
): String? = withContext(musicIoDispatcher) {
    runCatching {
        val response = http.get(url) {
            headers.forEach { (name, value) -> header(name, value) }
        }
        if (response.status.value in 200..299) response.bodyAsText() else null
    }.getOrNull()
}
