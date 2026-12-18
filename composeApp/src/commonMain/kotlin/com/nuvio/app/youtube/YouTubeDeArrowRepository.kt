package com.nuvio.app.youtube

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.round
import kotlin.time.Clock

/** DeArrow community branding for one video, prepared for display. Empty values mean "nothing to swap in". */
data class DeArrowBranding(
    val title: String? = null,
    val thumbnailUrl: String? = null,
) {
    val isEmpty: Boolean get() = title.isNullOrBlank() && thumbnailUrl.isNullOrBlank()
}

internal data class DeArrowTitleCandidate(
    val title: String,
    val original: Boolean,
    val votes: Int,
    val locked: Boolean,
    val uuid: String?,
)

internal data class DeArrowThumbnailCandidate(
    val timestampSeconds: Double?,
    val original: Boolean,
    val votes: Int,
    val locked: Boolean,
    val uuid: String?,
)

internal data class DeArrowBrandingPayload(
    val titles: List<DeArrowTitleCandidate> = emptyList(),
    val thumbnails: List<DeArrowThumbnailCandidate> = emptyList(),
    val randomTime: Double? = null,
    val videoDuration: Double? = null,
)

/**
 * DeArrow client and in-memory cache for the shared OneTube UI, mirroring Android's lookup (through
 * MediaServiceCore's DeArrowService): one `GET /api/branding?videoID=<id>` per video, the community
 * title (first non-original entry, `>` markers stripped) and a thumbnail frame URL built from the
 * chosen non-original timestamp (`dearrow-thumb.ajay.app/api/v1/getThumbnail`).
 *
 * Android never re-asks within a session and holds up to 1500 answers; here answers expire after
 * [POSITIVE_TTL_MS] (or [EMPTY_TTL_MS] when the video has no branding), failures back off for
 * [FAILURE_TTL_MS], and at most [MAX_CACHE_ENTRIES] videos are kept. The cache stores whatever the
 * API returned regardless of the DeArrow setting toggles; callers decide what to apply, so
 * switching a toggle on later can use an answer that was already fetched.
 *
 * [request] dedupes in-flight and cached lookups, limits concurrency and pauses on HTTP 429/503
 * (`Retry-After`). Results are published to a Compose snapshot state map ([brandingFor]) so cards
 * that asked for a video's branding recompose on their own; layout never waits on the network.
 */
object YouTubeDeArrowRepository {
    private const val TAG = "DeArrow"
    internal const val BRANDING_ENDPOINT = "https://sponsor.ajay.app/api/branding"
    internal const val THUMBNAIL_ENDPOINT = "https://dearrow-thumb.ajay.app/api/v1/getThumbnail"

    internal const val MAX_CACHE_ENTRIES = 1500
    internal const val POSITIVE_TTL_MS = 60L * 60L * 1000L
    internal const val EMPTY_TTL_MS = 30L * 60L * 1000L
    internal const val FAILURE_TTL_MS = 5L * 60L * 1000L

    private const val MAX_CONCURRENT_REQUESTS = 4
    private const val DEFAULT_RETRY_AFTER_MS = 30_000L
    private const val MIN_RETRY_AFTER_MS = 5_000L
    private const val MAX_RETRY_AFTER_MS = 5L * 60L * 1000L
    private const val USER_AGENT = "NuvioOneTube/1.0 (DeArrow)"

    private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{6,32}$")

    private data class CacheEntry(
        val branding: DeArrowBranding,
        val expiresAtMs: Long,
        val storedAtMs: Long,
    )

    private val lock = SynchronizedObject()
    private val cache = LinkedHashMap<String, CacheEntry>()
    private val inFlight = HashSet<String>()
    private var cooldownUntilMs = 0L

    private val semaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
        }
    }

    private val brandingState = mutableStateMapOf<String, DeArrowBranding>()
    private val settingsRevisionState = mutableStateOf(0)

    /**
     * Bumped by the settings UI whenever a DeArrow toggle changes. Compose callers read this (via
     * the iOS helper) so already-composed cards re-apply or drop branding immediately.
     */
    val settingsRevision: State<Int> get() = settingsRevisionState

    /** Call after changing [YouTubeSettings.deArrowTitles] / [YouTubeSettings.deArrowThumbnails]. */
    fun notifySettingsChanged() {
        settingsRevisionState.value = settingsRevisionState.value + 1
        runCatching { Snapshot.sendApplyNotifications() }
    }

    /**
     * The fetched DeArrow branding for [videoId], or null when nothing has arrived (or the video
     * has none). Reads Compose snapshot state, so call it from composition to be notified when the
     * lookup completes.
     */
    fun brandingFor(videoId: String): DeArrowBranding? = brandingState[videoId]

    /**
     * Asks for DeArrow branding for [videoId] if nobody has yet (or the cached answer expired).
     * Safe to call on every composition: duplicates, fresh cache hits, in-flight lookups, failures
     * in backoff and a server cooldown all return straight away. No-op when both DeArrow settings
     * are off. Never throws.
     */
    fun request(rawVideoId: String) {
        val videoId = rawVideoId.trim()
        if (!VIDEO_ID_PATTERN.matches(videoId)) return
        if (!anySettingEnabled()) return
        if (!claimLookup(videoId)) return
        scope.launch {
            try {
                fetchAndPublish(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                InAppLogger.warn(TAG, "lookup failed for $videoId: ${t.message ?: "error"}")
                publish(videoId, DeArrowBranding(), FAILURE_TTL_MS)
            } finally {
                synchronized(lock) { inFlight.remove(videoId) }
            }
        }
    }

    /** Reserves a lookup slot unless the answer is fresh, already in flight or the server is cooling down. */
    private fun claimLookup(videoId: String): Boolean {
        val now = nowMs()
        return synchronized(lock) {
            val cached = cache[videoId]
            if (cached != null) {
                if (cached.expiresAtMs > now) return@synchronized false
                cache.remove(videoId)
            }
            if (videoId in inFlight) return@synchronized false
            if (now < cooldownUntilMs) return@synchronized false
            inFlight.add(videoId)
            true
        }
    }

    private fun anySettingEnabled(): Boolean =
        YouTubeSettings.deArrowTitles() || YouTubeSettings.deArrowThumbnails()

    private suspend fun fetchAndPublish(videoId: String) = withContext(musicIoDispatcher) {
        semaphore.withPermit {
            val coolingDown = synchronized(lock) { nowMs() < cooldownUntilMs }
            if (!coolingDown) {
                val response = http.get(BRANDING_ENDPOINT) {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    header(HttpHeaders.Accept, "application/json")
                    parameter("videoID", videoId)
                }
                when (val status = response.status.value) {
                    404 -> publish(videoId, DeArrowBranding(), EMPTY_TTL_MS)
                    429, 503 -> {
                        val waitMs = retryAfterMs(response.headers[HttpHeaders.RetryAfter])
                        synchronized(lock) {
                            cooldownUntilMs = maxOf(cooldownUntilMs, nowMs() + waitMs)
                        }
                        publish(videoId, DeArrowBranding(), FAILURE_TTL_MS)
                    }
                    in 200..299 -> {
                        val payload = parseDeArrowPayload(response.bodyAsText())
                            ?: error("unreadable branding response")
                        val branding = buildDeArrowBranding(videoId, payload)
                        publish(
                            videoId = videoId,
                            branding = branding,
                            ttlMs = if (branding.isEmpty) EMPTY_TTL_MS else POSITIVE_TTL_MS,
                        )
                    }
                    else -> error("branding request failed (HTTP $status)")
                }
            }
        }
    }

    private fun publish(videoId: String, branding: DeArrowBranding, ttlMs: Long) {
        val now = nowMs()
        val evicted = ArrayList<String>()
        synchronized(lock) {
            cache[videoId] = CacheEntry(branding, now + ttlMs, now)
            if (cache.size > MAX_CACHE_ENTRIES) {
                val oldestKey = cache.entries.minByOrNull { it.value.storedAtMs }?.key
                if (oldestKey != null && oldestKey != videoId) {
                    cache.remove(oldestKey)
                    evicted.add(oldestKey)
                }
            }
        }
        if (branding.isEmpty) brandingState.remove(videoId) else brandingState[videoId] = branding
        for (key in evicted) brandingState.remove(key)
        if (!branding.isEmpty || evicted.isNotEmpty()) {
            // Results arrive off the main thread; nudge Compose so readers recompose promptly.
            runCatching { Snapshot.sendApplyNotifications() }
        }
    }

    private fun retryAfterMs(header: String?): Long {
        val seconds = header?.trim()?.toLongOrNull()
        val ms = if (seconds != null && seconds > 0L) seconds * 1000L else DEFAULT_RETRY_AFTER_MS
        return ms.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}

// ---- Parsing / selection (pure, mirrors MediaServiceCore's DeArrowService) ---------------------

private val deArrowJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun parseDeArrowPayload(body: String): DeArrowBrandingPayload? {
    val root = runCatching { deArrowJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val titles = (root["titles"] as? JsonArray).orEmpty().mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val title = obj.stringField("title") ?: return@mapNotNull null
        DeArrowTitleCandidate(
            title = title,
            original = obj.booleanField("original") ?: false,
            votes = obj.intField("votes") ?: 0,
            locked = obj.booleanField("locked") ?: false,
            uuid = obj.stringField("UUID") ?: obj.stringField("uuid"),
        )
    }
    val thumbnails = (root["thumbnails"] as? JsonArray).orEmpty().mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        DeArrowThumbnailCandidate(
            timestampSeconds = obj.doubleField("timestamp"),
            original = obj.booleanField("original") ?: false,
            votes = obj.intField("votes") ?: 0,
            locked = obj.booleanField("locked") ?: false,
            uuid = obj.stringField("UUID") ?: obj.stringField("uuid"),
        )
    }
    return DeArrowBrandingPayload(
        titles = titles,
        thumbnails = thumbnails,
        randomTime = root.doubleField("randomTime"),
        videoDuration = root.doubleField("videoDuration"),
    )
}

internal fun buildDeArrowBranding(videoId: String, payload: DeArrowBrandingPayload): DeArrowBranding {
    val title = selectDeArrowTitle(payload.titles)
    val thumbnailUrl = selectDeArrowThumbnail(payload.thumbnails)?.let { candidate ->
        buildDeArrowThumbnailUrl(videoId, candidate.timestampSeconds)
    }
    return DeArrowBranding(title = title, thumbnailUrl = thumbnailUrl)
}

/**
 * Picks the community title: a non-original, non-blank entry, preferring a locked one and then the
 * most votes (the API returns entries in that order already, and Android takes the first
 * non-original one). `>` marks words the DeArrow formatter leaves alone; Android strips the marker,
 * so the text renders cleanly here too.
 */
internal fun selectDeArrowTitle(titles: List<DeArrowTitleCandidate>): String? {
    val best = titles.withIndex()
        .filter { !it.value.original && it.value.title.isNotBlank() }
        .sortedWith(
            compareByDescending<IndexedValue<DeArrowTitleCandidate>> { it.value.locked }
                .thenByDescending { it.value.votes }
                .thenBy { it.index },
        )
        .firstOrNull()
        ?.value
        ?: return null
    return best.title.replace(">", "").trim().takeIf { it.isNotEmpty() }
}

internal fun selectDeArrowThumbnail(thumbnails: List<DeArrowThumbnailCandidate>): DeArrowThumbnailCandidate? =
    thumbnails.withIndex()
        .filter { indexed ->
            val candidate = indexed.value
            !candidate.original &&
                candidate.timestampSeconds != null &&
                candidate.timestampSeconds.isFinite() &&
                candidate.timestampSeconds >= 0.0
        }
        .sortedWith(
            compareByDescending<IndexedValue<DeArrowThumbnailCandidate>> { it.value.locked }
                .thenByDescending { it.value.votes }
                .thenBy { it.index },
        )
        .firstOrNull()
        ?.value

internal fun buildDeArrowThumbnailUrl(videoId: String, timestampSeconds: Double?): String? {
    val timestamp = timestampSeconds ?: return null
    if (!timestamp.isFinite() || timestamp < 0.0) return null
    return "${YouTubeDeArrowRepository.THUMBNAIL_ENDPOINT}?videoID=$videoId&time=${formatDeArrowTimestamp(timestamp)}"
}

/** Seconds with millisecond precision, plain decimal (no locale or scientific notation). */
internal fun formatDeArrowTimestamp(seconds: Double): String {
    val rounded = round(seconds * 1000.0) / 1000.0
    return rounded.toString()
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.booleanField(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.intField(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.doubleField(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull
