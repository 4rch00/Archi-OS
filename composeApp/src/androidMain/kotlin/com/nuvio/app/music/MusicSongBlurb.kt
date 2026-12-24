package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A few lines about a song, and where they came from. */
internal data class SongBlurb(val text: String, val source: String)

/**
 * A short description of what a song is, from the song's own Wikipedia article when it has one. Songs with no article
 * simply have no blurb. The article is accepted only when its title carries the song's name and its text carries the
 * artist, so a different song with the same name is never shown. What was found, or not found, is kept for the run.
 */
internal object MusicSongBlurbLookup {
    private const val MAX_CHARS = 330
    private const val USER_AGENT = "NuvioMusic/1.0 (song info; contact via app store listing)"

    private val cache = ConcurrentHashMap<String, SongBlurb>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
    }

    private fun normal(text: String): String = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    private fun baseTitle(title: String): String =
        title.substringBefore(" (").substringBefore(" [").substringBefore(" - ").trim()

    suspend fun find(song: Song): SongBlurb? = withContext(Dispatchers.IO) {
        if (song.title.isBlank() || song.artist.isBlank() || song.localUri != null) return@withContext null
        val key = song.videoId
        cache[key]?.let { return@withContext it }
        if (key in missing) return@withContext null
        val found = runCatching { lookup(song) }.getOrNull()
        if (found != null) cache[key] = found else missing.add(key)
        found
    }

    private fun lookup(song: Song): SongBlurb? {
        val title = baseTitle(song.title)
        val titleKey = normal(title)
        val artist = song.artist.withoutChannelHandles().substringBefore(',').substringBefore('&').substringBefore(" feat").trim()
        val artistKey = normal(artist)
        if (titleKey.isEmpty() || artistKey.isEmpty()) return null
        val search = "https://en.wikipedia.org/w/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("list", "search")
            .addQueryParameter("srsearch", "\"$title\" $artist song")
            .addQueryParameter("srlimit", "5")
            .addQueryParameter("format", "json")
            .build()
            .toString()
        val hits = JSONObject(get(search) ?: return null)
            .optJSONObject("query")?.optJSONArray("search") ?: return null
        for (i in 0 until hits.length()) {
            val name = hits.optJSONObject(i)?.optString("title").orEmpty()
            if (name.isBlank() || !normal(name).contains(titleKey)) continue
            val page = "https://en.wikipedia.org/api/rest_v1/page/summary/" +
                URLEncoder.encode(name.replace(' ', '_'), "UTF-8").replace("+", "%20")
            val summary = runCatching { JSONObject(get(page) ?: return@runCatching null) }.getOrNull() ?: continue
            val extract = summary.optString("extract").trim()
            val about = (summary.optString("description") + " " + extract).lowercase()
            if (extract.length < 60) continue
            if (!normal(extract).contains(artistKey)) continue
            if (!(about.contains("song") || about.contains("single") || about.contains("track"))) continue
            return SongBlurb(shorten(extract), "Wikipedia")
        }
        return null
    }

    /** The text cut at the end of a sentence, or at a word, with an ellipsis when it was cut. */
    private fun shorten(text: String): String {
        if (text.length <= MAX_CHARS) return text
        val cut = text.take(MAX_CHARS)
        val sentence = cut.lastIndexOf(". ")
        if (sentence > MAX_CHARS / 2) return cut.take(sentence + 1)
        return cut.substringBeforeLast(' ').trimEnd(',', ';', ':', '.') + "…"
    }

    private fun get(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }
}
