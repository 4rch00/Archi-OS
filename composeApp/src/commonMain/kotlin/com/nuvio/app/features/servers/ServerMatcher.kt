package com.nuvio.app.features.servers

import co.touchlab.kermit.Logger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.tmdb.TmdbMetadataService
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.tracking.parseTrackingExternalIds
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

internal data class MatchRequest(
    val kind: ServerMediaKind,
    val parentId: String,
    val ids: TrackingExternalIds,
    val season: Int? = null,
    val episode: Int? = null,
    val name: String? = null,
    val year: Int? = null,
)

internal class LibraryIndex(entries: List<ServerIndexEntry>) {
    private val idsByItem = entries.associate { it.itemId to it.ids }
    private val itemsByKey: Map<String, Set<String>> = entries
        .flatMap { entry -> entry.ids.keys().map { it to entry.itemId } }
        .groupBy({ it.first }, { it.second })
        .mapValues { it.value.toSet() }

    fun lookup(ids: TrackingExternalIds): List<String> =
        ids.keys()
            .flatMap { itemsByKey[it].orEmpty() }
            .distinct()
            .filterNot { itemId -> idsByItem[itemId]?.conflictsWith(ids) == true }
}

internal class ServerMatcher(
    private val cachedMeta: (String, String) -> MetaDetails? = MetaDetailsRepository::peek,
    private val fetchMeta: suspend (String, String) -> MetaDetails? = { type, id -> MetaDetailsRepository.fetch(type, id) },
    private val originalTitle: (Long, ServerMediaKind) -> String? = { id, kind ->
        TmdbMetadataService.cachedOriginalTitle(id.toString(), kind.contentType)
    },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val remembers: Boolean = false,
) {
    private val log = Logger.withTag("ServerMatcher")
    private val lock = SynchronizedObject()
    private val indexes = mutableMapOf<String, IndexBuild>()
    private val convertedImdb = mutableMapOf<Long, String>()
    private val lookups = linkedMapOf<LookupKey, TitleLookup>()
    private val titleNames = linkedMapOf<String, TitleName>()

    fun request(type: String, videoId: String, season: Int?, episode: Int?): MatchRequest? {
        if (ServerItemRef.isServerId(videoId)) return null
        val kind = ServerMediaKind.fromContentType(type) ?: return null
        val parts = videoId.split(':')
        val parentSize = if (videoId.startsWith("tt")) 1 else 2
        val parentId = parts.take(parentSize).joinToString(":")
        val meta = cachedMeta(type, parentId)
        val metaImdb = meta?.imdbId?.takeIf { it.startsWith("tt") }
        val ids = parseTrackingExternalIds(parentId).mergeMissing(TrackingExternalIds(imdb = metaImdb))
        if (ids.catalogIds().isEmpty()) return null
        val nameKey = "${kind.contentType}:$parentId"
        val title = synchronized(lock) {
            (meta?.titleName() ?: titleNames.remove(nameKey))?.also {
                titleNames.putBounded(nameKey, it, TITLE_NAME_CACHE_SIZE)
            }
        }
        val request = MatchRequest(kind, parentId, ids, name = title?.name, year = title?.year)
        if (kind == ServerMediaKind.MOVIE) return request
        val position = parts.drop(parentSize).map { it.toIntOrNull() }.takeIf { it.size == 2 }
        val requestedSeason = season ?: position?.get(0) ?: return null
        val requestedEpisode = episode ?: position?.get(1) ?: return null
        return request.copy(season = requestedSeason, episode = requestedEpisode)
    }

    fun supports(connection: ServerConnection, kind: ServerMediaKind): Boolean =
        connection.selectedLibraries(kind).isNotEmpty() &&
            ServerRepository.provider(connection)?.supports(ServerCapability.EXTERNAL_ID_LOOKUP) == true

    suspend fun match(connection: ServerConnection, request: MatchRequest, forceRefresh: Boolean): List<ServerItemRef> {
        val itemIds = titleItemIds(connection, request, forceRefresh)
        if (request.kind == ServerMediaKind.MOVIE) return itemIds.map { ServerItemRef(connection.id, it) }
        val season = request.season ?: return emptyList()
        val episode = request.episode ?: return emptyList()
        val catalogDate = cachedMeta(request.kind.contentType, request.parentId)
            ?.videos
            ?.firstOrNull { it.season == season && it.episode == episode }
            ?.released
        return itemIds.mapNotNull { seriesId ->
            val match = ServerRepository.call(connection.id) { provider, session ->
                provider.findEpisode(session, seriesId, season, episode)
            } ?: return@mapNotNull null
            match.takeIf { datesCompatible(catalogDate, it.premiereDate) }?.let { ServerItemRef(connection.id, it.itemId) }
        }
    }

    /** A title keeps its number on a server for months: found once, the next time needs no search at all. */
    private suspend fun titleItemIds(connection: ServerConnection, request: MatchRequest, forceRefresh: Boolean): List<String> {
        val memory = ServerMemory.takeIf { remembers }
        val key = "${connection.id}|${request.kind.contentType}|${request.parentId}|${connection.selectedLibraries(request.kind).joinToString(",") { it.id }.hashCode()}"
        if (!forceRefresh) memory?.find(key)?.let { (at, ids) ->
            // Looked at again beside it now and then: another copy may have arrived, or it moved.
            if (nowMs() - at > MEMORY_NEWS_MS) scope.launch { runCatching { findItemIds(connection, request, forceRefresh = true) }.onSuccess { memory.keep(key, nowMs(), it) } }
            return ids
        }
        return findItemIds(connection, request, forceRefresh).also { memory?.keep(key, nowMs(), it) }
    }

    private suspend fun findItemIds(connection: ServerConnection, request: MatchRequest, forceRefresh: Boolean): List<String> {
        // Name and IMDb id are there: ask at once, without waiting for TMDB's number.
        if (request.name != null && request.ids.imdb != null && request.ids.tmdb == null) {
            val quick = lookupItemIds(connection, request.kind, ServerTitleQuery(request.ids, request.name, request.year), connection.selectedLibraries(request.kind), forceRefresh)
            if (!quick.isNullOrEmpty()) return quick
        }
        val ids = withConvertedIds(request)
        val libraries = connection.selectedLibraries(request.kind)
        val original = ids.tmdb?.let { originalTitle(it, request.kind) }?.takeIf { it.isNotBlank() }
        val query = ServerTitleQuery(ids, request.name, request.year, original)
        val first = lookupItemIds(connection, request.kind, query, libraries, forceRefresh)
        if (!first.isNullOrEmpty()) return first
        // Not under this name and number: with all its names, in every language, and all its numbers.
        passOf(request, ids)?.let { pass ->
            val whole = ServerTitleQuery(
                ids.copy(imdb = ids.imdb ?: pass.imdb, tmdb = ids.tmdb ?: pass.tmdb, tvdb = ids.tvdb ?: pass.tvdb?.toString()),
                request.name ?: pass.names.firstOrNull(), request.year ?: pass.year, original, pass.names,
            )
            val found = lookupItemIds(connection, request.kind, whole, libraries, forceRefresh)
            if (!found.isNullOrEmpty()) return found
        }
        if (first != null) return first
        if (request.name == null) {
            fetchTitleName(request)?.let { title ->
                val named = query.copy(name = title.name, year = title.year)
                lookupItemIds(connection, request.kind, named, libraries, forceRefresh)?.let { return it }
            }
        }
        val found = libraries.flatMap { index(connection, it, forceRefresh).lookup(ids) }.distinct()
        if (found.isNotEmpty() || forceRefresh) return found
        // It may have arrived since the list was made.
        return libraries
            .filter { library -> nowMs() - indexedAt(connection, library) > INDEX_NEWS_MS }
            .flatMap { library -> index(connection, library, forceRefresh = true).lookup(ids) }
            .distinct()
    }

    private fun indexedAt(connection: ServerConnection, library: ServerLibrary): Long =
        synchronized(lock) { indexes["${connection.id}:${library.id}"]?.startedAtMs } ?: Long.MAX_VALUE

    private suspend fun lookupItemIds(
        connection: ServerConnection,
        kind: ServerMediaKind,
        query: ServerTitleQuery,
        libraries: List<ServerLibrary>,
        forceRefresh: Boolean,
    ): List<String>? {
        val key = LookupKey(connection.id, kind, query)
        val revision = ServerRepository.uiState.value.revision
        val now = nowMs()
        val lookup = synchronized(lock) {
            lookups.remove(key)?.takeIf {
                !forceRefresh && !it.failed && it.revision == revision && now - it.startedAtMs < (if (it.empty) EMPTY_TTL_MS else LOOKUP_TTL_MS)
            }?.also { lookups[key] = it }
                ?: TitleLookup(revision, now).also { lookup ->
                    lookups.putBounded(key, lookup, LOOKUP_CACHE_SIZE)
                    scope.launch {
                        try {
                            val found = findTitle(connection, query, libraries)
                            lookup.empty = found?.isEmpty() == true
                            lookup.result.complete(found)
                        } catch (error: Throwable) {
                            lookup.failed = true
                            lookup.result.completeExceptionally(error)
                            if (error is CancellationException) throw error
                        }
                    }
                }
        }
        var answered = false
        val itemIds = withTimeoutOrNull(LOOKUP_WAIT_MS) { lookup.result.await().also { answered = true } }
        if (!answered) throw ServerException(ServerFailure.INCOMPLETE)
        return itemIds
    }

    private suspend fun findTitle(
        connection: ServerConnection,
        query: ServerTitleQuery,
        libraries: List<ServerLibrary>,
    ): List<String>? = coroutineScope {
        val found = libraries.map { library ->
            async {
                try {
                    Result.success(ServerRepository.call(connection.id) { provider, session -> provider.lookupTitle(session, library, query) })
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        }.awaitAll()
        // One library that does not answer must not hide what another one has.
        val matches = found.flatMap { verifiedTitleMatches(it.getOrNull().orEmpty(), query) }.distinct()
        if (matches.isNotEmpty()) return@coroutineScope matches
        found.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        if (found.any { it.getOrNull() == null }) null else matches
    }

    private suspend fun fetchTitleName(request: MatchRequest): TitleName? {
        val title = withTimeoutOrNull(META_WAIT_MS) {
            try {
                fetchMeta(request.kind.contentType, request.parentId)?.titleName()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                null
            }
        } ?: return null
        synchronized(lock) { titleNames.putBounded("${request.kind.contentType}:${request.parentId}", title, TITLE_NAME_CACHE_SIZE) }
        return title
    }

    fun clear() {
        synchronized(lock) {
            indexes.clear()
            lookups.clear()
            titleNames.clear()
            convertedImdb.clear()
        }
        scope.coroutineContext.cancelChildren()
    }

    private suspend fun index(connection: ServerConnection, library: ServerLibrary, forceRefresh: Boolean): LibraryIndex {
        val build = build(connection, library, forceRefresh)
        return withTimeoutOrNull(INDEX_WAIT_MS) { build.result.await() } ?: run {
            log.w { "${connection.providerId} library ${library.name} was not indexed within ${INDEX_WAIT_MS}ms" }
            throw ServerException(ServerFailure.INCOMPLETE)
        }
    }

    private fun build(connection: ServerConnection, library: ServerLibrary, forceRefresh: Boolean): IndexBuild {
        val key = "${connection.id}:${library.id}"
        val revision = ServerRepository.uiState.value.revision
        val now = nowMs()
        val build = synchronized(lock) {
            indexes[key]?.takeIf { existing ->
                !forceRefresh && !existing.failed && existing.revision == revision && now - existing.startedAtMs < INDEX_TTL_MS
            }?.let { return it }
            IndexBuild(revision, now).also { indexes[key] = it }
        }
        scope.launch {
            try {
                val entries = fetchEntries(connection, library)
                log.i { "Indexed ${entries.size} items in ${connection.providerId} library ${library.name} in ${nowMs() - now}ms" }
                build.result.complete(LibraryIndex(entries))
            } catch (error: Throwable) {
                build.failed = true
                build.result.completeExceptionally(error)
                if (error is CancellationException) throw error
                log.w(error) { "Indexing ${connection.providerId} library ${library.name} failed" }
            }
        }
        return build
    }

    private suspend fun fetchEntries(connection: ServerConnection, library: ServerLibrary): List<ServerIndexEntry> {
        val entries = mutableListOf<ServerIndexEntry>()
        while (true) {
            val page = ServerRepository.call(connection.id) { provider, session ->
                provider.externalIdIndex(session, library, entries.size, INDEX_PAGE_SIZE)
            }
            entries += page.items
            val total = page.totalCount
            if (page.items.size < INDEX_PAGE_SIZE || (total != null && entries.size >= total)) return entries
        }
    }

    private suspend fun passOf(request: MatchRequest, ids: TrackingExternalIds): TitlePass? {
        if (!remembers) return null
        return Titles.find(request.kind != ServerMediaKind.MOVIE, ids.imdb, ids.tmdb, request.name, request.year)
    }

    private suspend fun withConvertedIds(request: MatchRequest): TrackingExternalIds {
        val ids = withConvertedImdb(request)
        if (ids.tmdb != null) return ids
        val imdb = ids.imdb ?: return ids
        val tmdb = withTimeoutOrNull(CONVERSION_TIMEOUT_MS) {
            runCatching { TmdbService.ensureTmdbId(imdb, request.kind.contentType) }.getOrNull()
        }?.toLongOrNull() ?: openTmdb(imdb, request.kind) ?: passOf(request, ids)?.tmdb ?: return ids
        return ids.copy(tmdb = tmdb)
    }

    private val openNumbers = mutableMapOf<String, Long>()

    /**
     * One catalogue names a series by its IMDb number, another one by TMDB's, and the server often knows only one
     * of them. Without a TMDB key the open title list says which belong together. 0: it does not know it either.
     */
    private suspend fun openTmdb(imdb: String, of: ServerMediaKind): Long? {
        if (!remembers) return null
        synchronized(lock) { openNumbers[imdb] }?.let { return it.takeIf { n -> n > 0 } }
        val kind = if (of == ServerMediaKind.MOVIE) "movie" else "series"
        val text = withTimeoutOrNull(CONVERSION_TIMEOUT_MS) {
            try {
                com.nuvio.app.features.addons.httpGetText("$TITLE_NUMBERS$kind/$imdb.json")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
        } ?: return null
        val found = Regex("\"moviedb_id\"\\s*:\\s*\"?(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        synchronized(lock) { openNumbers[imdb] = found }
        return found.takeIf { it > 0 }
    }

    /** The add-on that listed the title mostly knows its IMDb number as well. */
    private suspend fun imdbOfAddon(request: MatchRequest): String? {
        if (!remembers) return null
        return withTimeoutOrNull(CONVERSION_TIMEOUT_MS) {
            try {
                fetchMeta(request.kind.contentType, request.parentId)?.imdbId
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
        }?.takeIf { it.startsWith("tt") }
    }

    private suspend fun withConvertedImdb(request: MatchRequest): TrackingExternalIds {
        val ids = request.ids
        val tmdb = ids.tmdb
        if (ids.imdb != null || tmdb == null) return ids
        synchronized(lock) { convertedImdb[tmdb] }?.let { return ids.copy(imdb = it) }
        val imdb = withTimeoutOrNull(CONVERSION_TIMEOUT_MS) {
            runCatching { TmdbService.tmdbToImdb(tmdb.toInt(), request.kind.contentType) }.getOrNull()
        }?.takeIf { it.startsWith("tt") } ?: passOf(request, ids)?.imdb ?: imdbOfAddon(request) ?: return ids
        synchronized(lock) { convertedImdb[tmdb] = imdb }
        return ids.copy(imdb = imdb)
    }

    private class IndexBuild(val revision: Int, val startedAtMs: Long) {
        val result = CompletableDeferred<LibraryIndex>()
        @Volatile
        var failed = false
    }

    private data class TitleName(val name: String, val year: Int?)

    private fun MetaDetails.titleName(): TitleName? = name.takeIf { it.isNotBlank() }?.let {
        TitleName(it, releaseInfo?.let { release -> YEAR.find(release)?.value?.toIntOrNull() })
    }

    private data class LookupKey(val connectionId: String, val kind: ServerMediaKind, val query: ServerTitleQuery)

    private class TitleLookup(val revision: Int, val startedAtMs: Long) {
        val result = CompletableDeferred<List<String>?>()
        @Volatile
        var failed = false

        @Volatile
        var empty = false
    }

    private fun <K, V> MutableMap<K, V>.putBounded(key: K, value: V, limit: Int) {
        remove(key)
        put(key, value)
        if (size > limit) remove(keys.first())
    }

    companion object {
        val shared = ServerMatcher(remembers = true)
        private val YEAR = Regex("""\b\d{4}\b""")
        private const val INDEX_PAGE_SIZE = 500
        private const val INDEX_TTL_MS = 120 * 60_000L
        private const val INDEX_NEWS_MS = 2 * 60_000L
        private const val INDEX_WAIT_MS = 30_000L
        private const val LOOKUP_TTL_MS = 60 * 60_000L
        /** What was only just requested can arrive any minute. */
        private const val EMPTY_TTL_MS = 20_000L
        private const val TITLE_NUMBERS = "https://v3-cinemeta.strem.io/meta/"
        private const val LOOKUP_WAIT_MS = 22_000L
        private const val MEMORY_NEWS_MS = 12 * 60 * 60_000L
        private const val LOOKUP_CACHE_SIZE = 300
        private const val META_WAIT_MS = 3_000L
        private const val TITLE_NAME_CACHE_SIZE = 200
        private const val CONVERSION_TIMEOUT_MS = 5_000L
    }
}

internal fun datesCompatible(catalogDate: String?, serverDate: String?): Boolean {
    val catalogDay = catalogDate?.epochDay() ?: return true
    val serverDay = serverDate?.epochDay() ?: return true
    return abs(catalogDay - serverDay) <= MAX_AIR_DATE_DRIFT_DAYS
}

private fun String.epochDay(): Long? =
    runCatching { Instant.parse("${take(10)}T00:00:00Z").toEpochMilliseconds() / 86_400_000L }.getOrNull()

internal fun TrackingExternalIds.catalogIds(): List<String> = listOfNotNull(
    imdb,
    tmdb?.let { "tmdb:$it" },
    tvdb?.let { "tvdb:$it" },
    kitsu?.let { "kitsu:$it" },
    mal?.let { "mal:$it" },
    anilist?.let { "anilist:$it" },
    anidb?.let { "anidb:$it" },
    trakt?.let { "trakt:$it" },
    simkl?.let { "simkl:$it" },
)

private fun TrackingExternalIds.keys(): List<String> = catalogIds().map { it.lowercase() }

internal fun TrackingExternalIds.conflictsWith(other: TrackingExternalIds): Boolean {
    val mine = catalogIds().associateBy { it.lowercase().substringBefore(':', "imdb") }
    return other.catalogIds().any { id ->
        val existing = mine[id.lowercase().substringBefore(':', "imdb")]
        existing != null && !existing.equals(id, ignoreCase = true)
    }
}

private const val MAX_AIR_DATE_DRIFT_DAYS = 2L
