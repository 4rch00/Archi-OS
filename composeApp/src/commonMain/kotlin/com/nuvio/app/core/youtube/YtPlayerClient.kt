package com.nuvio.app.core.youtube

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** One media stream offered by the YouTube player response. */
data class YtStreamFormat(
    val itag: Int,
    val url: String?,
    val mimeType: String,        // e.g. audio/mp4; codecs="mp4a.40.2"
    val bitrate: Int,
    val averageBitrate: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int? = null,
    val qualityLabel: String? = null,
    val audioQuality: String? = null,   // e.g. AUDIO_QUALITY_MEDIUM
    val audioSampleRate: Int? = null,   // Hz
    val audioChannels: Int? = null,
    val contentLength: Long? = null,
    val approxDurationMs: Long? = null,
    val hasCipher: Boolean = false,     // true when the response only gave signatureCipher (url null)
    val audioTrackId: String? = null,       // audioTrack.id, e.g. "en.4"
    val audioTrackName: String? = null,     // audioTrack.displayName, e.g. "English"
    val audioTrackLanguage: String? = null, // derived from audioTrack.id ("en-US.4" -> "en-US")
    val audioIsDefault: Boolean? = null,    // audioTrack.audioIsDefault
) {
    val isAudioOnly: Boolean get() = mimeType.startsWith("audio/")
    val isVideoOnly: Boolean get() = mimeType.startsWith("video/")
    val isProgressive: Boolean get() = !isAudioOnly && !isVideoOnly
    /** mime type without codecs, e.g. "audio/mp4" */
    val mimeBase: String get() = mimeType.substringBefore(';').trim()
    /** codecs attribute value, e.g. "mp4a.40.2", or null */
    val codecs: String?
        get() = Regex("codecs=\"([^\"]+)\"").find(mimeType)?.groupValues?.get(1)
}

/** Parsed result of an InnerTube `player` call for one video. */
data class YtPlayerResult(
    val videoId: String,
    val status: String,           // playabilityStatus.status, e.g. "OK", "UNPLAYABLE", "LOGIN_REQUIRED", "ERROR"
    val reason: String? = null,   // playabilityStatus.reason
    val title: String? = null,
    val author: String? = null,
    val lengthSeconds: Long? = null,
    val formats: List<YtStreamFormat> = emptyList(),          // progressive (audio+video) formats with direct url
    val adaptiveFormats: List<YtStreamFormat> = emptyList(),  // audio-only + video-only
    val clientName: String,
    /** User-Agent of the client that answered; the stream endpoints expect requests from that client. */
    val userAgent: String? = null,
    val hlsManifestUrl: String? = null,
    val dashManifestUrl: String? = null,
) {
    val isOk: Boolean get() = status == "OK"
    /** Audio-only adaptive formats that have a direct URL, highest bitrate first. */
    val audioFormats: List<YtStreamFormat> get() = adaptiveFormats.filter { it.isAudioOnly && !it.url.isNullOrBlank() }.sortedByDescending { it.bitrate }
    /** Progressive formats with direct URL, highest bitrate first. */
    val muxedFormats: List<YtStreamFormat> get() = formats.filter { !it.url.isNullOrBlank() }.sortedByDescending { it.bitrate }

    /**
     * Video-only adaptive formats with a direct URL. MP4 H.264 (`avc1`) formats come first for
     * hardware/MPV compatibility, then other MP4 codecs (e.g. AV1), then other containers;
     * within each group the tallest and highest-bitrate format leads.
     */
    fun videoFormats(): List<YtStreamFormat> = adaptiveFormats
        .filter { it.isVideoOnly && !it.url.isNullOrBlank() }
        .sortedWith(
            compareBy<YtStreamFormat> { it.videoFormatRank() }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.bitrate },
        )
}

/**
 * One selectable audio track (language/dub) of a video. YouTube exposes multi-language audio as
 * several audio-only adaptiveFormats entries carrying an `audioTrack` object; [url] is the best
 * playable audio stream within that track (same codec/bitrate preference as the default audio
 * selection) and [stream] is that chosen format.
 */
data class YtAudioTrack(
    val id: String,
    val name: String,
    val language: String? = null,
    val isDefault: Boolean = false,
    val stream: YtStreamFormat,
    val url: String? = null,
) {
    /** Direct audio URL for playback (the chosen [stream]'s URL or [url]). */
    val playableUrl: String?
        get() = url?.takeIf { it.isNotBlank() } ?: stream.url?.takeIf { it.isNotBlank() }
}

/**
 * Resolved stream URLs for OneTube playback. [audioUrl] is null for HLS and progressive
 * (muxed) streams. [headers] carries the User-Agent of the client that issued the stream URLs:
 * YouTube ties googlevideo URLs to the client that asked for them, so the player must present
 * the same User-Agent or the CDN may refuse the request (HTTP 403).
 * [audioTracks] lists the distinct audio tracks (languages/dubs) offered by the response when
 * `audioTrack` metadata is present, default track first; [audioUrl] is the best audio stream of
 * the default track (or of the track requested via `audioTrackId`). It stays empty when the
 * response had no audio-track metadata.
 * [formats] carries every adaptive format (video-only and audio-only, ciphered ones included) from
 * the player response so callers such as the Cast manifest builder can pick their own pair without
 * another player request. [lengthSeconds] is the video length from the player response, when known.
 * [clientName] names the InnerTube client that served the URLs, for refresh/debugging.
 */
data class YtPlaybackUrls(
    val videoUrl: String,
    val audioUrl: String? = null,
    val hlsUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val audioTracks: List<YtAudioTrack> = emptyList(),
    val formats: List<YtStreamFormat> = emptyList(),
    val lengthSeconds: Long? = null,
    val clientName: String? = null,
) {
    /** Selectable audio tracks; empty when the response had no `audioTrack` metadata. */
    fun audioTrackOptions(): List<YtAudioTrack> = audioTracks

    /** Track with [trackId], else the default (original) track, else the first listed track. */
    fun audioTrackFor(trackId: String?): YtAudioTrack? {
        if (audioTracks.isEmpty()) return null
        val wanted = trackId?.trim().orEmpty()
        return audioTracks.firstOrNull { wanted.isNotEmpty() && it.id == wanted }
            ?: audioTracks.firstOrNull { it.isDefault }
            ?: audioTracks.first()
    }

    /** Playable audio URL for [trackId], falling back to [audioUrl] when the track isn't listed. */
    fun audioUrlFor(trackId: String?): String? {
        val wanted = trackId?.trim().orEmpty()
        val track = audioTracks.firstOrNull { wanted.isNotEmpty() && it.id == wanted }
        return track?.playableUrl ?: audioUrl
    }
}

/**
 * Small multiplatform InnerTube "player" client that resolves direct googlevideo stream URLs
 * for a video id. It talks to the unofficial endpoint
 * `POST https://www.youtube.com/youtubei/v1/player` and asks for the raw player response.
 *
 * Requests carry a `visitorData` value bootstrapped from a TV/browse call: without one, YouTube
 * answers most clients with `LOGIN_REQUIRED` ("Sign in to confirm you're not a bot"). The client
 * configs are tried in order: VISIONOS (the Safari-identity client, whose bounded/open-range
 * stream URLs are not cut off after the first minute), then IOS and ANDROID_VR (Quest 3) as
 * fallbacks. If a client answers but the video is not playable, the first parsed result is
 * returned when every client failed so callers can surface its playability status/reason. The
 * User-Agent of the client that answered is carried on [YtPlaybackUrls.headers] so MPV requests
 * the stream URLs the same way that client would.
 */
object YtPlayerClient {
    private const val BASE_ENDPOINT = "https://www.youtube.com/youtubei/v1"
    private const val PLAYER_ENDPOINT = "$BASE_ENDPOINT/player"
    private const val BROWSE_ENDPOINT = "$BASE_ENDPOINT/browse"
    private const val UNTRACKED_AUDIO_TRACK_KEY = "\u0000untracked"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
            }
        }
    }

    private data class ClientConfig(
        val clientName: String,
        val clientVersion: String,
        val clientNameHeader: String,
        val apiKey: String,
        val userAgent: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String,
        val osVersion: String,
        val androidSdkVersion: Int? = null,
        val platform: String? = null,
    )

    private val CLIENTS = listOf(
        // Safari-identity client: unlike IOS/ANDROID_VR, its googlevideo URLs serve the entire
        // file to open-ended Range requests (what MPV sends) and are not cut off after ~60s.
        // Keep this version/device in step with a currently accepted YouTube web client; an old
        // version gets LOGIN_REQUIRED ("Sign in to confirm you're not a bot").
        ClientConfig(
            clientName = "VISIONOS",
            clientVersion = "1.02",
            clientNameHeader = "101",
            apiKey = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            osName = "visionOS",
            osVersion = "26.5.23O471",
        ),
        ClientConfig(
            clientName = "ANDROID",
            clientVersion = "20.10.35",
            clientNameHeader = "3",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
            platform = "MOBILE",
        ),
        ClientConfig(
            clientName = "IOS",
            clientVersion = "20.10.1",
            clientNameHeader = "5",
            apiKey = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
            userAgent = "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "17.4.0.21E219",
            platform = "MOBILE",
        ),
        ClientConfig(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            clientNameHeader = "28",
            apiKey = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32,
        ),
    )

    private val innertubeApiKeyRegex = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
    private val visitorDataRegex = Regex("\"VISITOR_DATA\":\"([^\"]+)\"")
    private val visitorDataValueRegex = Regex("""Cg[A-Za-z0-9_%-]{40,}""")
    private const val WATCH_PAGE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1"
    private const val WEB_VISITOR_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private const val VISITOR_TTL_MS = 30L * 24 * 60 * 60 * 1000
    private const val VISITOR_FAILURE_BACKOFF_MS = 5L * 60 * 1000
    private const val VISITOR_CLIENT_PREFIX = "client:"
    private const val VISITOR_SHARED_KEY = "shared:visitor"
    private const val VISITOR_API_KEY = "shared:api_key"

    private data class StoredVisitor(val value: String, val fetchedAtMs: Long)

    @Volatile
    private var visitorData: String? = null

    @Volatile
    private var watchApiKey: String? = null
    private val visitorMutex = Mutex()

    /**
     * Visitor ids fetched for each client. YouTube issues a visitor id per client; reusing the
     * watch page's visitor for every client raises the bot score, which surfaces as refusals and
     * missing formats (mirrors the TV app's ClientVisitorService). Ids and the shared fallback
     * visitor are persisted for 30 days so later launches skip the visitor round trips.
     */
    private val sessionLock = SynchronizedObject()
    private val clientVisitorCache = mutableMapOf<String, StoredVisitor>()
    private val visitorFailureUntil = mutableMapOf<String, Long>()
    private var sharedVisitorCache: StoredVisitor? = null
    private var sharedApiKeyCache: StoredVisitor? = null
    private var sharedVisitorLoaded = false
    private var sharedApiKeyLoaded = false

    /** Clients whose links failed to play this session, so other clients are asked first. */
    private val refusedClients = mutableSetOf<String>()

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    internal fun isVisitorEntryFresh(fetchedAtMs: Long, nowMs: Long): Boolean =
        nowMs - fetchedAtMs < VISITOR_TTL_MS

    internal fun encodeVisitorEntry(value: String, fetchedAtMs: Long): String = "$value|$fetchedAtMs"

    internal fun decodeVisitorEntryValue(raw: String?, nowMs: Long): String? {
        val entry = parseStoredVisitor(raw) ?: return null
        return entry.value.takeIf { isVisitorEntryFresh(entry.fetchedAtMs, nowMs) }
    }

    private fun parseStoredVisitor(raw: String?): StoredVisitor? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val separator = value.lastIndexOf('|')
        if (separator <= 0 || separator >= value.length - 1) return null
        val visitor = value.substring(0, separator)
        val fetchedAtMs = value.substring(separator + 1).toLongOrNull() ?: return null
        if (visitor.isBlank()) return null
        return StoredVisitor(visitor, fetchedAtMs)
    }

    private fun loadStoredVisitor(key: String): StoredVisitor? {
        val entry = parseStoredVisitor(runCatching { YtVisitorStore.get(key) }.getOrNull()) ?: return null
        if (!isVisitorEntryFresh(entry.fetchedAtMs, nowMs())) {
            runCatching { YtVisitorStore.remove(key) }
            return null
        }
        return entry
    }

    private fun storeVisitor(key: String, value: String) {
        if (value.isBlank()) return
        val entry = StoredVisitor(value, nowMs())
        runCatching { YtVisitorStore.put(key, encodeVisitorEntry(value, entry.fetchedAtMs)) }
        synchronized(sessionLock) {
            when {
                key == VISITOR_SHARED_KEY -> sharedVisitorCache = entry
                key == VISITOR_API_KEY -> sharedApiKeyCache = entry
                key.startsWith(VISITOR_CLIENT_PREFIX) ->
                    clientVisitorCache[key.removePrefix(VISITOR_CLIENT_PREFIX)] = entry
            }
        }
    }

    private fun cachedClientVisitor(clientName: String): String? {
        synchronized(sessionLock) {
            val cached = clientVisitorCache[clientName]
            if (cached != null) {
                if (isVisitorEntryFresh(cached.fetchedAtMs, nowMs())) return cached.value
                clientVisitorCache.remove(clientName)
            }
        }
        val stored = loadStoredVisitor(VISITOR_CLIENT_PREFIX + clientName) ?: return null
        synchronized(sessionLock) { clientVisitorCache[clientName] = stored }
        return stored.value
    }

    private fun sharedVisitor(): String? {
        synchronized(sessionLock) {
            if (sharedVisitorLoaded) {
                val cached = sharedVisitorCache
                if (cached != null && isVisitorEntryFresh(cached.fetchedAtMs, nowMs())) return cached.value
                sharedVisitorCache = null
            }
        }
        val stored = loadStoredVisitor(VISITOR_SHARED_KEY)
        synchronized(sessionLock) {
            sharedVisitorLoaded = true
            sharedVisitorCache = stored
        }
        return stored?.value
    }

    private fun sharedApiKey(): String? {
        synchronized(sessionLock) {
            if (sharedApiKeyLoaded) {
                val cached = sharedApiKeyCache
                if (cached != null && isVisitorEntryFresh(cached.fetchedAtMs, nowMs())) return cached.value
                sharedApiKeyCache = null
            }
        }
        val stored = loadStoredVisitor(VISITOR_API_KEY)
        synchronized(sessionLock) {
            sharedApiKeyLoaded = true
            sharedApiKeyCache = stored
        }
        return stored?.value
    }

    private fun saveClientVisitor(clientName: String, visitor: String) {
        if (visitor.isBlank()) return
        visitorData = visitor
        storeVisitor(VISITOR_CLIENT_PREFIX + clientName, visitor)
    }

    private fun saveSharedVisitor(visitor: String) {
        if (visitor.isBlank()) return
        visitorData = visitor
        storeVisitor(VISITOR_SHARED_KEY, visitor)
    }

    private fun saveSharedApiKey(apiKey: String) {
        if (apiKey.isBlank()) return
        watchApiKey = apiKey
        storeVisitor(VISITOR_API_KEY, apiKey)
    }

    /** Remembers that [clientName]'s links failed to play; other clients are asked first from now on. */
    fun markClientRefused(clientName: String?) {
        val name = CLIENTS.firstOrNull { it.clientName.equals(clientName?.trim(), ignoreCase = true) }
            ?.clientName ?: return
        synchronized(sessionLock) { refusedClients += name }
    }

    /** The client to try after [clientName] failed: the next one in request order that hasn't failed yet. */
    fun nextClientAfter(clientName: String?): String? = synchronized(sessionLock) {
        val names = CLIENTS.map { it.clientName }
        val index = names.indexOfFirst { it.equals(clientName?.trim(), ignoreCase = true) }
        if (index < 0) {
            return@synchronized names.firstOrNull { it !in refusedClients } ?: names.firstOrNull()
        }
        for (step in 1 until names.size) {
            val candidate = names[(index + step) % names.size]
            if (candidate !in refusedClients) return@synchronized candidate
        }
        names[(index + 1) % names.size]
    }

    internal fun resetSessionStateForTest() {
        synchronized(sessionLock) {
            clientVisitorCache.clear()
            visitorFailureUntil.clear()
            sharedVisitorCache = null
            sharedApiKeyCache = null
            sharedVisitorLoaded = false
            sharedApiKeyLoaded = false
            refusedClients.clear()
        }
        visitorData = null
        watchApiKey = null
        runCatching {
            CLIENTS.forEach { YtVisitorStore.remove(VISITOR_CLIENT_PREFIX + it.clientName) }
            YtVisitorStore.remove(VISITOR_SHARED_KEY)
            YtVisitorStore.remove(VISITOR_API_KEY)
        }
    }

    /**
     * Obtains the visitor id YouTube expects in authenticated-looking player requests, from the
     * watch page (as the YouTube web player does). Without a matching visitor id most clients
     * answer LOGIN_REQUIRED / "Sign in to confirm you're not a bot", even when the user is signed
     * in. The watch page's current InnerTube API key is kept too.
     */
    private suspend fun ensureVisitorData(
        videoId: String,
        hl: String,
        gl: String,
        forceRefresh: Boolean = false,
    ) {
        if (!forceRefresh && sharedVisitor() != null) return
        visitorMutex.withLock {
            if (!forceRefresh && sharedVisitor() != null) return
            if (forceRefresh) {
                visitorData = null
                synchronized(sessionLock) {
                    sharedVisitorCache = null
                    sharedVisitorLoaded = true
                }
                runCatching { YtVisitorStore.remove(VISITOR_SHARED_KEY) }
            }
            val bootstrap = CLIENTS.firstOrNull { it.clientName == "ANDROID_VR" } ?: CLIENTS.last()
            // Cheap direct visitor endpoint first; watch HTML and browse bootstrap are fallbacks.
            val direct = fetchClientVisitor(bootstrap, hl, gl)
            if (direct != null) {
                saveSharedVisitor(direct)
                saveClientVisitor(bootstrap.clientName, direct)
                return
            }
            loadServiceWorkerVisitorData()
            if (sharedVisitor() != null) return
            loadWatchConfig(videoId, hl)
            if (sharedVisitor() != null) return
            try {
                val body = buildJsonObject {
                    put(
                        "context",
                        buildJsonObject {
                            put("client", clientContextJson(bootstrap, hl, gl, visitor = null))
                        },
                    )
                    put("browseId", "FEwhat_to_watch")
                }
                val response = http.post("$BROWSE_ENDPOINT?prettyPrint=false&key=${bootstrap.apiKey}") {
                    header("User-Agent", bootstrap.userAgent)
                    header("X-YouTube-Client-Name", bootstrap.clientNameHeader)
                    header("X-YouTube-Client-Version", bootstrap.clientVersion)
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
                val raw = response.bodyAsText()
                if (response.status.value in 200..299) {
                    val root = json.parseToJsonElement(raw) as? JsonObject
                    val visitor = (root?.get("responseContext") as? JsonObject)
                        .strOrNull("visitorData")?.trim()?.takeIf { it.isNotEmpty() }
                    if (visitor != null) {
                        saveSharedVisitor(visitor)
                        saveClientVisitor(bootstrap.clientName, visitor)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Proceed without a visitor id; the player loop still tries every client.
            }
        }
    }

    private suspend fun loadWatchConfig(videoId: String, hl: String) {
        try {
            val response = http.get("https://www.youtube.com/watch?v=$videoId&hl=$hl&gl=US") {
                header("User-Agent", WATCH_PAGE_UA)
                header("Accept-Language", "en-US,en;q=0.9")
                // Avoid a consent interstitial in regions where YouTube shows one.
                header("Cookie", "SOCS=CAI; CONSENT=YES+")
            }
            if (response.status.value !in 200..299) return
            val html = response.bodyAsText()
            innertubeApiKeyRegex.find(html)?.groupValues?.getOrNull(1)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { saveSharedApiKey(it) }
            visitorDataRegex.find(html)?.groupValues?.getOrNull(1)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { saveSharedVisitor(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall through to the service-worker/bootstrap visitor id.
        }
    }

    /** Mints a visitor id from YouTube's web service-worker bootstrap (small, no consent page). */
    private suspend fun loadServiceWorkerVisitorData() {
        try {
            val response = http.get("https://www.youtube.com/sw.js_data") {
                header("User-Agent", WEB_VISITOR_UA)
            }
            if (response.status.value !in 200..299) return
            val body = response.bodyAsText()
            visitorDataValueRegex.find(body)?.value?.let { saveSharedVisitor(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to the browse bootstrap in ensureVisitorData.
        }
    }

    /**
     * [CLIENTS] in request order, putting [preferredClient] first when it names a known client.
     * Clients whose links already failed this session go last, so fresh clients are tried first
     * (the TV app's OneTubeStreamRefresh does the same for its engine).
     */
    private fun orderedClients(preferredClient: String?): List<ClientConfig> {
        val refused = synchronized(sessionLock) { refusedClients.toSet() }
        val wanted = preferredClient?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val preferred = wanted?.let { name -> CLIENTS.firstOrNull { it.clientName.lowercase() == name } }
        val rest = CLIENTS.filter { it !== preferred }
        val fresh = rest.filter { it.clientName !in refused }
        val refusedRest = rest.filter { it.clientName in refused }
        val first = preferred?.takeIf { it.clientName !in refused || fresh.isEmpty() }
        return listOfNotNull(first) + fresh + refusedRest
    }

    /**
     * Fetches the player response for [videoId], trying each client config in order until one is
     * OK with at least one playable format. [preferredClient] (e.g. the client that served an
     * expired/refused stream before) is tried first when given.
     */
    suspend fun player(
        videoId: String,
        localeTag: String = "en-US",
        preferredClient: String? = null,
    ): Result<YtPlayerResult> {
        val id = videoId.trim()
        if (id.isEmpty()) return Result.failure(IllegalArgumentException("videoId is blank"))
        val (hl, gl) = localeParts(localeTag)
        val startedAtMs = nowMs()
        // Use persisted visitor credentials immediately; never block playback on the old watch-page
        // HTML bootstrap unless every client has failed.
        sharedVisitor()?.let { visitorData = it }
        sharedApiKey()?.let { watchApiKey = it }

        var firstParsed: YtPlayerResult? = null
        var lastError: Throwable? = null
        // A refused visitor id makes every client answer LOGIN_REQUIRED. Try once with a fresh
        // shared visitor before reporting the playability error to the user.
        for (round in 0..1) {
            if (round > 0) ensureVisitorData(id, hl, gl, forceRefresh = true)
            for (client in orderedClients(preferredClient)) {
                // VISIONOS is the only client whose stream URLs stay playable past the first
                // minute; YouTube occasionally answers its first request with a transient
                // LOGIN_REQUIRED/UNPLAYABLE, so give it one retry before falling back to a capped
                // client.
                val attempts = if (client.clientName == "VISIONOS") 2 else 1
                for (attempt in 0 until attempts) {
                    val attemptStartedAtMs = nowMs()
                    try {
                        val result = fetchPlayer(client, id, hl, gl)
                        if (result.isUsable()) {
                            InAppLogger.info(
                                "YouTube/Resolve",
                                "video=$id client=${result.clientName} totalMs=${nowMs() - startedAtMs} " +
                                    "attemptMs=${nowMs() - attemptStartedAtMs} round=$round",
                            )
                            return Result.success(result)
                        }
                        if (firstParsed == null) firstParsed = result
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        lastError = e
                        InAppLogger.warn(
                            "YouTube/Resolve",
                            "video=$id client=${client.clientName} failed in ${nowMs() - attemptStartedAtMs}ms " +
                                "round=$round error=${e.message?.take(160).orEmpty()}",
                        )
                    }
                }
            }
            if (round == 0 && firstParsed == null && lastError == null) break
        }
        InAppLogger.warn(
            "YouTube/Resolve",
            "video=$id failed totalMs=${nowMs() - startedAtMs} parsed=${firstParsed != null} " +
                "error=${lastError?.message?.take(160).orEmpty()}",
        )
        firstParsed?.let { return Result.success(it) }
        return Result.failure(
            lastError ?: IllegalStateException("YouTube player request failed for every client"),
        )
    }

    /** Direct-URL audio-only formats for [videoId] (highest bitrate first). Failure if no playable audio stream. */
    suspend fun audioStreams(videoId: String): Result<List<YtStreamFormat>> {
        val result = player(videoId).getOrElse { return Result.failure(it) }
        val audio = result.audioFormats
        if (audio.isNotEmpty()) return Result.success(audio)
        val detail = listOfNotNull(
            result.status.takeIf { it.isNotBlank() },
            result.reason?.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        val message = if (detail.isEmpty()) {
            "No audio stream available"
        } else {
            "No audio stream available ($detail)"
        }
        return Result.failure(IllegalStateException(message))
    }

    /**
     * Resolves direct playback URLs for [videoId]. Live/upcoming streams (no adaptive video
     * format) use [YtPlayerResult.hlsManifestUrl] when present. Otherwise the best video-only
     * format at most [maxHeight] (MP4 H.264/AV1 preferred) is paired with the best AAC MP4
     * audio-only format of the default audio track (or of the track matching [audioTrackId]),
     * falling back to the highest-bitrate audio. A progressive (muxed) stream is used as a
     * single-URL last resort. Every available audio track is listed in
     * [YtPlaybackUrls.audioTracks].
     */
    suspend fun playbackUrls(
        videoId: String,
        maxHeight: Int = 1080,
        audioTrackId: String? = null,
        preferredClient: String? = null,
    ): Result<YtPlaybackUrls> {
        val result = player(videoId, preferredClient = preferredClient).getOrElse { return Result.failure(it) }
        return playbackUrlsFrom(result, maxHeight, audioTrackId)
    }

    /** Resolves [YtPlaybackUrls] from an already fetched player response. */
    internal fun playbackUrlsFrom(
        result: YtPlayerResult,
        maxHeight: Int = 1080,
        audioTrackId: String? = null,
    ): Result<YtPlaybackUrls> {
        val videos = result.videoFormats()
        val video = videos.firstOrNull { format ->
            val height = format.height
            height != null && height <= maxHeight
        } ?: videos.firstOrNull { it.height == null }
            ?: videos.minByOrNull { it.height ?: Int.MAX_VALUE }
        val videoUrl = video?.url?.takeIf { it.isNotBlank() }
        val headers = result.playbackHeaders()
        if (videoUrl != null) {
            val audioTracks = buildAudioTracks(result)
            val requested = audioTrackId?.trim()?.takeIf { it.isNotBlank() }
            val chosenTrack = requested?.let { wanted ->
                audioTracks.firstOrNull { it.id == wanted }
                    ?: audioTracks.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
            } ?: audioTracks.firstOrNull { it.isDefault }
                ?: audioTracks.firstOrNull()
            val audio = chosenTrack?.stream ?: selectAudioFormat(result)
            return Result.success(
                YtPlaybackUrls(
                    videoUrl = videoUrl,
                    audioUrl = audio?.url?.takeIf { it.isNotBlank() }
                        ?: chosenTrack?.url?.takeIf { it.isNotBlank() },
                    hlsUrl = result.hlsManifestUrl?.takeIf { it.isNotBlank() },
                    headers = headers,
                    audioTracks = audioTracks,
                    formats = result.adaptiveFormats,
                    lengthSeconds = result.lengthSeconds,
                    clientName = result.clientName,
                ),
            )
        }
        // Live/upcoming streams (or clients without adaptive video) come as HLS.
        result.hlsManifestUrl?.takeIf { it.isNotBlank() }?.let { hls ->
            return Result.success(
                YtPlaybackUrls(
                    videoUrl = hls,
                    audioUrl = null,
                    hlsUrl = hls,
                    headers = headers,
                    formats = result.adaptiveFormats,
                    lengthSeconds = result.lengthSeconds,
                    clientName = result.clientName,
                ),
            )
        }
        // Only progressive (video+audio) formats were offered.
        result.muxedFormats.firstOrNull()?.url?.takeIf { it.isNotBlank() }?.let { muxed ->
            return Result.success(
                YtPlaybackUrls(
                    videoUrl = muxed,
                    audioUrl = null,
                    headers = headers,
                    formats = result.adaptiveFormats,
                    lengthSeconds = result.lengthSeconds,
                    clientName = result.clientName,
                ),
            )
        }
        result.dashManifestUrl?.takeIf { it.isNotBlank() }?.let { dash ->
            return Result.success(
                YtPlaybackUrls(
                    videoUrl = dash,
                    audioUrl = null,
                    headers = headers,
                    formats = result.adaptiveFormats,
                    lengthSeconds = result.lengthSeconds,
                    clientName = result.clientName,
                ),
            )
        }
        val detail = listOfNotNull(
            result.status.takeIf { it.isNotBlank() },
            result.reason?.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        val message = if (detail.isEmpty()) {
            "No playable stream available for this video"
        } else {
            "No playable stream available ($detail)"
        }
        return Result.failure(IllegalStateException(message))
    }

    /** Best AAC-in-MP4 audio-only format (highest bitrate), else the highest-bitrate audio format. */
    private fun selectAudioFormat(result: YtPlayerResult): YtStreamFormat? =
        selectAudioFormat(result.audioFormats)

    /** Best AAC-in-MP4 audio format (highest bitrate), else best MP4 audio, else highest bitrate. */
    private fun selectAudioFormat(audio: List<YtStreamFormat>): YtStreamFormat? {
        val sorted = audio.sortedByDescending { it.bitrate }
        return sorted.firstOrNull {
            it.mimeBase.equals("audio/mp4", ignoreCase = true) &&
                it.codecs?.contains("mp4a", ignoreCase = true) == true
        } ?: sorted.firstOrNull { it.mimeBase.equals("audio/mp4", ignoreCase = true) }
            ?: sorted.firstOrNull()
    }

    /**
     * Groups playable audio-only formats by their `audioTrack` metadata (id, else displayName)
     * into selectable tracks, deduplicated by id and ordered with the default track first.
     * Returns an empty list when no format carries audio-track metadata (or there is no playable
     * audio), so single-track responses keep the existing behavior. Formats without metadata are
     * folded into the default track when other formats are tracked; each track's stream/url is
     * the best audio format within that track (AAC MP4 first, highest bitrate).
     */
    private fun buildAudioTracks(result: YtPlayerResult): List<YtAudioTrack> {
        val audio = result.adaptiveFormats.filter { it.isAudioOnly && !it.url.isNullOrBlank() }
        if (audio.isEmpty()) return emptyList()
        val hasMetadata = audio.any {
            !it.audioTrackId.isNullOrBlank() || !it.audioTrackName.isNullOrBlank()
        }
        if (!hasMetadata) return emptyList()

        val explicitDefaultKey = audio.firstOrNull { it.audioIsDefault == true }?.let { format ->
            format.audioTrackKey()
        }
        val untrackedKey = explicitDefaultKey ?: UNTRACKED_AUDIO_TRACK_KEY
        val grouped = LinkedHashMap<String, MutableList<YtStreamFormat>>()
        for (format in audio) {
            val key = format.audioTrackKey() ?: untrackedKey
            val existing = grouped[key]
            if (existing != null) existing.add(format) else grouped[key] = mutableListOf(format)
        }

        val tracks = ArrayList<YtAudioTrack>(grouped.size)
        for ((key, formats) in grouped) {
            val best = selectAudioFormat(formats) ?: continue
            val explicitId = firstNonBlank(formats.map { it.audioTrackId })
            val displayName = firstNonBlank(formats.map { it.audioTrackName })
            val id = explicitId ?: displayName
                ?: if (key == untrackedKey) "default" else key.substringAfter(':')
            val language = firstNonBlank(formats.map { it.audioTrackLanguage })
                ?: audioTrackLanguageFromId(id)
            val fallbackName = if (explicitId == null && key == untrackedKey) "Original" else id
            tracks += YtAudioTrack(
                id = id,
                name = displayName ?: language ?: fallbackName,
                language = language,
                isDefault = formats.any { it.audioIsDefault == true },
                stream = best,
                url = best.url?.takeIf { it.isNotBlank() },
            )
        }
        if (tracks.isEmpty()) return emptyList()

        // Deduplicate by track id, keeping the first entry (original response order).
        val unique = ArrayList<YtAudioTrack>(tracks.size)
        val seenIds = HashSet<String>()
        for (track in tracks) {
            if (seenIds.add(track.id)) unique += track
        }
        if (unique.isEmpty()) return emptyList()
        val flaggedDefaultIndex = unique.indexOfFirst { it.isDefault }
        val defaultIndex = if (flaggedDefaultIndex >= 0) {
            flaggedDefaultIndex
        } else {
            val untrackedIndex = unique.indexOfFirst { it.id == "default" }
            if (untrackedIndex >= 0) untrackedIndex else 0
        }
        val normalized = unique.mapIndexed { index, track ->
            val isDefault = index == defaultIndex
            if (track.isDefault == isDefault) track else track.copy(isDefault = isDefault)
        }
        // Default track first, keeping the original order for the rest.
        val ordered = ArrayList<YtAudioTrack>(normalized.size)
        normalized.firstOrNull { it.isDefault }?.let { ordered += it }
        for (track in normalized) {
            if (!track.isDefault) ordered += track
        }
        return ordered
    }

    private fun firstNonBlank(values: List<String?>): String? {
        for (value in values) {
            val trimmed = value?.trim()
            if (!trimmed.isNullOrEmpty()) return trimmed
        }
        return null
    }

    private fun YtStreamFormat.audioTrackKey(): String? {
        val id = audioTrackId?.trim()?.takeIf { it.isNotEmpty() }
        if (id != null) return "id:$id"
        val name = audioTrackName?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null) return "name:$name"
        return null
    }

    /** "en.4" -> "en", "en-US.2" -> "en-US"; null when the prefix isn't language-like. */
    private fun audioTrackLanguageFromId(id: String?): String? {
        val base = id?.trim()?.substringBefore('.')?.takeIf { it.isNotEmpty() } ?: return null
        val parts = base.replace('_', '-').split('-')
        val primary = parts.firstOrNull().orEmpty()
        if (primary.length !in 2..3 || !primary.all { it.isLetter() }) return null
        return base
    }

    /** Request headers the stream CDN expects: the same User-Agent as the client that answered. */
    private fun YtPlayerResult.playbackHeaders(): Map<String, String> {
        val agent = userAgent?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyMap()
        return mapOf("User-Agent" to agent)
    }

    private fun YtPlayerResult.isUsable(): Boolean =
        isOk && (
            !hlsManifestUrl.isNullOrBlank() ||
                formats.any { !it.url.isNullOrBlank() } ||
                adaptiveFormats.any { !it.url.isNullOrBlank() }
            )

    private suspend fun fetchPlayer(client: ClientConfig, videoId: String, hl: String, gl: String): YtPlayerResult {
        val visitor = clientVisitor(client, hl, gl)
        val body = playerRequestBody(client, videoId, hl, gl, visitor)
        val apiKey = sharedApiKey() ?: watchApiKey ?: client.apiKey
        val response = http.post("$PLAYER_ENDPOINT?prettyPrint=false&key=$apiKey") {
            header("User-Agent", client.userAgent)
            header("X-YouTube-Client-Name", client.clientNameHeader)
            header("X-YouTube-Client-Version", client.clientVersion)
            header("Origin", "https://www.youtube.com")
            header("Accept-Language", "en-US,en;q=0.9")
            visitor?.let { header("X-Goog-Visitor-Id", it) }
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val raw = response.bodyAsText()
        if (response.status.value !in 200..299) {
            throw IllegalStateException(
                "YouTube player request failed for ${client.clientName} (HTTP ${response.status.value})",
            )
        }
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalStateException("YouTube player response was not a JSON object")
        (root["responseContext"] as? JsonObject).strOrNull("visitorData")
            ?.trim()?.takeIf { it.isNotEmpty() }?.let {
                saveClientVisitor(client.clientName, it)
            }
        return parsePlayer(root, videoId, client)
    }

    /**
     * Visitor id for [client]: cached/persisted per client first, then the cheap direct
     * `/visitor_id` endpoint with a short timeout and failure backoff. Falls back to the shared
     * visitor without doing expensive watch-page work on the normal playback path.
     */
    private suspend fun clientVisitor(client: ClientConfig, hl: String, gl: String): String? {
        cachedClientVisitor(client.clientName)?.let { return it }
        val now = nowMs()
        val failureUntil = synchronized(sessionLock) { visitorFailureUntil[client.clientName] ?: 0L }
        if (failureUntil <= now) {
            val fetched = fetchClientVisitor(client, hl, gl)
            if (fetched != null) {
                saveClientVisitor(client.clientName, fetched)
                synchronized(sessionLock) { visitorFailureUntil.remove(client.clientName) }
                return fetched
            }
            synchronized(sessionLock) {
                visitorFailureUntil[client.clientName] = now + VISITOR_FAILURE_BACKOFF_MS
            }
        }
        return sharedVisitor() ?: visitorData
    }

    private suspend fun fetchClientVisitor(client: ClientConfig, hl: String, gl: String): String? {
        return try {
            val body = buildJsonObject {
                put(
                    "context",
                    buildJsonObject {
                        put(
                            "client",
                            buildJsonObject {
                                put("clientName", client.clientName)
                                put("clientVersion", client.clientVersion)
                                put("hl", hl)
                                put("gl", gl)
                            },
                        )
                        put("request", buildJsonObject { put("useSsl", true) })
                        put("user", buildJsonObject { put("lockedSafetyMode", false) })
                    },
                )
            }
            val response = http.post("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false&fields=responseContext.visitorData") {
                timeout {
                    requestTimeoutMillis = 4_000
                    connectTimeoutMillis = 3_000
                    socketTimeoutMillis = 4_000
                }
                header("User-Agent", client.userAgent)
                header("X-YouTube-Client-Name", client.clientNameHeader)
                header("X-YouTube-Client-Version", client.clientVersion)
                header("Accept-Language", "en-US,en;q=0.9")
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            if (response.status.value !in 200..299) return null
            val root = json.parseToJsonElement(response.bodyAsText()) as? JsonObject
            (root?.get("responseContext") as? JsonObject)
                .strOrNull("visitorData")?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun clientContextJson(
        client: ClientConfig,
        hl: String,
        gl: String,
        visitor: String?,
    ): JsonObject = buildJsonObject {
        put("clientName", client.clientName)
        put("clientVersion", client.clientVersion)
        client.deviceMake?.let { put("deviceMake", it) }
        client.deviceModel?.let { put("deviceModel", it) }
        client.androidSdkVersion?.let { put("androidSdkVersion", it) }
        client.platform?.let { put("platform", it) }
        put("osName", client.osName)
        put("osVersion", client.osVersion)
        put("hl", hl)
        put("gl", gl)
        visitor?.let { put("visitorData", it) }
    }

    private fun playerRequestBody(
        client: ClientConfig,
        videoId: String,
        hl: String,
        gl: String,
        visitor: String?,
    ): JsonObject =
        buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put("client", clientContextJson(client, hl, gl, visitor))
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put(
                "playbackContext",
                buildJsonObject {
                    put(
                        "contentPlaybackContext",
                        buildJsonObject { put("html5Preference", "HTML5_PREF_WANTS") },
                    )
                },
            )
        }

    /** "en-US" -> (hl=en, gl=US); missing language falls back to "en", missing region to "US". */
    private fun localeParts(localeTag: String): Pair<String, String> {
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

    private fun parsePlayer(root: JsonObject, videoId: String, client: ClientConfig): YtPlayerResult {
        val playability = root["playabilityStatus"] as? JsonObject
        val details = root["videoDetails"] as? JsonObject
        val streaming = root["streamingData"] as? JsonObject
        return YtPlayerResult(
            videoId = videoId,
            status = playability.str("status"),
            reason = playability.strOrNull("reason"),
            title = details.strOrNull("title"),
            author = details.strOrNull("author"),
            lengthSeconds = details.longValue("lengthSeconds"),
            formats = parseFormats(streaming?.get("formats")),
            adaptiveFormats = parseFormats(streaming?.get("adaptiveFormats")),
            clientName = client.clientName,
            userAgent = client.userAgent,
            hlsManifestUrl = streaming.strOrNull("hlsManifestUrl")?.takeIf { it.isNotBlank() },
            dashManifestUrl = streaming.strOrNull("dashManifestUrl")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseFormats(element: JsonElement?): List<YtStreamFormat> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val itag = obj.intValue("itag") ?: return@mapNotNull null
            val mimeType = obj.strOrNull("mimeType") ?: return@mapNotNull null
            val directUrl = obj.strOrNull("url")?.takeIf { it.isNotBlank() }
            val hasCipher = directUrl == null &&
                (obj.strOrNull("signatureCipher") != null || obj.strOrNull("cipher") != null)
            // Multi-language videos carry `audioTrack: { id, displayName, audioIsDefault }` on
            // each audio adaptiveFormats entry; absent for single-audio responses.
            val audioTrack = obj["audioTrack"] as? JsonObject
            val audioTrackId = audioTrack.strOrNull("id")?.trim()?.takeIf { it.isNotBlank() }
            val audioTrackName = audioTrack.strOrNull("displayName")?.trim()?.takeIf { it.isNotBlank() }
            val audioIsDefault = audioTrack.boolOrNull("audioIsDefault")
            val audioTrackLanguage = audioTrack.strOrNull("language")?.trim()?.takeIf { it.isNotBlank() }
                ?: audioTrack.strOrNull("languageCode")?.trim()?.takeIf { it.isNotBlank() }
                ?: audioTrackLanguageFromId(audioTrackId)
            YtStreamFormat(
                itag = itag,
                url = directUrl,
                mimeType = mimeType,
                bitrate = obj.intValue("bitrate") ?: 0,
                averageBitrate = obj.intValue("averageBitrate"),
                width = obj.intValue("width"),
                height = obj.intValue("height"),
                fps = obj.intValue("fps"),
                qualityLabel = obj.strOrNull("qualityLabel")?.takeIf { it.isNotBlank() },
                audioQuality = obj.strOrNull("audioQuality")?.takeIf { it.isNotBlank() },
                audioSampleRate = obj.intValue("audioSampleRate"),
                audioChannels = obj.intValue("audioChannels"),
                contentLength = obj.longValue("contentLength"),
                approxDurationMs = obj.longValue("approxDurationMs"),
                hasCipher = hasCipher,
                audioTrackId = audioTrackId,
                audioTrackName = audioTrackName,
                audioTrackLanguage = audioTrackLanguage,
                audioIsDefault = audioIsDefault,
            )
        }
    }

    private fun JsonObject?.str(key: String): String = this?.strOrNull(key).orEmpty()

    private fun JsonObject?.strOrNull(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull

    /** Reads a boolean whether the JSON value is a boolean or a "true"/"false" string. */
    private fun JsonObject?.boolOrNull(key: String): Boolean? {
        val primitive = this?.get(key) as? JsonPrimitive ?: return null
        val raw = primitive.contentOrNull?.trim() ?: return null
        return when {
            raw.equals("true", ignoreCase = true) -> true
            raw.equals("false", ignoreCase = true) -> false
            else -> null
        }
    }

    /** Reads an integer whether the JSON value is a number or a numeric string (tolerates "30.0"). */
    private fun JsonObject?.intValue(key: String): Int? {
        val primitive = this?.get(key) as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.doubleOrNull?.toInt()
    }

    /** Reads a long whether the JSON value is a number or a numeric string. */
    private fun JsonObject?.longValue(key: String): Long? {
        val primitive = this?.get(key) as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.doubleOrNull?.toLong()
    }
}

/** 0 = MP4 H.264 (`avc1`), 1 = other MP4 codecs (e.g. AV1), 2 = other containers (e.g. WebM VP9). */
private fun YtStreamFormat.videoFormatRank(): Int {
    val isMp4 = mimeBase.equals("video/mp4", ignoreCase = true)
    val codec = codecs.orEmpty().lowercase()
    return when {
        isMp4 && codec.contains("avc1") -> 0
        isMp4 -> 1
        else -> 2
    }
}
