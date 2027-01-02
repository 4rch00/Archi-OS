package com.nuvio.app.features.servers.mediabrowser

import com.nuvio.app.features.servers.ServerSignInTicket
import com.nuvio.app.features.servers.bare
import com.nuvio.app.features.servers.ServerCandidate
import com.nuvio.app.features.servers.ServerCapability
import com.nuvio.app.features.servers.ServerEpisode
import com.nuvio.app.features.servers.ServerException
import com.nuvio.app.features.servers.ServerFailure
import com.nuvio.app.features.servers.ServerIndexEntry
import com.nuvio.app.features.servers.ServerItemDetails
import com.nuvio.app.features.servers.ServerLibrary
import com.nuvio.app.features.servers.ServerMediaKind
import com.nuvio.app.features.servers.ServerPage
import com.nuvio.app.features.servers.ServerPlayMethod
import com.nuvio.app.features.servers.ServerPlaybackEvent
import com.nuvio.app.features.servers.ServerPlaybackEventType
import com.nuvio.app.features.servers.ServerPlaybackRequest
import com.nuvio.app.features.servers.ServerPlaybackSession
import com.nuvio.app.features.servers.ServerPlayerCapabilities
import com.nuvio.app.features.servers.ServerProvider
import com.nuvio.app.features.servers.ServerSession
import com.nuvio.app.features.servers.ServerSignIn
import com.nuvio.app.features.servers.ServerTitle
import com.nuvio.app.features.servers.ServerTitleQuery
import com.nuvio.app.features.servers.verifiedTitleMatches
import com.nuvio.app.features.servers.ServerTrack
import com.nuvio.app.features.streams.StreamSubtitle
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.decodeURLQueryComponent
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.DeserializationStrategy

internal data class Endpoint(
    val path: String,
    val query: Map<String, String> = emptyMap(),
)

internal abstract class MediaBrowserProvider(
    private val authorizationHeader: String,
    private val apiPath: String,
    http: HttpClient,
) : ServerProvider {
    override val capabilities: Set<ServerCapability> = ServerCapability.entries.toSet()

    private val client = MediaBrowserClient(authorizationHeader, http)
    private val lock = SynchronizedObject()
    private val aioStreamsServers = mutableMapOf<String, Boolean>()
    private val libraryGenres = mutableMapOf<String, String>()

    /**
     * Query-parameter spelling used for the access token in stream URLs. Emby reads `api_key`;
     * Jellyfin reads `ApiKey` unconditionally (its lowercase `api_key` fallback is gated behind
     * EnableLegacyAuthorization, which Jellyfin 12 disables by default).
     */
    protected open val tokenQueryParameter: String = API_KEY

    protected abstract fun viewsEndpoint(userId: String): Endpoint

    protected abstract fun itemsEndpoint(userId: String): Endpoint

    protected abstract fun itemEndpoint(userId: String, itemId: String): Endpoint

    protected abstract fun resumeEndpoint(userId: String): Endpoint

    protected abstract fun playedEndpoint(userId: String, itemId: String): Endpoint

    internal open fun isSupported(info: PublicInfo): Boolean = isSupportedVersion(info.version)

    override suspend fun signIn(address: String, username: String, password: String): ServerSignIn {
        val normalized = normalizeServerAddress(address, apiPath) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val (baseUrl, info) = publicInfo(normalized)
        if (!isSupported(info)) throw ServerException(ServerFailure.UNSUPPORTED)
        val device = client.newName()
        val response = client.execute(
            method = HttpMethod.Post,
            baseUrl = baseUrl + apiPath,
            path = "/Users/AuthenticateByName",
            token = null,
            body = client.json.encodeToString(AuthRequest.serializer(), AuthRequest(username, password)),
            device = device,
        )
        return signedIn(client.json.decodeFromString(AuthResult.serializer(), response.body), baseUrl, info, username, device)
    }

    private fun signedIn(result: AuthResult, baseUrl: String, info: PublicInfo, username: String, device: String): ServerSignIn {
        val user = result.user ?: throw ServerException(ServerFailure.AUTH_REQUIRED)
        val token = result.accessToken?.takeIf { it.isNotBlank() } ?: throw ServerException(ServerFailure.AUTH_REQUIRED)
        val serverId = result.serverId ?: info.id ?: throw ServerException(ServerFailure.FAILED)
        client.keepName(baseUrl, device, token)
        return ServerSignIn(
            address = baseUrl,
            serverName = info.serverName?.takeIf { it.isNotBlank() } ?: Url(baseUrl).host,
            serverId = serverId,
            userId = user.id,
            userName = user.name ?: username,
            token = token,
        )
    }

    override suspend fun signInCode(address: String): ServerSignInTicket? {
        val normalized = normalizeServerAddress(address, apiPath) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val (baseUrl, info) = publicInfo(normalized)
        if (!isSupported(info)) throw ServerException(ServerFailure.UNSUPPORTED)
        val device = client.newName()
        val answer = try {
            client.execute(HttpMethod.Post, baseUrl + apiPath, "/QuickConnect/Initiate", token = null, device = device)
        } catch (error: ServerException) {
            // Switched off by whoever runs the server.
            if (error.failure in setOf(ServerFailure.AUTH_REQUIRED, ServerFailure.FORBIDDEN, ServerFailure.NOT_FOUND, ServerFailure.FAILED)) return null
            throw error
        }
        val ticket = client.json.decodeFromString(QuickConnectState.serializer(), answer.body)
        return ServerSignInTicket(ticket.code ?: return null, ticket.secret ?: return null, baseUrl, device)
    }

    override suspend fun signInWithCode(ticket: ServerSignInTicket): ServerSignIn? {
        val state = client.execute(HttpMethod.Get, ticket.address + apiPath, "/QuickConnect/Connect", token = null, query = mapOf("secret" to ticket.secret), device = ticket.device)
        if (!client.json.decodeFromString(QuickConnectState.serializer(), state.body).authenticated) return null
        val answer = client.execute(
            HttpMethod.Post,
            ticket.address + apiPath,
            "/Users/AuthenticateWithQuickConnect",
            token = null,
            body = client.json.encodeToString(QuickConnectRequest.serializer(), QuickConnectRequest(ticket.secret)),
            device = ticket.device,
        )
        val (baseUrl, info) = publicInfo(ticket.address)
        return signedIn(client.json.decodeFromString(AuthResult.serializer(), answer.body), baseUrl, info, "", ticket.device)
    }

    override suspend fun approveCode(session: ServerSession, code: String): Boolean =
        client.execute(HttpMethod.Post, session.apiRoot, "/QuickConnect/Authorize", session.token, query = mapOf("code" to code)).body.trim() == "true"

    private suspend fun publicInfo(baseUrl: String): Pair<String, PublicInfo> {
        val path = "/System/Info/Public"
        val response = client.execute(HttpMethod.Get, baseUrl + apiPath, path, token = null, allowRedirect = true)
        if (response.status in 300..399) {
            val redirected = response.location
                ?.substringBefore(apiPath + path)
                ?.let { normalizeServerAddress(it, apiPath) }
                ?.takeIf { it != baseUrl }
                ?: throw ServerException(ServerFailure.FAILED)
            val retried = client.execute(HttpMethod.Get, redirected + apiPath, path, token = null)
            return redirected to client.json.decodeFromString(PublicInfo.serializer(), retried.body)
        }
        return baseUrl to client.json.decodeFromString(PublicInfo.serializer(), response.body)
    }

    override suspend fun knows(session: ServerSession): Boolean = try {
        client.execute(HttpMethod.Get, session.apiRoot, "/Users/${pathSegment(session.userId)}", session.token)
        true
    } catch (error: ServerException) {
        if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
        false
    }

    override suspend fun signOut(session: ServerSession) {
        client.execute(HttpMethod.Post, session.apiRoot, "/Sessions/Logout", session.token)
    }

    override suspend fun libraries(session: ServerSession): List<ServerLibrary> =
        get(session, viewsEndpoint(session.userId), ItemsResult.serializer())
            .items
            .mapNotNull { view ->
                val kind = libraryKind(view.collectionType, view.type) ?: return@mapNotNull null
                ServerLibrary(id = view.id, name = view.name.orEmpty(), kind = kind)
            }

    override suspend fun libraryPage(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int,
    ): ServerPage<ServerTitle> {
        val key = "${session.connection.id}:${library.id}"
        val known = synchronized(lock) { libraryGenres[key] }
        var result = libraryItems(session, library, start, limit, known)
        if (result.items.isEmpty() && start == 0 && known == null && library.kind != ServerMediaKind.COLLECTION) {
            val genre = firstGenre(session, library).orEmpty()
            synchronized(lock) { libraryGenres[key] = genre }
            if (genre.isNotEmpty()) result = libraryItems(session, library, start, limit, genre)
        }
        val mapper = mapper(session)
        return ServerPage(result.items.mapNotNull(mapper::title), result.totalRecordCount)
    }

    private suspend fun libraryItems(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int,
        genreId: String?,
    ): ItemsResult = get(
        session,
        itemsEndpoint(session.userId),
        ItemsResult.serializer(),
        itemQuery(library) + mapOf(
            "genreIds" to genreId?.takeIf { it.isNotEmpty() },
            "sortBy" to if (library.kind == ServerMediaKind.COLLECTION) "SortName" else "DateCreated,SortName",
            "sortOrder" to if (library.kind == ServerMediaKind.COLLECTION) "Ascending" else "Descending",
            "startIndex" to start.toString(),
            "limit" to limit.toString(),
            "enableTotalRecordCount" to "true",
        ),
    )

    private suspend fun firstGenre(session: ServerSession, library: ServerLibrary): String? =
        get(
            session,
            Endpoint("/Genres"),
            ItemsResult.serializer(),
            mapOf("parentId" to library.id, "userId" to session.userId, "limit" to "1"),
        ).items.firstOrNull()?.id

    override suspend fun collectionPage(
        session: ServerSession,
        collectionId: String,
        start: Int,
        limit: Int,
    ): ServerPage<ServerTitle> {
        val result = get(
            session,
            itemsEndpoint(session.userId),
            ItemsResult.serializer(),
            mapOf(
                "parentId" to collectionId,
                "fields" to LIST_FIELDS,
                "imageTypeLimit" to "1",
                "enableImageTypes" to "Primary,Backdrop,Logo",
                "startIndex" to start.toString(),
                "limit" to limit.toString(),
                "enableTotalRecordCount" to "true",
            ),
        )
        return ServerPage(result.items.mapNotNull(mapper(session)::title), result.totalRecordCount)
    }

    override suspend fun search(
        session: ServerSession,
        kind: ServerMediaKind,
        libraries: List<ServerLibrary>,
        query: String,
        limit: Int,
    ): List<ServerTitle> {
        val scopes = if (isAioStreams(session)) listOf(null) else libraries
        val items = coroutineScope {
            scopes.map { library ->
                async {
                    get(
                        session,
                        itemsEndpoint(session.userId),
                        ItemsResult.serializer(),
                        mapOf(
                            "parentId" to library?.id,
                            "recursive" to "true",
                            "includeItemTypes" to kind.itemType(),
                            "searchTerm" to query,
                            "limit" to limit.toString(),
                            "fields" to LIST_FIELDS,
                            "imageTypeLimit" to "1",
                            "enableImageTypes" to "Primary,Backdrop,Logo",
                        ),
                    ).items
                }
            }.awaitAll().flatten()
        }
        return items.mapNotNull(mapper(session)::title).distinctBy { it.preview.id }.take(limit)
    }

    private suspend fun isAioStreams(session: ServerSession): Boolean {
        synchronized(lock) { aioStreamsServers[session.apiRoot] }?.let { return it }
        val detected = try {
            publicInfo(session.connection.address).second.aioStreams != null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return false
        }
        synchronized(lock) { aioStreamsServers[session.apiRoot] = detected }
        return detected
    }

    override suspend fun resumeItems(session: ServerSession, limit: Int): List<ServerTitle> {
        val result = get(
            session,
            resumeEndpoint(session.userId),
            ItemsResult.serializer(),
            mapOf(
                "limit" to limit.toString(),
                "mediaTypes" to "Video",
                "fields" to LIST_FIELDS,
                "imageTypeLimit" to "1",
                "enableImageTypes" to "Primary,Backdrop,Logo,Thumb",
            ),
        )
        val libraries = session.connection.selectedLibraries
        return result.items
            .mapNotNull(mapper(session)::resumeTitle)
            .filter { title ->
                val kind = ServerMediaKind.fromContentType(title.preview.type)
                kind != null && libraries.any { it.holds(kind) }
            }
            .distinctBy { it.preview.id }
    }

    override suspend fun details(session: ServerSession, itemId: String): ServerItemDetails {
        val item = item(session, itemId, DETAIL_FIELDS)
        val episodes = if (item.mediaKind() == ServerMediaKind.SERIES) {
            get(
                session,
                Endpoint("/Shows/${pathSegment(itemId)}/Episodes"),
                ItemsResult.serializer(),
                mapOf(
                    "userId" to session.userId,
                    "fields" to "Overview,ProviderIds",
                    "enableUserData" to "true",
                ),
            ).items
        } else {
            emptyList()
        }
        val mapper = mapper(session)
        return ServerItemDetails(
            meta = mapper.details(item, episodes),
            externalIds = item.externalIds(),
            userStates = (if (episodes.isEmpty()) listOf(item) else episodes).mapNotNull(mapper::userState),
        )
    }

    override suspend fun candidates(session: ServerSession, itemId: String): List<ServerCandidate> =
        mapper(session).candidates(item(session, itemId, "MediaSources"))

    override suspend fun setPlayed(session: ServerSession, itemId: String, played: Boolean) {
        val endpoint = playedEndpoint(session.userId, itemId)
        client.execute(
            method = if (played) HttpMethod.Post else HttpMethod.Delete,
            baseUrl = session.apiRoot,
            path = endpoint.path,
            token = session.token,
            query = endpoint.query,
        )
    }

    override suspend fun externalIdIndex(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int,
    ): ServerPage<ServerIndexEntry> {
        val result = get(
            session,
            itemsEndpoint(session.userId),
            ItemsResult.serializer(),
            mapOf(
                "parentId" to library.id,
                "recursive" to "true",
                "includeItemTypes" to library.kind.itemType(),
                "fields" to "ProviderIds",
                "enableImages" to "false",
                "enableUserData" to "false",
                "startIndex" to start.toString(),
                "limit" to limit.toString(),
                "enableTotalRecordCount" to "true",
            ),
        )
        return ServerPage(
            items = result.items.map { ServerIndexEntry(itemId = it.id, ids = it.externalIds()) },
            totalCount = result.totalRecordCount,
        )
    }

    protected abstract fun titleLookupQuery(query: ServerTitleQuery): Map<String, String>?

    protected open fun titleRetryQuery(query: ServerTitleQuery): Map<String, String>? = null

    /** The server cannot be asked for ids, only for a name. */
    protected open val asksByName: Boolean = false

    override suspend fun lookupTitle(
        session: ServerSession,
        library: ServerLibrary,
        query: ServerTitleQuery
    ): List<ServerIndexEntry>? {
        val filter = titleLookupQuery(query) ?: return null
        val found = titleEntries(session, library, filter)
        if (verifiedTitleMatches(found, query).isNotEmpty()) return found
        val retried = titleRetryQuery(query)?.let { found + titleEntries(session, library, it) } ?: found
        // Then under each of its other names.
        val tried = listOfNotNull(query.name, query.originalName).mapTo(HashSet()) { it.bare() }
        for (name in if (asksByName) query.names.filter { tried.add(it.bare()) }.take(4) else emptyList()) {
            val renamed = titleLookupQuery(query.copy(name = name)) ?: continue
            val under = titleEntries(session, library, renamed)
            if (verifiedTitleMatches(under, query).isNotEmpty()) return under
        }
        // The server may know the film by another name altogether: then its ids have to be compared.
        if (!asksByName || verifiedTitleMatches(retried, query).isNotEmpty()) return retried
        // A German title is unknown to a server that keeps its films in English. The year is the same in every
        // language: everything of that time is compared by its ids.
        val sameYears = query.year?.let { entriesOfYear(session, library, it) } ?: return null
        return retried + sameYears
    }

    private class YearEntries(val key: String, val entries: List<ServerIndexEntry>, val at: kotlin.time.TimeMark = kotlin.time.TimeSource.Monotonic.markNow())

    /** The last few answers, for several titles of one year. Replaced as a whole, so nobody sees half of it. */
    private var years: List<YearEntries> = emptyList()

    /** All titles of [year] and the ones beside it; null when they are too many to be sure of having all. */
    private suspend fun entriesOfYear(session: ServerSession, library: ServerLibrary, year: Int): List<ServerIndexEntry>? {
        val key = "${session.connection.id}|${library.id}|$year"
        years.firstOrNull { it.key == key && it.at.elapsedNow().inWholeSeconds < 90 }?.let { return it.entries }
        val found = titleEntries(session, library, mapOf("years" to "${year - 1},$year,${year + 1}", "limit" to YEAR_LIMIT.toString()))
        if (found.size >= YEAR_LIMIT) return null
        years = (listOf(YearEntries(key, found)) + years.filter { it.key != key }).take(4)
        return found
    }

    private suspend fun titleEntries(
        session: ServerSession,
        library: ServerLibrary,
        filter: Map<String, String>
    ): List<ServerIndexEntry> {
        val result = get(
            session,
            itemsEndpoint(session.userId),
            ItemsResult.serializer(),
            mapOf(
                "parentId" to library.id,
                "recursive" to "true",
                "includeItemTypes" to library.kind.itemType(),
                "fields" to "ProviderIds,ProductionYear",
                "enableImages" to "false",
                "enableUserData" to "false",
                "limit" to TITLE_LOOKUP_LIMIT.toString()
            ) + filter
        )
        return result.items.map { ServerIndexEntry(itemId = it.id, ids = it.externalIds(), year = it.productionYear, name = it.name) }
    }

    override suspend fun findEpisode(
        session: ServerSession,
        seriesItemId: String,
        season: Int,
        episode: Int,
    ): ServerEpisode? {
        val matches = get(
            session,
            Endpoint("/Shows/${pathSegment(seriesItemId)}/Episodes"),
            ItemsResult.serializer(),
            mapOf(
                "userId" to session.userId,
                "season" to season.toString(),
                "fields" to "PremiereDate",
                "enableImages" to "false",
                "enableUserData" to "false",
            ),
        ).items.filter { item ->
            item.parentIndexNumber == season &&
                item.indexNumber == episode &&
                (item.indexNumberEnd == null || item.indexNumberEnd == episode) &&
                !item.isMissing
        }
        return matches.singleOrNull()?.let { ServerEpisode(itemId = it.id, premiereDate = it.premiereDate) }
    }

    override suspend fun preparePlayback(
        session: ServerSession,
        request: ServerPlaybackRequest,
    ): ServerPlaybackSession {
        val itemId = request.target.item.itemId
        val body = PlaybackInfoRequest(
            userId = session.userId,
            mediaSourceId = request.target.mediaSourceId,
            audioStreamIndex = request.audioStreamIndex,
            subtitleStreamIndex = request.subtitleStreamIndex,
            maxStreamingBitrate = MAX_STREAMING_BITRATE,
            enableDirectPlay = request.capabilities.allowDirectPlay,
            deviceProfile = deviceProfile(request.capabilities),
        )
        val response = client.execute(
            method = HttpMethod.Post,
            baseUrl = session.apiRoot,
            path = "/Items/${pathSegment(itemId)}/PlaybackInfo",
            token = session.token,
            query = mapOf(
                "userId" to session.userId,
                "mediaSourceId" to body.mediaSourceId,
                "audioStreamIndex" to body.audioStreamIndex?.toString(),
                "subtitleStreamIndex" to body.subtitleStreamIndex?.toString(),
                "maxStreamingBitrate" to body.maxStreamingBitrate.toString(),
                "enableDirectPlay" to body.enableDirectPlay.toString(),
            ),
            body = client.json.encodeToString(PlaybackInfoRequest.serializer(), body),
        )
        val info = client.json.decodeFromString(PlaybackInfoResult.serializer(), response.body)
        return playbackSession(session, request, info, client.deviceId(session.apiRoot, session.token))
    }

    internal fun playbackSession(
        session: ServerSession,
        request: ServerPlaybackRequest,
        info: PlaybackInfoResult,
        deviceId: String,
    ): ServerPlaybackSession {
        val itemId = request.target.item.itemId
        when (info.errorCode) {
            null -> Unit
            "NotAllowed" -> throw ServerException(ServerFailure.FORBIDDEN)
            "RateLimitExceeded" -> throw ServerException(ServerFailure.BUSY)
            else -> throw ServerException(ServerFailure.UNSUPPORTED, info.errorCode)
        }
        val source = info.mediaSources.firstOrNull { it.id == request.target.mediaSourceId }
            ?: info.mediaSources.firstOrNull { !it.isPlaceholder }
            ?: throw ServerException(ServerFailure.NOT_FOUND)
        val (url, method) = when {
            source.supportsDirectPlay && request.capabilities.allowDirectPlay -> buildUrl(
                session.apiRoot,
                "/Videos/${pathSegment(itemId)}/stream",
                mapOf(
                    "static" to "true",
                    "mediaSourceId" to source.id,
                    "playSessionId" to info.playSessionId,
                    "deviceId" to deviceId,
                    "tag" to source.eTag,
                    tokenQueryParameter to session.token,
                ),
            ) to ServerPlayMethod.DIRECT_PLAY

            source.transcodingUrl != null -> withApiKey(session.resolve(source.transcodingUrl), session.token) to
                if (source.supportsDirectStream) ServerPlayMethod.DIRECT_STREAM else ServerPlayMethod.TRANSCODE

            else -> throw ServerException(ServerFailure.UNSUPPORTED)
        }
        val subtitles = source.mediaStreams
            .filter { it.type.equals("Subtitle", ignoreCase = true) && it.deliveryMethod.equals("External", ignoreCase = true) }
            .mapNotNull { stream ->
                val deliveryUrl = stream.deliveryUrl ?: return@mapNotNull null
                StreamSubtitle(
                    url = withApiKey(session.resolve(deliveryUrl), session.token),
                    language = stream.language ?: "und",
                    name = stream.displayTitle,
                )
            }
        return ServerPlaybackSession(
            target = request.target,
            mediaSourceId = source.id,
            url = url,
            headers = emptyMap(),
            subtitles = subtitles,
            playSessionId = info.playSessionId,
            playMethod = method,
            audioTracks = audioTracks(source, url, request.audioStreamIndex),
            burnInSubtitles = burnInSubtitles(source, url),
            transcodeReasons = transcodeReasons(url),
        )
    }

    private fun audioTracks(source: MediaSource, url: String, requestedIndex: Int?): List<ServerTrack> {
        val selected = queryValue(url, "AudioStreamIndex")?.toIntOrNull() ?: requestedIndex ?: source.defaultAudioStreamIndex
        return source.mediaStreams
            .filter { it.type.equals("Audio", ignoreCase = true) }
            .mapNotNull { it.track(selected) }
    }

    private fun burnInSubtitles(source: MediaSource, url: String): List<ServerTrack> {
        val selected = queryValue(url, "SubtitleStreamIndex")?.toIntOrNull()
        return source.mediaStreams
            .filter { it.type.equals("Subtitle", ignoreCase = true) && it.deliveryMethod.equals("Encode", ignoreCase = true) }
            .mapNotNull { it.track(selected) }
    }

    private fun MediaStream.track(selected: Int?): ServerTrack? {
        val index = index ?: return null
        return ServerTrack(
            index = index,
            label = displayTitle ?: language ?: index.toString(),
            language = language,
            selected = index == selected,
        )
    }

    private fun transcodeReasons(url: String): List<String> =
        queryValue(url, "TranscodeReasons")
            ?.decodeURLQueryComponent()
            ?.split(',')
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            .orEmpty()

    override suspend fun keepOpen(session: ServerSession, playback: ServerPlaybackSession, event: ServerPlaybackEvent) {
        if (playback.playMethod == ServerPlayMethod.DIRECT_PLAY || event.type == ServerPlaybackEventType.START) return
        val done = event.type == ServerPlaybackEventType.STOP
        client.execute(
            method = if (done) HttpMethod.Delete else HttpMethod.Post,
            baseUrl = session.apiRoot,
            path = if (done) "/Videos/ActiveEncodings" else "/Sessions/Playing/Ping",
            token = session.token,
            query = mapOf("playSessionId" to playback.playSessionId, "deviceId" to client.deviceId(session.apiRoot, session.token).takeIf { done }),
        )
    }

    override suspend fun report(
        session: ServerSession,
        playback: ServerPlaybackSession,
        event: ServerPlaybackEvent,
    ) {
        val path = when (event.type) {
            ServerPlaybackEventType.START -> "/Sessions/Playing"
            ServerPlaybackEventType.STOP -> "/Sessions/Playing/Stopped"
            else -> "/Sessions/Playing/Progress"
        }
        val report = PlaybackReport(
            itemId = playback.target.item.itemId,
            mediaSourceId = playback.mediaSourceId,
            playSessionId = playback.playSessionId,
            positionTicks = event.positionMs.coerceAtLeast(0L) * TICKS_PER_MS,
            isPaused = event.isPaused,
            playMethod = playback.playMethod.wireName,
            eventName = when (event.type) {
                ServerPlaybackEventType.PAUSE -> "Pause"
                ServerPlaybackEventType.RESUME -> "Unpause"
                ServerPlaybackEventType.PROGRESS -> "TimeUpdate"
                else -> null
            },
        )
        client.execute(
            method = HttpMethod.Post,
            baseUrl = session.apiRoot,
            path = path,
            token = session.token,
            body = client.json.encodeToString(PlaybackReport.serializer(), report),
        )
    }

    internal fun isSupportedVersion(version: String?): Boolean {
        val actual = version?.split('.')?.map { it.takeWhile(Char::isDigit).toIntOrNull() } ?: return false
        if (actual.firstOrNull() == null) return false
        for ((index, minimum) in minimumVersion.split('.').map(String::toInt).withIndex()) {
            val part = actual.getOrNull(index) ?: 0
            if (part != minimum) return part > minimum
        }
        return true
    }

    private suspend fun item(session: ServerSession, itemId: String, fields: String): BaseItem =
        get(session, itemEndpoint(session.userId, itemId), BaseItem.serializer(), mapOf("fields" to fields))

    private suspend fun <T> get(
        session: ServerSession,
        endpoint: Endpoint,
        deserializer: DeserializationStrategy<T>,
        query: Map<String, String?> = emptyMap(),
    ): T = client.get(session.apiRoot, endpoint.path, deserializer, session.token, endpoint.query + query)

    /** Songs and films for the quiz. */
    internal suspend fun quizItems(session: ServerSession, query: Map<String, String?>): List<QuizItem> =
        get(session, itemsEndpoint(session.userId), QuizItems.serializer(), query).items

    /** Whether this sign-in sees a music library at all: a short list, answered at once however much is in it. */
    internal suspend fun hasMusic(session: ServerSession): Boolean =
        get(session, viewsEndpoint(session.userId), ItemsResult.serializer()).items.any { it.collectionType == "music" }

    /** An artist by name; null when nobody of that name is there. Found by the name itself, without going through the songs. */
    internal suspend fun artist(session: ServerSession, name: String): String? = try {
        get(session, Endpoint("/Artists/${pathSegment(name)}", mapOf("userId" to session.userId)), QuizItem.serializer()).id.takeIf { it.isNotBlank() }
    } catch (error: ServerException) {
        if (error.failure == ServerFailure.NOT_FOUND || error.failure == ServerFailure.FAILED) null else throw error
    }

    /** Address and sign-in of one file; the sign-in stays out of the address. */
    internal fun quizFile(session: ServerSession, path: String, query: Map<String, String?>): Pair<String, Pair<String, String>> =
        buildUrl(session.apiRoot, path, query) to (authorizationHeader to client.authorizationValue(session.token, client.deviceId(session.apiRoot, session.token)))

    private fun mapper(session: ServerSession) = MediaBrowserMapper(session.apiRoot, session.connection.id)

    private fun itemQuery(library: ServerLibrary): Map<String, String?> = mapOf(
        "parentId" to library.id,
        "recursive" to (library.kind != ServerMediaKind.COLLECTION).toString(),
        "includeItemTypes" to library.kind.itemType().takeUnless { library.kind == ServerMediaKind.COLLECTION },
        "fields" to LIST_FIELDS,
        "imageTypeLimit" to "1",
        "enableImageTypes" to "Primary,Backdrop,Logo",
    )

    private val ServerSession.userId: String
        get() = connection.remoteUserId

    private val ServerSession.apiRoot: String
        get() = connection.address + apiPath

    private fun ServerSession.resolve(serverUrl: String): String =
        if (apiPath.isNotEmpty() && serverUrl.startsWith(apiPath, ignoreCase = true)) {
            connection.address + serverUrl
        } else {
            apiRoot + serverUrl
        }

    private fun ServerMediaKind.itemType(): String = when (this) {
        ServerMediaKind.MOVIE -> "Movie"
        ServerMediaKind.SERIES -> "Series"
        ServerMediaKind.COLLECTION -> "BoxSet"
        ServerMediaKind.MIXED -> "Movie,Series"
    }

    private fun deviceProfile(capabilities: ServerPlayerCapabilities) = DeviceProfile(
        name = "Nuvio",
        maxStreamingBitrate = MAX_STREAMING_BITRATE,
        directPlayProfiles = if (capabilities.directPlayAll && capabilities.allowDirectPlay) {
            listOf(DirectPlayProfile())
        } else {
            listOf(
                DirectPlayProfile(
                    container = "mp4,m4v,mkv,webm,mov",
                    videoCodec = "h264,hevc,vp8,vp9,av1",
                    audioCodec = "aac,mp3,ac3,eac3,flac,opus,vorbis",
                ),
            )
        },
        transcodingProfiles = listOf(
            TranscodingProfile(
                container = "ts",
                videoCodec = "hevc,h264",
                audioCodec = "aac,mp3,ac3",
                protocol = "hls",
            ),
        ),
        subtitleProfiles = EMBEDDED_SUBTITLES.map { SubtitleProfile(format = it, method = "Embed") } +
            TEXT_SUBTITLES.map { SubtitleProfile(format = it, method = "External") } +
            IMAGE_SUBTITLES.map { SubtitleProfile(format = it, method = "Encode") },
    )

    private fun withApiKey(url: String, token: String): String {
        val name = tokenQueryParameter
        if (queryValue(url, name) != null) return url
        val alternate = if (name == API_KEY) "ApiKey" else API_KEY
        if (queryValue(url, alternate) != null) {
            // Server-built URLs (or older provider URLs) may carry the other spelling; rename
            // it to the one this server reads instead of appending a second token.
            return renameQueryParameter(url, alternate, name)
        }
        return url + (if ('?' in url) "&" else "?") + "$name=$token"
    }

    private fun renameQueryParameter(url: String, from: String, to: String): String {
        val queryStart = url.indexOf('?')
        if (queryStart < 0) return url
        val fragmentStart = url.indexOf('#', queryStart).let { if (it < 0) url.length else it }
        val query = url.substring(queryStart + 1, fragmentStart)
        val pattern = Regex("(?i)^" + Regex.escape(from) + "(?==)")
        var replaced = false
        val rebuilt = query.split('&').joinToString("&") { part ->
            if (!replaced && pattern.containsMatchIn(part)) {
                replaced = true
                pattern.replaceFirst(part, to)
            } else {
                part
            }
        }
        if (!replaced) return url
        return url.substring(0, queryStart + 1) + rebuilt + url.substring(fragmentStart)
    }

    private fun queryValue(url: String, name: String): String? =
        url.substringAfter('?', "")
            .split('&')
            .firstOrNull { it.substringBefore('=').equals(name, ignoreCase = true) }
            ?.substringAfter('=', "")

    private companion object {
        const val API_KEY = "api_key"
        const val MAX_STREAMING_BITRATE = 1_000_000_000L
        const val TITLE_LOOKUP_LIMIT = 20
        const val YEAR_LIMIT = 3_000
        const val LIST_FIELDS = "Overview,Genres,ProviderIds,PremiereDate"
        const val DETAIL_FIELDS = "Overview,Genres,ProviderIds,People,Studios,PremiereDate,EndDate"
        val TEXT_SUBTITLES = listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt")
        val IMAGE_SUBTITLES = listOf("pgssub", "dvdsub", "dvbsub")
        val EMBEDDED_SUBTITLES = TEXT_SUBTITLES + "mov_text" + IMAGE_SUBTITLES
    }
}
