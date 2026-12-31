package com.nuvio.app.features.streams

import com.nuvio.app.features.details.MetaDetailsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Most add-ons know a title only by its IMDb number. One that comes from the search with TMDB's found no source,
 * because nobody was even asked. Here is its other number, kept until the app ends.
 */
internal object TitleSourceIds {
    private val known = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Still to be looked up. */
    fun missing(videoId: String): Boolean = videoId.startsWith("tmdb:") && videoId !in known.value

    fun other(videoId: String): String? = known.value[videoId]?.takeIf { it != videoId }

    suspend fun look(type: String, videoId: String) {
        val parts = videoId.split(':')
        val imdb = withTimeoutOrNull(6_000L) {
            try {
                MetaDetailsRepository.fetch(type, parts.take(2).joinToString(":"))?.imdbId
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
        }?.takeIf { it.startsWith("tt") }
        known.update { it + (videoId to if (imdb == null) videoId else (listOf(imdb) + parts.drop(2)).joinToString(":")) }
    }
}
