package com.nuvio.app.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nuvio.app.music.engine.data.Http
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.MoodGenre
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Genres for the Music Home's genre rows.
 *
 * YouTube Music never says what genre a song or artist is, so an artist's genre is asked of the
 * iTunes Search API with the artist's name and nothing else. Each answer is kept on disk, since an
 * artist's genre does not change: every name is asked about once. A genre is then matched to a tile
 * of YouTube Music's own genre grid, and only a clear match counts.
 *
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */
internal object MusicGenres {
    private const val CACHE_FILE = "music_artist_genres.json"
    private const val LOOKUP_TIMEOUT_MS = 6_000L
    private const val MAX_CONCURRENT_LOOKUPS = 3
    private const val ITUNES_SEARCH = "https://itunes.apple.com/search"

    private val gate = Semaphore(MAX_CONCURRENT_LOOKUPS)
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy {
        Http.client.newBuilder()
            .callTimeout(LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .connectTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    private var appContext: Context? = null

    /** Artist key to iTunes genre; an empty value means iTunes was asked and named no genre. */
    private val known = ConcurrentHashMap<String, String>()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        runCatching {
            val file = File(app.filesDir, CACHE_FILE)
            if (file.isFile) known.putAll(json.decodeFromString<Map<String, String>>(file.readText()))
        }
    }

    /**
     * True when an iTunes lookup may go out now: the phone is online and Data saver lets transfers run.
     * False before [init], so nothing is asked without a way to check the connection.
     */
    fun lookupsAllowed(): Boolean = appContext != null && MusicDataSaver.allowsTransfers() && online()

    private fun online(): Boolean {
        val manager = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        return runCatching {
            val caps = manager.getNetworkCapabilities(manager.activeNetwork)
            caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    /**
     * The iTunes primary genre of [artist], or null when it is not known. A cached answer is used
     * whatever the connection; a new one is asked only when [lookupsAllowed]. A failed request is not
     * cached, so it is tried again next time.
     */
    suspend fun artistGenre(artist: String): String? {
        val key = MusicFilters.normalizeArtistName(artist)
        if (key.isBlank()) return null
        known[key]?.let { return it.ifEmpty { null } }
        if (!lookupsAllowed()) return null
        val answer = gate.withPermit {
            withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
                withContext(Dispatchers.IO) { fetchGenre(artist) }
            }
        } ?: return null
        known[key] = answer
        saveDisk()
        return answer.ifEmpty { null }
    }

    /** The genre iTunes gives, "" when it answers without one, or null when the request failed. */
    private fun fetchGenre(artist: String): String? = runCatching {
        val url = ITUNES_SEARCH.toHttpUrl().newBuilder()
            .addQueryParameter("term", artist)
            .addQueryParameter("entity", "musicArtist")
            .addQueryParameter("limit", "1")
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) {
                null
            } else {
                parseItunesGenre(response.body?.string().orEmpty(), artist) ?: ""
            }
        }
    }.getOrNull()

    @Synchronized
    private fun saveDisk() {
        val app = appContext ?: return
        runCatching {
            val file = File(app.filesDir, CACHE_FILE)
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(known.toMap()))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    /**
     * The primary genre of the first iTunes result, only when that result is the artist asked about:
     * a different artist's genre is never taken for this one.
     */
    internal fun parseItunesGenre(body: String, artist: String): String? = runCatching {
        val first = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return null
        val name = first["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (MusicFilters.normalizeArtistName(name) != MusicFilters.normalizeArtistName(artist)) return null
        first["primaryGenreName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /**
     * The tiles of YouTube Music's genre grid, from the sections of Explore whose title names genres
     * (the mood tiles are left out). Empty when the grid cannot be read.
     */
    suspend fun genreTiles(): List<MoodGenre> {
        val sections = YtMusicRepository.moodAndGenres().getOrNull().orEmpty()
        return sections
            .filter { it.title.contains("genre", ignoreCase = true) }
            .flatMap { it.items }
            .distinctBy { it.title }
    }

    /**
     * The title of the one tile that is clearly [genre], or null when unsure: no tile fits, or more
     * than one does. Names are compared by their words, so case, "&" against "and", hyphens, slashes and
     * plurals do not matter. A slash name such as "Hip-Hop/Rap" also counts as each of its parts.
     * An exact match is looked for first; a tile that opens with the genre's words is the fallback.
     */
    internal fun matchTile(genre: String, tiles: List<String>): String? {
        val candidates = (listOf(genre) + genre.split('/'))
            .map(::genreTokens)
            .filter { it.isNotEmpty() }
            .distinct()
        for (candidate in candidates) {
            val exact = tiles.filter { genreTokens(it) == candidate }
            if (exact.size == 1) return exact.single()
            if (exact.size > 1) return null
        }
        for (candidate in candidates) {
            // A tile that opens with the genre's words, such as "Alternative & punk" for "Alternative".
            val wider = tiles.filter { title ->
                val words = genreWords(title)
                words.size > candidate.size && words.take(candidate.size).toSet() == candidate
            }
            if (wider.size == 1) return wider.single()
            if (wider.size > 1) return null
        }
        return null
    }

    /** The words of a genre name in order: lower case, "&" and "+" read as "and", plural endings folded. */
    internal fun genreWords(text: String): List<String> =
        text.lowercase()
            .replace("&", " and ")
            .replace("+", " and ")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() && it != "and" && it != "the" }
            .map(::singular)

    /** The distinct words of a genre name. */
    internal fun genreTokens(text: String): Set<String> = genreWords(text).toSet()

    private fun singular(word: String): String =
        if (word.length > 3 && word.endsWith("s") && !word.endsWith("ss")) word.dropLast(1) else word

    /**
     * Keys ranked by the summed weight of their items, heaviest first, at most [limit] of them.
     * Keys whose weight adds up to nothing are dropped.
     */
    internal fun <K> rankByWeight(items: List<Pair<K, Double>>, limit: Int): List<K> =
        items.groupBy({ it.first }, { it.second })
            .map { (key, weights) -> key to weights.sum() }
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
}
