package com.nuvio.app.features.player

import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.streams.ExtraStreamGroups
import com.nuvio.app.features.streams.LanguageMarks
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes sure of the next episode while the current one still plays: the sources it would use are
 * tried with a tiny request, and whatever does not answer is left out when the episode starts.
 */
internal object NextEpisodeCheck {
    private const val REMEMBERED = 40
    private val dead = ArrayDeque<String>()

    fun key(stream: StreamItem): String =
        stream.playableDirectUrl ?: "${stream.addonId}|${stream.streamLabel}|${stream.description.orEmpty()}"

    fun forget() = dead.clear()

    fun markDead(stream: StreamItem) {
        dead += key(stream)
        while (dead.size > REMEMBERED) dead.removeFirst()
    }

    /**
     * What may be picked, best first: working sources that may have the language you are listening to.
     * Sources that clearly have another language come second, and unreachable ones only if nothing
     * else is left ([onlyGood]: neither of the two).
     */
    fun pick(
        streams: List<StreamItem>,
        language: String?,
        title: String?,
        onlyGood: Boolean = false,
        select: (List<StreamItem>) -> StreamItem?,
    ): StreamItem? {
        val alive = streams.filterNot(::knownDead)
        val fitting = alive.filterNot { LanguageMarks.contradicts(DebridStreamMetadata.languageMarks(it, title), language) }
        val good = select(fitting)
        if (good != null || onlyGood) return good
        return alive.takeIf { it.size != fitting.size }?.let(select)
            ?: streams.takeIf { it.size != alive.size }?.let(select)
    }

    fun knownDead(stream: StreamItem): Boolean = key(stream) in dead

    /** Asks for the first two bytes. Only a clear "no" counts; without a network nobody is to blame. */
    suspend fun reachable(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return true
        if (!url.startsWith("http", ignoreCase = true) || "://127.0.0.1" in url || "://localhost" in url) return true
        // Many TV providers allow one connection, and the running episode has it.
        if (stream.addonId == ExtraStreamGroups.ON_DEMAND_ADDON_ID || stream.serverTarget != null) return true
        repeat(2) { attempt ->
            if (attempt > 0) delay(2_000)
            val answer = try {
                withTimeoutOrNull(10_000) {
                    httpRequestRaw(
                        method = "GET",
                        url = url,
                        headers = stream.behaviorHints.proxyHeaders?.request.orEmpty() + ("Range" to "bytes=0-1"),
                        body = "",
                        maxResponseBodyBytes = 2,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The players accept certificates this request does not.
                if (error::class.simpleName.orEmpty().startsWith("SSL")) return true
                null
            }
            if (answer != null) return works(answer.status, answer.headers["content-type"])
            if (offline()) return true
        }
        return false
    }

    fun works(status: Int, contentType: String?): Boolean = when (status) {
        // Too busy, or it does not like the short question: that says nothing about the film.
        405, 416, 429 -> true
        in 200..399 -> contentType?.startsWith("text/html", ignoreCase = true) != true
        else -> false
    }

    private fun offline(): Boolean = NetworkStatusRepository.uiState.value.condition == NetworkCondition.NoInternet
}
