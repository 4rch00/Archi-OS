package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import javax.inject.Inject
import javax.inject.Singleton

class ServerStreamSource(
    val name: String,
    val preferred: Boolean,
    private val loader: suspend () -> List<Stream>
) {
    suspend fun load(): List<Stream> = loader()
}

@Singleton
class ServerStreams @Inject constructor(
    private val repository: ServerRepository,
    private val matcher: ServerMatcher
) {
    val revision: Int
        get() = repository.uiState.value.revision

    fun isNativeRequest(videoId: String): Boolean = ServerItemRef.isServerId(videoId)

    fun canServe(type: String, videoId: String): Boolean {
        ServerItemRef.parse(videoId)?.let { ref -> return repository.connection(ref.connectionId)?.enabled == true }
        val connections = repository.enabledConnections().ifEmpty { return false }
        val request = matcher.request(type, videoId, season = null, episode = null) ?: return false
        return connections.any { matcher.supports(it, request.kind) }
    }

    fun sources(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean = false
    ): List<ServerStreamSource> {
        ServerItemRef.parse(videoId)?.let { ref ->
            val connection = repository.connection(ref.connectionId) ?: return emptyList()
            return listOf(source(connection, preferred = true) { candidates(ref, forceRefresh) })
        }
        val connections = repository.enabledConnections().ifEmpty { return emptyList() }
        val request = matcher.request(type, videoId, season, episode) ?: return emptyList()
        return connections
            .filter { matcher.supports(it, request.kind) }
            .map { connection ->
                source(connection, preferred = connection.useCatalogMetadata) {
                    try {
                        matcher.match(connection, request, forceRefresh).flatMap { candidates(it, forceRefresh) }
                    } catch (error: ServerException) {
                        // A film that was replaced on the server has a new number there.
                        if (forceRefresh || error.failure != ServerFailure.NOT_FOUND) throw error
                        matcher.match(connection, request, forceRefresh = true).flatMap { candidates(it, fresh = true) }
                    }
                }
            }
    }

    fun preferredSourceNames(type: String, videoId: String): Set<String> =
        sources(type, videoId, season = null, episode = null)
            .filter { it.preferred }
            .mapTo(mutableSetOf()) { it.name }

    private fun source(
        connection: ServerConnection,
        preferred: Boolean,
        loader: suspend () -> List<Stream>
    ): ServerStreamSource = ServerStreamSource(repository.sourceLabel(connection), preferred, loader)

    suspend fun candidates(ref: ServerItemRef, fresh: Boolean = false): List<Stream> {
        val connection = repository.connection(ref.connectionId) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val label = repository.sourceLabel(connection)
        return ask(ref, fresh)
            .map { candidate ->
                Stream(
                    name = candidate.title,
                    title = null,
                    description = candidate.description,
                    url = null,
                    ytId = null,
                    infoHash = null,
                    fileIdx = null,
                    externalUrl = null,
                    behaviorHints = StreamBehaviorHints(
                        notWebReady = null,
                        bingeGroup = null,
                        countryWhitelist = null,
                        proxyHeaders = null,
                        videoSize = candidate.sizeBytes,
                        filename = candidate.filename
                    ),
                    addonName = label,
                    addonLogo = null,
                    serverTarget = candidate.target
                )
            }
    }

    /** What the servers have of a title, kept for a few minutes: asked when its page opens, ready when Play is pressed. */
    private class Kept(val at: Long, val revision: Int, val list: List<ServerCandidate>)
    private val kept = LinkedHashMap<String, Kept>()

    private suspend fun ask(ref: ServerItemRef, fresh: Boolean): List<ServerCandidate> {
        val key = "${ref.connectionId}|${ref.itemId}"
        val now = android.os.SystemClock.elapsedRealtime()
        if (!fresh) synchronized(kept) { kept[key]?.takeIf { it.revision == revision && now - it.at in 0..180_000L } }?.let { return it.list }
        val list = repository.call(ref.connectionId) { provider, session -> provider.candidates(session, ref.itemId) }
        synchronized(kept) {
            kept[key] = Kept(now, revision, list)
            while (kept.size > 24) kept.remove(kept.keys.first())
        }
        return list
    }

    /** Looks a title up before anybody asks to play it. */
    suspend fun ahead(type: String, videoId: String) {
        if (isNativeRequest(videoId)) return
        for (source in sources(type, videoId, season = null, episode = null)) try {
            source.load()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            // Playing asks again and says what is wrong.
        }
    }
}
