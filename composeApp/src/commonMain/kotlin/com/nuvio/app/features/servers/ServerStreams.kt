package com.nuvio.app.features.servers

import kotlinx.coroutines.launch
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.SourceOrder
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.getString
import kotlinx.coroutines.sync.withLock

internal class ServerStreamSource(
    val addonId: String,
    val addonName: String,
    val preferred: Boolean,
    private val loader: suspend () -> List<StreamItem>,
) {
    fun loadingGroup(): AddonStreamGroup =
        AddonStreamGroup(addonName = addonName, addonId = addonId, streams = emptyList(), isLoading = true)

    suspend fun load(): AddonStreamGroup = try {
        AddonStreamGroup(addonName = addonName, addonId = addonId, streams = loader(), isLoading = false)
    } catch (error: Throwable) {
        if (error is CancellationException) currentCoroutineContext().ensureActive()
        AddonStreamGroup(
            addonName = addonName,
            addonId = addonId,
            streams = emptyList(),
            isLoading = false,
            error = getString(error.serverFailure().message()),
        )
    }
}

internal object ServerStreams {
    fun isNativeRequest(videoId: String): Boolean = ServerItemRef.isServerId(videoId)

    fun canServe(type: String, videoId: String): Boolean {
        ServerItemRef.parse(videoId)?.let { ref -> return ServerRepository.connection(ref.connectionId)?.enabled == true }
        val connections = ServerRepository.enabledConnections().ifEmpty { return false }
        val request = ServerMatcher.shared.request(type, videoId, season = null, episode = null) ?: return false
        return connections.any { ServerMatcher.shared.supports(it, request.kind) }
    }

    fun isServerSourceId(addonId: String?): Boolean = addonId?.startsWith(GROUP_PREFIX) == true

    fun sources(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean = false,
    ): List<ServerStreamSource> {
        ServerItemRef.parse(videoId)?.let { ref ->
            val connection = ServerRepository.connection(ref.connectionId) ?: return emptyList()
            return listOf(source(connection, preferred = true) { candidates(ref) })
        }
        val onDemand = onDemandSource(type, videoId, season, episode)
        val connections = ServerRepository.enabledConnections().ifEmpty { return listOfNotNull(onDemand) }
        val request = ServerMatcher.shared.request(type, videoId, season, episode) ?: return listOfNotNull(onDemand)
        return connections
            .filter { ServerMatcher.shared.supports(it, request.kind) }
            .map { connection ->
                source(connection, preferred = connection.useCatalogMetadata) {
                    steady("${connection.id}|$type|$videoId|$season|$episode") { again ->
                        val fresh = forceRefresh || again
                        try {
                            ServerMatcher.shared.match(connection, request, fresh).flatMap { candidates(it, fresh) }
                        } catch (error: ServerException) {
                            // A film that was replaced on the server has a new number there.
                            if (fresh || error.failure != ServerFailure.NOT_FOUND) throw error
                            ServerMatcher.shared.match(connection, request, forceRefresh = true).flatMap { candidates(it, fresh = true) }
                        }
                    }
                }
            } + listOfNotNull(onDemand)
    }

    /** "Watch On Demand": your Xtream providers' copies of this movie or episode, when they have it. */
    private fun onDemandSource(type: String, videoId: String, season: Int?, episode: Int?): ServerStreamSource? {
        val find = com.nuvio.app.features.livetv.LiveTvHost.onDemandStreams ?: return null
        val request = ServerMatcher.shared.request(type, videoId, season, episode) ?: return null
        val title = request.name ?: return null
        return ServerStreamSource(addonId = ON_DEMAND_ID, addonName = "On Demand", preferred = false) {
            find(type, request.ids.tmdb?.toString(), title, request.year, request.season, request.episode).map { s ->
                StreamItem(
                    name = s.label,
                    description = s.detail,
                    url = s.url,
                    sourceName = "On Demand",
                    addonName = "On Demand",
                    addonId = ON_DEMAND_ID,
                    behaviorHints = StreamBehaviorHints(proxyHeaders = s.headers.takeIf { it.isNotEmpty() }?.let { h -> com.nuvio.app.features.streams.StreamProxyHeaders(request = h) }),
                )
            }
        }
    }

    private fun source(
        connection: ServerConnection,
        preferred: Boolean,
        loader: suspend () -> List<StreamItem>,
    ): ServerStreamSource =
        ServerStreamSource(
            addonId = groupId(connection.id),
            addonName = label(connection),
            preferred = preferred,
            loader = loader,
        )

    suspend fun candidates(ref: ServerItemRef, fresh: Boolean = false): List<StreamItem> {
        val connection = ServerRepository.connection(ref.connectionId) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val label = label(connection)
        return ask(ref, fresh)
            .map { candidate ->
                StreamItem(
                    name = candidate.title,
                    description = candidate.description,
                    sourceName = label,
                    addonName = label,
                    addonId = groupId(connection.id),
                    behaviorHints = StreamBehaviorHints(
                        filename = candidate.filename,
                        videoSize = candidate.sizeBytes,
                    ),
                    serverTarget = candidate.target,
                )
            }
    }

    private fun label(connection: ServerConnection): String = SourceOrder.current().nameOf(groupId(connection.id), ServerRepository.sourceLabel(connection))

    internal fun groupId(connectionId: String) = "$GROUP_PREFIX$connectionId"

    private const val GROUP_PREFIX = "server:"
    internal const val ON_DEMAND_ID = "ondemand"

    /** What the servers have of a title, kept for a few minutes: asked when its page opens, ready when Play is pressed. */
    private class Kept(val at: Long, val revision: Int, val list: List<ServerCandidate>)
    private val guard = kotlinx.coroutines.sync.Mutex()
    private val kept = LinkedHashMap<String, Kept>()

    private suspend fun ask(ref: ServerItemRef, fresh: Boolean): List<ServerCandidate> {
        val key = "${ref.connectionId}|${ref.itemId}"
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        if (!fresh) guard.withLock { kept[key]?.takeIf { it.revision == ServerRepository.uiState.value.revision && now - it.at in 0..180_000L } }?.let { return it.list }
        val list = ServerRepository.call(ref.connectionId) { provider, session -> provider.candidates(session, ref.itemId) }
        guard.withLock {
            kept[key] = Kept(now, ServerRepository.uiState.value.revision, list)
            while (kept.size > 24) kept.remove(kept.keys.first())
        }
        return list
    }

    /** What a server had of a title the last time it answered. A tired server must not make a film disappear. */
    private class Good(val at: Long, val list: List<StreamItem>)
    private val good = LinkedHashMap<String, Good>()

    private suspend fun steady(key: String, load: suspend (again: Boolean) -> List<StreamItem>): List<StreamItem> {
        var problem: Throwable? = null
        for (turn in 0..1) {
            if (turn > 0) kotlinx.coroutines.delay(700)
            try {
                val list = kotlinx.coroutines.withTimeoutOrNull(25_000L) { load(turn > 0) } ?: throw ServerException(ServerFailure.INCOMPLETE)
                if (list.isNotEmpty()) guard.withLock { good.remove(key); good[key] = Good(kotlin.time.Clock.System.now().toEpochMilliseconds(), list); while (good.size > 40) good.remove(good.keys.first()) }
                return list.ifEmpty { last(key, 30 * 60_000L) ?: list }
            } catch (error: Exception) {
                // Only the caller's own end is an end; a sync in between is not.
                currentCoroutineContext().ensureActive()
                problem = error
                if (error is ServerException && error.failure in setOf(ServerFailure.AUTH_REQUIRED, ServerFailure.FORBIDDEN, ServerFailure.NOT_FOUND, ServerFailure.UNSUPPORTED)) break
            }
        }
        last(key, 6 * 60 * 60_000L)?.let { return it }
        throw if (problem is kotlinx.coroutines.CancellationException) ServerException(ServerFailure.INCOMPLETE) else problem!!
    }

    private suspend fun last(key: String, age: Long): List<StreamItem>? = guard.withLock { good[key]?.takeIf { kotlin.time.Clock.System.now().toEpochMilliseconds() - it.at < age }?.list }

    /** Looks a title up before anybody asks to play it. */
    suspend fun ahead(type: String, videoId: String) {
        if (isNativeRequest(videoId)) return
        kotlinx.coroutines.coroutineScope {
            (if (type == "movie") sources(type, videoId, season = null, episode = null) else sources(type, videoId, season = 1, episode = 1)).forEach { source -> launch { runCatching { source.load() } } }
        }
    }
}
