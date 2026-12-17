@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.cast

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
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
import platform.posix.AF_INET
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.SO_SNDTIMEO
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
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

private const val SERVER_TAG = "NuvioCast"
private const val MAX_HEADER_BYTES = 32 * 1024
private const val SOCKET_RECEIVE_TIMEOUT_SECONDS = 10L
private const val SOCKET_SEND_TIMEOUT_SECONDS = 30L
private const val SO_NOSIGPIPE_OPTION = 0x1022
private const val SHUT_RDWR_VALUE = 2
private const val CR_BYTE: Byte = 13
private const val LF_BYTE: Byte = 10

/**
 * Small blocking-socket HTTP/1.1 server for the cast relay on iOS. It mirrors the proven POSIX
 * server pattern used by the Music LAN servers, but is self-contained in the cast package and
 * binds only the phone's Wi-Fi IPv4 address on an ephemeral port:
 *
 *  - `socket` + `bind` (to [bindAddress]) + `listen`, then `poll` + `accept` on
 *    [musicIoDispatcher]; each connection runs in its own coroutine on the server scope;
 *  - one GET/HEAD/OPTIONS request per connection (bounded headers, lower-cased names), always
 *    answering `Connection: close`; the handler writes the response itself so proxied bodies of
 *    unknown length can be streamed straight to the socket;
 *  - `SO_NOSIGPIPE` and send/receive timeouts on each client socket, so a TV that disappears
 *    mid-transfer only fails its own connection;
 *  - [stop] marks the server stopped, shuts down the listener and every open client socket, and
 *    cancels the scope (which also cancels in-flight upstream Ktor calls in the handler).
 */
internal class CastRelayServer(
    private val bindAddress: String,
    private val handler: suspend (RelayHttpRequest, RelayConnection) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val lock = SynchronizedObject()
    private var listenFd: Int = -1
    @Volatile
    private var boundPort: Int = -1
    private var started = false
    @Volatile
    private var stopped = false
    private val clients = LinkedHashSet<Int>()
    private var acceptJob: Job? = null

    val port: Int get() = boundPort

    val isRunning: Boolean
        get() = synchronized(lock) { started && !stopped && listenFd >= 0 }

    /** Binds and starts accepting; returns the actual listening port. Throws on failure. */
    fun start(): Int {
        synchronized(lock) {
            if (started) throw IllegalStateException("The cast relay server is already running.")
            started = true
        }
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        if (fd < 0) throw IllegalStateException("Couldn't open a local network socket.")
        try {
            configureSocket(fd, listener = true)
            val port = bindAndListen(fd)
            synchronized(lock) {
                if (stopped) throw IllegalStateException("The cast relay server was stopped.")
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

    private fun bindAndListen(fd: Int): Int = memScoped {
        val word = ipv4NetworkWord(bindAddress)
            ?: throw IllegalStateException("Couldn't read the Wi-Fi address for the cast relay.")
        val address = alloc<sockaddr_in>()
        address.sin_len = sizeOf<sockaddr_in>().toUByte()
        address.sin_family = AF_INET.toUByte()
        address.sin_port = hostPortToNetwork(0)
        address.sin_addr.s_addr = word
        if (bind(fd, address.ptr.reinterpret<sockaddr>(), sizeOf<sockaddr_in>().toUInt()) != 0) {
            throw IllegalStateException("Couldn't bind a port on the local network.")
        }
        if (listen(fd, 16) != 0) {
            throw IllegalStateException("Couldn't listen on the local network.")
        }
        val bound = alloc<sockaddr_in>()
        val length = intArrayOf(sizeOf<sockaddr_in>().toInt())
        length.usePinned { pinned ->
            if (getsockname(fd, bound.ptr.reinterpret<sockaddr>(), pinned.addressOf(0).reinterpret<UIntVar>()) != 0) {
                throw IllegalStateException("Couldn't read the cast relay port.")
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
            // SO_NOSIGPIPE is 0x1022 on Darwin; a vanished TV must not raise SIGPIPE.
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
                if (ready <= 0) continue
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
        val connection = RelayConnection(fd)
        val request = try {
            readRequest(fd)
        } catch (failure: RelayRequestError) {
            val statusLine = when (failure.status) {
                431 -> "431 Request Header Fields Too Large"
                413 -> "413 Payload Too Large"
                else -> "400 Bad Request"
            }
            connection.writeText(
                "HTTP/1.1 $statusLine\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n",
            )
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return
        }
        if (request == null) return
        try {
            handler(request, connection)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(SERVER_TAG, "cast relay request ${request.path} failed: ${failure.message}")
        }
    }

    private fun readRequest(fd: Int): RelayHttpRequest? {
        val headerBuffer = ByteArray(MAX_HEADER_BYTES)
        var headerLength = 0
        var headerEnd = -1
        while (headerLength < headerBuffer.size) {
            val read = readFromFd(fd, headerBuffer, headerLength, headerBuffer.size - headerLength)
            // A read <= 0 means the client closed before sending a full request.
            if (read <= 0) return null
            headerLength += read
            headerEnd = indexOfHeaderEnd(headerBuffer, headerLength)
            if (headerEnd >= 0) break
        }
        if (headerEnd < 0) throw RelayRequestError(431, "Request headers are too large.")
        val headerText = headerBuffer.decodeToString(0, headerEnd)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) throw RelayRequestError(400, "Bad request.")
        val requestLine = lines[0].trim().split(' ', limit = 3)
        if (requestLine.size < 3) throw RelayRequestError(400, "Bad request.")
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

        val headers = LinkedHashMap<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isNotEmpty()) headers[name] = value
        }
        val question = target.indexOf('?')
        val rawPath = if (question >= 0) target.substring(0, question) else target
        val rawQuery = if (question >= 0) target.substring(question + 1) else null
        return RelayHttpRequest(
            method = method,
            path = rawPath.ifEmpty { "/" },
            query = rawQuery,
            headers = headers,
        )
    }
}

/** One parsed HTTP request for the cast relay. Path and query are kept raw (not percent-decoded). */
internal class RelayHttpRequest(
    val method: String,
    val path: String,
    val query: String?,
    val headers: Map<String, String>,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    /** The request target as it appeared after the method: `/path` or `/path?query`. */
    val target: String get() = if (query != null) "$path?$query" else path
}

/** Byte sink for one relay client connection; returns false once the TV has gone away. */
internal class RelayConnection internal constructor(private val fd: Int) {
    fun writeText(text: String): Boolean {
        val bytes = text.encodeToByteArray()
        return writeAllFd(fd, bytes, 0, bytes.size)
    }

    fun writeBytes(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): Boolean =
        writeAllFd(fd, bytes, offset, count)
}

private class RelayRequestError(val status: Int, message: String) : Exception(message)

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

// All iOS targets are little-endian; network-order fields are built by hand like DlnaCast.ios.kt.
private fun ipv4NetworkWord(address: String): UInt? {
    val parts = address.trim().split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for (index in 0 until 4) {
        val value = parts[index].toIntOrNull() ?: return null
        if (value !in 0..255) return null
        octets[index] = value
    }
    return octets[0].toUInt() or
        (octets[1].toUInt() shl 8) or
        (octets[2].toUInt() shl 16) or
        (octets[3].toUInt() shl 24)
}

private fun hostPortToNetwork(port: Int): UShort =
    (((port and 0xFF) shl 8) or ((port shr 8) and 0xFF)).toUShort()

private fun networkPortToHost(port: UShort): Int {
    val value = port.toInt()
    return ((value and 0xFF) shl 8) or ((value shr 8) and 0xFF)
}
