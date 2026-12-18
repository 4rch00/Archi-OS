package com.nuvio.app.youtube.account

import com.nuvio.app.youtube.innertube.YtHomeFeed
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/**
 * Account-aware OneTube feeds backed by the TV (`TVHTML5`) InnerTube account engine.
 *
 * Mirrors the browse requests MediaServiceCore makes for the signed-in Android OneTube/YouTube TV
 * app (see `mediaservicecore/.../browse/v2/BrowseApiHelper.kt` and `BrowseService2.kt`):
 * - Home: `browseId = "default"` (TV home; `FEwhat_to_watch` is tried as a fallback).
 * - Subscriptions: `browseId = "FEsubscriptions"` (videos/shelves; subscribed-channel tabs on the
 *   TV secondary nav are exposed as a channels shelf, and the selected tab's content is parsed
 *   when the main surface is empty).
 * - "Load more": `browse(continuation = token)` with the token returned by the previous page
 *   (`continuationContents.sectionListContinuation`, `tvSurfaceContentContinuation`, ...).
 *
 * Every call returns failure when signed out, so callers fall back to the anonymous feed. Cached
 * pages are keyed by the selected account/brand channel and [invalidate]d when the account
 * changes or the user refreshes; [YouTubei][com.nuvio.app.youtube.innertube.YouTubei] calls
 * [home] before its anonymous request when signed in.
 */
object YouTubeAccountFeeds {
    private const val CACHE_MS = 60_000L

    /** TVHTML5 home browse ids, tried in order. `default` is the TV home MediaServiceCore uses. */
    private val HOME_BROWSE_IDS = listOf("default", "FEwhat_to_watch")
    private const val SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions"

    private val lock = SynchronizedObject()
    private val homeMutex = Mutex()
    private val subscriptionsMutex = Mutex()

    private data class AccountKey(
        val signedIn: Boolean,
        val selectedId: Int?,
        val accountName: String?,
        val detail: String?,
        val selectedCount: Int,
    )

    private data class CachedFeed(
        val key: AccountKey,
        val generation: Long,
        val feed: YtHomeFeed,
        val fetchedAtMs: Long,
    )

    private var generation = 0L
    private var homeCache: CachedFeed? = null
    private var subscriptionsCache: CachedFeed? = null
    private var homeBrowseId: String? = null

    /**
     * Signed-in TV Home feed. With a [continuation] token from the previous page, returns the next
     * page (`tvBrowse(continuation = token)`). Returns a failure when signed out or when every
     * candidate request failed; an empty [YtHomeFeed] means YouTube answered but had no shelves
     * (callers should fall back to the anonymous feed).
     */
    suspend fun home(continuation: String? = null): Result<YtHomeFeed> = feedResult {
        val token = continuation?.trim()?.takeIf { it.isNotEmpty() }
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvBrowse(continuation = token)
            val feed = YouTubeAccountFeedParser.parse(json)
            discardIfKeyChanged(key)
            feed
        } else {
            homeMutex.withLock {
                val key = currentKey()
                val myGeneration = synchronized(lock) { generation }
                val now = nowMs()
                val cached = synchronized(lock) { homeCache }
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, now)
                ) {
                    return@withLock cached.feed
                }
                val feed = fetchHomeFresh()
                if (feed.hasItems()) {
                    synchronized(lock) {
                        if (generation == myGeneration) {
                            homeCache = CachedFeed(key, myGeneration, feed, nowMs())
                        }
                    }
                }
                feed
            }
        }
    }

    /**
     * Signed-in TV Subscriptions feed (`FEsubscriptions`). With a [continuation] token from the
     * previous page, returns the next page. Returns a failure when signed out or on a failed
     * request; an empty [YtHomeFeed] means the account has no subscription rows/items.
     */
    suspend fun subscriptions(continuation: String? = null): Result<YtHomeFeed> = feedResult {
        val token = continuation?.trim()?.takeIf { it.isNotEmpty() }
        requireSignedIn()
        if (token != null) {
            val key = currentKey()
            val json = YouTubeAccountManager.tvBrowse(continuation = token)
            val feed = YouTubeAccountFeedParser.parse(json)
            discardIfKeyChanged(key)
            feed
        } else {
            subscriptionsMutex.withLock {
                val key = currentKey()
                val myGeneration = synchronized(lock) { generation }
                val now = nowMs()
                val cached = synchronized(lock) { subscriptionsCache }
                if (cached != null && cached.key == key && cached.generation == myGeneration &&
                    isFresh(cached.fetchedAtMs, now)
                ) {
                    return@withLock cached.feed
                }
                val json = YouTubeAccountManager.tvBrowse(browseId = SUBSCRIPTIONS_BROWSE_ID)
                val feed = YouTubeAccountFeedParser.parse(json)
                if (feed.hasItems()) {
                    synchronized(lock) {
                        if (generation == myGeneration) {
                            subscriptionsCache = CachedFeed(key, myGeneration, feed, nowMs())
                        }
                    }
                }
                feed
            }
        }
    }

    /**
     * Signed-in TV feed for an arbitrary TV browse id (`FEhistory`, `FEplaylist_aggregation`, ...),
     * parsed with [YouTubeAccountFeedParser]. With a [continuation] token from the previous page,
     * returns the next page. Fails when signed out or when the request fails.
     */
    suspend fun browseFeed(browseId: String, continuation: String? = null): Result<YtHomeFeed> = feedResult {
        val id = browseId.trim()
        val token = continuation?.trim()?.takeIf { it.isNotEmpty() }
        require(id.isNotEmpty() || token != null) { "browseId is blank" }
        requireSignedIn()
        val key = currentKey()
        val json = if (token != null) {
            YouTubeAccountManager.tvBrowse(continuation = token)
        } else {
            YouTubeAccountManager.tvBrowse(browseId = id)
        }
        val feed = YouTubeAccountFeedParser.parse(json)
        discardIfKeyChanged(key)
        feed
    }

    /**
     * Clears cached account feeds and the remembered home browse id. Call on manual refresh and on
     * sign-in / sign-out / account switch so no personalized shelves from a previous account or
     * session survive. In-flight requests started before this call will not populate the cache.
     */
    fun invalidate() {
        synchronized(lock) {
            generation += 1
            homeCache = null
            subscriptionsCache = null
            homeBrowseId = null
        }
        YouTubeAccountPages.invalidate()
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
        if (currentKey() != key) {
            invalidate()
        }
    }

    private suspend fun fetchHomeFresh(): YtHomeFeed {
        val preferred = synchronized(lock) { homeBrowseId }
        val candidates = buildList {
            preferred?.let { add(it) }
            for (id in HOME_BROWSE_IDS) if (id != preferred) add(id)
        }
        var lastError: Throwable? = null
        for (browseId in candidates) {
            val json = try {
                YouTubeAccountManager.tvBrowse(browseId = browseId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                continue
            }
            val feed = try {
                YouTubeAccountFeedParser.parse(json)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                continue
            }
            if (feed.hasItems()) {
                synchronized(lock) { homeBrowseId = browseId }
                return feed
            }
        }
        lastError?.let { throw it }
        return YtHomeFeed(emptyList())
    }

    private fun YtHomeFeed.hasItems(): Boolean = shelves.any { shelf ->
        shelf.videos.isNotEmpty() || shelf.shorts.isNotEmpty() ||
            shelf.channels.isNotEmpty() || shelf.playlists.isNotEmpty()
    }

    private fun isFresh(stamp: Long, now: Long): Boolean =
        stamp > 0L && now >= stamp && now - stamp < CACHE_MS

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private suspend fun <T> feedResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}
