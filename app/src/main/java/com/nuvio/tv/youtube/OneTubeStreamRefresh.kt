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
        /** Drops the cached links for [videoId], so the next play looks the video up again. */
        fun forget(videoId: String)

        /** Looks [videoId] up again, after dropping its cached links. Null when nothing playable came back. */
        suspend fun refresh(videoId: String): YtPlayable?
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
        sources.forEach { it.forget(videoId) }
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
     * Marks the client that served [videoId] as refused, then asks for new links. Null when the
     * OneTube view model is gone or the lookup found nothing playable.
     */
    suspend fun refresh(videoId: String): YtPlayable? {
        refuseClientOf(videoId)
        forget(videoId)
        // The newest view model; every one skips the refused client, so any of them will do.
        return sources.lastOrNull()?.refresh(videoId)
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
