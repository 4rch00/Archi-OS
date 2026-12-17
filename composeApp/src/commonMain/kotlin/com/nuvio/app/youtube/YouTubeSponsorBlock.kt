package com.nuvio.app.youtube

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.player.skip.SkipInterval
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * SponsorBlock's community-marked parts of a YouTube video (sponsors, intros, self-promotion and so on), handed
 * to Nuvio's player as skip intervals. The player shows its Skip button for them, or skips on its own when
 * the YouTube setting says to skip rather than ask.
 */
object YouTubeSponsorBlock {
    private const val TAG = "SponsorBlock"
    private const val ENDPOINT = "https://sponsor.ajay.app/api/skipSegments"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
        }
    }

    suspend fun segments(videoId: String): List<SkipInterval> = withContext(musicIoDispatcher) {
        if (videoId.isBlank()) return@withContext emptyList<SkipInterval>()
        if (!YouTubeSettings.sponsorBlockEnabled()) return@withContext emptyList<SkipInterval>()
        val categories = YouTubeSettings.sponsorCategoriesOn()
        if (categories.isEmpty()) return@withContext emptyList<SkipInterval>()
        runCatching {
            val response = http.get(ENDPOINT) {
                parameter("videoID", videoId)
                parameter(
                    "categories",
                    buildJsonArray { categories.sorted().forEach { add(JsonPrimitive(it)) } }.toString(),
                )
            }
            if (response.status.value == 404) return@runCatching emptyList<SkipInterval>()
            if (response.status.value !in 200..299) {
                error("SponsorBlock request failed (HTTP ${response.status.value})")
            }
            parseSegments(response.bodyAsText()).also { list ->
                val summary = list.joinToString { "[${it.startTime.toInt()}-${it.endTime.toInt()} ${it.type}]" }
                InAppLogger.info(TAG, "$videoId: ${list.size} segment(s) $summary")
            }
        }.getOrElse {
            InAppLogger.warn(TAG, "couldn't load segments for $videoId: ${it.message ?: "error"}")
            emptyList<SkipInterval>()
        }
    }

    private fun parseSegments(body: String): List<SkipInterval> {
        val root = json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return root.flatMap { element ->
            val obj = element as? JsonObject ?: return@flatMap emptyList()
            // The videoID endpoint returns the segments directly; the hash-prefix endpoint wraps
            // them in a { videoID, segments } object. Accept both shapes.
            val nested = obj["segments"] as? JsonArray
            val entries: List<JsonElement> = nested?.toList() ?: listOf(obj)
            entries.mapNotNull { parseSegment(it) }
        }.sortedBy { it.startTime }
    }

    private fun parseSegment(element: JsonElement): SkipInterval? {
        val obj = element as? JsonObject ?: return null
        val action = (obj["actionType"] as? JsonPrimitive)?.contentOrNull
        if (action != null && action != "skip") return null
        val category = (obj["category"] as? JsonPrimitive)?.contentOrNull ?: return null
        val times = obj["segment"] as? JsonArray ?: return null
        if (times.size < 2) return null
        val start = (times[0] as? JsonPrimitive)?.doubleOrNull ?: return null
        val end = (times[1] as? JsonPrimitive)?.doubleOrNull ?: return null
        if (!start.isFinite() || !end.isFinite() || end <= start) return null
        return SkipInterval(start, end, "sponsorblock:$category", "sponsorblock")
    }
}
