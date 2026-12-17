@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.Foundation.NSFileManager
import platform.UIKit.UIDevice
import platform.posix.AF_INET
import platform.posix.SEEK_SET
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.SO_SNDTIMEO
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.read as posixRead
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.timeval
import platform.posix.write as posixWrite
import kotlin.concurrent.Volatile
import kotlin.random.Random

/**
 * A small blocking-socket HTTP/1.1 server for the LAN features (Music Share and Party Mode)
 * on iOS. It is deliberately self-contained instead of pulling in a server framework:
 *
 *  - binds `0.0.0.0` on an ephemeral port (or [preferredPort]), reads the assigned port with
 *    `getsockname`, listens, and accepts connections with `poll(2)` + `accept(2)` on
 *    [musicIoDispatcher] so the main thread is never blocked;
 *  - parses one request per connection (GET/HEAD/POST, URL-decoded path and query, lower-cased
 *    headers, bounded body), always answers `Connection: close`;
 *  - sends fixed bodies, files (with `Range` / `Content-Range` / `206 Partial Content` and
 *    `Accept-Ranges: bytes`) and a streamed body (used by the Store-only ZIP builder);
 *  - disables `SIGPIPE` on each socket (`SO_NOSIGPIPE`) and sets socket timeouts, so a client
 *    that disappears mid-transfer only fails its own connection;
 *  - [stop] marks the server stopped, shuts down the listening and client sockets and cancels
 *    the scope; `poll` wakes within 250 ms even if closing the listen fd does not wake it
 *    immediately.
 */
internal class MusicLanHttpServer(
    private val tag: String,
    private val handler: suspend (LanHttpRequest) -> LanHttpResponse,
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val lock = SynchronizedObject()
    private var listenFd: Int = -1
    private var boundPort: Int = -1
    private var started = false
    @Volatile
    private var stopped = false
    private val clients = LinkedHashSet<Int>()
    private var acceptJob: Job? = null

    val port: Int get() = boundPort

    /** Binds and starts accepting; returns the actual listening port. Throws on failure. */
    fun start(preferredPort: Int = 0): Int {
        synchronized(lock) {
            if (started) throw IllegalStateException("The local server is already running.")
            started = true
        }
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        if (fd < 0) throw IllegalStateException("Couldn't open a local network socket.")
        try {
            configureSocket(fd, listener = true)
            val port = bindAndListen(fd, preferredPort)
            synchronized(lock) {
                if (stopped) throw IllegalStateException("The local server was stopped.")
                listenFd = fd
                boundPort = port
            }
            acceptJob = scope.launch { acceptLoop(fd) }
            return port
        } catch (failure: Throwable) {
            synchronized(lock) { listenFd = -1 }
            runCatching { close(fd) }
            throw failure
        }
    }

    /** Stops accepting, wakes any blocked client IO and cancels the server scope. Idempotent. */
    fun stop() {
        val snapshot = synchronized(lock) {
            if (stopped && listenFd < 0 && acceptJob == null) return
            stopped = true
            val listener = listenFd
            listenFd = -1
            listener to clients.toList()
        }
        val listener = snapshot.first
        val activeClients = snapshot.second
        if (listener >= 0) {
            runCatching { shutdown(listener, SHUT_RDWR_VALUE) }
            runCatching { close(listener) }
        }
        for (client in activeClients) {
            runCatching { shutdown(client, SHUT_RDWR_VALUE) }
        }
        acceptJob?.cancel()
        acceptJob = null
        scope.cancel()
    }

    private fun bindAndListen(fd: Int, preferredPort: Int): Int = memScoped {
        val address = alloc<sockaddr_in>()
        address.sin_len = sizeOf<sockaddr_in>().toUByte()
        address.sin_family = AF_INET.toUByte()
        address.sin_port = hostPortToNetwork(preferredPort)
        address.sin_addr.s_addr = 0u
        if (bind(fd, address.ptr.reinterpret<sockaddr>(), sizeOf<sockaddr_in>().toUInt()) != 0) {
            throw IllegalStateException("Couldn't bind a port on the local network.")
        }
        if (listen(fd, 32) != 0) {
            throw IllegalStateException("Couldn't listen on the local network.")
        }
        val bound = alloc<sockaddr_in>()
        val length = intArrayOf(sizeOf<sockaddr_in>().toInt())
        length.usePinned { pinned ->
            if (getsockname(fd, bound.ptr.reinterpret<sockaddr>(), pinned.addressOf(0).reinterpret<UIntVar>()) != 0) {
                throw IllegalStateException("Couldn't read the local server port.")
            }
        }
        networkPortToHost(bound.sin_port)
    }

    private fun configureSocket(fd: Int, listener: Boolean) {
        val enabled = byteArrayOf(1, 0, 0, 0)
        enabled.usePinned { pinned ->
            if (listener) {
                setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, pinned.addressOf(0), 4u)
            }
            // SO_NOSIGPIPE is 0x1022 on Darwin; a vanished client must not raise SIGPIPE.
            setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE_OPTION, pinned.addressOf(0), 4u)
        }
        if (!listener) {
            memScoped {
                val timeout = alloc<timeval>()
                timeout.tv_sec = SOCKET_RECEIVE_TIMEOUT_SECONDS
                timeout.tv_usec = 0
                setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, timeout.ptr, sizeOf<timeval>().toUInt())
                timeout.tv_sec = SOCKET_SEND_TIMEOUT_SECONDS
                timeout.tv_usec = 0
                setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, timeout.ptr, sizeOf<timeval>().toUInt())
            }
        }
    }

    private fun acceptLoop(fd: Int) {
        memScoped {
            val descriptor = alloc<pollfd>()
            while (!stopped) {
                descriptor.fd = fd
                descriptor.events = 1.toShort() // POLLIN
                descriptor.revents = 0.toShort()
                val ready = poll(descriptor.ptr, 1u, 250)
                if (stopped) break
                if (ready < 0) continue
                if (ready == 0) continue
                val revents = descriptor.revents.toInt()
                if ((revents and 1) == 0) {
                    // POLLERR (0x8) | POLLHUP (0x10) | POLLNVAL (0x20): the listener is gone.
                    if ((revents and 0x38) != 0) break
                    continue
                }
                val clientFd = accept(fd, null, null)
                if (clientFd < 0) continue
                runCatching { configureSocket(clientFd, listener = false) }
                val accepted = synchronized(lock) {
                    if (stopped) {
                        false
                    } else {
                        clients.add(clientFd)
                    }
                }
                if (!accepted) {
                    runCatching { close(clientFd) }
                    continue
                }
                scope.launch {
                    try {
                        handleConnection(clientFd)
                    } finally {
                        synchronized(lock) { clients.remove(clientFd) }
                        runCatching { close(clientFd) }
                    }
                }
            }
        }
    }

    private suspend fun handleConnection(fd: Int) {
        val request = try {
            readRequest(fd)
        } catch (failure: LanHttpRequestError) {
            sendResponse(
                fd,
                lanTextResponse(failure.message ?: "Bad request.", status = failure.status),
                headOnly = false,
            )
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return
        }
        if (request == null) return
        if (request.method != "GET" && request.method != "HEAD" && request.method != "POST") {
            sendResponse(
                fd,
                LanHttpResponse(
                    status = 405,
                    contentType = "text/plain; charset=utf-8",
                    body = LanHttpBody.Bytes("Method not allowed.".encodeToByteArray()),
                    headers = listOf(
                        "Allow" to "GET, HEAD, POST",
                        "Cache-Control" to "no-store",
                    ),
                ),
                headOnly = false,
            )
            return
        }
        val response = try {
            handler(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(tag, "request ${request.path} failed: ${failure.message}")
            lanTextResponse("Internal server error.", status = 500)
        }
        sendResponse(fd, response, headOnly = request.method == "HEAD")
    }

    private fun readRequest(fd: Int): LanHttpRequest? {
        val headerBuffer = ByteArray(MAX_HEADER_BYTES)
        var headerLength = 0
        var headerEnd = -1
        while (headerLength < headerBuffer.size) {
            val read = readFromFd(fd, headerBuffer, headerLength, headerBuffer.size - headerLength)
            if (read <= 0) return null
            headerLength += read
            headerEnd = indexOfHeaderEnd(headerBuffer, headerLength)
            if (headerEnd >= 0) break
        }
        if (headerEnd < 0) throw LanHttpRequestError(431, "Request headers are too large.")
        val bodyStart = headerEnd + 4
        val headerText = headerBuffer.decodeToString(0, headerEnd)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) throw LanHttpRequestError(400, "Bad request.")
        val requestLine = lines[0].trim().split(' ', limit = 3)
        if (requestLine.size < 3) throw LanHttpRequestError(400, "Bad request.")
        val method = requestLine[0].uppercase()
        var target = requestLine[1]
        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)
        ) {
            val schemeEnd = target.indexOf("://") + 3
            val slash = target.indexOf('/', schemeEnd)
            target = if (slash >= 0) target.substring(slash) else "/"
        }
        val hash = target.indexOf('#')
        if (hash >= 0) target = target.substring(0, hash)
        val question = target.indexOf('?')
        val rawPath = if (question >= 0) target.substring(0, question) else target
        val rawQuery = if (question >= 0) target.substring(question + 1) else ""

        val headers = LinkedHashMap<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isNotEmpty() && !headers.containsKey(name)) headers[name] = value
        }
        val contentLength = headers["content-length"]?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        if (contentLength > MAX_BODY_BYTES.toLong()) {
            throw LanHttpRequestError(413, "Request body is too large.")
        }
        val body = if (contentLength <= 0L) {
            ByteArray(0)
        } else {
            val size = contentLength.toInt()
            val result = ByteArray(size)
            var filled = 0
            val buffered = (headerLength - bodyStart).coerceAtLeast(0)
            if (buffered > 0) {
                val copied = minOf(buffered, size)
                headerBuffer.copyInto(result, 0, bodyStart, bodyStart + copied)
                filled = copied
            }
            while (filled < size) {
                val read = readFromFd(fd, result, filled, size - filled)
                if (read <= 0) throw LanHttpRequestError(400, "Incomplete request body.")
                filled += read
            }
            result
        }
        return LanHttpRequest(
            method = method,
            path = percentDecode(rawPath.ifEmpty { "/" }, plusAsSpace = false),
            query = parseQueryString(rawQuery),
            headers = headers,
            body = body,
        )
    }

    private fun sendResponse(fd: Int, response: LanHttpResponse, headOnly: Boolean) {
        val body = response.body
        val head = buildString {
            append("HTTP/1.1 ")
            append(response.status)
            append(' ')
            append(reasonPhrase(response.status))
            append("\r\n")
            response.contentType?.let {
                append("Content-Type: ")
                append(sanitizeHeaderValue(it))
                append("\r\n")
            }
            append("Content-Length: ")
            append(body.length)
            append("\r\n")
            append("Connection: close\r\n")
            for ((name, value) in response.headers) {
                append(sanitizeHeaderValue(name))
                append(": ")
                append(sanitizeHeaderValue(value))
                append("\r\n")
            }
            append("\r\n")
        }.encodeToByteArray()
        if (!writeAllFd(fd, head, 0, head.size)) return
        if (headOnly) return
        when (body) {
            is LanHttpBody.Bytes -> writeAllFd(fd, body.bytes, 0, body.bytes.size)
            is LanHttpBody.File -> streamFile(fd, body.path, body.offset, body.length)
            is LanHttpBody.Stream -> {
                val output = LanHttpOutput(fd)
                runCatching { body.write(output) }
            }
        }
    }
}

/** One parsed HTTP request. [path] and [query] values are already percent-decoded. */
internal class LanHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    fun bodyText(): String = body.decodeToString()
}

/** HTTP response returned by a [MusicLanHttpServer] handler. */
internal class LanHttpResponse(
    val status: Int = 200,
    val contentType: String? = null,
    val body: LanHttpBody = LanHttpBody.Bytes(ByteArray(0)),
    val headers: List<Pair<String, String>> = emptyList(),
)

/** Response body variants. A known [length] is required for every variant so Content-Length is always sent. */
internal sealed class LanHttpBody {
    abstract val length: Long

    class Bytes(val bytes: ByteArray) : LanHttpBody() {
        override val length: Long get() = bytes.size.toLong()
    }

    class File(val path: String, val offset: Long, override val length: Long) : LanHttpBody()

    class Stream(override val length: Long, val write: (LanHttpOutput) -> Unit) : LanHttpBody()
}

/** Losless byte sink passed to [LanHttpBody.Stream] writers. */
internal class LanHttpOutput(private val fd: Int) {
    fun writeBytes(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): Boolean =
        writeAllFd(fd, bytes, offset, count)

    fun writeText(text: String): Boolean {
        val bytes = text.encodeToByteArray()
        return writeAllFd(fd, bytes, 0, bytes.size)
    }
}

internal fun lanTextResponse(
    text: String,
    status: Int = 200,
    headers: List<Pair<String, String>> = emptyList(),
): LanHttpResponse = LanHttpResponse(
    status = status,
    contentType = "text/plain; charset=utf-8",
    body = LanHttpBody.Bytes(text.encodeToByteArray()),
    headers = headers,
)

internal fun lanHtmlResponse(
    html: String,
    status: Int = 200,
    headers: List<Pair<String, String>> = emptyList(),
): LanHttpResponse = LanHttpResponse(
    status = status,
    contentType = "text/html; charset=utf-8",
    body = LanHttpBody.Bytes(html.encodeToByteArray()),
    headers = withNoStore(headers),
)

internal fun lanJsonResponse(
    json: String,
    status: Int = 200,
    headers: List<Pair<String, String>> = emptyList(),
): LanHttpResponse = LanHttpResponse(
    status = status,
    contentType = "application/json; charset=utf-8",
    body = LanHttpBody.Bytes(json.encodeToByteArray()),
    headers = withNoStore(headers),
)

internal fun lanNotFound(): LanHttpResponse = lanTextResponse("Not found.", status = 404)

internal fun lanForbidden(): LanHttpResponse = lanTextResponse("Forbidden.", status = 403)

/** Size of a regular file, or null when it is missing/directory/unreadable. */
internal fun lanFileSize(path: String): Long? {
    if (path.isBlank()) return null
    return runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
            ?: return@runCatching null
        val type = attrs["NSFileType"] as? String
        if (type != null && type != "NSFileTypeRegular") return@runCatching null
        when (val value = attrs["NSFileSize"]) {
            is Long -> value
            is Number -> value.toLong()
            else -> null
        }?.takeIf { it >= 0L }
    }.getOrNull()
}

/**
 * Builds a 200 or 206 file response for [path], honoring a single `Range: bytes=...` spec the
 * same way the Android share server does (invalid ranges fall back to the full file). Returns
 * null when the file is missing so the caller can answer 404.
 */
internal fun lanFileResponse(
    path: String,
    contentType: String,
    rangeHeader: String?,
    headers: List<Pair<String, String>> = emptyList(),
): LanHttpResponse? {
    val size = lanFileSize(path) ?: return null
    val extra = headers.toMutableList()
    if (extra.none { it.first.equals("Cache-Control", ignoreCase = true) }) {
        extra.add("Cache-Control" to "no-store")
    }
    extra.add("Accept-Ranges" to "bytes")
    val range = parseRangeHeader(rangeHeader, size)
    if (range != null) {
        val start = range.first
        val end = range.second
        val length = (end - start + 1L).coerceAtLeast(0L)
        extra.add("Content-Range" to "bytes $start-$end/$size")
        return LanHttpResponse(
            status = 206,
            contentType = contentType,
            body = LanHttpBody.File(path, start, length),
            headers = extra,
        )
    }
    return LanHttpResponse(
        status = 200,
        contentType = contentType,
        body = LanHttpBody.File(path, 0L, size),
        headers = extra,
    )
}

/** Parses an `application/x-www-form-urlencoded` body into decoded key/value pairs (first wins). */
internal fun lanParseFormBody(body: String): Map<String, String> = parseQueryString(body)

internal fun iosDeviceDisplayName(): String {
    val device = UIDevice.currentDevice
    return device.name
        .trim()
        .ifBlank { device.localizedModel.trim() }
        .ifBlank { "this device" }
}

/** Random lowercase hex token (12 chars for share, 10 for party like the Android UUID slice). */
internal fun randomLanToken(length: Int): String {
    val hex = "0123456789abcdef"
    val builder = StringBuilder(length)
    while (builder.length < length) {
        val value = Random.nextLong()
        for (shift in 60 downTo 0 step 4) {
            if (builder.length >= length) break
            builder.append(hex[((value ushr shift) and 0xFL).toInt()])
        }
    }
    return builder.toString()
}

private class LanHttpRequestError(val status: Int, message: String) : Exception(message)

private fun withNoStore(headers: List<Pair<String, String>>): List<Pair<String, String>> =
    if (headers.any { it.first.equals("Cache-Control", ignoreCase = true) }) {
        headers
    } else {
        headers + ("Cache-Control" to "no-store")
    }

private fun parseRangeHeader(header: String?, length: Long): Pair<Long, Long>? {
    if (header == null || length <= 0L) return null
    val trimmed = header.trim()
    if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
    val spec = trimmed.substring("bytes=".length).substringBefore(',').trim()
    if (spec.isEmpty()) return null
    val dash = spec.indexOf('-')
    if (dash < 0) return null
    val startText = spec.substring(0, dash).trim()
    val endText = spec.substring(dash + 1).trim()
    return if (startText.isEmpty()) {
        val suffix = endText.toLongOrNull() ?: return null
        if (suffix <= 0L) return null
        val start = (length - suffix).coerceAtLeast(0L)
        start to (length - 1L)
    } else {
        val start = startText.toLongOrNull() ?: return null
        if (start < 0L || start >= length) return null
        val end = endText.toLongOrNull()?.coerceIn(start, length - 1L) ?: (length - 1L)
        start to end
    }
}

private fun parseQueryString(query: String): Map<String, String> {
    if (query.isEmpty()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (part in query.split('&')) {
        if (part.isEmpty()) continue
        val equals = part.indexOf('=')
        val rawKey = if (equals >= 0) part.substring(0, equals) else part
        val rawValue = if (equals >= 0) part.substring(equals + 1) else ""
        val key = percentDecode(rawKey, plusAsSpace = true)
        if (key.isEmpty() || result.containsKey(key)) continue
        result[key] = percentDecode(rawValue, plusAsSpace = true)
    }
    return result
}

private fun hexValue(char: Char): Int = when (char) {
    in '0'..'9' -> char - '0'
    in 'a'..'f' -> char - 'a' + 10
    in 'A'..'F' -> char - 'A' + 10
    else -> -1
}

private fun percentDecode(text: String, plusAsSpace: Boolean): String {
    if ('%' !in text && (!plusAsSpace || '+' !in text)) return text
    val bytes = ArrayList<Byte>(text.length + 8)
    var index = 0
    while (index < text.length) {
        val char = text[index]
        if (char == '%' && index + 2 < text.length) {
            val high = hexValue(text[index + 1])
            val low = hexValue(text[index + 2])
            if (high >= 0 && low >= 0) {
                bytes.add(((high shl 4) or low).toByte())
                index += 3
                continue
            }
        }
        if (char == '+' && plusAsSpace) {
            bytes.add(32.toByte())
            index++
            continue
        }
        var end = index
        while (end < text.length) {
            val next = text[end]
            if (next == '%' && end + 2 < text.length &&
                hexValue(text[end + 1]) >= 0 && hexValue(text[end + 2]) >= 0
            ) break
            if (next == '+' && plusAsSpace) break
            end++
        }
        val run = text.substring(index, end).encodeToByteArray()
        for (byte in run) bytes.add(byte)
        index = end
    }
    val decoded = ByteArray(bytes.size) { bytes[it] }
    return decoded.decodeToString()
}

private fun indexOfHeaderEnd(buffer: ByteArray, length: Int): Int {
    var index = 0
    val limit = length - 3
    while (index < limit) {
        if (buffer[index] == CR_BYTE && buffer[index + 1] == LF_BYTE &&
            buffer[index + 2] == CR_BYTE && buffer[index + 3] == LF_BYTE
        ) {
            return index
        }
        index++
    }
    return -1
}

private fun reasonPhrase(status: Int): String = when (status) {
    200 -> "OK"
    206 -> "Partial Content"
    301 -> "Moved Permanently"
    302 -> "Found"
    400 -> "Bad Request"
    403 -> "Forbidden"
    404 -> "Not Found"
    405 -> "Method Not Allowed"
    413 -> "Payload Too Large"
    416 -> "Range Not Satisfiable"
    431 -> "Request Header Fields Too Large"
    500 -> "Internal Server Error"
    else -> "OK"
}

private fun sanitizeHeaderValue(value: String): String =
    value.replace("\r", "").replace("\n", "")

private fun readFromFd(fd: Int, buffer: ByteArray, offset: Int, count: Int): Int {
    if (count <= 0) return 0
    val read = buffer.usePinned { pinned ->
        posixRead(fd, pinned.addressOf(offset), count.toULong())
    }
    return read.toInt()
}

private fun writeAllFd(fd: Int, bytes: ByteArray, offset: Int, count: Int): Boolean {
    if (count <= 0) return true
    var sent = 0
    while (sent < count) {
        val written = bytes.usePinned { pinned ->
            posixWrite(fd, pinned.addressOf(offset + sent), (count - sent).toULong())
        }
        if (written <= 0) return false
        sent += written.toInt()
    }
    return true
}

private fun streamFile(fd: Int, path: String, offset: Long, length: Long) {
    if (length <= 0L) return
    val file = fopen(path, "rb") ?: return
    try {
        if (offset > 0L) {
            if (fseek(file, offset, SEEK_SET) != 0) return
        }
        val buffer = ByteArray(FILE_BUFFER_BYTES)
        var remaining = length
        while (remaining > 0L) {
            val want = minOf(buffer.size.toLong(), remaining).toInt()
            val read = buffer.usePinned { pinned ->
                fread(pinned.addressOf(0), 1.convert(), want.convert(), file)
            }.toInt()
            if (read <= 0) break
            if (!writeAllFd(fd, buffer, 0, read)) break
            remaining -= read
        }
    } finally {
        fclose(file)
    }
}

// All iOS targets are little-endian; network port fields are built by hand like DlnaCast.ios.kt.
private fun hostPortToNetwork(port: Int): UShort =
    (((port and 0xFF) shl 8) or ((port shr 8) and 0xFF)).toUShort()

private fun networkPortToHost(port: UShort): Int {
    val value = port.toInt()
    return ((value and 0xFF) shl 8) or ((value shr 8) and 0xFF)
}

private const val MAX_HEADER_BYTES = 32 * 1024
private const val MAX_BODY_BYTES = 64 * 1024
private const val FILE_BUFFER_BYTES = 64 * 1024
private const val SOCKET_RECEIVE_TIMEOUT_SECONDS = 10L
private const val SOCKET_SEND_TIMEOUT_SECONDS = 30L
private const val SO_NOSIGPIPE_OPTION = 0x1022
private const val SHUT_RDWR_VALUE = 2
private const val CR_BYTE: Byte = 13
private const val LF_BYTE: Byte = 10
