package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SpotifyImportResult(
    val playlistName: String,
    val imported: Int,
    val matched: Int,
    val total: Int
)

/** What the Integrations screen shows about the public-link import. */
data class SpotifyImportState(
    val busy: Boolean = false,
    val progress: MusicText? = null,
    val result: MusicText? = null,
    val error: MusicText? = null
)

/**
 * Imports a public Spotify playlist by reading the track list from its embed page. Each entry is
 * matched to a YouTube Music song and written into a normal local playlist.
 *
 * No Spotify account, API key or token is involved; this only reads what the public embed page
 * already exposes.
 *
 * The import runs on its own scope, not on a screen's, so leaving the screen does not stop it. It
 * is listed in [MusicImportTracker] while it runs, and [cancel] stops it. Nothing is saved until
 * matching is finished, so a cancelled or failed import leaves no playlist behind.
 */
object MusicSpotifyImport {
    private const val SOURCE_LABEL = "Spotify"
    private const val DEFAULT_NAME = "Spotify playlist"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val idPattern = Regex("""(?:playlist/|playlist:)([A-Za-z0-9]+)""")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(SpotifyImportState())
    val state: StateFlow<SpotifyImportState> = _state.asStateFlow()

    @Volatile
    private var activeId: String? = null

    /** Starts importing [playlistUrl]. Does nothing while another link import is running. */
    fun start(context: Context, playlistUrl: String) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val id = "spotify-link:" + UUID.randomUUID()
        activeId = id
        _state.value = SpotifyImportState(
            busy = true,
            progress = MusicText.Localized(Res.string.music_ui_reading_playlist)
        )
        MusicImportTracker.begin(id, name = "", source = SOURCE_LABEL)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                import(app, playlistUrl, id).fold(
                    onSuccess = { result ->
                        MusicImportHistory.record(app, SOURCE_LABEL, ImportOutcome.DONE, result.imported, result.total)
                        _state.value = SpotifyImportState(
                            result = MusicText.Localized(
                                Res.string.music_imported_done,
                                listOf(result.imported, result.total, result.playlistName)
                            )
                        )
                    },
                    onFailure = { error ->
                        MusicImportHistory.record(app, SOURCE_LABEL, ImportOutcome.FAILED)
                        _state.value = SpotifyImportState(
                            error = error.musicText(Res.string.music_ui_the_playlist_couldn_t_be_imported)
                        )
                    }
                )
            } catch (cancelled: CancellationException) {
                MusicImportHistory.record(app, SOURCE_LABEL, ImportOutcome.STOPPED)
                _state.value = SpotifyImportState(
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

    /** Stops the running link import, if there is one. Returns false when nothing was running. */
    fun cancel(): Boolean = activeId?.let(MusicImportTracker::cancel) ?: false

    /** Clears the last result or error. */
    fun reset() {
        if (!_state.value.busy) _state.value = SpotifyImportState()
    }

    /**
     * Reads, matches and saves one playlist. Cancellation is never turned into a failure: it is
     * rethrown so the job really stops.
     */
    private suspend fun import(
        context: Context,
        playlistUrl: String,
        trackerId: String
    ): Result<SpotifyImportResult> = withContext(Dispatchers.IO) {
        try {
            val id = idPattern.find(playlistUrl.trim())?.groupValues?.getOrNull(1)
                ?: error("Paste a Spotify playlist link, for example https://open.spotify.com/playlist/…")
            val html = fetch("https://open.spotify.com/embed/playlist/$id")
            val entity = parseEntity(html)
            val name = entity.optString("name").ifBlank { DEFAULT_NAME }
            val tracks = entity.optJSONArray("trackList") ?: error("This playlist has no tracks.")
            val total = tracks.length().coerceAtMost(100)
            MusicImportTracker.progress(trackerId, 0, total, name)
            val matchedSongs = mutableListOf<Song>()
            for (i in 0 until total) {
                ensureActive()
                val track = tracks.optJSONObject(i)
                val title = track?.optString("title")?.takeIf { it.isNotBlank() }
                if (track != null && title != null) {
                    val artist = track.optString("subtitle").takeIf { it.isNotBlank() }.orEmpty()
                    val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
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
                    ensureActive()
                    val songs = found.orEmpty()
                        .mapNotNull { result ->
                            when (result) {
                                is SearchResult.TopTrack -> result.song
                                is SearchResult.Track -> result.song
                                else -> null
                            }
                        }
                    val song = MusicImportMatcher.bestByName(title, artist, songs)
                    if (song != null) matchedSongs += song
                }
                MusicImportTracker.progress(trackerId, i + 1, total)
                _state.value = _state.value.copy(
                    progress = MusicText.Localized(
                        Res.string.music_imported_matching_progress,
                        listOf(i + 1, total)
                    )
                )
            }
            if (matchedSongs.isEmpty()) {
                error("None of those tracks could be matched in the music catalogue.")
            }
            val matchedCount = matchedSongs.size
            val playlist = withContext(Dispatchers.Main) {
                MusicLibrary.init(context)
                MusicLibrary.createPlaylist(
                    name,
                    imported = true,
                    sourceLabel = SOURCE_LABEL,
                    matchedCount = matchedCount,
                    notFoundCount = (total - matchedCount).coerceAtLeast(0)
                )
            }
            val added = withContext(Dispatchers.Main) {
                matchedSongs.count { MusicLibrary.addToPlaylist(playlist.id, it) }
            }
            if (added == 0) {
                withContext(Dispatchers.Main) { MusicLibrary.deletePlaylist(playlist.id) }
                error("The playlist was already imported.")
            }
            Result.success(
                SpotifyImportResult(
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

    private fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
            )
            .build()
        client.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "Spotify returned HTTP ${response.code}." }
            return response.body?.string().orEmpty()
        }
    }

    private fun parseEntity(html: String): JSONObject {
        val match = Regex(
            """<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(html) ?: error("Spotify didn't return playlist details.")
        val root = JSONObject(match.groupValues[1])
        return root.getJSONObject("props")
            .getJSONObject("pageProps")
            .getJSONObject("state")
            .getJSONObject("data")
            .getJSONObject("entity")
    }
}
