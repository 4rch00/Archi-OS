package com.nuvio.app.livetv.ondemand

import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** "Fix poster": the right poster for a title, looked up on TMDB by the name (and year) you type. */
object VodPosterFix {
    private val http: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 12_000
                requestTimeoutMillis = 20_000
            }
        }
    }

    /** The poster address for [title] ([year] when known); null when nothing matches or there is no key. */
    suspend fun find(kind: VodKind, title: String, year: Int?): String? = withContext(musicIoDispatcher) {
        val key = com.nuvio.app.features.tmdb.TmdbConfig.API_KEY
        if (key.isBlank() || title.isBlank()) return@withContext null
        val path = if (kind == VodKind.SERIES) "tv" else "movie"
        val yearParam = year?.let { if (kind == VodKind.SERIES) "&first_air_date_year=$it" else "&year=$it" }.orEmpty()
        val query = title.trim().encodeURLParameter(spaceToPlus = true)
        val url = "https://api.themoviedb.org/3/search/$path?api_key=$key&include_adult=false&query=$query$yearParam"
        val json = runCatching {
            val response = http.get(url)
            if (response.status.value != 200) return@runCatching null
            liveTvJson.parseToJsonElement(response.bodyAsText()) as? JsonObject
        }.getOrNull() ?: return@withContext null
        val results = json.jsonArray("results") ?: return@withContext null
        for (element in results) {
            val p = (element as? JsonObject)?.jsonString("poster_path")?.takeIf { it.startsWith("/") } ?: continue
            return@withContext "https://image.tmdb.org/t/p/w342$p"
        }
        null
    }

    /** "Title" or "Title (2015)" into a name and a year. */
    fun parse(text: String): Pair<String, Int?> {
        val m = Regex("""^(.*?)[\s]*[(\[]?((?:19|20)\d{2})[)\]]?$""").find(text.trim())
        return if (m != null && m.groupValues[1].isNotBlank()) m.groupValues[1].trim() to m.groupValues[2].toIntOrNull() else text.trim() to null
    }
}
