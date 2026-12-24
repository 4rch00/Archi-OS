package com.nuvio.app.music.engine.data.sources

import com.nuvio.app.music.engine.data.Http
import com.nuvio.app.music.engine.data.model.Song
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Finds a song's music video through MusicBrainz, the open music database.
 *
 * MusicBrainz files a music video as its own recording, flagged as a video, and the people who edit it attach the video's
 * YouTube link to it. That link is an answer, where a YouTube search is only a guess about which upload is the video.
 * So this is asked after the search has found nothing it was sure of, and before the looser guess.
 *
 * Two requests at most per song: one search for the video recordings of this title and artist, and one lookup of the
 * best match for its links. MusicBrainz asks for no more than one request a second, which [get] keeps to. Only the
 * title and artist of the song go out, as they do in any search.
 */
object MusicBrainzVideos {
    private const val BASE = "https://musicbrainz.org/ws/2"
    private const val USER_AGENT = "NuvioOneMusic/1.0 (music video lookup)"
    private const val MIN_GAP_MS = 1_100L
    private const val MAX_LOOKUPS = 2
    private const val MIN_SCORE = 80

    private val gate = Mutex()
    private var lastCallAt = 0L
    private val misses = ConcurrentHashMap.newKeySet<String>()
    private val json = Json { ignoreUnknownKeys = true }

    /** One recording from a MusicBrainz search. */
    internal data class Recording(
        val id: String,
        val title: String,
        val artist: String,
        val lengthSec: Int?,
        val video: Boolean,
        val score: Int,
    )

    /** The Lucene query for the video recordings of [target]; null when there is no title to ask for. */
    internal fun searchQuery(target: TrackMatcher.Target): String? {
        val title = clean(TrackMatcher.searchableTitle(target.title, target.artist))
        if (title.isBlank()) return null
        val artist = clean(TrackMatcher.primaryArtist(target.artist))
        return buildString {
            append("recording:\"").append(title).append('"')
            if (artist.isNotBlank()) append(" AND artist:\"").append(artist).append('"')
            append(" AND video:true")
        }
    }

    /** A value that can sit inside quotes in a Lucene query. */
    private fun clean(text: String): String = text.replace("\"", " ").replace("\\", " ").trim()

    internal fun parseRecordings(body: String): List<Recording> = runCatching {
        val rows: JsonArray = json.parseToJsonElement(body).jsonObject["recordings"]?.jsonArray ?: return emptyList()
        rows.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = row["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = row["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val credit = (row["artist-credit"] as? JsonArray).orEmpty().joinToString("") { part ->
                val item = part as? JsonObject ?: return@joinToString ""
                val name = item["name"]?.jsonPrimitive?.contentOrNull
                    ?: (item["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                    ?: ""
                name + (item["joinphrase"]?.jsonPrimitive?.contentOrNull ?: "")
            }
            Recording(
                id = id,
                title = title,
                artist = credit,
                lengthSec = row["length"]?.jsonPrimitive?.intOrNull?.let { it / 1000 },
                video = row["video"]?.jsonPrimitive?.booleanOrNull == true,
                score = row["score"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
    }.getOrDefault(emptyList())

    /**
     * The recordings that are the music video of [target], best first: flagged as a video, the same title with the same
     * version markers (a live take or a remix is not the song's own video), and a shared artist.
     */
    internal fun pick(recordings: List<Recording>, target: TrackMatcher.Target): List<Recording> {
        val wanted = TrackMatcher.parseTitle(target.title, target.artist)
        if (wanted.core.isEmpty()) return emptyList()
        return recordings
            .filter { it.video && it.score >= MIN_SCORE }
            .filter { recording ->
                val got = TrackMatcher.parseTitle(recording.title, recording.artist)
                got.core == wanted.core &&
                    got.versions == wanted.versions &&
                    (target.artist.isBlank() || TrackMatcher.sharesArtist(target.artist, recording.artist))
            }
            .sortedByDescending { it.score }
    }

    private val YOUTUBE_LINK = Regex(
        """^https?://(?:www\.|m\.)?(?:youtube\.com/(?:watch\?(?:[^#]*&)?v=|embed/|shorts/|v/)|youtu\.be/)([A-Za-z0-9_-]{11})"""
    )

    /** The YouTube video id inside a link, or null for any other link (YouTube Music's own pages included). */
    internal fun youtubeIdOf(url: String): String? = YOUTUBE_LINK.find(url.trim())?.groupValues?.get(1)

    /** The YouTube video ids a recording's links point to, from a lookup made with its URL relationships. */
    internal fun youtubeVideoIds(body: String): List<String> = runCatching {
        val relations = json.parseToJsonElement(body).jsonObject["relations"]?.jsonArray ?: return emptyList()
        relations.mapNotNull { relation ->
            val resource = ((relation as? JsonObject)?.get("url") as? JsonObject)
                ?.get("resource")?.jsonPrimitive?.contentOrNull
            resource?.let(::youtubeIdOf)
        }.distinct()
    }.getOrDefault(emptyList())

    /** One request, no sooner than a second after the last one; null when it failed. */
    private suspend fun get(url: okhttp3.HttpUrl): String? = gate.withLock {
        val wait = MIN_GAP_MS - (System.currentTimeMillis() - lastCallAt)
        if (wait > 0) delay(wait)
        try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                Http.client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
                    .newCall(request).execute().use { response ->
                        if (response.isSuccessful) response.body?.string() else null
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            null
        } finally {
            lastCallAt = System.currentTimeMillis()
        }
    }

    /**
     * The music video of [song] as MusicBrainz links it, or null when it knows none. A failed request is not remembered
     * as a miss, so the next look asks again; a clean "nothing here" is, for the rest of the session.
     */
    suspend fun find(song: Song): Song? {
        if (song.videoId in misses) return null
        val target = TrackMatcher.targetOf(song)
        val query = searchQuery(target) ?: return null
        val searchUrl = "$BASE/recording".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "8")
            .build()
        val answer = get(searchUrl) ?: return null
        for (recording in pick(parseRecordings(answer), target).take(MAX_LOOKUPS)) {
            val lookupUrl = "$BASE/recording/${recording.id}".toHttpUrl().newBuilder()
                .addQueryParameter("inc", "url-rels")
                .addQueryParameter("fmt", "json")
                .build()
            val links = get(lookupUrl) ?: continue
            val id = youtubeVideoIds(links).firstOrNull { it != song.videoId } ?: continue
            return Song(
                videoId = id,
                title = song.title,
                artist = song.artist,
                thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                isVideo = true,
            )
        }
        misses += song.videoId
        return null
    }
}
