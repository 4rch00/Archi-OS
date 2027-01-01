package com.nuvio.tv.cast

import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Lets senders in the home network find the TV and talk to it. Three quiet threads, nothing that runs without being asked. */
internal class CastServer(private val id: String, private val name: String, private val onStop: () -> Unit) {
    private class Listener(val short: String, val callback: URI, @Volatile var until: Long) { var count = 0L }

    @Volatile private var open = true
    @Volatile private var web: ServerSocket? = null
    @Volatile private var finder: MulticastSocket? = null
    @Volatile private var host = ""
    private val listeners = ConcurrentHashMap<String, Listener>()
    private val workers = ThreadPoolExecutor(4, 4, 20, TimeUnit.SECONDS, LinkedBlockingQueue(60)) { Thread(it, "cast").apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    fun start() {
        thread("cast-web") {
            val socket = PORTS.firstNotNullOfOrNull { runCatching { ServerSocket(it) }.getOrNull() } ?: ServerSocket(0)
            web = socket
            if (!open) { socket.close(); return@thread }
            host = CastReceiver.address()
            thread("cast-find") { find() }
            while (open) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                runCatching { workers.execute { runCatching { client.use(::serve) } } }.onFailure { runCatching { client.close() } }
            }
        }
    }

    fun stop() {
        open = false
        thread("cast-stop") {
            runCatching { shout("ssdp:byebye") }
            runCatching { finder?.close() }
            runCatching { web?.close() }
            workers.shutdownNow()
            onStop()
        }
    }

    private fun thread(name: String, work: () -> Unit) { Thread({ runCatching(work) }, name).apply { isDaemon = true }.start() }

    // ------------------------------------------------ being found

    private val names = listOf("upnp:rootdevice", "uuid:$id", UpnpText.DEVICE, UpnpText.TRANSPORT, UpnpText.RENDERING, UpnpText.CONNECTION)
    private fun usn(name: String) = if (name.startsWith("uuid:")) name else "uuid:$id::$name"
    private val location get() = "http://$host:${web?.localPort}/device.xml"

    private fun find() {
        val socket = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(SSDP)) }
        finder = socket
        val group = InetAddress.getByName(GROUP)
        val adapter = runCatching { NetworkInterface.getByInetAddress(InetAddress.getByName(host)) }.getOrNull()
        if (adapter != null) { socket.networkInterface = adapter; socket.joinGroup(InetSocketAddress(group, SSDP), adapter) } else socket.joinGroup(group)
        shout("ssdp:alive")
        val buffer = ByteArray(2_048)
        while (open) {
            val packet = DatagramPacket(buffer, buffer.size)
            if (runCatching { socket.receive(packet) }.isFailure) { if (open) Thread.sleep(500); continue }
            val text = String(buffer, 0, packet.length, Charsets.US_ASCII)
            if (!text.startsWith("M-SEARCH", true) || !home(packet.address)) continue
            val wanted = text.lineSequence().firstOrNull { it.startsWith("ST:", true) }?.substring(3)?.trim() ?: continue
            for (name in if (wanted == "ssdp:all") names else names.filter { it == wanted }) {
                val answer = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLOCATION: $location\r\nSERVER: Android UPnP/1.0 ArchiOS/1.0\r\nST: $name\r\nUSN: ${usn(name)}\r\n\r\n".toByteArray()
                runCatching { socket.send(DatagramPacket(answer, answer.size, packet.address, packet.port)) }
            }
        }
    }

    private fun shout(what: String) {
        val socket = finder ?: return
        for (name in names) {
            val text = ("NOTIFY * HTTP/1.1\r\nHOST: $GROUP:$SSDP\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: $location\r\nSERVER: Android UPnP/1.0 ArchiOS/1.0\r\nNT: $name\r\nNTS: $what\r\nUSN: ${usn(name)}\r\n\r\n").toByteArray()
            socket.send(DatagramPacket(text, text.size, InetAddress.getByName(GROUP), SSDP))
        }
    }

    private fun home(address: InetAddress?) = address is Inet4Address && (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress)

    // ------------------------------------------------ being asked

    private fun serve(client: Socket) {
        if (!home(client.inetAddress)) return
        client.soTimeout = 6_000
        val input = client.getInputStream().buffered()
        fun line(): String {
            val out = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) out.append(c.toChar())
                check(out.length < 8_000)
            }
            return out.toString()
        }
        val (method, path) = line().split(' ').let { it[0] to it.getOrElse(1) { "/" } }
        val headers = HashMap<String, String>()
        while (headers.size < 60) {
            val header = line().ifEmpty { null } ?: break
            headers[header.substringBefore(':').trim().lowercase()] = header.substringAfter(':', "").trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..MAX_BODY) return
        if (headers["expect"] != null) client.getOutputStream().write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
        val bytes = ByteArray(length)
        var at = 0
        while (at < length) { val n = input.read(bytes, at, length - at); if (n < 0) break; at += n }
        val short = path.substringAfterLast('/').removeSuffix(".xml")
        when {
            method == "GET" && path == "/device.xml" -> send(client, 200, UpnpText.device(name, id))
            method == "GET" -> UpnpText.abilities(short)?.let { send(client, 200, it) } ?: send(client, 404, "")
            method == "POST" && path.startsWith("/control/") -> {
                val action = headers["soapaction"].orEmpty().trim('"').substringAfter('#')
                val answer = control(short, action, String(bytes, 0, at, Charsets.UTF_8))
                send(client, if (answer.startsWith("!")) 500 else 200, answer.removePrefix("!"))
                if (short != "ConnectionManager" && !action.startsWith("Get")) tell()
            }
            method == "SUBSCRIBE" -> subscribe(client, short, headers)
            method == "UNSUBSCRIBE" -> { listeners.remove(headers["sid"].orEmpty()); send(client, 200, "") }
            else -> send(client, 404, "")
        }
    }

    private fun send(client: Socket, status: Int, text: String, more: String = "") {
        val body = text.toByteArray()
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: ${body.size}\r\n${more}EXT:\r\nServer: Android UPnP/1.0 ArchiOS/1.0\r\nConnection: close\r\n\r\n"
        client.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
    }

    private fun control(short: String, action: String, body: String): String {
        fun value(name: String) = UpnpText.tag(body, name)?.let(UpnpText::plain)
        val zero = "0:00:00"
        val answer: List<Pair<String, String>>? = when (short) {
            "AVTransport" -> when (action) {
                "SetAVTransportURI" -> {
                    val url = value("CurrentURI")
                    if (!UpnpText.playable(url)) return "!" + UpnpText.fault(716, "Resource not found")
                    CastReceiver.load(url!!, UpnpText.title(UpnpText.tag(body, "CurrentURIMetaData")) ?: "Cast")
                    emptyList()
                }
                "Play" -> if (CastReceiver.play()) emptyList() else return "!" + UpnpText.fault(701, "Transition not available")
                "Pause" -> { CastReceiver.hold(); emptyList() }
                "Stop" -> { CastReceiver.end(); emptyList() }
                "Seek" -> {
                    if (value("Unit") != "TRACK_NR") CastReceiver.seek(UpnpText.millis(value("Target")) ?: return "!" + UpnpText.fault(711, "Illegal seek target"))
                    emptyList()
                }
                "Next", "Previous" -> emptyList()
                "GetTransportInfo" -> listOf("CurrentTransportState" to CastReceiver.state, "CurrentTransportStatus" to "OK", "CurrentSpeed" to "1")
                // The address is never given back: it can hold somebody's login.
                "GetPositionInfo" -> UpnpText.time(CastReceiver.position).let { now ->
                    listOf("Track" to "1", "TrackDuration" to UpnpText.time(CastReceiver.duration), "TrackMetaData" to "", "TrackURI" to "", "RelTime" to now, "AbsTime" to now, "RelCount" to "2147483647", "AbsCount" to "2147483647")
                }
                "GetMediaInfo" -> listOf("NrTracks" to "1", "MediaDuration" to UpnpText.time(CastReceiver.duration), "CurrentURI" to "", "CurrentURIMetaData" to "", "NextURI" to "", "NextURIMetaData" to "", "PlayMedium" to "NETWORK", "RecordMedium" to "NOT_IMPLEMENTED", "WriteStatus" to "NOT_IMPLEMENTED")
                "GetDeviceCapabilities" -> listOf("PlayMedia" to "NETWORK", "RecMedia" to "NOT_IMPLEMENTED", "RecQualityModes" to "NOT_IMPLEMENTED")
                "GetTransportSettings" -> listOf("PlayMode" to "NORMAL", "RecQualityMode" to "NOT_IMPLEMENTED")
                "GetCurrentTransportActions" -> listOf("Actions" to "Play,Pause,Stop,Seek")
                else -> null
            }
            "RenderingControl" -> when (action) {
                "GetVolume" -> listOf("CurrentVolume" to CastReceiver.volume.toString())
                "SetVolume" -> { value("DesiredVolume")?.toIntOrNull()?.let { CastReceiver.volume = it }; emptyList() }
                "GetMute" -> listOf("CurrentMute" to if (CastReceiver.volume == 0) "1" else "0")
                "SetMute", "SelectPreset" -> emptyList()
                "ListPresets" -> listOf("CurrentPresetNameList" to "FactoryDefaults")
                else -> null
            }
            "ConnectionManager" -> when (action) {
                "GetProtocolInfo" -> listOf("Source" to "", "Sink" to UpnpText.sink)
                "GetCurrentConnectionIDs" -> listOf("ConnectionIDs" to "0")
                "GetCurrentConnectionInfo" -> listOf("RcsID" to "0", "AVTransportID" to "0", "ProtocolInfo" to "", "PeerConnectionManager" to "", "PeerConnectionID" to "-1", "Direction" to "Input", "Status" to "OK")
                else -> null
            }
            else -> null
        }
        return if (answer == null) "!" + UpnpText.fault(401, "Invalid Action") else UpnpText.answer("urn:schemas-upnp-org:service:$short:1", action, answer)
    }

    // ------------------------------------------------ telling Windows what is going on

    private fun subscribe(client: Socket, short: String, headers: Map<String, String>) {
        val old = headers["sid"]
        val known = old?.let { listeners[it] }
        if (old != null && known == null) return send(client, 412, "")
        val sid = old ?: "uuid:${UUID.randomUUID()}"
        val timeout = "SID: $sid\r\nTIMEOUT: Second-1800\r\n"
        if (known != null) { known.until = until(); return send(client, 200, "", timeout) }
        // Only back to whoever asked, never to another address.
        val callback = runCatching { URI(headers["callback"].orEmpty().substringAfter('<').substringBefore('>')) }.getOrNull()
        if (callback?.scheme != "http" || callback.host != client.inetAddress.hostAddress || listeners.size > 24) return send(client, 412, "")
        send(client, 200, "", timeout)
        val listener = Listener(short, callback, until())
        listeners[sid] = listener
        notify(sid, listener)
        if (short == "AVTransport") watch()
    }

    private fun until() = System.nanoTime() + TimeUnit.SECONDS.toNanos(1_860)

    @Volatile private var watching = false

    /** Looks at the player once a second, only while somebody listens. */
    private fun watch() {
        if (watching) return
        watching = true
        thread("cast-watch") {
            var before = CastReceiver.state
            while (open && listeners.isNotEmpty()) {
                Thread.sleep(1_000)
                listeners.entries.removeAll { it.value.until - System.nanoTime() < 0 }
                val now = CastReceiver.state
                if (now != before) { before = now; tell() }
            }
            watching = false
        }
    }

    private fun tell() = listeners.forEach { (sid, listener) -> runCatching { workers.execute { runCatching { notify(sid, listener) } } } }

    private fun notify(sid: String, to: Listener) = synchronized(to) {
        val body = UpnpText.change(to.short, CastReceiver.state, CastReceiver.volume).toByteArray()
        Socket().use { socket ->
            socket.soTimeout = 3_000
            socket.connect(InetSocketAddress(to.callback.host, to.callback.port.takeIf { it > 0 } ?: 80), 2_000)
            val path = to.callback.rawPath.ifEmpty { "/" } + to.callback.rawQuery?.let { "?$it" }.orEmpty()
            socket.getOutputStream().apply {
                write("NOTIFY $path HTTP/1.1\r\nHOST: ${to.callback.host}:${to.callback.port}\r\nCONTENT-TYPE: text/xml; charset=\"utf-8\"\r\nNT: upnp:event\r\nNTS: upnp:propchange\r\nSID: $sid\r\nSEQ: ${to.count++}\r\nCONTENT-LENGTH: ${body.size}\r\nCONNECTION: close\r\n\r\n".toByteArray())
                write(body)
                flush()
            }
            runCatching { socket.getInputStream().read() }
        }
    }

    private companion object {
        const val GROUP = "239.255.255.250"
        const val SSDP = 1900
        const val MAX_BODY = 60_000
        val PORTS = listOf(8791, 8792)
    }
}
