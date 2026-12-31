package com.nuvio.app.features.streams

import com.nuvio.app.features.servers.Titles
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

    /** When a look-up came to nothing: it is worth another try soon. */
    private val nothing = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Still to be looked up. */
    fun missing(videoId: String): Boolean = !videoId.startsWith("tt") && NOT_HERE.none { videoId.startsWith(it) } &&
        (videoId !in known.value || nothing.value[videoId]?.let { nowMs() - it > 20_000L } == true)

    private fun nowMs() = kotlin.time.Clock.System.now().toEpochMilliseconds()

    fun other(videoId: String): String? = known.value[videoId]?.takeIf { it != videoId }

    /** Anime counts its seasons differently, a server knows its own titles. */
    private val NOT_HERE = listOf("kitsu:", "mal:", "anilist:", "anidb:", "srv")

    /** A catalogue with numbers of its own: name and year say which title it is. Only a clear match counts. */
    private suspend fun byName(type: String, name: String, year: String?): String? {
        val asked = name.encodeToByteArray().joinToString("") { "%" + (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }
        val text = com.nuvio.app.features.addons.httpGetText("https://v3-cinemeta.strem.io/catalog/$type/top/search=$asked.json")
        val metas = (kotlinx.serialization.json.Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)?.get("metas") as? kotlinx.serialization.json.JsonArray ?: return null
        fun kotlinx.serialization.json.JsonElement.text(key: String) = ((this as? kotlinx.serialization.json.JsonObject)?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        fun String.bare() = lowercase().filter { it.isLetterOrDigit() }
        val same = metas.filter { it.text("name").bare() == name.bare() && it.text("id").startsWith("tt") }
        return (if (year == null) same.singleOrNull() else same.firstOrNull { it.text("releaseInfo").startsWith(year) })?.text("id")
    }

    suspend fun look(type: String, videoId: String, parentId: String? = null, season: Int? = null, episode: Int? = null) {
        val parts = videoId.split(':')
        val tmdb = videoId.startsWith("tmdb:")
        val title = if (tmdb) parts.take(2).joinToString(":") else parentId ?: videoId
        val imdb = withTimeoutOrNull(9_000L) {
            try {
                val series = type != "movie"
                (if (tmdb) Titles.find(series, tmdb = parts.getOrNull(1)?.toLongOrNull())?.imdb else null) ?: MetaDetailsRepository.fetch(type, title)?.let { meta ->
                    meta.imdbId?.takeIf { it.startsWith("tt") } ?: Regex("(19|20)\\d\\d").find(meta.releaseInfo.orEmpty())?.value.let { year ->
                        Titles.find(series, name = meta.name, year = year?.toIntOrNull())?.imdb ?: byName(type, meta.name, year)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
        }?.takeIf { it.startsWith("tt") }
        nothing.update { if (imdb == null) it + (videoId to nowMs()) else it - videoId }
        known.update { it + (videoId to if (imdb == null) videoId else if (season != null && episode != null) "$imdb:$season:$episode" else (listOf(imdb) + if (tmdb) parts.drop(2) else emptyList()).joinToString(":")) }
    }
}
