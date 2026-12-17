package com.nuvio.app.music

import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * iOS implementation of the public Spotify playlist import.
 *
 * Reads the same public embed page as Android (`__NEXT_DATA__` JSON), matches each track against
 * the shared YouTube Music search engine with Ktor on [musicIoDispatcher], and writes the matches
 * into a local playlist through [MusicLibrary] on the main dispatcher. No Spotify account or API
 * key is involved.
 */
actual object MusicSpotifyImport {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
    private const val MAX_TRACKS = 100

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val http: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 45_000L
                requestTimeoutMillis = 60_000L
            }
        }
    }

    private val idPattern = Regex("""(?:playlist/|playlist:)([A-Za-z0-9]+)""")

    actual suspend fun import(
        playlistUrl: String,
        onProgress: suspend (done: Int, total: Int) -> Unit
    ): Result<SpotifyImportResult> = withContext(musicIoDispatcher) {
        runCatching {
            val id = idPattern.find(playlistUrl.trim())?.groupValues?.getOrNull(1)
                ?: error("Paste a Spotify playlist link, for example https://open.spotify.com/playlist/…")
            val html = fetch("https://open.spotify.com/embed/playlist/$id")
            val entity = parseEntity(html)
            val name = entity.optString("name").ifBlank { "Spotify playlist" }
            val tracks = entity["trackList"] as? JsonArray ?: error("This playlist has no tracks.")
            val total = tracks.size.coerceAtMost(MAX_TRACKS)
            val matchedSongs = mutableListOf<Song>()
            for (i in 0 until total) {
                val track = tracks.getOrNull(i) as? JsonObject ?: continue
                val title = track.optString("title").takeIf { it.isNotBlank() } ?: continue
                val artist = track.optString("subtitle").takeIf { it.isNotBlank() }.orEmpty()
                val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
                val found = runCatching {
                    withTimeoutOrNull(12_000L) {
                        YtMusicRepository.search(query, SearchFilter.SONGS)
                    }
                }.getOrNull()?.getOrNull()
                val song = found.orEmpty()
                    .asSequence()
                    .mapNotNull { result ->
                        when (result) {
                            is SearchResult.TopTrack -> result.song
                            is SearchResult.Track -> result.song
                            else -> null
                        }
                    }
                    .firstOrNull { it.videoId.isNotBlank() }
                if (song != null) matchedSongs += song
                onProgress(i + 1, total)
            }
            if (matchedSongs.isEmpty()) {
                error("None of those tracks could be matched in the music catalogue.")
            }
            val playlist = withContext(Dispatchers.Main) {
                MusicLibrary.createPlaylist(name)
            }
            val added = withContext(Dispatchers.Main) {
                matchedSongs.count { MusicLibrary.addToPlaylist(playlist.id, it) }
            }
            if (added == 0) {
                withContext(Dispatchers.Main) { MusicLibrary.deletePlaylist(playlist.id) }
                error("The playlist was already imported.")
            }
            SpotifyImportResult(
                playlistName = playlist.name,
                imported = added,
                matched = matchedSongs.size,
                total = total
            )
        }
    }

    private suspend fun fetch(url: String): String {
        val response = http.get(url) {
            header("User-Agent", USER_AGENT)
        }
        val body = response.bodyAsText()
        require(response.status.isSuccess()) { "Spotify returned HTTP ${response.status.value}." }
        return body
    }

    private fun parseEntity(html: String): JsonObject {
        val match = Regex(
            """<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(html) ?: error("Spotify didn't return playlist details.")
        val root = json.parseToJsonElement(match.groupValues[1]).jsonObject
        return root.requireObject("props")
            .requireObject("pageProps")
            .requireObject("state")
            .requireObject("data")
            .requireObject("entity")
    }

    private fun JsonObject.requireObject(key: String): JsonObject =
        get(key) as? JsonObject ?: error("No value for $key")

    private fun JsonObject.optString(key: String): String {
        val element = get(key) ?: return ""
        if (element is JsonNull) return ""
        return (element as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}
