package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.SyncMap
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.account.YouTubeAccountManager
import com.nuvio.app.youtube.account.YouTubeGroupSource
import com.nuvio.app.youtube.account.YouTubeTvItem
import com.nuvio.app.youtube.account.YouTubeTvMusicParser
import com.nuvio.app.youtube.account.YouTubeTvPage
import com.nuvio.app.youtube.account.normalizePlaylistId
import com.nuvio.app.youtube.account.toMusicAccountPlaylist
import com.nuvio.app.youtube.account.toSong
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * The signed-in half of the Music section on iOS.
 *
 * Uses the same authenticated TV (`TVHTML5`) InnerTube requests MediaServiceCore makes for the
 * Android Music account repository:
 * - Home: `browse FEtopics_music` (+ root section continuations), Liked Music row removed, cards
 *   saved in a shelf-source map exactly like Android's `groupItems`.
 * - Library: Liked Music from the `FEmusic_liked_videos` continuation token
 *   (`4qmFsgIWEhRGRW11c2ljX2xpa2VkX3ZpZGVvcw%3D%3D`, paged to the end) and account playlists
 *   from `browse FEplaylist_aggregation` (paged).
 * - Playlist: `browse VL<id>` (paged); shelf cards: channel/group browse or continuation (paged).
 * - Likes: `like/like` or `like/removelike` with `target.videoId` (best effort, fire-and-forget).
 *
 * When signed out every call fails / returns empty, so the shared Music UI falls back to the
 * anonymous YouTube Music engine.
 */
actual object MusicAccountRepository {
    private const val TAG = "MusicAccount"
    private const val CACHE_MS = 60_000L

    /** Same pagination guard as Android's `MusicAccountRepository.MAX_PAGES`. */
    private const val MAX_PAGES = 300

    /** Home continuation pages are followed like Android's section-list loop, capped for latency. */
    private const val HOME_MAX_PAGES = 10

    private const val HOME_BROWSE_ID = "FEtopics_music"
    private const val LIKED_MUSIC_CONTINUATION = "4qmFsgIWEhRGRW11c2ljX2xpa2VkX3ZpZGVvcw%3D%3D"
    private const val PLAYLISTS_BROWSE_ID = "FEplaylist_aggregation"

    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val initLock = SynchronizedObject()
    private var started = false

    /**
     * Shelf-card key -> where to fetch its tracks. Mirrors Android's `groupItems` map (an
     * in-memory, per-session map that [invalidate] deliberately keeps so an account detail page
     * opened after a like still resolves).
     */
    private val groupSources = SyncMap<String, YouTubeGroupSource>()

    @Volatile
    private var cachedHome: List<HomeShelf>? = null

    @Volatile
    private var cachedHomeAt = 0L

    @Volatile
    private var cachedLiked: List<Song>? = null

    @Volatile
    private var cachedLikedAt = 0L

    @Volatile
    private var cachedPlaylists: List<MusicAccountPlaylist>? = null

    @Volatile
    private var cachedPlaylistsAt = 0L

    private data class AccountKey(
        val signedIn: Boolean,
        val selectedId: Int?,
        val accountName: String?,
    )

    actual fun init() {
        val first = synchronized(initLock) {
            if (started) false else {
                started = true
                true
            }
        }
        if (!first) return
        YouTubeAccountManager.ensureInitialized()
        // Signing in/out or switching accounts invalidates every account-backed cache and the
        // shelf-source map (those keys belonged to the previous account's home feed).
        scope.launch {
            YouTubeAccountManager.state
                .map { state ->
                    AccountKey(
                        signedIn = state.signedIn,
                        selectedId = state.accounts.firstOrNull { it.selected }?.id,
                        accountName = state.accountName,
                    )
                }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    invalidate()
                    groupSources.clear()
                }
        }
    }

    actual fun isSignedIn(): Boolean = YouTubeAccountManager.isSignedIn()

    /** The account's personalised Music home, without the Liked Music row (Library shows it). */
    actual fun home(): Result<List<HomeShelf>> = runCatching {
        if (!YouTubeAccountManager.isSignedIn()) error("Not signed in to Music")
        val now = nowMs()
        cachedHome?.takeIf { isFresh(cachedHomeAt, now) }?.let { return@runCatching it }
        val shelves = io { fetchHomeShelves() }
        cachedHome = shelves
        cachedHomeAt = now
        shelves
    }

    /** The account's Liked Music and playlists. */
    actual fun library(): Result<MusicAccountLibrary> = runCatching {
        if (!YouTubeAccountManager.isSignedIn()) error("Not signed in to Music")
        val liked = loadLikedSongs()
        // A playlist-list failure shouldn't hide the liked songs that did load.
        val playlists = runCatching { loadPlaylists() }.getOrDefault(emptyList())
        MusicAccountLibrary(liked = liked, playlists = playlists)
    }

    actual fun playlistSongs(playlistId: String): Result<List<Song>> = runCatching {
        if (!YouTubeAccountManager.isSignedIn()) error("Not signed in to Music")
        val id = normalizePlaylistId(playlistId.removePrefix("account:playlist:")).trim()
        check(id.isNotEmpty()) { "This playlist couldn't be opened." }
        val firstJson = io { YouTubeAccountManager.tvBrowse(browseId = "VL$id") }
        val firstPage = YouTubeTvMusicParser.parseRootItemsPage(firstJson)
        io { collectAllSongPages(firstPage) }
    }

    /** Opens a shelf card that was stored while the account home was loaded. */
    actual fun groupSongs(key: String): Result<List<Song>> = runCatching {
        if (!YouTubeAccountManager.isSignedIn()) error("Not signed in to Music")
        val source = groupSources[key] ?: error("This shelf has expired. Reload Home and try again.")
        when (source) {
            is YouTubeGroupSource.Playlist -> playlistSongs(source.playlistId).getOrThrow()
            is YouTubeGroupSource.Browse -> {
                check(source.browseId.isNotBlank()) { "This shelf couldn't be opened." }
                val firstJson = io {
                    YouTubeAccountManager.tvBrowse(browseId = source.browseId, params = source.params)
                }
                val firstPage = YouTubeTvMusicParser.parseGroupBrowsePage(firstJson)
                io { collectAllSongPages(firstPage) }
            }
            is YouTubeGroupSource.Continuation -> {
                val firstJson = io { YouTubeAccountManager.tvBrowse(continuation = source.token) }
                val firstPage = YouTubeTvMusicParser.parseContinuationPage(firstJson)
                io { collectAllSongPages(firstPage) }
            }
            YouTubeGroupSource.Unavailable -> error("This shelf couldn't be opened.")
        }
    }

    /** Best-effort sync of the heart to the account's Liked Music. The local like is immediate. */
    actual fun syncLike(song: Song, liked: Boolean) {
        if (song.videoId.isBlank() || song.localUri != null || !YouTubeAccountManager.isSignedIn()) return
        scope.launch {
            runCatching {
                YouTubeAccountManager.tvLike(song.videoId, liked)
            }.onSuccess {
                invalidate()
            }.onFailure {
                InAppLogger.warn(TAG, "Could not sync like for ${song.videoId}")
            }
        }
    }

    actual fun invalidate() {
        cachedHome = null
        cachedHomeAt = 0L
        cachedLiked = null
        cachedLikedAt = 0L
        cachedPlaylists = null
        cachedPlaylistsAt = 0L
        // The shelf-source map stays: its keys remain valid for the open screen session, and
        // clearing them here would break an account detail page opened right after a like.
    }

    // ---- Home --------------------------------------------------------------------------

    private suspend fun fetchHomeShelves(): List<HomeShelf> {
        val all = mutableListOf<HomeShelf>()
        val seenTokens = HashSet<String>()
        val register: (String, YouTubeGroupSource) -> Unit = { key, source -> groupSources[key] = source }
        var json = YouTubeAccountManager.tvBrowse(browseId = HOME_BROWSE_ID)
        var page = YouTubeTvMusicParser.parseHomeShelves(json, register)
        all += page.shelves
        var token = page.continuation
        var pages = 0
        while (!token.isNullOrBlank() && seenTokens.add(token) && pages < HOME_MAX_PAGES) {
            pages++
            val next = runCatching { YouTubeAccountManager.tvBrowse(continuation = token) }.getOrNull()
                ?: break
            page = YouTubeTvMusicParser.parseHomeContinuation(next, register)
            all += page.shelves
            token = page.continuation
        }
        return all
            .filterNot { it.title.contains("liked", ignoreCase = true) }
            .filter { it.items.isNotEmpty() }
    }

    // ---- Library -----------------------------------------------------------------------

    private fun loadLikedSongs(): List<Song> {
        val now = nowMs()
        cachedLiked?.takeIf { isFresh(cachedLikedAt, now) }?.let { return it }
        val songs = io { fetchLikedSongs() }
        cachedLiked = songs
        cachedLikedAt = now
        return songs
    }

    private suspend fun fetchLikedSongs(): List<Song> {
        val first = YouTubeAccountManager.tvBrowse(continuation = LIKED_MUSIC_CONTINUATION)
        val out = mutableListOf<Song>()
        val seenTokens = HashSet<String>()
        var page = if (first["continuationContents"] == null) {
            // Some accounts answer the Liked Music continuation with a plain browse payload;
            // fall back to the `VLLM` auto-playlist page rather than reporting an empty library.
            val fallback = runCatching { YouTubeAccountManager.tvBrowse(browseId = "VLLM") }.getOrNull()
            if (fallback != null) YouTubeTvMusicParser.parseRootItemsPage(fallback)
            else YouTubeTvMusicParser.parseContinuationPage(first)
        } else {
            YouTubeTvMusicParser.parseContinuationPage(first)
        }
        out += page.items.mapNotNull { it.toSong() }
        var token = page.continuation
        var pages = 0
        while (!token.isNullOrBlank() && seenTokens.add(token) && pages < MAX_PAGES) {
            pages++
            val next = runCatching { YouTubeAccountManager.tvBrowse(continuation = token) }.getOrNull()
                ?: break
            page = YouTubeTvMusicParser.parseContinuationPage(next)
            out += page.items.mapNotNull { it.toSong() }
            token = page.continuation
        }
        return out
    }

    private fun loadPlaylists(): List<MusicAccountPlaylist> {
        val now = nowMs()
        cachedPlaylists?.takeIf { isFresh(cachedPlaylistsAt, now) }?.let { return it }
        val playlists = io { fetchPlaylists() }
        cachedPlaylists = playlists
        cachedPlaylistsAt = now
        return playlists
    }

    private suspend fun fetchPlaylists(): List<MusicAccountPlaylist> {
        val out = LinkedHashMap<String, MusicAccountPlaylist>()
        val seenTokens = HashSet<String>()
        fun collect(items: List<YouTubeTvItem>) {
            items.forEach { item ->
                val playlist = item.toMusicAccountPlaylist() ?: return@forEach
                // Duplicate tiles can repeat; keep the first occurrence in feed order.
                if (playlist.id !in out) out[playlist.id] = playlist
            }
        }
        var json = YouTubeAccountManager.tvBrowse(browseId = PLAYLISTS_BROWSE_ID)
        var page = YouTubeTvMusicParser.parseRootItemsPage(json)
        collect(page.items)
        var token = page.continuation
        var pages = 0
        while (!token.isNullOrBlank() && seenTokens.add(token) && pages < MAX_PAGES) {
            pages++
            val next = runCatching { YouTubeAccountManager.tvBrowse(continuation = token) }.getOrNull()
                ?: break
            page = YouTubeTvMusicParser.parseContinuationPage(next)
            collect(page.items)
            token = page.continuation
        }
        return out.values.toList()
    }

    // ---- Paging ------------------------------------------------------------------------

    private suspend fun collectAllSongPages(first: YouTubeTvPage): List<Song> {
        val out = mutableListOf<Song>()
        val seenTokens = HashSet<String>()
        var page = first
        var pages = 0
        while (true) {
            out += page.items.mapNotNull { it.toSong() }
            val token = page.continuation
            if (token.isNullOrBlank() || !seenTokens.add(token) || pages >= MAX_PAGES) break
            pages++
            val next = runCatching { YouTubeAccountManager.tvBrowse(continuation = token) }.getOrNull()
                ?: break
            page = YouTubeTvMusicParser.parseContinuationPage(next)
        }
        return out
    }

    // ---- Plumbing ----------------------------------------------------------------------

    private fun isFresh(stamp: Long, now: Long): Boolean =
        stamp > 0L && now >= stamp && now - stamp < CACHE_MS

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private fun <T> io(block: suspend () -> T): T = runBlocking(musicIoDispatcher) { block() }
}
