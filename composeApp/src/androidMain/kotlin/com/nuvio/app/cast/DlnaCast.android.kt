package com.nuvio.app.cast

import android.net.wifi.WifiManager
import android.util.Log
import com.nuvio.app.music.MusicPrefs
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

private const val TAG = "NuvioDLNA"
private const val SSDP_ADDRESS = "239.255.255.250"
private const val SSDP_PORT = 1900

/**
 * SSDP M-SEARCH on Android: sends probes for MediaRenderers (and AVTransport / root devices)
 * over a multicast UDP socket while holding a WifiManager MulticastLock so the Wi-Fi radio keeps
 * delivering multicast replies, then collects the unique LOCATION header URLs until [timeoutMs].
 */
internal actual suspend fun ssdpDiscoverDlna(timeoutMs: Long): List<String> = withContext(musicIoDispatcher) {
    val app = MusicPrefs.applicationContext() ?: return@withContext emptyList()
    val wifi = app.getSystemService(WifiManager::class.java)
    val lock = runCatching {
        wifi?.createMulticastLock("nuvio-dlna")?.also {
            it.setReferenceCounted(false)
            it.acquire()
        }
    }.getOrNull()
    val locations = LinkedHashSet<String>()
    try {
        DatagramSocket().use { socket ->
            socket.soTimeout = 250
            val targets = listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:device:MediaRenderer:2",
                "urn:schemas-upnp-org:service:AVTransport:1",
                "upnp:rootdevice",
            )
            val address = InetAddress.getByName(SSDP_ADDRESS)
            for (target in targets) {
                val message = listOf(
                    "M-SEARCH * HTTP/1.1",
                    "HOST: $SSDP_ADDRESS:$SSDP_PORT",
                    "MAN: \"ssdp:discover\"",
                    "MX: 2",
                    "ST: $target",
                    "", "",
                ).joinToString("\r\n").toByteArray(Charsets.US_ASCII)
                runCatching {
                    socket.send(DatagramPacket(message, message.size, address, SSDP_PORT))
                }
            }
            val until = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(8 * 1024)
            while (System.currentTimeMillis() < until) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                val response = String(packet.data, packet.offset, packet.length, Charsets.US_ASCII)
                val location = parseSsdpLocation(response) ?: continue
                locations.add(location)
            }
        }
    } catch (error: Exception) {
        Log.w(TAG, "SSDP discovery failed: ${error.message}")
    } finally {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }
    Log.i(TAG, "SSDP found ${locations.size} DLNA location(s)")
    locations.toList()
}
