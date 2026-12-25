package com.nuvio.tv.music

import android.content.Context
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One song read from a playlist page, before it is matched to a catalogue track. */
internal data class LinkImportTrack(val title: String, val artist: String)

/**
 * A playlist as a public page lists it. [declaredTotal] is how many songs the service says it holds when that is more
 * than the page shows, so the result can say how many were out of reach.
 */
internal data class LinkImportPlaylist(
    val name: String,
    val tracks: List<LinkImportTrack>,
    val declaredTotal: Int? = null
)

/** What the import card shows. */
data class LinkImportState(
    val busy: Boolean = false,
    val progress: String? = null,
    val result: String? = null,
    val error: String? = null
)

/**
 * Imports a public Apple Music or Tidal playlist from its link by reading the song list on the service's own public
 * page: no account, key or token is involved. Each song is matched by name to the music catalogue and the matches
 * become a normal playlist here. A Spotify link goes to [MusicSpotifyImport]. Nothing is saved until matching is done,
 * so an import that is stopped or fails leaves no playlist behind, and it goes on when the screen is left.
 */
object MusicLinkImport {
    private const val APPLE = "Apple Music"
    private const val TIDAL = "Tidal"

    /** Every song costs one search, so longer playlists are cut off. */
    private const val MAX_TRACKS = 200
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow(LinkImportState())
    val state: StateFlow<LinkImportState> = _state.asStateFlow()

    /** Starts importing [link]. Does nothing while an import is running. */
    @Synchronized
    fun start(context: Context, link: String) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val text = app.withAppLocale()
        _state.value = LinkImportState(busy = true, progress = text.getString(R.string.music_integrations_reading_playlist))
        job = scope.launch {
            try {
                val result = import(app, link) { done, total ->
                    _state.value = LinkImportState(
                        busy = true,
                        progress = text.getString(R.string.music_integrations_matched_tracks, done, total)
                    )
                }
                currentCoroutineContext().ensureActive()
                _state.value = result.fold(
                    onSuccess = {
                        LinkImportState(
                            result = text.getString(R.string.music_integrations_imported_tracks, it.imported, it.total, it.playlistName)
                        )
                    },
                    onFailure = {
                        LinkImportState(error = it.message ?: text.getString(R.string.music_integrations_import_failed))
                    }
                )
            } catch (cancelled: CancellationException) {
                _state.value = LinkImportState(result = text.getString(R.string.music_link_stopped))
                throw cancelled
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    suspend fun import(
        context: Context,
        link: String,
        onProgress: suspend (done: Int, total: Int) -> Unit
    ): Result<SpotifyImportResult> = withContext(Dispatchers.IO) {
        val text = context.withAppLocale()
        try {
            val apple = AppleMusicPlaylistParser.pageUrl(link)
            val tidal = TidalPlaylistParser.playlistId(link)
            when {
                apple != null -> save(context, APPLE, AppleMusicPlaylistParser.parse(get(text, apple, APPLE)), onProgress)
                tidal != null -> {
                    val embed = get(text, TidalPlaylistParser.embedUrl(tidal), TIDAL)
                    // The public page says how many songs there are, which shows when the embed lists fewer.
                    val declared = try {
                        TidalPlaylistParser.declaredTotal(get(text, TidalPlaylistParser.pageUrl(tidal), TIDAL))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    save(context, TIDAL, TidalPlaylistParser.parse(embed, declared), onProgress)
                }
                link.contains("spotify", ignoreCase = true) -> MusicSpotifyImport.import(context, link, onProgress)
                else -> throw LinkImportException(text.getString(R.string.music_link_bad))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: LinkImportException) {
            Result.failure(error)
        } catch (error: Exception) {
            Result.failure(LinkImportException(text.getString(R.string.music_integrations_import_failed)))
        }
    }

    private suspend fun save(
        context: Context,
        source: String,
        page: LinkImportPlaylist,
        onProgress: suspend (Int, Int) -> Unit
    ): Result<SpotifyImportResult> {
        val text = context.withAppLocale()
        MusicLibrary.init(context)
        val slot = MusicLibrary.currentSlot()
        val considered = page.tracks.take(MAX_TRACKS)
        if (considered.isEmpty()) throw LinkImportException(text.getString(R.string.music_link_no_tracks, source))
        val total = maxOf(considered.size, (page.declaredTotal ?: 0).coerceAtMost(MAX_TRACKS))
        val found = mutableListOf<Song>()
        considered.forEachIndexed { index, track ->
            match(track)?.let { found += it }
            onProgress(index + 1, total)
        }
        val songs = found.distinctBy { it.videoId }
        if (songs.isEmpty()) throw LinkImportException(text.getString(R.string.music_link_no_matches))
        val playlist = inMusicAccount(slot) {
            MusicLibrary.createPlaylist(
                name = page.name.ifBlank { "$source playlist" },
                songs = songs,
                importedFrom = source,
                matched = found.size,
                notFound = (total - found.size).coerceAtLeast(0)
            )
        }
        return Result.success(
            SpotifyImportResult(playlistName = playlist.name, imported = songs.size, matched = found.size, total = total)
        )
    }

    /** The best song for [track]: searched by title and artist, and only taken when it is that song. */
    private suspend fun match(track: LinkImportTrack): Song? {
        val query = linkImportSearchQuery(track) ?: return null
        val results = try {
            withTimeoutOrNull(12_000L) { YtMusicRepository.search(query, SearchFilter.SONGS) }?.getOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        // A search that failed only because the import was stopped must not count.
        currentCoroutineContext().ensureActive()
        val songs = results.orEmpty().mapNotNull { result ->
            when (result) {
                is SearchResult.TopTrack -> result.song
                is SearchResult.Track -> result.song
                else -> null
            }
        }
        return MusicImportMatcher.bestByName(track.title, track.artist, songs)
    }

    /** The body of a public page. A 403, 404 or 410 means the playlist is private or gone. */
    private suspend fun get(text: Context, url: String, service: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (_: IOException) {
            throw LinkImportException(text.getString(R.string.music_link_network, service))
        }
        response.use {
            if (it.code == 403 || it.code == 404 || it.code == 410) {
                throw LinkImportException(text.getString(R.string.music_link_not_found))
            }
            if (!it.isSuccessful) throw LinkImportException(text.getString(R.string.music_link_http, service, it.code))
            return it.body?.string().orEmpty()
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { response.close() }
            }
        })
    }
}

/** Carries a sentence the screen can show as it is. */
private class LinkImportException(message: String) : Exception(message)

/** The search text for [track], or null when it has no title. Title first, then artist. */
internal fun linkImportSearchQuery(track: LinkImportTrack): String? {
    if (track.title.isBlank()) return null
    return listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ")
}

/** Reads a public Apple Music playlist page. No account or token is involved. */
internal object AppleMusicPlaylistParser {
    private val linkPattern = Regex(
        """^(?:https?://)?(?:embed\.)?music\.apple\.com/([A-Za-z]{2})/playlist/(?:([^/?#\s]+)/)?(pl\.[A-Za-z0-9_\-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val serverDataPattern = Regex(
        """<script[^>]*\bid=["']?serialized-server-data["']?[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val jsonLdPattern = Regex(
        """<script[^>]*\bid=["']?schema:music-playlist["']?[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    /** The page address for a pasted playlist link, or null when it is not an Apple Music playlist link. */
    fun pageUrl(input: String): String? {
        val match = linkPattern.find(input.trim()) ?: return null
        val storefront = match.groupValues[1].lowercase()
        val slug = match.groupValues[2].ifBlank { "playlist" }
        return "https://music.apple.com/$storefront/playlist/$slug/${match.groupValues[3]}"
    }

    /**
     * Reads the song list from the page's embedded server data, falling back to the structured
     * data block, which names the songs but not their artists.
     */
    fun parse(html: String): LinkImportPlaylist {
        val ld = jsonLdPattern.find(html)?.groupValues?.get(1)?.let { runCatching { JSONObject(it) }.getOrNull() }
        val server = serverDataPattern.find(html)?.groupValues?.get(1)?.let { runCatching { JSONObject(it) }.getOrNull() }

        var name = ""
        var count: Int? = null
        val tracks = mutableListOf<LinkImportTrack>()
        if (server != null) {
            val pages = server.optJSONArray("data") ?: JSONArray()
            for (p in 0 until pages.length()) {
                val sections = pages.optJSONObject(p)?.optJSONObject("data")?.optJSONArray("sections") ?: continue
                for (s in 0 until sections.length()) {
                    val section = sections.optJSONObject(s) ?: continue
                    val items = section.optJSONArray("items") ?: continue
                    when (section.optString("itemKind")) {
                        "containerDetailHeaderLockup" -> {
                            val header = items.optJSONObject(0)
                            if (name.isBlank()) name = header?.optString("title").orEmpty()
                            if (header != null && header.has("trackCount")) count = header.optInt("trackCount").takeIf { it > 0 }
                        }
                        "trackLockup" -> for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            val title = item.optString("title").trim()
                            if (title.isBlank()) continue
                            tracks += LinkImportTrack(title, artistOf(item))
                        }
                    }
                }
            }
        }
        if (name.isBlank()) name = ld?.optString("name").orEmpty()
        if (tracks.isEmpty() && ld != null) {
            val list = ld.optJSONArray("track")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val title = list.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (title.isNotBlank()) tracks += LinkImportTrack(title, "")
                }
            }
        }
        if (count == null && ld != null && ld.has("numTracks")) count = ld.optInt("numTracks").takeIf { it > 0 }
        return LinkImportPlaylist(
            name = name.trim(),
            tracks = tracks,
            declaredTotal = count?.takeIf { it > tracks.size }
        )
    }

    private fun artistOf(item: JSONObject): String {
        item.optString("artistName").trim().takeIf { it.isNotBlank() }?.let { return it }
        val links = item.optJSONArray("subtitleLinks") ?: return ""
        return (0 until links.length())
            .mapNotNull { links.optJSONObject(it)?.optString("title")?.trim()?.takeIf { t -> t.isNotBlank() } }
            .joinToString(", ")
    }
}

/**
 * Reads a public Tidal playlist from the embed page Tidal serves for its own "share" widget at
 * `embed.tidal.com`. That page lists the songs in order, with their artists, and needs no Tidal
 * account, API key or token.
 */
internal object TidalPlaylistParser {
    private val linkPattern = Regex(
        """(?:tidal\.com/(?:[a-z]{2}/)?(?:browse/)?playlists?/|tidal://playlist/)""" +
            """([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})""",
        RegexOption.IGNORE_CASE
    )
    private val itemPattern = Regex(
        """<list-item\b([^>]*)>(.*?)</list-item>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val titlePattern = Regex(
        """<span[^>]*\bslot=["']title["'][^>]*>(.*?)</span>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val artistPattern = Regex(
        """<span[^>]*\bslot=["']artist["'][^>]*>(.*?)</span>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val anchorPattern = Regex("""<a\b[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val namePattern = Regex(
        """<h1[^>]*\bclass=["'][^"']*media-album[^"']*["'][^>]*>\s*(?:<a[^>]*>)?(.*?)(?:</a>)?\s*</h1>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val tagPattern = Regex("""<[^>]+>""")
    private val numTracksPattern = Regex(""""numTracks"\s*:\s*(\d+)""")

    /** The playlist id inside a pasted Tidal link, or null when it is not a Tidal playlist link. */
    fun playlistId(input: String): String? =
        linkPattern.find(input.trim())?.groupValues?.get(1)?.lowercase()

    fun embedUrl(id: String): String = "https://embed.tidal.com/playlists/$id"

    fun pageUrl(id: String): String = "https://tidal.com/playlist/$id"

    /** Reads the name and the songs, in playlist order, out of the embed page. */
    fun parse(embedHtml: String, declaredTotal: Int? = null): LinkImportPlaylist {
        val name = namePattern.find(embedHtml)?.groupValues?.get(1)
            ?.let { decodeHtmlEntities(tagPattern.replace(it, "")).trim() }
            .orEmpty()
        val tracks = mutableListOf<LinkImportTrack>()
        for (match in itemPattern.findAll(embedHtml)) {
            val attributes = match.groupValues[1]
            if (attributes.contains("product-type") && !attributes.contains("""product-type="track"""")) continue
            val body = match.groupValues[2]
            val title = titlePattern.find(body)?.groupValues?.get(1)
                ?.let { decodeHtmlEntities(tagPattern.replace(it, "")).trim() }
                .orEmpty()
            if (title.isBlank()) continue
            val artistHtml = artistPattern.find(body)?.groupValues?.get(1).orEmpty()
            val anchors = anchorPattern.findAll(artistHtml)
                .map { decodeHtmlEntities(tagPattern.replace(it.groupValues[1], "")).trim() }
                .filter { it.isNotBlank() }
                .toList()
            val artist = if (anchors.isNotEmpty()) {
                anchors.joinToString(", ")
            } else {
                decodeHtmlEntities(tagPattern.replace(artistHtml, "")).trim()
            }
            tracks += LinkImportTrack(title, artist)
        }
        return LinkImportPlaylist(
            name = name,
            tracks = tracks,
            declaredTotal = declaredTotal?.takeIf { it > tracks.size }
        )
    }

    /** How many songs Tidal says the playlist holds, from the structured data on its public page. */
    fun declaredTotal(pageHtml: String): Int? =
        numTracksPattern.find(pageHtml)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}

private val htmlEntityPattern = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")

/** Turns the handful of HTML entities page text uses back into characters. */
internal fun decodeHtmlEntities(text: String): String {
    if (!text.contains('&')) return text
    return htmlEntityPattern.replace(text) { match ->
        val entity = match.groupValues[1]
        when {
            entity.startsWith("#x") || entity.startsWith("#X") ->
                entity.drop(2).toIntOrNull(16)?.let { codePointString(it) } ?: match.value
            entity.startsWith("#") ->
                entity.drop(1).toIntOrNull()?.let { codePointString(it) } ?: match.value
            else -> when (entity.lowercase()) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> match.value
            }
        }
    }
}

private fun codePointString(codePoint: Int): String? =
    if (Character.isValidCodePoint(codePoint)) String(Character.toChars(codePoint)) else null
