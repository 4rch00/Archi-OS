package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock

/** Looks for a larger catalogue cover when the YouTube Music thumbnail is visibly soft. */
internal object MusicArtworkResolver {
    private const val TAG = "MusicArtworkResolver"
    private const val PREFS = "nuvio_music_artwork_cache"
    private const val KEY_CACHE = "cache"
    private const val CACHE_MAX = 256
    private const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 4_000
                connectTimeoutMillis = 3_000
                socketTimeoutMillis = 3_000
            }
        }
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    suspend fun resolve(song: Song): String? = withContext(musicIoDispatcher) {
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isBlank() || artist.isBlank()) return@withContext song.thumbnailUrl

        val cacheKey = "art_${(normalize(title) + "|" + normalize(artist)).hashCode().toUInt().toString(16)}"
        val cache = readCache()
        val cached = cache[cacheKey]
        if (cached != null) {
            val parts = cached.split('|', limit = 2)
            if (parts.size == 2 && now() - (parts[0].toLongOrNull() ?: 0L) < CACHE_TTL_MS) {
                return@withContext parts[1].takeIf { it.isNotBlank() } ?: song.thumbnailUrl
            }
        }

        val resolved = runCatching { findOnItunes(title, artist) }
            .getOrNull()
            ?: runCatching { findOnDeezer(title, artist) }.getOrNull()
        if (!resolved.isNullOrBlank() && resolved != song.thumbnailUrl) {
            val stamp = now()
            if (cache.size >= CACHE_MAX) {
                cache.entries.minByOrNull { (_, value) -> value.substringBefore('|').toLongOrNull() ?: 0L }
                    ?.let { cache.remove(it.key) }
            }
            cache[cacheKey] = "$stamp|$resolved"
            writeCache(cache)
            InAppLogger.debug(TAG, "Resolved higher-resolution artwork for ${song.title}")
        }
        resolved ?: song.thumbnailUrl
    }

    private fun readCache(): MutableMap<String, String> = runCatching {
        val raw = MusicPrefs.getString(PREFS, KEY_CACHE) ?: return@runCatching mutableMapOf()
        val obj = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching mutableMapOf()
        obj.mapValuesTo(mutableMapOf()) { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
    }.getOrDefault(mutableMapOf())

    private fun writeCache(cache: Map<String, String>) {
        val obj = JsonObject(cache.mapValues { (_, value) -> JsonPrimitive(value) })
        MusicPrefs.putString(PREFS, KEY_CACHE, obj.toString())
    }

    private suspend fun findOnItunes(title: String, artist: String): String? {
        val term = "$artist $title".encodeURLParameter()
        val json = getJson("https://itunes.apple.com/search?term=$term&entity=song&limit=8")
        val expectedTitle = normalize(title)
        val artistTokens = artist.split(',', '&', '•').map(::normalize).filter { it.length >= 2 }
        val results = json["results"] as? JsonArray ?: return null
        for (element in results) {
            val item = element as? JsonObject ?: continue
            if (normalize(item.str("trackName")) != expectedTitle) continue
            val resultArtist = normalize(item.str("artistName"))
            if (artistTokens.isNotEmpty() && artistTokens.none { token -> resultArtist.contains(token) }) continue
            val artwork = item.str("artworkUrl100").takeIf { it.isNotBlank() } ?: continue
            return artwork.replace(Regex("\\d+x\\d+bb"), "1000x1000bb")
        }
        return null
    }

    private suspend fun findOnDeezer(title: String, artist: String): String? {
        val query = "\"$title\" \"$artist\"".encodeURLParameter()
        val json = getJson("https://api.deezer.com/search?q=$query&limit=8")
        val expectedTitle = normalize(title)
        val artistTokens = artist.split(',', '&', '•').map(::normalize).filter { it.length >= 2 }
        val results = json["data"] as? JsonArray ?: return null
        for (element in results) {
            val item = element as? JsonObject ?: continue
            if (normalize(item.str("title")) != expectedTitle) continue
            val resultArtist = normalize((item["artist"] as? JsonObject).str("name"))
            if (artistTokens.isNotEmpty() && artistTokens.none { token -> resultArtist.contains(token) }) continue
            (item["album"] as? JsonObject).str("cover_xl")
                .takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private suspend fun getJson(url: String): JsonObject {
        val body = http.get(url) {
            header("User-Agent", "NuvioOne/1.0 (Android)")
        }.bodyAsText()
        require(body.length <= 1_000_000) { "Artwork response too large" }
        return json.parseToJsonElement(body) as? JsonObject ?: JsonObject(emptyMap())
    }

    private fun JsonObject?.str(name: String): String =
        ((this?.get(name)) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun normalize(value: String): String = value
        .lowercase()
        .filter(Char::isLetterOrDigit)
}
