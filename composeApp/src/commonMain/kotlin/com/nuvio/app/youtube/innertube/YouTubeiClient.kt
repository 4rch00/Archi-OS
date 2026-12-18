package com.nuvio.app.youtube.innertube

import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.account.YouTubeAccountFeedParser
import com.nuvio.app.youtube.account.YouTubeAccountFeeds
import com.nuvio.app.youtube.account.YouTubeAccountManager
import com.nuvio.app.youtube.account.YouTubeAccountPages
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val INNERTUBE_BASE = "https://www.youtube.com/youtubei/v1"
private const val HOME_BROWSE_ID = "FEwhat_to_watch"
private const val VIDEO_SEARCH_PARAMS = "EgIQAQ%3D%3D"
private const val SHORTS_SEARCH_PARAMS = "EgIYAQ%3D%3D"
private const val MAX_REMEMBERED_TOKENS = 128
private const val TV_HTML5_CLIENT_VERSION = "7.20260901.15.00"
private const val TV_HTML5_CLIENT_NAME_HEADER = "7"
private const val TV_HTML5_USER_AGENT =
    "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"

/**
 * Multiplatform, anonymous YouTube InnerTube client for the native OneTube section.
 *
 * Sends JSON `POST` requests to `https://www.youtube.com/youtubei/v1/<endpoint>?prettyPrint=false&key=...`
 * with the `ANDROID_VR` client (Quest 3, verified live) as primary and the `WEB` client as fallback.
 * Both `hl`/`gl` come from [localeTag] (defaults to `en`/`US`).
 *
 * ### Live verification (curl/Python probes against youtube.com while building this file)
 * - **ANDROID_VR** answered HTTP 200 with usable payloads for:
 *   - `browse` `browseId=FEwhat_to_watch` -> `contents.singleColumnBrowseResultsRenderer.tabs[0]...sectionListRenderer.contents[].shelfRenderer`
 *     (67 `compactVideoRenderer` items across 5 shelves) and its continuation via
 *     `continuationContents.sectionListContinuation.contents[].shelfRenderer`.
 *   - `search` `query=...&params=EgIQAQ%3D%3D` -> `contents.sectionListRenderer.contents[0].itemSectionRenderer.contents[].compactVideoRenderer`
 *     (20 videos); continuation token in `itemSectionRenderer.continuations[0].nextContinuationData.continuation`,
 *     continuation page in `continuationContents.itemSectionContinuation.contents[]` (19 videos).
 *   - `next` `videoId=dQw4w9WgXcQ` (normal video) and `videoId=Mfm4BU605KA` (live stream) ->
 *     `singleColumnWatchNextResults.results.watchNextTabbedResultsRenderer.tabs[0]...videoMetadataRenderer`
 *     + related `compactVideoRenderer` items in `tabs[1]`; related continuation via
 *     `continuationContents.itemSectionContinuation.contents[]` (20 videos).
 *   - Comments: `next` with the comments token from `engagementPanels[0]` ->
 *     `continuationContents.sectionListContinuation.contents[1].itemSectionRenderer.contents[].commentThreadRenderer.comment.commentRenderer`
 *     (20 comments), next page via `itemSectionRenderer.continuations[0].nextContinuationData.continuation`.
 * - **WEB** answered HTTP 200 and was verified for:
 *   - `search` `params=EgIQAQ%3D%3D` -> `twoColumnSearchResultsRenderer...` with classic `videoRenderer` rows (20);
 *     `params=EgIYAQ%3D%3D` (Shorts) -> `gridShelfViewModel.contents[].shortsLockupViewModel` (25 Shorts);
 *     continuation via `onResponseReceivedCommands[].appendContinuationItemsAction.continuationItems[]`.
 *   - `next` `videoId=dQw4w9WgXcQ` -> `twoColumnWatchNextResults.results.results.contents[]`
 *     (`videoPrimaryInfoRenderer`, `videoSecondaryInfoRenderer`), related `lockupViewModel` rows in
 *     `secondaryResults.secondaryResults.results[]`, and continuation via `onResponseReceivedEndpoints[]`.
 *   - Comments continuation via `onResponseReceivedEndpoints[].reloadContinuationItemsCommand` +
 *     `frameworkUpdates...commentEntityPayload`.
 *   - `browse` `FEwhat_to_watch` returned only a `feedNudgeRenderer` (no items) anonymously, so WEB is a
 *     parser-supported fallback but ANDROID_VR is the working Home client. `browseId` values other than
 *     `FEwhat_to_watch` (e.g. `FEshorts`, `FEtrending`) were rejected by ANDROID_VR with HTTP 400 in testing.
 *   - The `IOS` client still answered but returns ViewModel/elementRenderer shapes (`compactVideoModel`),
 *     so it was not used.
 *
 * ### Session state
 * - `visitorData` is captured from `responseContext.visitorData` and replayed in the client context and
 *   `X-Goog-Visitor-Id` header. This matters: an anonymous ANDROID_VR Home continuation called without a
 *   visitor id came back empty (with a refresh token); with `visitorData` it returned the shelves directly.
 * - Continuation tokens are remembered together with the client config that issued them, so
 *   continuation calls (`search`, `next`, `browse`) automatically go back to the issuing client.
 *   Tokens are only valid for the life of this client instance (they are not persisted).
 *
 * `Result`-returning convenience helpers live on [YouTubei]; for a non-default locale construct
 * `YouTubeiClient(localeTag)` and use the raw `JsonObject` methods with [YouTubeiParser].
 */
class YouTubeiClient(
    localeTag: String = "en-US",
) {
    private val hl: String
    private val gl: String

    @Volatile
    private var visitorData: String? = null

    private val tokenClients = LinkedHashMap<String, YtClientKind>()
    private val tokenLock = Mutex()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    init {
        val (language, region) = localeParts(localeTag)
        hl = language
        gl = region
    }

    // ---- Public raw API (returns the parsed JSON envelope) --------------------

    /**
     * `POST youtubei/v1/browse`. Pass [browseId] (e.g. `FEwhat_to_watch`) or [continuation] (or both).
     * Verified live: `FEwhat_to_watch` + continuation with ANDROID_VR.
     *
     * When [preferWeb] is true the WEB client is tried before ANDROID_VR (still falling back to it
     * on failure). Channel and playlist pages use this because WEB exposes the full channel tab
     * set (Videos, Shorts, Live, Playlists) and page headers, while continuations stay pinned to
     * the client that issued their token.
     */
    suspend fun browse(
        browseId: String,
        params: String? = null,
        continuation: String? = null,
        preferWeb: Boolean = false,
    ): JsonObject {
        val id = browseId.trim()
        if (continuation.isNullOrBlank() && id.isEmpty()) throw IllegalArgumentException("browseId is blank")
        val base = clientsFor(continuation)
        val order = if (!preferWeb) {
            base
        } else {
            listOf(WEB_CLIENT) + base.filter { it.kind != YtClientKind.WEB }
        }
        return post("browse", order) {
            if (!continuation.isNullOrBlank()) {
                put("continuation", continuation)
                if (id.isNotEmpty()) put("browseId", id)
            } else {
                put("browseId", id)
                params?.cleanOrNull()?.let { put("params", it) }
            }
        }.json
    }

    /**
     * `POST youtubei/v1/search`. When [continuation] is non-null, [query] is ignored and only the
     * continuation token is sent (verified live for ANDROID_VR and WEB search continuations).
     */
    suspend fun search(query: String, params: String? = null, continuation: String? = null): JsonObject {
        val q = query.trim()
        if (continuation.isNullOrBlank() && q.isEmpty()) throw IllegalArgumentException("query is blank")
        val order = clientsFor(continuation)
        return post("search", order) {
            if (!continuation.isNullOrBlank()) {
                put("continuation", continuation)
            } else {
                put("query", q)
                params?.cleanOrNull()?.let { put("params", it) }
            }
        }.json
    }

    /**
     * Shorts search. Uses the WEB client first because it is the config that honours the Shorts filter
     * (`params=EgIYAQ%3D%3D`, verified live); ANDROID_VR ignores that filter and returns regular videos.
     */
    suspend fun searchShorts(query: String, continuation: String? = null): JsonObject {
        val q = query.trim()
        if (continuation.isNullOrBlank() && q.isEmpty()) throw IllegalArgumentException("query is blank")
        val order = listOf(WEB_CLIENT) + clientsFor(continuation).filter { it.kind != YtClientKind.WEB }
        return post("search", order) {
            if (!continuation.isNullOrBlank()) {
                put("continuation", continuation)
            } else {
                put("query", q)
                put("params", SHORTS_SEARCH_PARAMS)
            }
        }.json
    }

    /**
     * `POST youtubei/v1/next`. Used for watch metadata, related-video pages and comments pages:
     * - watch: `next(videoId)`
     * - related page: `next(videoId, continuation = relatedContinuation)`
     * - comments page: `next(videoId = "", continuation = commentsContinuation)`
     */
    suspend fun next(videoId: String, playlistId: String? = null, continuation: String? = null): JsonObject {
        val id = videoId.trim()
        if (continuation.isNullOrBlank() && id.isEmpty()) throw IllegalArgumentException("videoId is blank")
        val order = clientsFor(continuation)
        return post("next", order) {
            if (!continuation.isNullOrBlank()) {
                put("continuation", continuation)
                if (id.isNotEmpty()) put("videoId", id)
            } else {
                put("videoId", id)
                playlistId?.cleanOrNull()?.let { put("playlistId", it) }
            }
        }.json
    }

    /**
     * `POST youtubei/v1/browse` with the anonymous TVHTML5 client (`default`, `FEtopics_live`,
     * `FEtopics_music`, `FEtopics_gaming`, `FEtopics_news`, `FEtopics_sports`, ...). TV answers
     * the topic feeds with `contents.tvBrowseRenderer.content.tvSurfaceContentRenderer.content.
     * sectionListRenderer.contents[].shelfRenderer` shelves, which [YouTubeAccountFeedParser]
     * parses into the shared feed model. Pass [continuation] from the previous page for more.
     */
    suspend fun tvBrowse(browseId: String, continuation: String? = null): JsonObject {
        val id = browseId.trim()
        val token = continuation?.trim()?.takeIf { it.isNotEmpty() }
        if (token == null && id.isEmpty()) throw IllegalArgumentException("browseId is blank")
        return tvRequestOnce("browse") {
            if (token != null) {
                put("continuation", token)
                if (id.isNotEmpty()) put("browseId", id)
            } else {
                put("browseId", id)
            }
        }
    }

    /**
     * POSTs a TVHTML5 InnerTube request with MediaServiceCore's `AppClient.TV` context (Cobalt
     * user agent, `clientScreen=WATCH`, `tvAppInfo`, webp flags, visitorData and safety-mode user).
     * The topic feeds need this full context: with a bare client context their continuation
     * requests answer HTTP 200 but with no shelves/items.
     */
    private suspend fun tvRequestOnce(
        endpoint: String,
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val visitor = visitorData
        val payload = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", "TVHTML5")
                            put("clientVersion", TV_HTML5_CLIENT_VERSION)
                            put("clientScreen", "WATCH")
                            put("userAgent", TV_HTML5_USER_AGENT)
                            put("browserName", "Cobalt")
                            put("browserVersion", "22.lts.3.306369-gold")
                            put(
                                "tvAppInfo",
                                buildJsonObject {
                                    put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION")
                                    put("zylonLeftNav", true)
                                },
                            )
                            put("webpSupport", false)
                            put("animatedWebpSupport", true)
                            put("hl", hl)
                            put("gl", gl)
                            put("acceptLanguage", hl)
                            put("acceptRegion", gl)
                            put("utcOffsetMinutes", "0")
                            visitor?.let { put("visitorData", it) }
                        },
                    )
                    put(
                        "user",
                        buildJsonObject {
                            put("enableSafetyMode", false)
                            put("lockedSafetyMode", false)
                        },
                    )
                },
            )
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            apply(body)
        }
        val url = "$INNERTUBE_BASE/$endpoint?prettyPrint=false"
        val (status, raw) = withContext(musicIoDispatcher) {
            val response = http.post(url) {
                header("User-Agent", TV_HTML5_USER_AGENT)
                header("X-YouTube-Client-Name", TV_HTML5_CLIENT_NAME_HEADER)
                header("X-YouTube-Client-Version", TV_HTML5_CLIENT_VERSION)
                header("Referer", "https://www.youtube.com/tv")
                visitor?.let { header("X-Goog-Visitor-Id", it) }
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
            response.status.value to response.bodyAsText()
        }
        if (status !in 200..299) {
            throw IllegalStateException("YouTube $endpoint request failed for TVHTML5 (HTTP $status)")
        }
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalStateException("YouTube $endpoint response from TVHTML5 was not a JSON object")
        root.o("responseContext").s("visitorData")?.cleanOrNull()?.let { visitorData = it }
        return root
    }

    /**
     * `POST youtubei/v1/player` (ANDROID_VR then WEB). Returns the raw player response, which
     * carries `streamingData` and `captions.playerCaptionsTracklistRenderer.captionTracks`.
     */
    suspend fun player(videoId: String): JsonObject {
        val id = videoId.trim()
        if (id.isEmpty()) throw IllegalArgumentException("videoId is blank")
        return post("player", CLIENTS) {
            put("videoId", id)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.json
    }

    /**
     * Caption tracks from the `player` response. Tries ANDROID_VR first and falls back to WEB when
     * the first client answers without a `captions` block.
     */
    suspend fun captionTracks(videoId: String): List<YtCaptionTrack> {
        val id = videoId.trim()
        if (id.isEmpty()) throw IllegalArgumentException("videoId is blank")
        var lastError: Throwable? = null
        var firstEmpty: List<YtCaptionTrack>? = null
        for (config in CLIENTS) {
            try {
                val root = requestOnce(config, "player") {
                    put("videoId", id)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
                root.o("responseContext").s("visitorData")?.cleanOrNull()?.let { visitorData = it }
                val tracks = YouTubeiParser.parseCaptionTracks(root)
                if (tracks.isNotEmpty()) return tracks
                if (firstEmpty == null) firstEmpty = tracks
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        firstEmpty?.let { return it }
        throw lastError ?: IllegalStateException("YouTube player request failed for every client")
    }

    /**
     * `POST youtubei/v1/live_chat/get_live_chat` with a continuation token from a watch page
     * ([YtWatchInfo.liveChatContinuation]) or a previous live chat page ([YtLiveChatPage.continuation]).
     * Uses the client that issued the token when it is known.
     */
    suspend fun liveChat(continuation: String): JsonObject {
        val token = continuation.trim()
        if (token.isEmpty()) throw IllegalArgumentException("continuation is blank")
        var lastError: Throwable? = null
        var emptyPage: JsonObject? = null
        for (config in clientsFor(token)) {
            try {
                val root = requestOnce(config, "live_chat/get_live_chat") {
                    put("continuation", token)
                }
                root.o("responseContext").s("visitorData")?.cleanOrNull()?.let { visitorData = it }
                rememberTokens(root, config.kind)
                val page = YouTubeiParser.parseLiveChat(root)
                // A 200 with neither messages nor a next token usually means the other client
                // config is needed for this token, so try it before reporting an empty chat.
                if (page.messages.isNotEmpty() || !page.continuation.isNullOrBlank()) return root
                if (emptyPage == null) emptyPage = root
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        emptyPage?.let { return it }
        throw lastError ?: IllegalStateException("YouTube live chat request failed for every client")
    }

    // ---- Request plumbing -----------------------------------------------------

    private suspend fun post(
        endpoint: String,
        clients: List<ClientConfig>,
        body: JsonObjectBuilder.() -> Unit,
    ): YtResponse {
        var lastError: Throwable? = null
        for (config in clients) {
            try {
                val root = requestOnce(config, endpoint, body)
                root.o("responseContext").s("visitorData")?.cleanOrNull()?.let { visitorData = it }
                rememberTokens(root, config.kind)
                return YtResponse(root, config.kind)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("YouTube $endpoint request failed for every client")
    }

    private suspend fun requestOnce(
        config: ClientConfig,
        endpoint: String,
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val visitor = visitorData
        val payload = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", config.clientName)
                            put("clientVersion", config.clientVersion)
                            config.deviceMake?.let { put("deviceMake", it) }
                            config.deviceModel?.let { put("deviceModel", it) }
                            config.androidSdkVersion?.let { put("androidSdkVersion", it) }
                            config.osName?.let { put("osName", it) }
                            config.osVersion?.let { put("osVersion", it) }
                            put("hl", hl)
                            put("gl", gl)
                            visitor?.let { put("visitorData", it) }
                        },
                    )
                },
            )
            apply(body)
        }
        val keyQuery = config.apiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" }.orEmpty()
        val url = "$INNERTUBE_BASE/$endpoint?prettyPrint=false$keyQuery"
        val (status, raw) = withContext(musicIoDispatcher) {
            val response = http.post(url) {
                header("User-Agent", config.userAgent)
                header("X-YouTube-Client-Name", config.clientNameHeader)
                header("X-YouTube-Client-Version", config.clientVersion)
                config.referer?.let { header("Referer", it) }
                visitor?.let { header("X-Goog-Visitor-Id", it) }
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
            response.status.value to response.bodyAsText()
        }
        if (status !in 200..299) {
            throw IllegalStateException("YouTube $endpoint request failed for ${config.clientName} (HTTP $status)")
        }
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalStateException("YouTube $endpoint response from ${config.clientName} was not a JSON object")
        root["error"]?.let { error ->
            val message = (error as? JsonObject)?.s("message")?.take(160) ?: error.toString().take(160)
            throw IllegalStateException("YouTube $endpoint returned an error for ${config.clientName}: $message")
        }
        return root
    }

    /** Remembers which client issued continuation tokens so later continuation calls return to it. */
    private suspend fun rememberTokens(root: JsonObject, kind: YtClientKind) {
        val tokens = ArrayList<String>(5)
        runCatching { YouTubeiParser.findContinuationToken(root) }.getOrNull()?.let { tokens.add(it) }
        runCatching { YouTubeiParser.findRelatedContinuation(root) }.getOrNull()?.let { tokens.add(it) }
        runCatching { YouTubeiParser.findCommentsContinuation(root) }.getOrNull()?.let { tokens.add(it) }
        runCatching { YouTubeiParser.findLiveChatContinuation(root) }.getOrNull()?.let { tokens.add(it) }
        if (root.o("continuationContents").o("liveChatContinuation") != null) {
            runCatching { YouTubeiParser.parseLiveChat(root).continuation }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { tokens.add(it) }
        }
        if (tokens.isEmpty()) return
        tokenLock.withLock {
            for (token in tokens) {
                if (tokenClients.size >= MAX_REMEMBERED_TOKENS) tokenClients.clear()
                tokenClients[token] = kind
            }
        }
    }

    private suspend fun clientsFor(continuation: String?): List<ClientConfig> {
        if (continuation.isNullOrBlank()) return CLIENTS
        val recorded = tokenLock.withLock { tokenClients[continuation] }
        val preferred = recorded?.let { kind -> CLIENTS.firstOrNull { it.kind == kind } } ?: return CLIENTS
        return listOf(preferred) + CLIENTS.filter { it.kind != recorded }
    }

    // ---- Client configs -------------------------------------------------------

    private enum class YtClientKind { VR, WEB, TV }

    private data class ClientConfig(
        val kind: YtClientKind,
        val clientName: String,
        val clientVersion: String,
        val clientNameHeader: String,
        val apiKey: String?,
        val userAgent: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: Int? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val referer: String? = null,
    )

    private data class YtResponse(val json: JsonObject, val kind: YtClientKind)

    private companion object {
        /** ANDROID_VR (Quest 3) — verified live for home, search, watch, continuations and comments. */
        val VR_CLIENT = ClientConfig(
            kind = YtClientKind.VR,
            clientName = "ANDROID_VR",
            clientVersion = "1.62.27",
            clientNameHeader = "ANDROID_VR",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = 32,
            osName = "Android",
            osVersion = "12",
        )

        /** WEB — verified live for video search, Shorts search, watch and continuations. */
        val WEB_CLIENT = ClientConfig(
            kind = YtClientKind.WEB,
            clientName = "WEB",
            clientVersion = "2.20250101.00.00",
            clientNameHeader = "1",
            apiKey = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36",
        )

        val CLIENTS = listOf(VR_CLIENT, WEB_CLIENT)

        /** "en-US" -> (hl=en, gl=US); missing language falls back to "en", missing region to "US". */
        fun localeParts(localeTag: String): Pair<String, String> {
            val parts = localeTag.trim().replace('_', '-').split('-').filter { it.isNotBlank() }
            val language = parts.firstOrNull()
                ?.takeIf { it.length in 2..3 && it.all { c -> c.isLetter() } }
                ?.lowercase()
                ?: "en"
            val region = parts.drop(1)
                .lastOrNull { it.length == 2 && it.all { c -> c.isLetter() } }
                ?.uppercase()
                ?: "US"
            return language to region
        }
    }
}

/**
 * Convenience facade over a shared default [YouTubeiClient] (`hl=en`, `gl=US`).
 * Every call returns [Result] and never throws for network/parse failures (cancellation is rethrown).
 *
 * ```
 * val home = YouTubei.home()                      // first Home page
 * val more = home.getOrNull()?.continuation?.let { YouTubei.home(it) }
 * val videos = YouTubei.search("lofi hip hop")    // regular videos
 * val shorts = YouTubei.search("funny shorts", shorts = true)
 * val watch = YouTubei.watch("dQw4w9WgXcQ")       // metadata + related + comment tokens
 * val comments = watch.getOrNull()?.commentsContinuation?.let { YouTubei.comments(it) }
 * ```
 */
object YouTubei {
    private val defaultClient by lazy { YouTubeiClient() }

    /**
     * Home feed. When a YouTube account is signed in, the authenticated TV Home feed
     * ([YouTubeAccountFeeds.home]) is tried first and used when it returns at least one non-empty
     * shelf; otherwise (signed out, account fetch failed, or empty) this falls back to the
     * anonymous ANDROID_VR feed (`browseId=FEwhat_to_watch`).
     *
     * With a [continuation] token from the previous page this fetches the next page; if YouTube
     * answers with an empty refresh token instead of shelves (possible when no visitor id was
     * captured yet) the refresh token is followed once automatically. Anonymous behavior is
     * unchanged.
     */
    suspend fun home(continuation: String? = null): Result<YtHomeFeed> = ytResult {
        val token = continuation?.cleanOrNull()
        accountHomeOrNull(token)?.let { return@ytResult it }
        val first = if (token == null) {
            defaultClient.browse(HOME_BROWSE_ID)
        } else {
            defaultClient.browse(HOME_BROWSE_ID, continuation = token)
        }
        var feed = YouTubeiParser.parseHome(first)
        if (feed.shelves.isEmpty() && token != null) {
            val reload = YouTubeiParser.reloadContinuationToken(first)
            if (reload != null && reload != token) {
                val second = defaultClient.browse(HOME_BROWSE_ID, continuation = reload)
                feed = YouTubeiParser.parseHome(second)
            }
        }
        feed
    }

    /**
     * Anonymous TVHTML5 topic feed (Live, Music, Gaming, News, Sports) for [browseId] (e.g.
     * `FEtopics_live`). The TV answer has the same shelf shapes as the authenticated TV feeds, so
     * it is parsed with [YouTubeAccountFeedParser]. Pass [continuation] from the previous page for
     * more shelves/items. Unlike the ANDROID_VR client (which refuses these browse ids), the
     * anonymous TVHTML5 client answers them with real topic shelves.
     */
    suspend fun tvTopicFeed(browseId: String, continuation: String? = null): Result<YtHomeFeed> = ytResult {
        val json = defaultClient.tvBrowse(browseId = browseId, continuation = continuation)
        YouTubeAccountFeedParser.parse(json)
    }

    /** Authenticated TV Home page, or null when signed out / failed / without any usable shelf. */
    private suspend fun accountHomeOrNull(token: String?): YtHomeFeed? {
        val signedIn = try {
            YouTubeAccountManager.isSignedIn()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (!signedIn) return null
        val feed = YouTubeAccountFeeds.home(token).getOrNull() ?: return null
        val hasShelf = feed.shelves.any { shelf ->
            shelf.videos.isNotEmpty() || shelf.shorts.isNotEmpty() ||
                shelf.channels.isNotEmpty() || shelf.playlists.isNotEmpty()
        }
        return if (hasShelf) feed else null
    }

    /**
     * Search. When signed in the authenticated TV search ([YouTubeAccountPages.search]) is tried
     * first and used when it returns results; otherwise (signed out, failed, timed out, or empty)
     * this falls back to the anonymous ANDROID_VR video search (`params=EgIQAQ%3D%3D`) for
     * [shorts] = false or the WEB Shorts search (`params=EgIYAQ%3D%3D`) for [shorts] = true.
     * Account search continuations are returned marked (`auth:`) so [searchContinuation] routes
     * them back to the TV endpoint.
     */
    suspend fun search(query: String, shorts: Boolean = false): Result<YtSearchResults> = ytResult {
        val account = accountAttempt { YouTubeAccountPages.search(query, shorts) }
        if (account != null && account.hasItems()) return@ytResult account
        val json = if (shorts) {
            defaultClient.searchShorts(query)
        } else {
            defaultClient.search(query, params = VIDEO_SEARCH_PARAMS)
        }
        YouTubeiParser.parseSearch(json)
    }

    /** Next page of [search]; pass the same [shorts] flag the first page was fetched with. */
    suspend fun searchContinuation(continuation: String, shorts: Boolean = false): Result<YtSearchResults> = ytResult {
        val token = continuation.trim()
        if (token.isEmpty()) throw IllegalArgumentException("continuation is blank")
        if (YouTubeAccountPages.isAuthContinuation(token)) {
            val raw = YouTubeAccountPages.rawContinuation(token)
                ?: throw IllegalArgumentException("continuation is blank")
            val account = accountAttempt { YouTubeAccountPages.search("", shorts, continuation = raw) }
            if (account != null) return@ytResult account
            val json = if (shorts) {
                defaultClient.searchShorts("", continuation = raw)
            } else {
                defaultClient.search("", continuation = raw)
            }
            return@ytResult YouTubeiParser.parseSearch(json)
        }
        val json = if (shorts) {
            defaultClient.searchShorts("", continuation = token)
        } else {
            defaultClient.search("", continuation = token)
        }
        YouTubeiParser.parseSearch(json)
    }

    /** Watch-page metadata, related videos and the comment/related/live-chat continuation tokens. */
    suspend fun watch(videoId: String): Result<YtWatchInfo> = ytResult {
        YouTubeiParser.parseWatch(defaultClient.next(videoId), videoId)
    }

    /**
     * Caption/subtitle tracks for [videoId], parsed from the `player` response
     * (`captions.playerCaptionsTracklistRenderer.captionTracks`). ANDROID_VR is tried first with
     * WEB as the fallback.
     */
    suspend fun captions(videoId: String): Result<List<YtCaptionTrack>> = ytResult {
        defaultClient.captionTracks(videoId)
    }

    /**
     * One page of live chat for a continuation token ([YtWatchInfo.liveChatContinuation] for the
     * first poll, then [YtLiveChatPage.continuation] from the previous page).
     */
    suspend fun liveChat(continuation: String): Result<YtLiveChatPage> = ytResult {
        YouTubeiParser.parseLiveChat(defaultClient.liveChat(continuation))
    }

    /** Next page of related videos (token from [YtWatchInfo.relatedContinuation] or [YtRelatedPage.continuation]). */
    suspend fun related(videoId: String, continuation: String): Result<YtRelatedPage> = ytResult {
        YouTubeiParser.parseRelated(defaultClient.next(videoId, continuation = continuation))
    }

    /** Next comments page (token from [YtWatchInfo.commentsContinuation] or [YtCommentsPage.continuation]). */
    suspend fun comments(continuation: String): Result<YtCommentsPage> = ytResult {
        YouTubeiParser.parseComments(defaultClient.next(videoId = "", continuation = continuation))
    }

    /**
     * Channel page. When signed in, the authenticated TV channel browse
     * ([YouTubeAccountPages.channel]) is tried first (falling back to the anonymous WEB/VR page
     * when signed out, failed, or lacking usable channel data). Pass [params] (a
     * [YtChannelTab.params]) to load a specific tab, and [YtChannelPage.continuation] to load the
     * next page of the selected tab's list; account continuations are marked (`auth:`) and stay
     * on the authenticated TV endpoint.
     */
    suspend fun channel(
        channelId: String,
        params: String? = null,
        continuation: String? = null,
    ): Result<YtChannelPage> = ytResult {
        val id = channelId.trim()
        val token = continuation?.cleanOrNull()
        if (token != null && YouTubeAccountPages.isAuthContinuation(token)) {
            val raw = YouTubeAccountPages.rawContinuation(token)
                ?: throw IllegalArgumentException("continuation is blank")
            val account = accountAttempt { YouTubeAccountPages.channel(id, params, continuation = raw) }
            if (account != null) return@ytResult account
            val json = defaultClient.browse(
                browseId = id,
                params = params,
                continuation = raw,
                preferWeb = false,
            )
            return@ytResult YouTubeiParser.parseChannel(json, id)
        }
        if (token == null) {
            val account = accountAttempt { YouTubeAccountPages.channel(id, params) }
            if (account != null && account.hasItems()) return@ytResult account
        }
        val json = defaultClient.browse(
            browseId = id,
            params = params,
            continuation = token,
            preferWeb = token == null,
        )
        YouTubeiParser.parseChannel(json, id)
    }

    /**
     * Playlist page (`browseId = VL<playlistId>`). [playlistId] may be passed with or without the
     * `VL` browse prefix. When signed in the authenticated TV playlist browse
     * ([YouTubeAccountPages.playlist]) is tried first; otherwise (or on failure/empty) the
     * anonymous WEB/VR page is used. Pass [continuation] (from [YtPlaylistPage.continuation]) for
     * the next page; account continuations are marked (`auth:`) and stay authenticated.
     */
    suspend fun playlist(
        playlistId: String,
        params: String? = null,
        continuation: String? = null,
    ): Result<YtPlaylistPage> = ytResult {
        val id = playlistId.trim().removePrefix("VL").trim()
        if (id.isEmpty()) throw IllegalArgumentException("playlistId is blank")
        val token = continuation?.cleanOrNull()
        if (token != null && YouTubeAccountPages.isAuthContinuation(token)) {
            val raw = YouTubeAccountPages.rawContinuation(token)
                ?: throw IllegalArgumentException("continuation is blank")
            val account = accountAttempt { YouTubeAccountPages.playlist(id, params, continuation = raw) }
            if (account != null) return@ytResult account
            val json = defaultClient.browse(
                browseId = "VL$id",
                params = params,
                continuation = raw,
                preferWeb = false,
            )
            return@ytResult YouTubeiParser.parsePlaylist(json, id)
        }
        if (token == null) {
            val account = accountAttempt { YouTubeAccountPages.playlist(id, params) }
            if (account != null && account.hasItems()) return@ytResult account
        }
        val json = defaultClient.browse(
            browseId = "VL$id",
            params = params,
            continuation = token,
            preferWeb = token == null,
        )
        YouTubeiParser.parsePlaylist(json, id)
    }

    /**
     * A page of Shorts. When signed in the authenticated TV Shorts search feed
     * ([YouTubeAccountPages.shorts]) is tried first and used when it has Shorts; otherwise
     * (signed out, failed, empty) this falls back to the anonymous WEB Shorts search feed
     * (`search` with `params=EgIYAQ%3D%3D`, query `"shorts"`). Pass [continuation] from the
     * previous page for more Shorts; account continuations are marked (`auth:`).
     */
    suspend fun shortsPage(continuation: String? = null): Result<YtShortsPage> = ytResult {
        val token = continuation?.cleanOrNull()
        if (token != null && YouTubeAccountPages.isAuthContinuation(token)) {
            val raw = YouTubeAccountPages.rawContinuation(token)
                ?: throw IllegalArgumentException("continuation is blank")
            val account = accountAttempt { YouTubeAccountPages.shorts(continuation = raw) }
            if (account != null) return@ytResult account
            val json = defaultClient.searchShorts("", continuation = raw)
            val results = YouTubeiParser.parseSearch(json)
            return@ytResult YtShortsPage(
                shorts = results.shorts.ifEmpty { results.videos.filter { it.isShort } },
                continuation = results.continuation,
            )
        }
        if (token == null) {
            val account = accountAttempt { YouTubeAccountPages.shorts() }
            if (account != null && account.shorts.isNotEmpty()) return@ytResult account
        }
        val json = if (token == null) {
            defaultClient.searchShorts(SHORTS_FEED_QUERY)
        } else {
            defaultClient.searchShorts("", continuation = token)
        }
        val results = YouTubeiParser.parseSearch(json)
        YtShortsPage(
            shorts = results.shorts.ifEmpty { results.videos.filter { it.isShort } },
            continuation = results.continuation,
        )
    }

    /** One page of the Shorts feed (no continuation); see [shortsPage] for paging. */
    suspend fun shorts(): Result<List<YtVideoItem>> = ytResult {
        val account = accountAttempt { YouTubeAccountPages.shorts() }
        if (account != null && account.shorts.isNotEmpty()) return@ytResult account.shorts
        val json = defaultClient.searchShorts(SHORTS_FEED_QUERY)
        val results = YouTubeiParser.parseSearch(json)
        results.shorts.ifEmpty { results.videos.filter { it.isShort } }
    }

    /**
     * Runs an authenticated account-page attempt when signed in, bounded by a short timeout so a
     * slow auth request does not hold the UI before the anonymous fallback can run. Returns null
     * when signed out, failed, or timed out; cancellation is rethrown.
     */
    private suspend fun <T> accountAttempt(block: suspend () -> Result<T>): T? {
        val signedIn = try {
            YouTubeAccountManager.isSignedIn()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (!signedIn) return null
        return try {
            withTimeoutOrNull(ACCOUNT_ATTEMPT_TIMEOUT_MS) { block().getOrNull() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
}

private const val SHORTS_FEED_QUERY = "shorts"
private const val ACCOUNT_ATTEMPT_TIMEOUT_MS = 15_000L

private fun YtSearchResults.hasItems(): Boolean =
    videos.isNotEmpty() || shorts.isNotEmpty() || channels.isNotEmpty() || playlists.isNotEmpty()

private fun YtChannelPage.hasItems(): Boolean =
    title.isNotBlank() || videos.isNotEmpty() || shorts.isNotEmpty() ||
        playlists.isNotEmpty() || tabs.isNotEmpty()

private fun YtPlaylistPage.hasItems(): Boolean =
    title.isNotBlank() || videos.isNotEmpty()

private suspend fun <T> ytResult(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
