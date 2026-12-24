package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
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
import nuvio.composeapp.generated.resources.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jetbrains.compose.resources.StringResource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One song read from a playlist page, before it is matched to a YouTube Music track. */
internal data class LinkImportTrack(val title: String, val artist: String)

/**
 * A playlist as a public page lists it.
 *
 * [declaredTotal] is how many songs the service says the playlist holds when that is more than the
 * page shows, so the result can say how many were out of reach.
 */
internal data class LinkImportPlaylist(
    val name: String,
    val tracks: List<LinkImportTrack>,
    val declaredTotal: Int? = null
)

private data class LinkImportResult(
    val playlistName: String,
    val imported: Int,
    val matched: Int,
    val total: Int
)

/** What the Integrations screen shows about a public-link import. Same shape as the Spotify one. */
data class LinkImportState(
    val busy: Boolean = false,
    val progress: MusicText? = null,
    val result: MusicText? = null,
    val error: MusicText? = null
)

/** Downloads public pages for the link imports. Cancelling the coroutine cancels the request. */
internal object LinkImportHttp {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    /**
     * Returns the body of [url]. A 403, 404 or 410 means the playlist is private or gone and is
     * reported with [notFound]; any other failure names [service].
     */
    suspend fun get(url: String, service: String, notFound: StringResource): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            throw MusicTextException(MusicText.Localized(Res.string.music_int_network_error, listOf(service)))
        }
        response.use {
            val status = it.code
            if (status == 403 || status == 404 || status == 410) {
                throw MusicTextException(MusicText.Localized(notFound))
            }
            if (!it.isSuccessful) {
                throw MusicTextException(
                    MusicText.Localized(Res.string.music_int_http_error, listOf(service, status))
                )
            }
            return withContext(Dispatchers.IO) { it.body?.string().orEmpty() }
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

/**
 * Runs one public-link playlist import: read the page, match each song to YouTube Music with the
 * same search the Spotify import uses, then save a local playlist.
 *
 * It runs on its own scope, so leaving the screen does not stop it, is listed in
 * [MusicImportTracker] while it runs, and saves nothing until matching is finished, so a cancelled
 * or failed import leaves no playlist behind.
 */
internal class LinkImportRunner(
    private val sourceLabel: String,
    private val defaultName: String,
    private val trackerPrefix: String,
    private val reader: suspend (url: String) -> LinkImportPlaylist
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LinkImportState())
    val state: StateFlow<LinkImportState> = _state.asStateFlow()

    @Volatile
    private var activeId: String? = null

    /** Starts importing [playlistUrl]. Does nothing while this import is already running. */
    fun start(context: Context, playlistUrl: String) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val id = trackerPrefix + UUID.randomUUID()
        activeId = id
        _state.value = LinkImportState(
            busy = true,
            progress = MusicText.Localized(Res.string.music_ui_reading_playlist)
        )
        MusicImportTracker.begin(id, name = "", source = sourceLabel)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                import(app, playlistUrl, id).fold(
                    onSuccess = { result ->
                        MusicImportHistory.record(app, sourceLabel, ImportOutcome.DONE, result.imported, result.total)
                        _state.value = LinkImportState(
                            result = MusicText.Localized(
                                Res.string.music_imported_done,
                                listOf(result.imported, result.total, result.playlistName)
                            )
                        )
                    },
                    onFailure = { error ->
                        MusicImportHistory.record(app, sourceLabel, ImportOutcome.FAILED)
                        _state.value = LinkImportState(
                            error = error.musicText(Res.string.music_ui_the_playlist_couldn_t_be_imported)
                        )
                    }
                )
            } catch (cancelled: CancellationException) {
                MusicImportHistory.record(app, sourceLabel, ImportOutcome.STOPPED)
                _state.value = LinkImportState(
                    result = MusicText.Localized(Res.string.music_imported_cancelled)
                )
                throw cancelled
            } finally {
                MusicImportTracker.end(id)
                if (activeId == id) activeId = null
            }
        }
        MusicImportTracker.attach(id, job)
        job.start()
    }

    /** Stops the running import, if there is one. Returns false when nothing was running. */
    fun cancel(): Boolean = activeId?.let(MusicImportTracker::cancel) ?: false

    /** Clears the last result or error. */
    fun reset() {
        if (!_state.value.busy) _state.value = LinkImportState()
    }

    private suspend fun import(
        context: Context,
        playlistUrl: String,
        trackerId: String
    ): Result<LinkImportResult> = withContext(Dispatchers.IO) {
        try {
            val page = reader(playlistUrl)
            val name = page.name.ifBlank { defaultName }
            val considered = page.tracks.take(MAX_TRACKS)
            if (considered.isEmpty()) {
                throw MusicTextException(MusicText.Localized(Res.string.music_int_no_tracks, listOf(sourceLabel)))
            }
            val total = maxOf(considered.size, (page.declaredTotal ?: 0).coerceAtMost(MAX_TRACKS))
            MusicImportTracker.progress(trackerId, 0, total, name)
            val matchedSongs = mutableListOf<Song>()
            for ((index, track) in considered.withIndex()) {
                ensureActive()
                matchOnYouTubeMusic(track)?.let { matchedSongs += it }
                MusicImportTracker.progress(trackerId, index + 1, total)
                _state.value = _state.value.copy(
                    progress = MusicText.Localized(
                        Res.string.music_imported_matching_progress,
                        listOf(index + 1, total)
                    )
                )
            }
            if (matchedSongs.isEmpty()) {
                throw MusicTextException(MusicText.Localized(Res.string.music_int_no_matches))
            }
            val matchedCount = matchedSongs.size
            val playlist = withContext(Dispatchers.Main) {
                MusicLibrary.init(context)
                MusicLibrary.createPlaylist(
                    name,
                    imported = true,
                    sourceLabel = sourceLabel,
                    matchedCount = matchedCount,
                    notFoundCount = (total - matchedCount).coerceAtLeast(0)
                )
            }
            val added = withContext(Dispatchers.Main) {
                matchedSongs.count { MusicLibrary.addToPlaylist(playlist.id, it) }
            }
            if (added == 0) {
                withContext(Dispatchers.Main) { MusicLibrary.deletePlaylist(playlist.id) }
                throw MusicTextException(MusicText.Localized(Res.string.music_int_already_imported))
            }
            Result.success(
                LinkImportResult(
                    playlistName = playlist.name,
                    imported = added,
                    matched = matchedCount,
                    total = total
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /**
     * Finds the YouTube Music song for [track] the way the Spotify import does: search "title
     * artist" among songs and take the best one that is that song.
     */
    private suspend fun matchOnYouTubeMusic(track: LinkImportTrack): Song? {
        val query = linkImportSearchQuery(track) ?: return null
        val search = try {
            withTimeoutOrNull(12_000L) {
                YtMusicRepository.search(query, SearchFilter.SONGS)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val found = search?.getOrNull()
        // A search that failed only because the import was cancelled must not count.
        currentCoroutineContext().ensureActive()
        val songs = found.orEmpty()
            .mapNotNull { result ->
                when (result) {
                    is SearchResult.TopTrack -> result.song
                    is SearchResult.Track -> result.song
                    else -> null
                }
            }
        return MusicImportMatcher.bestByName(track.title, track.artist, songs)
    }

    private companion object {
        /** Playlists longer than this are cut off; every song costs one search. */
        const val MAX_TRACKS = 200
    }
}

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
 * Imports a public Apple Music playlist by reading the song list its web page already contains.
 * No Apple account, key or token is involved. Each song is matched to a YouTube Music track and
 * written into a normal local playlist, as the Spotify link import does.
 */
object MusicAppleMusicImport {
    private const val SOURCE_LABEL = "Apple Music"

    private val runner = LinkImportRunner(
        sourceLabel = SOURCE_LABEL,
        defaultName = "Apple Music playlist",
        trackerPrefix = "apple-music-link:"
    ) { url ->
        val pageUrl = AppleMusicPlaylistParser.pageUrl(url)
            ?: throw MusicTextException(MusicText.Localized(Res.string.music_int_apple_bad_link))
        val html = LinkImportHttp.get(pageUrl, SOURCE_LABEL, Res.string.music_int_apple_not_found)
        AppleMusicPlaylistParser.parse(html)
    }

    val state: StateFlow<LinkImportState> get() = runner.state

    /** Starts importing [playlistUrl]. Does nothing while another Apple Music import is running. */
    fun start(context: Context, playlistUrl: String) = runner.start(context, playlistUrl)

    /** Stops the running import, if there is one. Returns false when nothing was running. */
    fun cancel(): Boolean = runner.cancel()

    /** Clears the last result or error. */
    fun reset() = runner.reset()
}
