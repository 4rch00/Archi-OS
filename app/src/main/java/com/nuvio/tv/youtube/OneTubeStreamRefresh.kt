package com.nuvio.tv.youtube

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * Gets new stream links for a OneTube video when YouTube refuses the ones it is playing (HTTP 403).
 *
 * In some countries YouTube lets a stream play for about a minute and then refuses its links,
 * likely because the client that asked for them sent no proof-of-origin token. Opening the video
 * again used to reuse the same cached links and fail at once. Now the player asks the OneTube
 * view model for new links (another client this time) and continues where it stopped.
 */
object OneTubeStreamRefresh {
    /** What the OneTube view model does for the player. */
    interface Source {
        /**
         * Drops this source's cached links for [videoId], returning the playable metadata cached
         * before eviction so the refresh can keep the title and poster without reusing stale URLs.
         */
        fun forget(videoId: String): YtPlayable?

        /**
         * Drops the shared engine lookup cache. [OneTubeStreamRefresh] calls this once after every
         * registered source dropped its local links, instead of once per source.
         */
        fun invalidateLookupCache() {}

        /** Cancels a pending prefetch for [videoId]; used by recovery before resolving anew. */
        fun cancelPendingLookup(videoId: String) = Unit

        /** Stores a freshly recovered lookup after the caller confirmed its playback session is current. */
        fun rememberRefreshed(videoId: String, playable: YtPlayable) = Unit

        /** Looks [videoId] up again, carrying [known] metadata captured before the old links were evicted. */
        suspend fun refresh(videoId: String, known: YtPlayable?): YtPlayable?
    }

    /** One in-flight recovery window for a playback session. */
    internal class RecoveryGate {
        private var generation: Long = 0L
        private var activeToken: Long = 0L

        @Synchronized
        fun isActive(): Boolean = activeToken != 0L

        @Synchronized
        fun begin(): Long? {
            if (activeToken != 0L) return null
            generation += 1L
            activeToken = generation
            return activeToken
        }

        @Synchronized
        fun isCurrent(token: Long): Boolean = token != 0L && activeToken == token

        @Synchronized
        fun finish(token: Long) {
            if (activeToken == token) activeToken = 0L
        }

        @Synchronized
        fun invalidate() {
            generation += 1L
            activeToken = 0L
        }
    }

    /** How many times one video may be refreshed within [ATTEMPT_WINDOW_MS]. */
    const val MAX_ATTEMPTS = 2
    const val ATTEMPT_WINDOW_MS = 10 * 60 * 1000L

    // Home, the OneTube page and the player can each have a view model, each with its own cache.
    private val sources = java.util.concurrent.CopyOnWriteArrayList<Source>()
    private val attempts = ConcurrentHashMap<String, MutableList<Long>>()
    private val lastClient = ConcurrentHashMap<String, String>()

    /** Clients whose links YouTube refused in this session. Finished videos skip them. */
    private val refusedClients: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun register(source: Source) {
        sources.remove(source)
        sources.add(source)
    }

    fun unregister(source: Source) {
        sources.remove(source)
    }

    /** Records which client [videoId]'s links came from, for the error screen and [refuse]. */
    fun noteClient(videoId: String, clientName: String?) {
        if (clientName.isNullOrBlank()) lastClient.remove(videoId) else lastClient[videoId] = clientName
    }

    fun clientFor(videoId: String): String? = lastClient[videoId]

    fun isRefused(clientName: String?): Boolean = clientName != null && clientName in refusedClients

    fun forget(videoId: String) {
        val source = sources.lastOrNull() ?: return
        sources.forEach { it.forget(videoId) }
        source.invalidateLookupCache()
    }

    /**
     * Marks the client that served [videoId] as refused, without looking anything up. Music's
     * background player does its own lookup, and skips refused clients like OneTube does.
     */
    fun refuseClientOf(videoId: String) {
        lastClient[videoId]?.let { refusedClients += it }
    }

    /**
     * Counts a refresh of [videoId] and says whether it is allowed: at most [MAX_ATTEMPTS] within
     * [ATTEMPT_WINDOW_MS], so a video YouTube refuses on every client still ends on the error screen.
     */
    fun takeAttempt(videoId: String, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val times = attempts.getOrPut(videoId) { mutableListOf() }
        synchronized(times) {
            times.removeAll { nowMs - it >= ATTEMPT_WINDOW_MS }
            if (times.size >= MAX_ATTEMPTS) return false
            times += nowMs
            return true
        }
    }

    /**
     * Marks the client that served [videoId] as refused, then asks the newest source for new links.
     * [fallbackTitle]/[fallbackPoster] are used only when no registered cache carried metadata.
     * Null when the OneTube view model is gone or the lookup found nothing playable.
     */
    suspend fun refresh(
        videoId: String,
        fallbackTitle: String = "",
        fallbackPoster: String? = null
    ): YtPlayable? {
        refuseClientOf(videoId)
        // The newest view model does the lookup; every view model must drop its stale links first.
        val source = sources.lastOrNull() ?: return null
        var cached: YtPlayable? = null
        sources.asReversed().forEach { candidate ->
            val old = candidate.forget(videoId)
            candidate.cancelPendingLookup(videoId)
            if (cached == null && old != null) cached = old
        }
        val known = oneTubeKnownMetadata(cached, videoId, fallbackTitle, fallbackPoster)
        source.invalidateLookupCache()
        return source.refresh(videoId, known)
    }

    /** Caches a recovered lookup only after the calling player confirmed its session is still current. */
    fun rememberRefreshed(videoId: String, playable: YtPlayable) {
        sources.lastOrNull()?.rememberRefreshed(videoId, playable)
    }

    internal fun oneTubeKnownMetadata(
        cached: YtPlayable?,
        videoId: String,
        fallbackTitle: String,
        fallbackPoster: String?
    ): YtPlayable? {
        if (cached == null) {
            if (fallbackTitle.isBlank() && fallbackPoster == null) return null
            return YtPlayable(
                url = "",
                title = fallbackTitle,
                poster = fallbackPoster,
                videoId = videoId,
                lookedUpAt = 0L
            )
        }
        val title = cached.title.takeIf { it.isNotBlank() } ?: fallbackTitle
        val poster = cached.poster ?: fallbackPoster
        if (title == cached.title && poster == cached.poster) return cached
        return cached.copy(title = title, poster = poster)
    }

    /** The line added under a OneTube playback error, naming the client, so a screenshot says which one failed. */
    fun errorDetail(videoId: String): String? = clientFor(videoId)?.let { "OneTube client: $it" }

    internal fun resetForTest() {
        sources.clear()
        attempts.clear()
        lastClient.clear()
        refusedClients.clear()
    }
}
