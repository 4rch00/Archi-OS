package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * What can be written back to a signed-in streaming account: liking a song and adding one to a playlist. Songs found
 * by [search] carry the service's own id in [Song.videoId], so they can go through the same matcher the import uses.
 * Every call answers whether the service accepted it; a signed-out session throws [ServiceException].
 */
internal interface ServiceWriter {
    suspend fun search(query: String): List<Song>
    suspend fun setLiked(remoteId: String, liked: Boolean): Boolean
    suspend fun addToPlaylist(remotePlaylistId: String, remoteId: String): Boolean
}

private object WriterHttp {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    class Reply(val code: Int, val body: String, val etag: String?) {
        val ok: Boolean get() = code in 200..299
    }

    suspend fun send(service: String, method: String, url: String, headers: Map<String, String>, body: RequestBody? = null): Reply =
        withContext(Dispatchers.IO) {
            val reply = try {
                val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
                    .method(method, body).build()
                client.newCall(request).execute().use { response ->
                    Reply(response.code, response.body?.string().orEmpty(), response.header("ETag"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ServiceException("Couldn't reach $service.")
            }
            if (reply.code == 401) throw ServiceException("$service signed you out.", signedOut = true)
            reply
        }
}

private fun lengthText(seconds: Long): String? =
    if (seconds <= 0L) null else String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)

private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

/** Apple Music: a "love" on the catalogue song, and the library playlists the account owns. */
internal class AppleWriter(
    private val headers: Map<String, String>,
    private val storefront: String,
) : ServiceWriter {
    private val host = "https://amp-api.music.apple.com"
    private val json = "application/json".toMediaType()

    override suspend fun search(query: String): List<Song> {
        val reply = WriterHttp.send(
            "Apple Music", "GET", "$host/v1/catalog/$storefront/search?types=songs&limit=10&term=${encode(query)}", headers
        )
        return if (reply.ok) parseAppleSongs(reply.body) else emptyList()
    }

    override suspend fun setLiked(remoteId: String, liked: Boolean): Boolean {
        val url = "$host/v1/me/ratings/songs/$remoteId"
        val reply = if (liked) {
            val body = """{"type":"ratings","attributes":{"value":1}}""".toRequestBody(json)
            WriterHttp.send("Apple Music", "PUT", url, headers, body)
        } else {
            WriterHttp.send("Apple Music", "DELETE", url, headers)
        }
        // taking back a rating that was never there answers 404, which is the state that was asked for
        return reply.ok || (!liked && reply.code == 404)
    }

    override suspend fun addToPlaylist(remotePlaylistId: String, remoteId: String): Boolean {
        val body = """{"data":[{"id":"$remoteId","type":"songs"}]}""".toRequestBody(json)
        return WriterHttp.send("Apple Music", "POST", "$host/v1/me/library/playlists/$remotePlaylistId/tracks", headers, body).ok
    }
}

/** Tidal: My Tracks, and the playlists the account owns (a followed playlist refuses the add). */
internal class TidalWriter(
    private val headers: Map<String, String>,
    private val userId: String,
    private val country: String,
) : ServiceWriter {
    private val api = "https://api.tidal.com/v1"

    override suspend fun search(query: String): List<Song> {
        val reply = WriterHttp.send("Tidal", "GET", "$api/search/tracks?query=${encode(query)}&limit=10&countryCode=$country", headers)
        return if (reply.ok) parseTidalTracks(reply.body) else emptyList()
    }

    override suspend fun setLiked(remoteId: String, liked: Boolean): Boolean {
        return if (liked) {
            val form = FormBody.Builder().add("trackIds", remoteId).add("onArtifactNotFound", "SKIP").build()
            WriterHttp.send("Tidal", "POST", "$api/users/$userId/favorites/tracks?countryCode=$country", headers, form).ok
        } else {
            val reply = WriterHttp.send("Tidal", "DELETE", "$api/users/$userId/favorites/tracks/$remoteId?countryCode=$country", headers)
            reply.ok || reply.code == 404
        }
    }

    override suspend fun addToPlaylist(remotePlaylistId: String, remoteId: String): Boolean {
        // an edit has to carry the playlist's current version tag, so it is read first
        val current = WriterHttp.send("Tidal", "GET", "$api/playlists/$remotePlaylistId?countryCode=$country", headers)
        if (!current.ok) return false
        val etag = current.etag ?: return false
        val size = runCatching { JSONObject(current.body).optInt("numberOfTracks", 0) }.getOrDefault(0)
        val form = FormBody.Builder()
            .add("trackIds", remoteId)
            .add("toIndex", size.toString())
            .add("onArtifactNotFound", "SKIP")
            .add("onDupes", "SKIP")
            .build()
        return WriterHttp.send(
            "Tidal", "POST", "$api/playlists/$remotePlaylistId/items?countryCode=$country", headers + ("If-None-Match" to etag), form
        ).ok
    }
}

/** The songs in an Apple Music catalogue search answer, with the catalogue id as the song's id. */
internal fun parseAppleSongs(body: String): List<Song> {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    val data = root.optJSONObject("results")?.optJSONObject("songs")?.optJSONArray("data") ?: return emptyList()
    return (0 until data.length()).mapNotNull { index ->
        val item = data.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val attributes = item.optJSONObject("attributes") ?: return@mapNotNull null
        val title = attributes.optString("name", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Song(
            videoId = id,
            title = title,
            artist = attributes.optString("artistName", ""),
            thumbnailUrl = null,
            durationText = lengthText(attributes.optLong("durationInMillis", 0L) / 1000L),
            albumName = attributes.optString("albumName", "").takeIf { it.isNotBlank() },
        )
    }
}

/** The tracks in a Tidal search answer, with the Tidal track id as the song's id. */
internal fun parseTidalTracks(body: String): List<Song> {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    val items = root.optJSONArray("items") ?: return emptyList()
    return (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val id = item.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
        val title = item.optString("title", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val version = item.optString("version", "").takeIf { it.isNotBlank() }
        val artists = item.optJSONArray("artists")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name", "")?.takeIf { name -> name.isNotBlank() } }
        }.orEmpty().joinToString(", ").ifEmpty { item.optJSONObject("artist")?.optString("name", "").orEmpty() }
        Song(
            videoId = id,
            title = if (version != null && !title.contains(version, ignoreCase = true)) "$title ($version)" else title,
            artist = artists,
            thumbnailUrl = null,
            durationText = lengthText(item.optLong("duration", 0L)),
            albumName = item.optJSONObject("album")?.optString("title", "")?.takeIf { it.isNotBlank() },
        )
    }
}
