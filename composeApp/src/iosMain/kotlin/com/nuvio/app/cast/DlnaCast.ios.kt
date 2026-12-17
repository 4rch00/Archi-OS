package com.nuvio.app.cast

import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import platform.posix.AF_INET
import platform.posix.SOCK_DGRAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_BROADCAST
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.bind
import platform.posix.close
import platform.posix.recvfrom
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.timeval
import kotlin.time.TimeSource

private const val SSDP_ADDRESS = "239.255.255.250"
private const val SSDP_PORT = 1900
private const val SSDP_RECEIVE_TIMEOUT_MS = 250
private const val SSDP_MAX_WAIT_MS = 15_000L
private const val SSDP_BUFFER_SIZE = 8 * 1024

private val ssdpTargets = listOf(
    "urn:schemas-upnp-org:device:MediaRenderer:1",
    "urn:schemas-upnp-org:device:MediaRenderer:2",
    "urn:schemas-upnp-org:service:AVTransport:1",
    "upnp:rootdevice",
)

/**
 * SSDP M-SEARCH on iOS: sends probes for MediaRenderers (and AVTransport / root devices) over a
 * UDP socket via the POSIX API, then collects the unique LOCATION header URLs from answers until
 * [timeoutMs]. iOS only delivers the replies once the user has granted local-network access (see
 * `NSLocalNetworkUsageDescription` in Info.plist).
 *
 * Everything after this raw multicast probe — fetching each device description over Ktor with the
 * shared client engine, parsing it and resolving the AVTransport/RenderingControl URLs — lives in
 * the shared [DlnaCast] object.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun ssdpDiscoverDlna(timeoutMs: Long): List<String> = withContext(musicIoDispatcher) {
    if (timeoutMs <= 0L) return@withContext emptyList()
    val waitMs = timeoutMs.coerceAtMost(SSDP_MAX_WAIT_MS)
    val started = TimeSource.Monotonic.markNow()
    val locations = LinkedHashSet<String>()
    val fd = socket(AF_INET, SOCK_DGRAM, 0)
    if (fd < 0) return@withContext emptyList()
    try {
        memScoped {
            // An int socket option is 4 bytes on iOS; write the little-endian 1 by hand so this
            // doesn't depend on cinterop's allocation helpers for primitive vars.
            val enable = allocArray<ByteVar>(4)
            enable[0] = 1
            enable[1] = 0
            enable[2] = 0
            enable[3] = 0
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, enable, 4u)
            setsockopt(fd, SOL_SOCKET, SO_BROADCAST, enable, 4u)

            val receiveTimeout = alloc<timeval>()
            receiveTimeout.tv_sec = 0L
            receiveTimeout.tv_usec = SSDP_RECEIVE_TIMEOUT_MS * 1000
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, receiveTimeout.ptr, sizeOf<timeval>().toUInt())

            val local = alloc<sockaddr_in>()
            local.sin_len = sizeOf<sockaddr_in>().toUByte()
            local.sin_family = AF_INET.toUByte()
            local.sin_port = networkPort(0)
            local.sin_addr.s_addr = 0u
            if (bind(fd, local.ptr.reinterpret<sockaddr>(), sizeOf<sockaddr_in>().toUInt()) != 0) {
                return@memScoped
            }

            val destination = alloc<sockaddr_in>()
            destination.sin_len = sizeOf<sockaddr_in>().toUByte()
            destination.sin_family = AF_INET.toUByte()
            destination.sin_port = networkPort(SSDP_PORT)
            destination.sin_addr.s_addr = ipv4Address(239, 255, 255, 250)

            for (target in ssdpTargets) {
                val message = ssdpSearchMessage(target).encodeToByteArray()
                message.usePinned { pinned ->
                    sendto(
                        fd,
                        pinned.addressOf(0),
                        message.size.toULong(),
                        0,
                        destination.ptr.reinterpret<sockaddr>(),
                        sizeOf<sockaddr_in>().toUInt(),
                    )
                }
            }

            val buffer = ByteArray(SSDP_BUFFER_SIZE)
            while (isActive && started.elapsedNow().inWholeMilliseconds < waitMs) {
                val received = buffer.usePinned { pinned ->
                    recvfrom(fd, pinned.addressOf(0), buffer.size.toULong(), 0, null, null)
                }.toInt()
                if (received <= 0) continue
                val response = buffer.decodeToString(0, received.coerceAtMost(buffer.size))
                val location = parseSsdpLocation(response) ?: continue
                locations.add(location)
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        // Discovery is best-effort: a socket failure simply reports no renderers.
    } finally {
        close(fd)
    }
    locations.toList()
}

private fun ssdpSearchMessage(target: String): String = listOf(
    "M-SEARCH * HTTP/1.1",
    "HOST: $SSDP_ADDRESS:$SSDP_PORT",
    "MAN: \"ssdp:discover\"",
    "MX: 2",
    "ST: $target",
    "",
    "",
).joinToString("\r\n")

// All iOS targets are little-endian, so network-order 16/32-bit fields are built by hand instead
// of relying on htons() being exposed to Kotlin/Native.
private fun networkPort(port: Int): UShort =
    (((port and 0xFF) shl 8) or ((port shr 8) and 0xFF)).toUShort()

private fun ipv4Address(a: Int, b: Int, c: Int, d: Int): UInt =
    a.toUInt() or (b.toUInt() shl 8) or (c.toUInt() shl 16) or (d.toUInt() shl 24)
