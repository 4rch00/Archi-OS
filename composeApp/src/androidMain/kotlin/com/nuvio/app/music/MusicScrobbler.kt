package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * The signed-in Last.fm account. The app key and shared secret that sign requests come from the
 * build (see [MusicBuildConfig.LASTFM_API_KEY]), so the only thing stored here is the username and the
 * session key Last.fm returned at login.
 */
data class LastFmConfig(
    val username: String = "",
    val sessionKey: String = "",
    val enabled: Boolean = false
) {
    val configured: Boolean get() = sessionKey.isNotBlank()

    /** False when this build was compiled without Last.fm API credentials. */
    val available: Boolean
        get() = MusicBuildConfig.LASTFM_API_KEY.isNotBlank() && MusicBuildConfig.LASTFM_SECRET.isNotBlank()
}

/**
 * Something that happened to a track and that a scrobbling service may want to hear about.
 *
 * [MusicScrobbler.onTrackEvent] hands one to every signed-in service, so Last.fm and Libre.fm
 * always see the same thing.
 */
internal sealed interface TrackEvent {
    /** [song] started (or restarted) playing. */
    data class NowPlaying(val song: Song) : TrackEvent

    /** [song] was listened to for long enough to count; it was [positionMs] into [durationMs]. */
    data class Listened(val song: Song, val durationMs: Long, val positionMs: Long) : TrackEvent

    /** [song] was loved or un-loved. */
    data class Loved(val song: Song, val loved: Boolean) : TrackEvent
}

/** A scrobbling service the player's events can be sent to. */
internal interface ScrobbleTarget {
    /** True when the account is signed in and scrobbling is switched on. */
    val active: Boolean
    val tracker: ListenTracker
    fun handle(event: TrackEvent)
}

/** The rules every scrobbling service shares. */
internal object ScrobbleRules {
    /** Tracks shorter than this are never scrobbled. */
    const val MIN_TRACK_MS = 30_000L

    /** A track counts once it passes half its length, or this long, whichever comes first. */
    const val MAX_THRESHOLD_MS = 4 * 60_000L

    /** The offline queue keeps this many listens; the oldest are dropped past it. */
    const val MAX_QUEUE = 500

    /** Last.fm style services refuse listens older than two weeks, so there is no point sending them. */
    const val MAX_AGE_SEC = 14L * 24L * 60L * 60L

    private const val RETRY_BASE_MS = 30_000L
    private const val RETRY_MAX_MS = 30L * 60_000L

    /** How far into a track it counts as a listen, or null when the track is too short to count. */
    fun thresholdMs(durationMs: Long): Long? =
        if (durationMs < MIN_TRACK_MS) null else min(durationMs / 2L, MAX_THRESHOLD_MS)

    /** How long to wait before retry number [attempt] (0 is the first): 30 seconds, doubling, up to 30 minutes. */
    fun retryDelayMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 16)
        return min(RETRY_BASE_MS shl shift, RETRY_MAX_MS)
    }
}

/** What a [ListenTracker] wants done after looking at the player. */
internal enum class ListenSignal { NOW_PLAYING, SCROBBLE }

/**
 * Turns player state into "announce this track" and "count this listen" signals, one per song
 * play. Every service owns one, so a service switched on halfway through a song still scrobbles it.
 */
internal class ListenTracker {
    private var announcedId: String? = null
    private var scrobbledId: String? = null
    private var lastSongId: String? = null
    private var lastPositionMs = 0L

    @Synchronized
    fun reset() {
        announcedId = null
        scrobbledId = null
    }

    @Synchronized
    fun update(songId: String, isPlaying: Boolean, positionMs: Long, durationMs: Long): List<ListenSignal> {
        if (songId != lastSongId) {
            lastSongId = songId
            lastPositionMs = 0L
            announcedId = null
            scrobbledId = null
        }
        if (positionMs + 5_000L < lastPositionMs) {
            // A manual seek to the top (or repeat-one) is a fresh listen.
            announcedId = null
            scrobbledId = null
        }
        lastPositionMs = positionMs
        val signals = ArrayList<ListenSignal>(2)
        if (isPlaying && announcedId != songId) {
            announcedId = songId
            scrobbledId = null
            signals += ListenSignal.NOW_PLAYING
        }
        if (scrobbledId == songId || !isPlaying) return signals
        val threshold = ScrobbleRules.thresholdMs(durationMs) ?: return signals
        if (positionMs >= threshold) {
            scrobbledId = songId
            signals += ListenSignal.SCROBBLE
        }
        return signals
    }
}

/** One listen waiting to be sent. */
internal data class QueuedScrobble(
    val artist: String,
    val title: String,
    val album: String? = null,
    val trackNumber: Int? = null,
    val durationSec: Long = 0L,
    /** Unix time, in seconds, the track started playing. */
    val timestampSec: Long
)

/** Saves the offline queue as one JSON string. */
internal object ScrobbleQueueCodec {
    fun encode(items: List<QueuedScrobble>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("a", item.artist)
                    put("t", item.title)
                    item.album?.let { put("al", it) }
                    item.trackNumber?.let { put("n", it) }
                    put("d", item.durationSec)
                    put("ts", item.timestampSec)
                }
            )
        }
        return array.toString()
    }

    /** Reads a saved queue. A damaged or missing string gives an empty queue, and bad rows are skipped. */
    fun decode(raw: String?): List<QueuedScrobble> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<QueuedScrobble>(array.length())
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val artist = row.optString("a")
            val title = row.optString("t")
            val timestamp = row.optLong("ts", 0L)
            if (artist.isBlank() || title.isBlank() || timestamp <= 0L) continue
            out += QueuedScrobble(
                artist = artist,
                title = title,
                album = row.optString("al").takeIf { it.isNotBlank() },
                trackNumber = if (row.has("n")) row.optInt("n").takeIf { it > 0 } else null,
                durationSec = row.optLong("d", 0L),
                timestampSec = timestamp
            )
        }
        return out
    }
}

/** The offline queue of listens that could not be sent yet, kept in [storeProvider]'s preferences. */
internal class ScrobbleQueue(
    private val storeProvider: () -> SharedPreferences?,
    private val storeKey: String = "scrobble_queue"
) {
    private val lock = Any()
    private val items = ArrayList<QueuedScrobble>()
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        val store = storeProvider() ?: return
        items.clear()
        items.addAll(ScrobbleQueueCodec.decode(store.getString(storeKey, null)))
        loaded = true
    }

    private fun persist() {
        storeProvider()?.edit()?.putString(storeKey, ScrobbleQueueCodec.encode(items))?.apply()
    }

    fun add(entry: QueuedScrobble) {
        synchronized(lock) {
            ensureLoaded()
            items += entry
            while (items.size > ScrobbleRules.MAX_QUEUE) items.removeAt(0)
            persist()
        }
    }

    fun first(): QueuedScrobble? = synchronized(lock) {
        ensureLoaded()
        items.firstOrNull()
    }

    fun removeFirst() {
        synchronized(lock) {
            ensureLoaded()
            if (items.isNotEmpty()) {
                items.removeAt(0)
                persist()
            }
        }
    }

    /** Drops listens too old to be accepted. */
    fun pruneStale(nowSec: Long) {
        synchronized(lock) {
            ensureLoaded()
            if (items.removeAll { nowSec - it.timestampSec > ScrobbleRules.MAX_AGE_SEC }) persist()
        }
    }

    fun clear() {
        synchronized(lock) {
            items.clear()
            loaded = true
            persist()
        }
    }

    /** Forgets what was read, so the next use reads the store again (after the account changed). */
    fun forget() {
        synchronized(lock) {
            items.clear()
            loaded = false
        }
    }

    val size: Int get() = synchronized(lock) {
        ensureLoaded()
        items.size
    }
}

/** A Last.fm style service answered with `{"error": code, "message": ...}`. */
internal class ScrobbleApiException(val code: Int, message: String) : IOException(message)

/** A Last.fm style service answered with an HTTP failure and no error body. */
internal class ScrobbleHttpException(val status: Int, message: String) : IOException(message)

internal enum class ScrobbleFailure {
    /** Try again later: the network or the service had a hiccup. */
    RETRY,

    /** Retrying cannot help; throw this listen away. */
    DROP,

    /** The saved session no longer works; keep the queue and ask the user to sign in again. */
    SESSION_EXPIRED
}

/** Decides what to do with a listen whose send failed with [error]. */
internal fun classifyScrobbleFailure(error: Throwable): ScrobbleFailure = when (error) {
    is ScrobbleApiException -> when (error.code) {
        // Invalid session key, authentication failed.
        4, 9 -> ScrobbleFailure.SESSION_EXPIRED
        // Operation failed, service offline, temporarily unavailable, rate limit exceeded.
        8, 11, 16, 29 -> ScrobbleFailure.RETRY
        else -> ScrobbleFailure.DROP
    }
    is ScrobbleHttpException ->
        if (error.status >= 500 || error.status == 429 || error.status == 408) ScrobbleFailure.RETRY else ScrobbleFailure.DROP
    is IOException -> ScrobbleFailure.RETRY
    else -> ScrobbleFailure.DROP
}

/**
 * Reads one answer from a Last.fm style API and returns its body, or throws.
 *
 * These services report failures inside the body as `{"error":..,"message":..}`, sometimes with an
 * HTTP 4xx status and sometimes with 200, so the body is read first. [service] names the service in
 * messages the user may see.
 */
internal fun parseScrobbleResponse(status: Int, body: String, service: String): String {
    if (body.contains("\"error\"")) {
        val error = runCatching { JSONObject(body) }.getOrNull()
        if (error != null && error.has("error")) {
            val message = error.optString("message").ifBlank { "$service rejected the request." }
            throw ScrobbleApiException(error.optInt("error", 0), message)
        }
    }
    if (status !in 200..299) {
        throw ScrobbleHttpException(status, "$service returned HTTP $status.")
    }
    return body
}

/** Last.fm's signature: MD5 over the sorted `key + value` pairs followed by the shared secret. */
internal fun audioscrobblerSignature(params: Map<String, String>, secret: String): String {
    val raw = params.toSortedMap().entries.joinToString("") { (key, value) -> key + value } + secret
    return MessageDigest.getInstance("MD5")
        .digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

internal fun nowPlayingParams(apiKey: String, sessionKey: String, entry: QueuedScrobble): LinkedHashMap<String, String> {
    val params = linkedMapOf(
        "method" to "track.updateNowPlaying",
        "api_key" to apiKey,
        "sk" to sessionKey,
        "artist" to entry.artist,
        "track" to entry.title
    )
    entry.album?.takeIf { it.isNotBlank() }?.let { params["album"] = it }
    entry.trackNumber?.let { params["trackNumber"] = it.toString() }
    return params
}

internal fun scrobbleParams(apiKey: String, sessionKey: String, entry: QueuedScrobble): LinkedHashMap<String, String> {
    val params = linkedMapOf(
        "method" to "track.scrobble",
        "api_key" to apiKey,
        "sk" to sessionKey,
        "artist" to entry.artist,
        "track" to entry.title,
        "timestamp" to entry.timestampSec.toString()
    )
    if (entry.durationSec > 0L) params["duration"] = entry.durationSec.toString()
    entry.album?.takeIf { it.isNotBlank() }?.let { params["album"] = it }
    entry.trackNumber?.let { params["trackNumber"] = it.toString() }
    return params
}

internal fun loveParams(
    apiKey: String,
    sessionKey: String,
    artist: String,
    title: String,
    loved: Boolean
): LinkedHashMap<String, String> = linkedMapOf(
    "method" to if (loved) "track.love" else "track.unlove",
    "api_key" to apiKey,
    "sk" to sessionKey,
    "artist" to artist,
    "track" to title
)

/** A song as a listen that started [positionMs] before [nowSec]. */
internal fun Song.toQueuedScrobble(durationMs: Long, positionMs: Long, nowSec: Long): QueuedScrobble =
    QueuedScrobble(
        artist = artist,
        title = title,
        album = albumName?.takeIf { it.isNotBlank() },
        trackNumber = trackNumber,
        durationSec = (durationMs / 1000L).coerceAtLeast(1L),
        timestampSec = (nowSec - positionMs.coerceAtLeast(0L) / 1000L).coerceAtLeast(1L)
    )

internal object ScrobbleHttp {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

/**
 * Talks to one Last.fm style service: signs and sends calls, keeps the offline queue, and retries
 * with growing waits when the network or the service is down.
 */
internal class ScrobbleService(
    private val label: String,
    private val endpoint: String,
    private val apiKey: () -> String,
    private val secret: () -> String,
    private val sessionKey: () -> String,
    private val isActive: () -> Boolean,
    private val queue: ScrobbleQueue,
    private val scope: CoroutineScope,
    private val onSessionExpired: () -> Unit = {}
) {
    val tracker = ListenTracker()

    private val flushMutex = Mutex()
    private val retryPending = AtomicBoolean(false)

    @Volatile
    private var attempt = 0

    /** Sends one signed call and returns its body. Blocks, so call it off the main thread. */
    fun call(params: Map<String, String>): String {
        val secretValue = secret()
        val signed = params.toMutableMap()
        signed["api_sig"] = audioscrobblerSignature(params, secretValue)
        val form = FormBody.Builder().apply {
            signed.forEach { (key, value) -> add(key, value) }
            add("format", "json")
        }.build()
        val request = Request.Builder()
            .url(endpoint)
            .post(form)
            .header("User-Agent", "NuvioOne/1.0")
            .build()
        ScrobbleHttp.client.newCall(request).execute().use { response ->
            return parseScrobbleResponse(response.code, response.body?.string().orEmpty(), label)
        }
    }

    fun handle(event: TrackEvent) {
        when (event) {
            is TrackEvent.NowPlaying -> nowPlaying(event.song)
            is TrackEvent.Listened -> submit(
                event.song.toQueuedScrobble(event.durationMs, event.positionMs, System.currentTimeMillis() / 1000L)
            )
            is TrackEvent.Loved -> love(event.song, event.loved)
        }
    }

    private fun nowPlaying(song: Song) {
        val entry = song.toQueuedScrobble(0L, 0L, System.currentTimeMillis() / 1000L)
        scope.launch {
            runCatching { call(nowPlayingParams(apiKey(), sessionKey(), entry)) }
                .onFailure { Log.w(TAG, "$label now playing failed: ${it.message}") }
        }
    }

    private fun love(song: Song, loved: Boolean) {
        scope.launch {
            runCatching { call(loveParams(apiKey(), sessionKey(), song.artist, song.title, loved)) }
                .onFailure { Log.w(TAG, "$label love failed: ${it.message}") }
        }
    }

    /** Queues a listen and tries to send everything that is waiting. */
    fun submit(entry: QueuedScrobble) {
        queue.add(entry)
        flush()
    }

    /** Forgets every waiting listen, for when the account signs out. */
    fun clearQueue() {
        queue.clear()
        attempt = 0
    }

    /** Tries to send what is waiting in the queue. Safe to call often. */
    fun flush() {
        scope.launch { flushNow() }
    }

    private suspend fun flushNow() {
        flushMutex.withLock {
            while (isActive()) {
                queue.pruneStale(System.currentTimeMillis() / 1000L)
                val entry = queue.first() ?: return
                val failure = try {
                    call(scrobbleParams(apiKey(), sessionKey(), entry))
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    error
                }
                if (failure == null) {
                    queue.removeFirst()
                    attempt = 0
                    continue
                }
                when (classifyScrobbleFailure(failure)) {
                    ScrobbleFailure.DROP -> {
                        Log.w(TAG, "$label dropped a listen: ${failure.message}")
                        queue.removeFirst()
                    }
                    ScrobbleFailure.RETRY -> {
                        Log.w(TAG, "$label will retry: ${failure.message}")
                        scheduleRetry()
                        return
                    }
                    ScrobbleFailure.SESSION_EXPIRED -> {
                        Log.w(TAG, "$label session no longer valid: ${failure.message}")
                        onSessionExpired()
                        return
                    }
                }
            }
        }
    }

    private fun scheduleRetry() {
        if (!retryPending.compareAndSet(false, true)) return
        val wait = ScrobbleRules.retryDelayMs(attempt)
        attempt += 1
        scope.launch {
            delay(wait)
            retryPending.set(false)
            flushNow()
        }
    }

    private companion object {
        const val TAG = "MusicScrobbler"
    }
}

/**
 * Last.fm scrobbling for the Music section.
 *
 * The user signs in with their Last.fm username and password once; [login] exchanges those for a
 * session key through `auth.getMobileSession` and stores only that key. A track is scrobbled once
 * it passes half its duration (or four minutes, whichever comes first) and is at least 30 seconds
 * long. Listens that cannot be sent right away wait in an offline queue and are retried.
 *
 * The player is watched here, and every event goes through [onTrackEvent] so Last.fm and Libre.fm
 * (see [MusicLibreFm]) share the same fan-out.
 */
object MusicScrobbler {
    private const val TAG = "MusicScrobbler"
    /** Pre-encryption file; read once by [MusicSecurePreferences] and then removed. */
    private const val LEGACY_PREFS = "nuvio_music_lastfm"
    private const val SECURE_PREFS = "nuvio_music_lastfm_secure"
    private const val PLAIN_PREFS = "nuvio_music_lastfm_plain"
    private const val KEY_USERNAME = "username"
    private const val KEY_SESSION = "session_key"
    private const val KEY_ENABLED = "enabled"
    private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"

    private val _config = MutableStateFlow(LastFmConfig())
    val config: StateFlow<LastFmConfig> = _config.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var prefs: SharedPreferences? = null
    private var started = false

    private val service = ScrobbleService(
        label = "Last.fm",
        endpoint = ENDPOINT,
        apiKey = { MusicBuildConfig.LASTFM_API_KEY.trim() },
        secret = { MusicBuildConfig.LASTFM_SECRET.trim() },
        sessionKey = { _config.value.sessionKey },
        isActive = { _config.value.let { it.enabled && it.configured } && MusicBuildConfig.LASTFM_SECRET.isNotBlank() },
        queue = ScrobbleQueue({ prefs }),
        scope = scope
    )

    private val lastFmTarget = object : ScrobbleTarget {
        override val active: Boolean
            get() = _config.value.let { it.enabled && it.configured }
        override val tracker: ListenTracker get() = service.tracker
        override fun handle(event: TrackEvent) {
            if (active) service.handle(event)
        }
    }

    @Synchronized
    fun init(context: Context) {
        val app = context.applicationContext
        val store = MusicSecurePreferences.open(app, SECURE_PREFS, PLAIN_PREFS, LEGACY_PREFS)
        prefs = store
        val username = store.getString(KEY_USERNAME, "").orEmpty()
        // Older builds stored a session key without an account name. That key was signed with a
        // different app credential and can no longer be used, so don't pretend it is signed in.
        val sessionKey = store.getString(KEY_SESSION, "").orEmpty().takeIf { username.isNotBlank() }.orEmpty()
        _config.value = LastFmConfig(
            username = username,
            sessionKey = sessionKey,
            enabled = store.getBoolean(KEY_ENABLED, false)
        )
        if (sessionKey.isBlank() && store.contains(KEY_SESSION)) {
            store.edit().remove(KEY_SESSION).remove(KEY_ENABLED).apply()
        }
        MusicLibreFm.init(app)
        if (!started) {
            started = true
            observePlayback()
            // Anything left in the queue from an earlier run goes out now.
            service.flush()
        }
    }

    /**
     * Signs in with Last.fm and enables scrobbling.
     *
     * Returns the account name on success, or a failure carrying the message Last.fm returned.
     */
    suspend fun login(context: Context, username: String, password: String): Result<String> =
        withContext(Dispatchers.IO) {
            val apiKey = MusicBuildConfig.LASTFM_API_KEY.trim()
            val secret = MusicBuildConfig.LASTFM_SECRET.trim()
            if (apiKey.isBlank() || secret.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Last.fm login isn't configured for this build.")
                )
            }
            val name = username.trim()
            if (name.isBlank() || password.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter your Last.fm username and password.")
                )
            }
            runCatching {
                val body = service.call(
                    linkedMapOf(
                        "method" to "auth.getMobileSession",
                        "api_key" to apiKey,
                        "username" to name,
                        "password" to password
                    )
                )
                val session = JSONObject(body).getJSONObject("session")
                val account = session.optString("name").takeIf { it.isNotBlank() } ?: name
                val key = session.getString("key")
                saveSession(context, account, key, enabled = true)
                account
            }
        }

    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled && !_config.value.configured) return
        init(context)
        val updated = _config.value.copy(enabled = enabled)
        _config.value = updated
        prefs?.edit()
            ?.putBoolean(KEY_ENABLED, enabled)
            ?.apply()
        service.tracker.reset()
        if (enabled) service.flush()
    }

    fun logout(context: Context) {
        init(context)
        _config.value = LastFmConfig()
        prefs?.edit()?.clear()?.apply()
        service.clearQueue()
        service.tracker.reset()
    }

    private fun saveSession(context: Context, username: String, sessionKey: String, enabled: Boolean) {
        init(context)
        val updated = LastFmConfig(
            username = username,
            sessionKey = sessionKey,
            enabled = enabled
        )
        _config.value = updated
        prefs?.edit()
            ?.putString(KEY_USERNAME, updated.username)
            ?.putString(KEY_SESSION, updated.sessionKey)
            ?.putBoolean(KEY_ENABLED, updated.enabled)
            ?.apply()
        service.tracker.reset()
        service.flush()
    }

    /**
     * Sends [event] to every signed-in scrobbling service (Last.fm and Libre.fm). Services that
     * are signed out or switched off ignore it.
     */
    internal fun onTrackEvent(event: TrackEvent) {
        lastFmTarget.handle(event)
        MusicLibreFm.target.handle(event)
    }

    /** Loves or un-loves [song] on every signed-in service. */
    internal fun onTrackLoved(song: Song, loved: Boolean) = onTrackEvent(TrackEvent.Loved(song, loved))

    private fun observePlayback() {
        scope.launch {
            MusicPlayer.state.collect { state ->
                val song = state.song ?: return@collect
                drive(lastFmTarget, song, state.isPlaying, state.positionMs, state.durationMs)
                drive(MusicLibreFm.target, song, state.isPlaying, state.positionMs, state.durationMs)
            }
        }
    }

    /** Lets one service's [ListenTracker] look at the player and act on what it says. */
    private fun drive(target: ScrobbleTarget, song: Song, isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        // A radio station is not a song.
        if (!target.active || song.videoId.startsWith("radio:")) return
        target.tracker.update(song.videoId, isPlaying, positionMs, durationMs).forEach { signal ->
            target.handle(
                when (signal) {
                    ListenSignal.NOW_PLAYING -> TrackEvent.NowPlaying(song)
                    ListenSignal.SCROBBLE -> TrackEvent.Listened(song, durationMs, positionMs)
                }
            )
        }
    }

    /**
     * Last.fm's signature is MD5 over the alphabetically sorted `key + value` pairs followed by
     * the shared secret. The `format` and `callback` keys are never part of it.
     */
    internal fun signature(params: Map<String, String>, secret: String): String =
        audioscrobblerSignature(params, secret)
}
