// Adapted from Mochy Music's Monochrome module (https://github.com/realidkroo/Mochy-Music), GPL-3.0. Lossless streams come from Monochrome (https://monochrome.st), a third-party service.

package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** A server Monochrome plays lossless audio from, as the settings list shows it. */
data class MonochromeServer(val url: String, val name: String, val builtIn: Boolean)

/** Why a link wasn't added as a Monochrome server. */
enum class MonochromeServerProblem { NotALink, Unreachable, NotAServer, AlreadyAdded }

/** What the connection check found. */
enum class MonochromeConnection { Reachable, Busy, Unreachable }

/**
 * Supplies the token of a site's bot check once it has been passed. The app runs the check page
 * in a web view it shows the listener and returns the value of [tokenField]; null means nobody
 * passed it. Without one, Monochrome sessions can't start and gated lookups fail soft.
 */
fun interface MonochromeChallenge {
    suspend fun token(pageUrl: String, tokenField: String): String?
}

/** A request this module makes. Tests replace the transport that sends it. */
internal class MonochromeRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
    /** How many body bytes to read at most, so a stream's head comes back without the whole file. */
    val maxBytes: Int = Int.MAX_VALUE,
)

internal class MonochromeResponse(
    val code: Int,
    val body: ByteArray,
    private val headers: Map<String, String>,
) {
    val ok: Boolean get() = code in 200..299
    val text: String get() = body.decodeToString()

    /** Header names are kept lowercase, so lookups are case-blind. */
    fun header(name: String): String? = headers[name.lowercase()]
}

/**
 * Lossless FLAC from Monochrome, as a source for the Music section.
 *
 * Off by default. When it's on, [resolve] looks a song up in Monochrome's catalogue, matches it
 * with [TrackMatcher], opens its stream and checks the file really is FLAC from its first bytes.
 * Every failure, including a rate limit, a missing song or a server that doesn't answer, comes
 * back as null so the caller can move on to its next source.
 *
 * Three kinds of server are understood: Monochrome's conductor v2 API, its older track streamer,
 * and the audio relay some forks run. Links people add are tried before the built-in server.
 */
object MusicMonochrome {
    private const val TAG = "MusicMonochrome"
    private const val PREFS_NAME = "music_monochrome"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_SERVERS = "servers"
    private const val KEY_SESSION_VALUE = "session_value"
    private const val KEY_SESSION_EXPIRES = "session_expires"
    private const val KEY_FAILED_CHECKS = "failed_checks"
    private const val KEY_LAST_FAILED_AT = "last_failed_at"
    private const val USER_AGENT = "NuvioOne/1.0"
    private const val SOURCE_NAME = "Monochrome"
    private const val MIME_FLAC = "audio/flac"
    private const val CHALLENGE_URL = "https://monochrome.st/challenge"
    private const val TURNSTILE_FIELD = "cf-turnstile-response"
    private const val SESSION_URL = "https://conductor.monochrome.st/session"
    private const val SEARCH_LIMIT = 8
    private const val MAX_QUERIES = 2
    private const val MAX_CANDIDATES = 3
    private const val MAX_PLAY_ATTEMPTS = 3
    private const val HEAD_BYTES = 42
    private const val DEFAULT_RETRY_AFTER_S = 5L
    private const val MAX_RETRY_AFTER_S = 300L
    private const val UNREACHABLE_RETRY_MS = 10L * 60 * 1000
    private const val MISS_MEMORY_MS = 30L * 60 * 1000
    // a song that starts on its own gives Monochrome a few seconds, then plays from YouTube; one the listener chose
    // to hear from Monochrome waits long enough for the check to be tapped
    private const val QUICK_BUDGET_MS = 5_000L
    private const val PATIENT_BUDGET_MS = 40_000L
    private const val QUICK_CHECK_WAIT_MS = 2_500L
    private const val PATIENT_CHECK_WAIT_MS = 30_000L
    // after a start that ran out of time, the next songs go straight to YouTube for this long
    private const val SLOW_PAUSE_MS = 60_000L
    // renewed only when it is nearly out, so the check does not come round while a song is playing
    private const val RENEW_AHEAD_S = 3L * 60
    private const val NO_SESSION_S = 40L * 60
    private const val MAX_SCRIPTS = 8
    private const val MAX_CANDIDATE_LINKS = 8

    // a failed session check rests longer each time, so a phone that keeps asking doesn't run the check for every song
    private val CHECK_REST_MS = longArrayOf(0L, 5 * 60_000L, 30 * 60_000L, 2 * 60 * 60_000L, 6 * 60 * 60_000L)

    // the hosts monochrome's own site adds the session to
    private val SESSION_HOSTS = setOf(
        "conductor.monochrome.st",
        "apiv2.monochrome.st",
        "apiv2n2.monochrome.st",
        "search-api.monochrome.st",
        "tracks.monochrome.st",
        "senl.monochrome.st",
    )

    private val API_HEADERS = mapOf("Accept" to "application/json", "User-Agent" to USER_AGENT)
    private val STREAM_HEADERS = mapOf("User-Agent" to USER_AGENT)
    private val RELAY_HEADERS = API_HEADERS + ("X-Relay-Client" to "relay/2")
    private val RANGE_HEADERS = mapOf("Range" to "bytes=0-${HEAD_BYTES - 1}")

    private val DEFAULT_SERVER = ServerRecord("https://conductor.monochrome.st", ServerKind.Conductor, "conductor.monochrome.st")

    // a bare & between artists, so a name like Simon & Garfunkel keeps its spaced one
    private val RelayArtistJoin = Regex("""(?<! )&(?! )""")
    private val ScriptSrc = Regex("""<script[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ModulePreloadHref = Regex(
        """<link[^>]+rel=["']modulepreload["'][^>]+href=["']([^"']+)["']|<link[^>]+href=["']([^"']+)["'][^>]+rel=["']modulepreload["']""",
        RegexOption.IGNORE_CASE,
    )
    private val ServerLink = Regex("""https://[a-z0-9-]+(?:\.[a-z0-9-]+)+""")

    private enum class ServerKind { Conductor, Streamer, Relay }

    private data class ServerRecord(val url: String, val kind: ServerKind, val name: String)

    /** What monochrome's api handed out after its check: the value calls carry as s, and when it runs out, in unix seconds. */
    private class Session(val value: String, val expiresAt: Long)

    /** A catalogue row as Monochrome's search returns it. */
    internal class CatalogTrack(
        val id: String,
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long?,
    )

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var enabledFlag = false

    // the servers people added, tried before the built-in one since they were added for a reason
    @Volatile
    private var added: List<ServerRecord> = emptyList()

    private val all: List<ServerRecord> get() = added + DEFAULT_SERVER

    @Volatile
    private var session: Session? = null

    private val sessionLock = Mutex()
    // the check runs here, not in whoever asked for it, so a song that stopped waiting still gets the session the check earns
    private val checkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // guarded by sessionLock
    private var checking: Deferred<Session?>? = null

    @Volatile
    private var quickPausedUntil = 0L

    /** Marks a lookup the listener asked for, which is worth waiting on. */
    private class PatientLookup : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<PatientLookup>
    }
    // guarded by sessionLock
    private var failedChecks = 0
    private var lastFailedAt = 0L

    private val rateLimitedUntil = ConcurrentHashMap<String, Long>()
    private val downSince = ConcurrentHashMap<String, Long>()
    private val misses = ConcurrentHashMap<String, Long>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Supplies the bot check's token for a new session. Set by the app; null until it is. */
    @Volatile
    var challenge: MonochromeChallenge? = null

    /** Sends one request, blocking. Tests replace it with a fake server. */
    internal var transport: (MonochromeRequest) -> MonochromeResponse = { request -> sendOverHttp(request) }

    // playback reports go off the critical path, so reporting never holds up a song's start; tests run them inline
    internal var runReport: (() -> Unit) -> Unit = { block ->
        thread(name = "MonochromeReport", isDaemon = true, block = block)
    }

    /** Off until someone turns it on in Music settings. */
    var enabled: Boolean
        get() = enabledFlag
        set(value) {
            enabledFlag = value
            // turning it on is a fresh start: the checks that failed before no longer hold it back
            if (value) {
                failedChecks = 0
                lastFailedAt = 0L
            }
            val editor = prefs?.edit()
            if (editor != null) {
                editor.putBoolean(KEY_ENABLED, value)
                if (value) editor.putInt(KEY_FAILED_CHECKS, 0).putLong(KEY_LAST_FAILED_AT, 0L)
                editor.apply()
            }
        }

    /** Reads the saved switch and server list. Call once, before the first lookup. */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        enabledFlag = store.getBoolean(KEY_ENABLED, false)
        added = readServers(store.getString(KEY_SERVERS, null))
        // a session that was earned is kept across restarts, and so is how often the check has failed, so a cold start
        // does not ask for the check again while the last session is still good
        val savedValue = store.getString(KEY_SESSION_VALUE, null).orEmpty()
        val savedExpires = store.getLong(KEY_SESSION_EXPIRES, 0L)
        if (savedValue.isNotEmpty() && savedExpires > nowSeconds()) session = Session(savedValue, savedExpires)
        failedChecks = store.getInt(KEY_FAILED_CHECKS, 0)
        lastFailedAt = store.getLong(KEY_LAST_FAILED_AT, 0L)
        // the site check runs in a web view of the app; a session can't start without its token
        if (challenge == null) challenge = MusicWebCheck.challengeFor(context)
    }

    /** The built-in server first in the list, then the ones people added. */
    val servers: List<MonochromeServer>
        get() = all.map { MonochromeServer(it.url, it.name, builtIn = it.url == DEFAULT_SERVER.url) }

    /**
     * A lossless stream for one song, or null when Monochrome is off, doesn't have the song, or
     * anything goes wrong. [videoId] is the song's own id; it is carried onto the result so the
     * resolver keys it the same way as every other stream.
     */
    suspend fun resolve(
        videoId: String,
        title: String,
        artist: String,
        durationMs: Long?,
        album: String? = null,
        patient: Boolean = false,
    ): ResolvedMusicStream? {
        if (!enabled) return null
        // a start that ran out of time a moment ago means Monochrome is slow now; the next songs don't wait on it
        if (!patient && System.currentTimeMillis() < quickPausedUntil) return null
        return try {
            var finished = false
            val url = withTimeoutOrNull(if (patient) PATIENT_BUDGET_MS else QUICK_BUDGET_MS) {
                withContext(if (patient) PatientLookup() else kotlin.coroutines.EmptyCoroutineContext) {
                    findStream(title, artist, durationMs, album)
                }.also { finished = true }
            }
            if (!finished && !patient) quickPausedUntil = System.currentTimeMillis() + SLOW_PAUSE_MS
            MusicTrace.note("mono", "$videoId ${if (url != null) "found" else if (finished) "not available" else "timed out"}")
            url?.let {
                ResolvedMusicStream(
                    videoId = videoId,
                    url = it,
                    headers = STREAM_HEADERS,
                    mimeType = MIME_FLAC,
                    sourceName = SOURCE_NAME,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Log.w(TAG, "Monochrome lookup failed: ${failed.javaClass.simpleName}")
            null
        }
    }

    /**
     * Asks every server once whether it answers. Busy means the only answers were rate limits.
     * Any HTTP answer below 500 counts as reachable, since a server that wants a session still answers.
     */
    suspend fun checkConnection(): MonochromeConnection {
        var busy = false
        for (server in all) {
            val response = send(searchRequest(server, "test", 1))
            if (response == null || response.code >= 500) {
                markDown(server.url)
                continue
            }
            if (response.code == 429) {
                recordRateLimit(server.url, response)
                busy = true
                continue
            }
            clearDown(server.url)
            return MonochromeConnection.Reachable
        }
        return if (busy) MonochromeConnection.Busy else MonochromeConnection.Unreachable
    }

    /**
     * Adds a server from a pasted link. A server's own link answers a search, and a site's link
     * doesn't, so for a site its page and scripts are read for the server it plays from. Only
     * https links are accepted.
     */
    suspend fun addServer(link: String): MonochromeServerProblem? {
        val (base, origin) = linkParts(link) ?: return MonochromeServerProblem.NotALink
        val direct = listOf(base, origin).distinct().firstNotNullOfOrNull { identify(it) }
        val found = direct ?: run {
            val page = send(MonochromeRequest(origin, headers = STREAM_HEADERS))
                ?: return MonochromeServerProblem.Unreachable
            if (!page.ok) return MonochromeServerProblem.NotAServer
            serverInSite(origin, page.text)?.copy(name = hostOf(origin))
        } ?: return MonochromeServerProblem.NotAServer
        if (all.any { it.url == found.url }) return MonochromeServerProblem.AlreadyAdded
        added = added + found
        saveServers()
        clearDown(found.url)
        return null
    }

    fun removeServer(url: String) {
        added = added.filterNot { it.url == url }
        saveServers()
        downSince.remove(url)
        rateLimitedUntil.remove(url)
        misses.keys.removeIf { it.startsWith("$url|") }
    }

    // ---- lookup ----------------------------------------------------------------------------------

    private suspend fun findStream(title: String, artist: String, durationMs: Long?, album: String?): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val target = TrackMatcher.Target(
            title = title,
            artist = artist,
            durationSec = durationMs?.let { (it / 1000L).toInt() }?.takeIf { it > 0 },
            album = album,
        )
        val queries = TrackMatcher.queries(target).take(MAX_QUERIES)
        if (queries.isEmpty()) return null

        for (server in usableServers()) {
            val missKey = "${server.url}|${target.title.lowercase()}|${target.artist.lowercase()}"
            val missedAt = misses[missKey]
            if (missedAt != null && System.currentTimeMillis() - missedAt < MISS_MEMORY_MS) continue

            var answered = false
            searching@ for (query in queries) {
                // a server that asked us to slow down gets no more calls for this song
                if (rateLimitRemainingS(server.url) > 0L) break
                val tracks = search(server, query) ?: continue
                answered = true
                val byId = tracks.associateBy { it.id }
                val ranked = TrackMatcher.ranked(tracks.map { it.toSong() }, target).take(MAX_CANDIDATES)
                for (song in ranked) {
                    if (rateLimitRemainingS(server.url) > 0L) break@searching
                    val track = byId[song.videoId] ?: continue
                    openStream(server, track.id)?.let { return it }
                }
            }
            if (answered && rateLimitRemainingS(server.url) == 0L) misses[missKey] = System.currentTimeMillis()
        }
        return null
    }

    /** Servers not rate limited right now, leaving out the ones that failed lately unless that's all there is. */
    private fun usableServers(): List<ServerRecord> {
        val free = all.filter { rateLimitRemainingS(it.url) == 0L }
        return free.filter { !isDown(it) }.ifEmpty { free }
    }

    private suspend fun search(server: ServerRecord, query: String): List<CatalogTrack>? {
        val first = send(searchRequest(server, query, SEARCH_LIMIT, liveSession()?.value.takeIf { needsSession(server) })) ?: run {
            markDown(server.url)
            return null
        }
        var response = first
        if (response.code == 401 && server.kind == ServerKind.Conductor && needsSession(server)) {
            forgetSession()
            val fresh = sessionFor() ?: return null
            response = send(searchRequest(server, query, SEARCH_LIMIT, fresh.value)) ?: return null
        }
        if (response.code == 429) {
            recordRateLimit(server.url, response)
            return null
        }
        if (!response.ok) return null
        clearDown(server.url)
        return tracksIn(server.kind, response.text)
    }

    /** Asks the server for a playable link to the track, then checks the file's first bytes are FLAC. */
    private suspend fun openStream(server: ServerRecord, id: String): String? = when (server.kind) {
        ServerKind.Conductor -> openConductor(server, id)
        ServerKind.Streamer -> openStreamer(server, id)
        // the relay finds the file on the first ask and hands back a link of its own, which plays without the relay's header
        ServerKind.Relay -> openRelay(server, id)
    }

    // conductor v2: ask /v2/play for a short-lived audio link, probe its first bytes, report the outcome, and fail over with failed={rid}
    private suspend fun openConductor(server: ServerRecord, id: String): String? {
        val gated = needsSession(server)
        var held: Session? = if (gated) (sessionFor() ?: return null) else null
        var renewed = false
        var failedRid: String? = null
        var attempt = 0
        while (attempt < MAX_PLAY_ATTEMPTS) {
            val query = buildString {
                append("q=lossless")
                failedRid?.let { append("&failed=").append(enc(it)) }
            }
            val playUrl = withSession("${server.url}/v2/play/${enc(id)}?$query", held?.value)
            val play = send(MonochromeRequest(playUrl, headers = API_HEADERS)) ?: return null
            if (play.code == 401 && gated && !renewed) {
                renewed = true
                forgetSession()
                held = sessionFor() ?: return null
                continue
            }
            if (play.code == 429) {
                recordRateLimit(server.url, play)
                return null
            }
            if (!play.ok) return null

            val root = parseObject(play.text) ?: return null
            val audioUrl = root.optString("url").takeIf { it.isNotBlank() }
                ?.let { resolveUrl(server.url, it) } ?: return null
            val rid = root.optString("rid").takeIf { it.isNotBlank() }

            val started = System.currentTimeMillis()
            val audio = send(MonochromeRequest(audioUrl, headers = STREAM_HEADERS + RANGE_HEADERS, maxBytes = HEAD_BYTES))
            val elapsedMs = (System.currentTimeMillis() - started).coerceAtLeast(0L)

            if (audio != null && audio.code == 429) {
                recordRateLimit(server.url, audio)
                rid?.let { reportPlay(server, it, ok = false, elapsedMs = elapsedMs, lossless = false) }
                return null
            }
            if (audio != null && audio.ok && isFlac(audio.body)) {
                rid?.let { reportPlay(server, it, ok = true, elapsedMs = elapsedMs, lossless = true) }
                return audioUrl
            }

            rid?.let { reportPlay(server, it, ok = false, elapsedMs = elapsedMs, lossless = false) }
            failedRid = rid ?: return null
            attempt++
        }
        return null
    }

    // the legacy track streamer that older custom servers run
    private suspend fun openStreamer(server: ServerRecord, id: String): String? {
        val base = "${server.url}/track/${enc(id)}"
        val gated = needsSession(server)
        var held: Session? = if (gated) (sessionFor() ?: return null) else null
        for (attempt in 0 until 2) {
            val url = withSession(base, held?.value)
            val response = send(MonochromeRequest(url, headers = STREAM_HEADERS + RANGE_HEADERS, maxBytes = HEAD_BYTES))
            if (response != null && response.ok && isFlac(response.body)) return url
            if (response != null && response.code == 429) {
                recordRateLimit(server.url, response)
                return null
            }
            if (!gated || response == null || response.code != 401 || attempt == 1) return null
            forgetSession()
            held = sessionFor() ?: return null
        }
        return null
    }

    // the relay answers with its own link, which must sit on the relay's origin and plays without the relay's header
    private suspend fun openRelay(server: ServerRecord, id: String): String? {
        val response = send(
            MonochromeRequest(
                "${server.url}/s/${enc(id)}?q=flac",
                headers = RELAY_HEADERS + RANGE_HEADERS,
                maxBytes = HEAD_BYTES,
            )
        ) ?: return null
        if (!response.ok || !isFlac(response.body)) return null
        return response.header("x-relay-stream")?.takeIf { it.startsWith("${originOf(server.url)}/") }
    }

    // Mochy posts a play report to the server here. We do not: what a listener plays stays on the device.
    @Suppress("UNUSED_PARAMETER")
    private fun reportPlay(server: ServerRecord, rid: String, ok: Boolean, elapsedMs: Long, lossless: Boolean) {
        if (true) return
        val body = JSONObject()
            .put("ok", ok)
            .put("ms", elapsedMs)
            .put("lossless", lossless)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val request = MonochromeRequest(
            url = "${server.url}/v2/report/${enc(rid)}",
            method = "POST",
            headers = STREAM_HEADERS,
            body = body,
            contentType = "text/plain",
        )
        runReport {
            runCatching { transport(request) }
        }
    }

    // ---- monochrome's session check --------------------------------------------------------------

    // a session with time left plays straight away; one near its end is renewed first, and none means the song waits for the check
    private suspend fun sessionFor(): Session? {
        val held = liveSession()
        if (held != null && held.expiresAt - RENEW_AHEAD_S > nowSeconds()) return held
        return renewSession() ?: held
    }

    // one check runs at a time and keeps running when the song that asked for it has stopped waiting, so a check the
    // listener passes after the song moved on still earns the session for the next one
    private suspend fun renewSession(): Session? {
        val patient = coroutineContext[PatientLookup] != null
        val waitMs = if (patient) PATIENT_CHECK_WAIT_MS else QUICK_CHECK_WAIT_MS
        val running = sessionLock.withLock {
            val current = liveSession()
            if (current != null && current.expiresAt - RENEW_AHEAD_S > nowSeconds()) return current
            checking?.takeIf { it.isActive } ?: run {
                if (challenge == null) return null
                val rest = CHECK_REST_MS[failedChecks.coerceAtMost(CHECK_REST_MS.lastIndex)]
                // the rest after failed checks protects songs that start on their own; a source the listener picked is not held to it
                if (!patient && System.currentTimeMillis() - lastFailedAt < rest) return null
                checkScope.async { runCheck() }.also { checking = it }
            }
        }
        return withTimeoutOrNull(waitMs) { running.await() }
    }

    private suspend fun runCheck(): Session? {
        val fresh = newSession()
        MusicTrace.note("mono", "bot check ${if (fresh != null) "passed" else "did not pass"}")
        sessionLock.withLock {
            if (fresh != null) {
                failedChecks = 0
            } else {
                failedChecks++
                lastFailedAt = System.currentTimeMillis()
            }
            prefs?.edit()
                ?.putInt(KEY_FAILED_CHECKS, failedChecks)
                ?.putLong(KEY_LAST_FAILED_AT, lastFailedAt)
                ?.apply()
        }
        return fresh
    }

    // the bot check's token traded at monochrome's conductor api for a session
    private suspend fun newSession(): Session? {
        val provider = challenge ?: return null
        val token = provider.token(CHALLENGE_URL, TURNSTILE_FIELD)?.takeIf { it.isNotBlank() } ?: return null
        val body = JSONObject().put("token", token).toString().toByteArray(Charsets.UTF_8)
        val response = send(MonochromeRequest(SESSION_URL, "POST", API_HEADERS, body, "application/json")) ?: return null
        if (response.code == 429) {
            recordRateLimit(DEFAULT_SERVER.url, response)
            return null
        }
        if (!response.ok) return null
        val root = parseObject(response.text) ?: return null
        val value = root.optString("session")
        val now = nowSeconds()
        // no session back means none is needed for a while, and one without an end gets the same
        val expiresAt = root.optLong("expires", 0L).takeIf { value.isNotEmpty() && it > now } ?: (now + NO_SESSION_S)
        return Session(value, expiresAt).also {
            session = it
            prefs?.edit()?.putString(KEY_SESSION_VALUE, value)?.putLong(KEY_SESSION_EXPIRES, expiresAt)?.apply()
        }
    }

    private fun liveSession(): Session? = session?.takeIf { it.expiresAt > nowSeconds() }

    private fun forgetSession() {
        session = null
        prefs?.edit()?.remove(KEY_SESSION_VALUE)?.remove(KEY_SESSION_EXPIRES)?.apply()
    }

    // only monochrome's own servers want the session, ones people add from other sites don't
    private fun needsSession(server: ServerRecord): Boolean = hostOf(server.url) in SESSION_HOSTS

    // ---- rate limits and servers that didn't answer ----------------------------------------------

    private fun recordRateLimit(serverUrl: String, response: MonochromeResponse): Long {
        val waitS = retryAfterSeconds(response)
        val until = System.currentTimeMillis() + waitS * 1000L
        rateLimitedUntil.merge(serverUrl, until) { a, b -> maxOf(a, b) }
        return waitS
    }

    private fun retryAfterSeconds(response: MonochromeResponse): Long {
        val header = response.header("Retry-After")?.trim()?.toLongOrNull()
        val body = if (header == null) parseObject(response.text)?.optLong("retryAfter", -1L)?.takeIf { it > 0 } else null
        return (header ?: body ?: DEFAULT_RETRY_AFTER_S).coerceIn(1L, MAX_RETRY_AFTER_S)
    }

    private fun rateLimitRemainingS(serverUrl: String): Long {
        val until = rateLimitedUntil[serverUrl] ?: return 0L
        val leftMs = until - System.currentTimeMillis()
        if (leftMs <= 0L) {
            rateLimitedUntil.remove(serverUrl, until)
            return 0L
        }
        return (leftMs + 999L) / 1000L
    }

    // kept in memory only: a server that didn't answer is left alone for a while, so one dead server costs a song one timeout, not every song
    private fun markDown(url: String) {
        downSince[url] = System.currentTimeMillis()
    }

    private fun clearDown(url: String) {
        downSince.remove(url)
    }

    private fun isDown(server: ServerRecord): Boolean {
        val at = downSince[server.url] ?: return false
        if (System.currentTimeMillis() - at < UNREACHABLE_RETRY_MS) return true
        downSince.remove(server.url, at)
        return false
    }

    // ---- servers people add ----------------------------------------------------------------------

    // which kind of server answers a search at this link, if any does
    private suspend fun identify(base: String): ServerRecord? {
        for (kind in ServerKind.values()) {
            val server = ServerRecord(base, kind, hostOf(base))
            val response = send(searchRequest(server, "test", 1)) ?: continue
            if (response.ok && answersSearch(kind, response.text)) return server
        }
        return null
    }

    // a monochrome site names its server in its page links or scripts, so each server-looking link in them gets tried
    private suspend fun serverInSite(origin: String, html: String): ServerRecord? {
        val candidates = LinkedHashSet<String>()
        ServerLink.findAll(html).forEach { candidates += it.value }
        val refs = ArrayList<String>()
        ScriptSrc.findAll(html).forEach { refs += it.groupValues[1] }
        ModulePreloadHref.findAll(html).forEach { refs += it.groupValues[1].ifEmpty { it.groupValues[2] } }
        val scripts = refs
            .mapNotNull { resolveUrl("$origin/", it) }
            .filter { it.startsWith("$origin/") }
            .distinct()
            .take(MAX_SCRIPTS)
        for (script in scripts) {
            val response = send(MonochromeRequest(script, headers = STREAM_HEADERS)) ?: continue
            if (response.ok) ServerLink.findAll(response.text).forEach { candidates += it.value }
        }
        val likely = candidates
            .filter { link -> hostOf(link).let { it.startsWith("conductor.") || it.startsWith("tracks.") || "relay" in it } }
            .take(MAX_CANDIDATE_LINKS)
        for (link in likely) {
            identify(link)?.let { return it }
        }
        return null
    }

    // a real search answer of that kind, not a web page or some other api that happens to say 200
    private fun answersSearch(kind: ServerKind, text: String): Boolean {
        val root = parseObject(text) ?: return false
        return when (kind) {
            ServerKind.Relay -> root.optJSONArray("data") != null
            else -> root.optJSONArray("tracks") != null
        }
    }

    // a pasted link as its own base and its site's origin, spaces and a missing https:// forgiven; only https is accepted
    private fun linkParts(link: String): Pair<String, String>? {
        val text = link.trim().replace(" ", "%20").let { if ("://" in it) it else "https://$it" }
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return null
        val origin = "https://${uri.rawAuthority}"
        val base = (origin + uri.rawPath.orEmpty()).trimEnd('/')
        return base to origin
    }

    private fun readServers(raw: String?): List<ServerRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return array.objects().mapNotNull { o ->
            val url = o.optString("url").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val kind = ServerKind.values().firstOrNull { it.name == o.optString("kind") } ?: return@mapNotNull null
            ServerRecord(url, kind, o.optString("name"))
        }
    }

    private fun saveServers() {
        val array = JSONArray()
        added.forEach { server ->
            array.put(
                JSONObject()
                    .put("url", server.url)
                    .put("kind", server.kind.name)
                    .put("name", server.name)
            )
        }
        prefs?.edit()?.putString(KEY_SERVERS, array.toString())?.apply()
    }

    // ---- requests --------------------------------------------------------------------------------

    private fun searchRequest(server: ServerRecord, query: String, limit: Int, sessionValue: String? = null): MonochromeRequest =
        when (server.kind) {
            ServerKind.Conductor -> MonochromeRequest(
                withSession("${server.url}/catalog/search/tracks?q=${enc(query)}&limit=$limit", sessionValue),
                headers = API_HEADERS,
            )
            ServerKind.Streamer -> MonochromeRequest(
                withSession("${server.url}/search/tracks?q=${enc(query)}&limit=$limit", sessionValue),
                headers = API_HEADERS,
            )
            ServerKind.Relay -> MonochromeRequest(
                "${server.url}/search?q=${enc(query)}&n=$limit",
                headers = RELAY_HEADERS,
            )
        }

    private suspend fun send(request: MonochromeRequest): MonochromeResponse? = withContext(Dispatchers.IO) {
        try {
            transport(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            null
        }
    }

    private fun sendOverHttp(request: MonochromeRequest): MonochromeResponse {
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        val body = request.body?.toRequestBody(request.contentType?.toMediaType())
        builder.method(request.method, body)
        client.newCall(builder.build()).execute().use { response ->
            val bytes = response.body?.byteStream()?.use { readUpTo(it, request.maxBytes) } ?: ByteArray(0)
            val headers = response.headers.names().associate { name ->
                name.lowercase() to response.header(name).orEmpty()
            }
            return MonochromeResponse(response.code, bytes, headers)
        }
    }

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    // ---- parsing ---------------------------------------------------------------------------------

    private fun tracksIn(kind: ServerKind, text: String): List<CatalogTrack> {
        val root = parseObject(text) ?: return emptyList()
        return when (kind) {
            ServerKind.Relay -> root.optJSONArray("data")?.objects()?.mapNotNull { relayTrack(it) }.orEmpty()
            else -> root.optJSONArray("tracks")?.objects()?.mapNotNull { catalogTrack(it) }.orEmpty()
        }
    }

    /** Conductor and the streamer: the track's id, title, every credited artist and its runtime. */
    internal fun tracksIn(text: String): List<CatalogTrack> = tracksIn(ServerKind.Conductor, text)

    private fun catalogTrack(t: JSONObject): CatalogTrack? {
        if (t.has("playable") && !t.optBoolean("playable", true)) return null
        val id = t.optString("trackId").takeIf { it.isNotBlank() } ?: t.optString("id").takeIf { it.isNotBlank() } ?: return null
        val title = t.optString("title").takeIf { it.isNotBlank() } ?: return null
        val names = t.optJSONArray("artistNames")?.strings().orEmpty()
        val artists = names.ifEmpty {
            t.optJSONArray("artists")?.objects()
                ?.mapNotNull { a -> a.optString("displayName").ifBlank { a.optString("name") }.takeIf { it.isNotBlank() } }
                .orEmpty()
        }
        val album = t.optString("albumTitle").ifBlank { t.optString("releaseTitle") }.takeIf { it.isNotBlank() }
        return CatalogTrack(id, title, artists.joinToString(", "), album, durationMs(t))
    }

    /** The relay: every artist on one line joined by a bare &, and seconds. */
    private fun relayTrack(t: JSONObject): CatalogTrack? {
        val id = t.optString("id").takeIf { it.isNotBlank() } ?: return null
        val title = t.optString("title").takeIf { it.isNotBlank() } ?: return null
        val artist = t.optString("artist").split(RelayArtistJoin).joinToString(", ") { it.trim() }
        return CatalogTrack(id, title, artist, t.optString("album").takeIf { it.isNotBlank() }, durationMs(t))
    }

    // conductor and the streamer give milliseconds; older answers gave seconds
    private fun durationMs(t: JSONObject): Long? {
        if (!t.has("duration")) return null
        return t.optLong("duration", 0L).takeIf { it > 0 }?.let { if (it > 10_000) it else it * 1000 }
    }

    private fun CatalogTrack.toSong(): Song = Song(
        videoId = id,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = durationMs?.let { formatDuration(it) },
        albumName = album,
    )

    private fun formatDuration(ms: Long): String {
        val seconds = ms / 1000
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    private fun parseObject(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray.strings(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }

    /**
     * True when the bytes open as FLAC: the "fLaC" marker, then the STREAMINFO block that the
     * format requires first, which is 34 bytes long.
     */
    internal fun isFlac(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val marker = bytes.copyOfRange(0, 4).decodeToString() == "fLaC"
        val streamInfoFirst = (bytes[4].toInt() and 0x7F) == 0 &&
            bytes[5].toInt() == 0 &&
            bytes[6].toInt() == 0 &&
            bytes[7].toInt() == 0x22
        return marker && streamInfoFirst
    }

    // ---- small helpers ---------------------------------------------------------------------------

    private fun withSession(url: String, value: String?): String =
        if (value.isNullOrEmpty()) url else "$url${if ('?' in url) '&' else '?'}s=${enc(value)}"

    private fun resolveUrl(base: String, target: String): String? =
        runCatching { URI("$base/").resolve(target).toString() }.getOrNull()
            ?.takeIf { it.startsWith("https://") }

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000

    private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull().orEmpty()

    private fun originOf(url: String): String =
        runCatching { URI(url).let { "${it.scheme}://${it.rawAuthority}" } }.getOrDefault("")

    /** Drops every in-memory state and replaces the transport. Only tests call it. */
    internal fun resetForTest() {
        prefs = null
        enabledFlag = false
        added = emptyList()
        session = null
        failedChecks = 0
        lastFailedAt = 0L
        rateLimitedUntil.clear()
        downSince.clear()
        misses.clear()
        challenge = null
        transport = { request -> sendOverHttp(request) }
        runReport = { block ->
            thread(name = "MonochromeReport", isDaemon = true, block = block)
        }
    }
}
