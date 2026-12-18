package com.nuvio.app.youtube.account

import com.nuvio.app.youtube.innertube.YtChannelPage
import com.nuvio.app.youtube.innertube.YtPlaylistPage
import com.nuvio.app.youtube.innertube.YtSearchResults
import com.nuvio.app.youtube.innertube.YtShortsPage
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

/**
 * Account-aware OneTube Search, Shorts, Channel and Playlist pages backed by the TV (`TVHTML5`)
 * InnerTube account engine.
 *
 * Mirrors the requests MediaServiceCore makes for the signed-in Android TV YouTube app (see
 * `search/v2/SearchService2.kt`, `search/SearchApiHelper.java`, `browse/v2/BrowseApiHelper.kt`):
 * - Search: `POST search` with `query` (+ `params = "EgIYAQ%3D%3D"` for Shorts) and
 *   `continuation` for later pages (`SearchApiHelper.getSearchQuery` / `getContinuationQuery`).
 * - Shorts: authenticated TV search with the Shorts filter (`query = "shorts"`), which supports
 *   continuation paging (`SearchService2.continueSearchResult`).
 * - Channel: `browse browseId = <UC...>` (+ optional tab `params` / `continuation`).
 * - Playlist: `browse browseId = "VL<playlistId>"` (+ optional `continuation`).
 *
 * Continuation tokens returned by these TV endpoints are only valid for the TV client and the
 * signed-in account, so they are returned with the [AUTH_CONTINUATION_PREFIX] marker. Callers
 * route marked tokens back here (and unmarked anonymous tokens to the anonymous client).
 *
 * Every call returns failure when signed out, so callers fall back to the anonymous client.
 * Initial pages are cached for 60 seconds keyed by the selected account/brand channel and a
 * generation counter bumped by [invalidate] (called from [YouTubeAccountFeeds.invalidate] on
 * sign-in/sign-out/account switch/manual refresh).
 */
internal object YouTubeAccountPages {
    private const val CACHE_MS = 60_000L
    private const val MAX_CACHE_ENTRIES = 24

    /** Marks a continuation token issued by an authenticated TV endpoint. */
    const val AUTH_CONTINUATION_PREFIX = "auth:"

    private const val SHORTS_SEARCH_PARAMS = "EgIYAQ%3D%3D"
    private const val SHORTS_FEED_QUERY = "shorts"

    private val lock = SynchronizedObject()

    private data class AccountKey(
        val signedIn: Boolean,
        val selectedId: Int?,
        val accountName: String?,
        val detail: String?,
        val selectedCount: Int,
    )

    private data class Cached<T>(
        val key: AccountKey,
        val generation: Long,
        val value: T,
        val fetchedAtMs: Long,
    )

    private var generation = 0L
    private val searchCache = LinkedHashMap<String, Cached<YtSearchResults>>()
    private val channelCache = LinkedHashMap<String, Cached<YtChannelPage>>()
    private val playlistCache = LinkedHashMap<String, Cached<YtPlaylistPage>>()
    private var shortsCache: Cached<YtShortsPage>? = null

    // ---- Public API --------------------------------------------------------------------

    /**
     * Signed-in TV search. With [continuation] fetches the next page; [query] may be blank then.
     * [shorts] = true searches with the TV Shorts filter. The returned continuation (if any) is
     * prefixed with [AUTH_CONTINUATION_PREFIX].
     */
    suspend fun search(
        query: String,
        shorts: Boolean,
        continuation: String? = null,
    ): Result<YtSearchResults> = pageResult {
        val token = rawContinuation(continuation)
        val q = query.trim()
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvSearch(continuation = token)
            val parsed = YouTubeAccountFeedParser.parseSearch(json, shortsOnly = shorts)
            discardIfKeyChanged(key)
            parsed.copy(continuation = prefixContinuation(parsed.continuation))
        } else {
            require(q.isNotEmpty()) { "query is blank" }
            val cacheKey = "$q\u0001${if (shorts) "s" else "v"}"
            val key = currentKey()
            val myGeneration = synchronized(lock) { generation }
            var cachedResult: YtSearchResults? = null
            synchronized(lock) {
                val cached = searchCache[cacheKey]
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, nowMs())
                ) {
                    cachedResult = cached.value
                }
            }
            cachedResult?.let { return@pageResult it }
            val json = YouTubeAccountManager.tvSearch(
                query = q,
                params = if (shorts) SHORTS_SEARCH_PARAMS else null,
            )
            val parsed = YouTubeAccountFeedParser.parseSearch(json, shortsOnly = shorts)
            val result = parsed.copy(continuation = prefixContinuation(parsed.continuation))
            if (result.hasItems()) {
                store(searchCache, cacheKey, key, myGeneration, result)
            }
            result
        }
    }

    /**
     * Signed-in Shorts page. Uses the authenticated TV Shorts search feed (Shorts params) so
     * continuation paging works; the returned continuation is prefixed.
     */
    suspend fun shorts(continuation: String? = null): Result<YtShortsPage> = pageResult {
        val token = rawContinuation(continuation)
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvSearch(continuation = token)
            val parsed = YouTubeAccountFeedParser.parseSearch(json, shortsOnly = true)
            discardIfKeyChanged(key)
            YtShortsPage(
                shorts = parsed.shorts.ifEmpty { parsed.videos.filter { it.isShort } },
                continuation = prefixContinuation(parsed.continuation),
            )
        } else {
            val key = currentKey()
            val myGeneration = synchronized(lock) { generation }
            var cachedResult: YtShortsPage? = null
            synchronized(lock) {
                val cached = shortsCache
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, nowMs())
                ) {
                    cachedResult = cached.value
                }
            }
            cachedResult?.let { return@pageResult it }
            val json = YouTubeAccountManager.tvSearch(
                query = SHORTS_FEED_QUERY,
                params = SHORTS_SEARCH_PARAMS,
            )
            val parsed = YouTubeAccountFeedParser.parseSearch(json, shortsOnly = true)
            val page = YtShortsPage(
                shorts = parsed.shorts.ifEmpty { parsed.videos.filter { it.isShort } },
                continuation = prefixContinuation(parsed.continuation),
            )
            if (page.shorts.isNotEmpty()) {
                synchronized(lock) {
                    if (generation == myGeneration && currentKey() == key) {
                        shortsCache = Cached(key, myGeneration, page, nowMs())
                    }
                }
            }
            page
        }
    }

    /** Signed-in TV channel page (`browseId = channelId`, optional tab params/continuation). */
    suspend fun channel(
        channelId: String,
        params: String? = null,
        continuation: String? = null,
    ): Result<YtChannelPage> = pageResult {
        val id = channelId.trim()
        val token = rawContinuation(continuation)
        val cleanParams = params?.trim()?.takeIf { it.isNotEmpty() }
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvBrowse(continuation = token)
            val page = YouTubeAccountFeedParser.parseChannel(json, id)
            discardIfKeyChanged(key)
            page.copy(continuation = prefixContinuation(page.continuation))
        } else {
            require(id.isNotEmpty()) { "channelId is blank" }
            val cacheKey = "$id\u0001${cleanParams.orEmpty()}"
            val key = currentKey()
            val myGeneration = synchronized(lock) { generation }
            var cachedResult: YtChannelPage? = null
            synchronized(lock) {
                val cached = channelCache[cacheKey]
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, nowMs())
                ) {
                    cachedResult = cached.value
                }
            }
            cachedResult?.let { return@pageResult it }
            val json = YouTubeAccountManager.tvBrowse(browseId = id, params = cleanParams)
            val parsed = YouTubeAccountFeedParser.parseChannel(json, id)
            val page = parsed.copy(continuation = prefixContinuation(parsed.continuation))
            if (page.isUsable()) {
                store(channelCache, cacheKey, key, myGeneration, page)
            }
            page
        }
    }

    /** Signed-in TV playlist page (`browseId = "VL<playlistId>"`). */
    suspend fun playlist(
        playlistId: String,
        params: String? = null,
        continuation: String? = null,
    ): Result<YtPlaylistPage> = pageResult {
        val id = playlistId.trim().removePrefix("VL").trim()
        val token = rawContinuation(continuation)
        val cleanParams = params?.trim()?.takeIf { it.isNotEmpty() }
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvBrowse(continuation = token)
            val page = YouTubeAccountFeedParser.parsePlaylist(json, id)
            discardIfKeyChanged(key)
            page.copy(continuation = prefixContinuation(page.continuation))
        } else {
            require(id.isNotEmpty()) { "playlistId is blank" }
            val cacheKey = "$id\u0001${cleanParams.orEmpty()}"
            val key = currentKey()
            val myGeneration = synchronized(lock) { generation }
            var cachedResult: YtPlaylistPage? = null
            synchronized(lock) {
                val cached = playlistCache[cacheKey]
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, nowMs())
                ) {
                    cachedResult = cached.value
                }
            }
            cachedResult?.let { return@pageResult it }
            val json = YouTubeAccountManager.tvBrowse(browseId = "VL$id", params = cleanParams)
            val parsed = YouTubeAccountFeedParser.parsePlaylist(json, id)
            val page = parsed.copy(continuation = prefixContinuation(parsed.continuation))
            if (page.isUsable()) {
                store(playlistCache, cacheKey, key, myGeneration, page)
            }
            page
        }
    }

    /** Clears cached account pages and invalidates in-flight fetches. */
    fun invalidate() {
        synchronized(lock) {
            generation += 1
            searchCache.clear()
            channelCache.clear()
            playlistCache.clear()
            shortsCache = null
        }
    }

    // ---- Continuation token helpers ----------------------------------------------------

    fun isAuthContinuation(token: String?): Boolean =
        token?.trim()?.startsWith(AUTH_CONTINUATION_PREFIX) == true

    fun prefixContinuation(token: String?): String? {
        val raw = token?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (raw.startsWith(AUTH_CONTINUATION_PREFIX)) raw else AUTH_CONTINUATION_PREFIX + raw
    }

    fun rawContinuation(token: String?): String? {
        val raw = token?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (raw.startsWith(AUTH_CONTINUATION_PREFIX)) {
            raw.removePrefix(AUTH_CONTINUATION_PREFIX).trim().takeIf { it.isNotEmpty() }
        } else {
            raw
        }
    }

    // ---- Internals ---------------------------------------------------------------------

    private fun requireSignedIn() {
        if (!YouTubeAccountManager.isSignedIn()) error("Not signed in to YouTube")
    }

    private fun currentKey(): AccountKey {
        val state = YouTubeAccountManager.state.value
        val selected = state.accounts.firstOrNull { it.selected }
        return AccountKey(
            signedIn = state.signedIn,
            selectedId = selected?.id ?: state.accounts.firstOrNull()?.id,
            accountName = state.accountName ?: selected?.name,
            detail = selected?.detail,
            selectedCount = state.accounts.size,
        )
    }

    private fun discardIfKeyChanged(key: AccountKey) {
        if (currentKey() != key) invalidate()
    }

    private fun <T> store(
        map: MutableMap<String, Cached<T>>,
        cacheKey: String,
        key: AccountKey,
        generationAtStart: Long,
        value: T,
    ) {
        synchronized(lock) {
            if (generation == generationAtStart && currentKey() == key) {
                if (map.size >= MAX_CACHE_ENTRIES) map.clear()
                map[cacheKey] = Cached(key, generationAtStart, value, nowMs())
            }
        }
    }

    private fun YtSearchResults.hasItems(): Boolean =
        videos.isNotEmpty() || shorts.isNotEmpty() || channels.isNotEmpty() || playlists.isNotEmpty()

    private fun YtChannelPage.isUsable(): Boolean =
        title.isNotBlank() || videos.isNotEmpty() || shorts.isNotEmpty() ||
            playlists.isNotEmpty() || tabs.isNotEmpty()

    private fun YtPlaylistPage.isUsable(): Boolean =
        title.isNotBlank() || videos.isNotEmpty()

    private fun isFresh(stamp: Long, now: Long): Boolean =
        stamp > 0L && now >= stamp && now - stamp < CACHE_MS

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private suspend fun <T> pageResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}
