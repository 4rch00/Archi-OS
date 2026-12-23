package com.nuvio.app.cast

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.DeviceIpAddress
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val TAG = "NuvioCast"
private const val DEFAULT_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
private const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024
private const val RELAY_STREAM_BUFFER_BYTES = 32 * 1024
private const val RELAY_CONNECT_TIMEOUT_MS = 15_000L
private const val RELAY_SOCKET_TIMEOUT_MS = 30_000L

/** One prepared relay stream. Guarded by [relayLock] for [upstream] and session-map access. */
internal class RelaySession(
    val key: String,
    val manifest: String?,
    val upstream: MutableList<String>,
    val userAgent: String,
    val headers: Map<String, String>,
    val proxyBaseUrl: String,
    val direct: Boolean = false,
)

/** Guards the current session map, upstream URL lists, and the relay server instance. */
internal val relayLock = SynchronizedObject()

/** Registers [url] in [session]'s upstream list (deduplicated) and returns its index. */
internal fun registerRelayUpstream(session: RelaySession, url: String): Int = synchronized(relayLock) {
    val existing = session.upstream.indexOf(url)
    if (existing >= 0) existing else session.upstream.size.also { session.upstream.add(url) }
}

/**
 * iOS port of Android's `CastRelay`. It lets a DLNA renderer on the same Wi-Fi play phone-local
 * (loopback / P2P) or header-protected streams from the phone, mirroring the Android object
 * function-for-function:
 *
 *  - [prepare] is `CastRelay.shareHttp`: a direct session that proxies the upstream URL with the
 *    provider headers, lazily rewriting HLS (`.m3u8` / `mpegurl`) and DASH (`.mpd` / `dash+xml`)
 *    manifests so segments, variants, keys, init segments and media files all point back here;
 *  - [share] is `CastRelay.share`: serves a caller-supplied local DASH manifest copy (e.g. a
 *    YouTube/OneTube MPD generated on the phone) with `castFriendly` simplification and every
 *    `http` `<BaseURL>` rewritten to `/s/<index>`;
 *  - [stop] / [stopAll] close the session and the listening socket.
 *
 * The HTTP server binds only the phone's Wi-Fi IPv4 address ([DeviceIpAddress.get]) on an
 * ephemeral port, and only while a relay session exists. URLs are keyed by a random 16-hex token
 * and handed out as `http://<wifi-ip>:<port>/c/<key>/...`; only one session is live at a time
 * (`sessions.clear()` on each prepare/share, like Android). Upstream requests go through Ktor's
 * Darwin engine with the provider's User-Agent and custom headers, forwarding Range / If-Range /
 * If-None-Match / If-Modified-Since from the TV and streaming the response back over the POSIX
 * socket (Range/206, Content-Range and chunked/close-delimited bodies pass through). Stopping the
 * relay shuts down the listener and client sockets and cancels the server scope, which cancels any
 * in-flight upstream Ktor calls.
 */
internal object IosCastRelay {
    private val droppedRequestHeaders = setOf("host", "connection", "content-length", "transfer-encoding", "range")
    private val relayForwardedResponseHeaders = listOf("Content-Range", "Accept-Ranges", "ETag", "Last-Modified")
    private val relayRouteRegex =
        Regex("""^(GET|HEAD) /c/([0-9a-f]+)/(m\.mpd|s/(\d+)(/[^ ?]*)?(\?[^ ]*)?) """)

    private val sessions = LinkedHashMap<String, RelaySession>()
    private var server: CastRelayServer? = null
    private var host: String? = null

    private val http: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = RELAY_CONNECT_TIMEOUT_MS
                socketTimeoutMillis = RELAY_SOCKET_TIMEOUT_MS
                // Streaming a full movie must not be cut off by an overall request timeout; the
                // connect/socket timeouts still cover dead servers.
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            }
        }
    }

    /**
     * Prepares a direct relay session for [url] (Android `shareHttp`): returns the URL the TV
     * should load (`http://<wifi-ip>:<port>/c/<key>/s/0`), or null when the URL isn't http(s), the
     * phone has no Wi-Fi address, or the server can't bind. [headers] are forwarded to the
     * upstream on every request (except hop-by-hop / range headers, which the TV supplies or the
     * proxy manages). [live] is logged with the session; live `.ts` -> `.m3u8` URL rewriting is
     * done by the caller like on Android.
     */
    suspend fun prepare(
        url: String,
        headers: Map<String, String> = emptyMap(),
        live: Boolean = false,
    ): String? {
        val parsed = parseRelayUrl(url)
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (parsed.authority.isNullOrBlank() || parsed.host().isBlank()) return null
        val safeHeaders = headers.filterKeys { key -> key.lowercase() !in droppedRequestHeaders }
        var preparedSession: RelaySession? = null
        try {
            return withContext(musicIoDispatcher) {
                val address = DeviceIpAddress.get()?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext null
                val key = randomRelayKey()
                val started = synchronized(relayLock) { ensureServerLocked(address) } ?: return@withContext null
                val proxyBaseUrl = "http://$address:${started.port}/c/$key"
                val session = RelaySession(
                    key = key,
                    manifest = null,
                    upstream = mutableListOf(url),
                    userAgent = safeHeaders.entries
                        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                        ?.value
                        ?.takeIf { it.isNotBlank() } ?: DEFAULT_UA,
                    headers = safeHeaders,
                    proxyBaseUrl = proxyBaseUrl,
                    direct = true,
                )
                val installed = synchronized(relayLock) {
                    if (server !== started || !started.isRunning) {
                        false
                    } else {
                        replaceSessionLocked(session)
                        true
                    }
                }
                if (!installed) return@withContext null
                preparedSession = session
                InAppLogger.info(
                    TAG,
                    "HTTP relay ready: host=$address:${started.port} headers=${safeHeaders.keys} sourceScheme=${parsed.scheme} live=$live",
                )
                "$proxyBaseUrl/s/0"
            }
        } catch (cancelled: CancellationException) {
            cleanupPreparedSession(preparedSession)
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "Couldn't prepare the cast relay: ${failure.message}")
            cleanupPreparedSession(preparedSession)
            return null
        }
    }

    /**
     * Shares a phone-generated DASH manifest (Android `share(videoId, manifest, userAgent)`):
     * simplifies it with [castFriendlyRelayManifest], registers each rewritten `http` BaseURL as
     * an upstream stream, and returns `http://<wifi-ip>:<port>/c/<key>/m.mpd`, or null when there
     * is no Wi-Fi address / the manifest has no stream addresses / the server can't bind.
     */
    suspend fun share(videoId: String, manifest: ByteArray, userAgent: String?): String? {
        var preparedSession: RelaySession? = null
        try {
            return withContext(musicIoDispatcher) {
                val address = DeviceIpAddress.get()?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext null
                val key = randomRelayKey()
                val started = synchronized(relayLock) { ensureServerLocked(address) } ?: return@withContext null
                val proxyBaseUrl = "http://$address:${started.port}/c/$key"
                val upstream = ArrayList<String>()
                val rewritten = castFriendlyRelayManifest(manifest) { original ->
                    upstream += original
                    "$proxyBaseUrl/s/${upstream.size - 1}"
                }
                if (upstream.isEmpty()) {
                    InAppLogger.warn(TAG, "Cast manifest for $videoId has no stream addresses")
                    // Nothing will ever fetch from a server we just started for this manifest.
                    val idle = synchronized(relayLock) {
                        if (server === started && sessions.isEmpty()) {
                            server = null
                            host = null
                            started
                        } else {
                            null
                        }
                    }
                    runCatching { idle?.stop() }
                    return@withContext null
                }
                val session = RelaySession(
                    key = key,
                    manifest = rewritten,
                    upstream = upstream,
                    userAgent = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA,
                    headers = emptyMap(),
                    proxyBaseUrl = proxyBaseUrl,
                    direct = false,
                )
                val installed = synchronized(relayLock) {
                    if (server !== started || !started.isRunning) {
                        false
                    } else {
                        replaceSessionLocked(session)
                        true
                    }
                }
                if (!installed) return@withContext null
                preparedSession = session
                InAppLogger.info(TAG, "Relay ready: ${upstream.size} streams on $address:${started.port}")
                "$proxyBaseUrl/m.mpd"
            }
        } catch (cancelled: CancellationException) {
            cleanupPreparedSession(preparedSession)
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "Couldn't prepare the cast manifest relay: ${failure.message}")
            cleanupPreparedSession(preparedSession)
            return null
        }
    }

    /** Casting ended (or a direct link replaced the stream): clear the session and close the server. */
    fun stop() {
        val old = synchronized(relayLock) {
            sessions.clear()
            val current = server
            server = null
            host = null
            current
        }
        runCatching { old?.stop() }
    }

    /** Alias of [stop], for callers that want to clear every relay session. */
    fun stopAll() = stop()

    /**
     * Keeps at most one session alive (the session limit): like Android's `sessions.clear()` on
     * every share, a new stream invalidates the previous relay URL immediately.
     */
    private fun replaceSessionLocked(session: RelaySession) {
        sessions.clear()
        sessions[session.key] = session
    }

    /** Called with [relayLock] held. Reuses the server only for the same Wi-Fi address. */
    private fun ensureServerLocked(address: String): CastRelayServer? {
        val current = server
        if (current != null && current.isRunning && host == address) return current
        if (current != null) {
            sessions.clear()
            server = null
            host = null
            runCatching { current.stop() }
        }
        val created = CastRelayServer(address) { request, connection ->
            handleRelayRequest(request, connection)
        }
        return try {
            created.start()
            server = created
            host = address
            created
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "Couldn't start the cast relay server: ${failure.message}")
            runCatching { created.stop() }
            null
        }
    }

    /** If a coroutine was cancelled mid-prepare, drop its just-created session and idle server. */
    private fun cleanupPreparedSession(session: RelaySession?) {
        if (session == null) return
        val serverToStop = synchronized(relayLock) {
            if (sessions[session.key] === session) sessions.remove(session.key)
            if (sessions.isEmpty()) {
                val current = server
                server = null
                host = null
                current
            } else {
                null
            }
        }
        runCatching { serverToStop?.stop() }
    }

    private fun randomRelayKey(): String {
        val hex = "0123456789abcdef"
        val bytes = Random.nextBytes(8)
        return buildString(16) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(hex[value ushr 4])
                append(hex[value and 0x0F])
            }
        }
    }

    private suspend fun handleRelayRequest(request: RelayHttpRequest, connection: RelayConnection) {
        if (request.method == "OPTIONS") {
            writeRelaySimple(connection, "204 No Content")
            return
        }
        val line = "${request.method} ${request.target} "
        val match = relayRouteRegex.find(line)
        if (match == null) {
            writeRelaySimple(connection, "404 Not Found")
            return
        }
        val method = match.groupValues[1]
        val key = match.groupValues[2]
        val session = synchronized(relayLock) { sessions[key] }
        if (session == null) {
            writeRelaySimple(connection, "404 Not Found")
            return
        }
        val head = method == "HEAD"
        if (match.groupValues[3] == "m.mpd") {
            InAppLogger.info(TAG, "Relay: the TV asked for the manifest")
            val manifest = session.manifest
            if (manifest == null) {
                writeRelaySimple(connection, "404 Not Found")
                return
            }
            val body = manifest.encodeToByteArray()
            writeRelaySimple(connection, "200 OK", "application/dash+xml", if (head) null else body)
            return
        }
        val index = match.groupValues[4].toIntOrNull()
        if (index == null) {
            writeRelaySimple(connection, "404 Not Found")
            return
        }
        val upstreamBase = synchronized(relayLock) { session.upstream.getOrNull(index) }
        if (upstreamBase == null) {
            writeRelaySimple(connection, "404 Not Found")
            return
        }
        val suffix = match.groupValues[5].removePrefix("/") + match.groupValues[6]
        val url = if (!session.direct || suffix.isBlank() || (index == 0 && suffix == "manifest.mpd")) {
            upstreamBase
        } else {
            resolveRelayReference(upstreamBase, suffix)
        }
        val range = request.headers["range"]
        val ifRange = request.headers["if-range"]
        val ifNoneMatch = request.headers["if-none-match"]
        val ifModifiedSince = request.headers["if-modified-since"]
        var headersWritten = false
        try {
            http.prepareRequest(url) {
                this.method = if (head) HttpMethod.Head else HttpMethod.Get
                header("User-Agent", session.userAgent)
                if (session.headers.keys.none { it.equals("Accept-Encoding", ignoreCase = true) }) {
                    // Avoid transparent compression so Content-Length and manifest text stay intact.
                    header("Accept-Encoding", "identity")
                }
                session.headers.forEach { (name, value) ->
                    if (!name.equals("User-Agent", ignoreCase = true) && !HttpHeaders.isUnsafe(name)) {
                        header(name, value)
                    }
                }
                range?.let { header("Range", it) }
                ifRange?.let { header("If-Range", it) }
                ifNoneMatch?.let { header("If-None-Match", it) }
                ifModifiedSince?.let { header("If-Modified-Since", it) }
            }.execute { response ->
                val status = response.status.value
                val ok = status in 200..299
                val contentType = response.headers["Content-Type"]
                val responseUrl = response.call.request.url.toString()
                val isHls = session.direct && (
                    url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                        contentType.orEmpty().contains("mpegurl", ignoreCase = true)
                    )
                val isDash = session.direct && (
                    url.substringBefore('?').endsWith(".mpd", ignoreCase = true) ||
                        contentType.orEmpty().contains("dash+xml", ignoreCase = true)
                    )
                var rewrittenBody: ByteArray? = null
                var forcedType: String? = null
                if (!head && ok && (isHls || isDash)) {
                    val bodyBytes = readResponseBytes(response.bodyAsChannel(), MAX_MANIFEST_BYTES)
                    if (bodyBytes == null) {
                        headersWritten = true
                        writeRelaySimple(connection, "502 Bad Gateway")
                        return@execute
                    }
                    if (isHls) {
                        rewrittenBody = rewriteRelayHls(bodyBytes.decodeToString(), responseUrl, session)
                        forcedType = "application/vnd.apple.mpegurl"
                    } else {
                        rewrittenBody = rewriteRelayDash(bodyBytes.decodeToString(), responseUrl, session)
                        forcedType = "application/dash+xml"
                    }
                }
                if (index < 6 || !ok) {
                    InAppLogger.info(
                        TAG,
                        "Relay: stream $index range=$range -> HTTP $status $contentType ${response.headers["Content-Length"]}",
                    )
                }
                val header = StringBuilder("HTTP/1.1 $status ${response.status.description.ifBlank { "OK" }}\r\n")
                appendRelayCors(header)
                val responseType = forcedType ?: contentType
                responseType?.let { header.append("Content-Type: ${sanitizeRelayHeader(it)}\r\n") }
                val contentLength = rewrittenBody?.size?.toString()
                    ?: response.headers["Content-Length"]?.let { sanitizeRelayHeader(it) }
                contentLength?.let { header.append("Content-Length: $it\r\n") }
                for (name in relayForwardedResponseHeaders) {
                    response.headers[name]?.let { header.append("$name: ${sanitizeRelayHeader(it)}\r\n") }
                }
                header.append("Connection: close\r\n\r\n")
                headersWritten = true
                if (!connection.writeText(header.toString())) return@execute
                if (head) return@execute
                if (rewrittenBody != null) {
                    connection.writeBytes(rewrittenBody, 0, rewrittenBody.size)
                    return@execute
                }
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(RELAY_STREAM_BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read == -1) break
                    if (read == 0) {
                        if (!channel.awaitContent()) break
                        continue
                    }
                    if (!connection.writeBytes(buffer, 0, read)) break
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "Relay request failed: ${failure.message}")
            if (!headersWritten) writeRelaySimple(connection, "502 Bad Gateway")
        }
    }

    private fun appendRelayCors(header: StringBuilder) {
        header.append("Access-Control-Allow-Origin: *\r\n")
        header.append("Access-Control-Allow-Headers: *\r\n")
        header.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        header.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
    }

    private fun sanitizeRelayHeader(value: String): String = value.replace("\r", "").replace("\n", "")

    private fun writeRelaySimple(
        connection: RelayConnection,
        statusLine: String,
        contentType: String? = null,
        body: ByteArray? = null,
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(statusLine).append("\r\n")
            appendRelayCors(this)
            if (contentType != null) append("Content-Type: ").append(sanitizeRelayHeader(contentType)).append("\r\n")
            append("Content-Length: ").append(body?.size ?: 0).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        if (!connection.writeText(header)) return
        if (body != null && body.isNotEmpty()) connection.writeBytes(body, 0, body.size)
    }

    private suspend fun readResponseBytes(channel: ByteReadChannel, limit: Int): ByteArray? {
        val buffer = ByteArray(RELAY_STREAM_BUFFER_BYTES)
        val chunks = ArrayList<ByteArray>()
        var total = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read == -1) break
            if (read == 0) {
                if (!channel.awaitContent()) break
                continue
            }
            total += read
            if (total > limit) return null
            chunks.add(buffer.copyOf(read))
        }
        val out = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    }
}
