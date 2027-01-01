package com.nuvio.app.features.games

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * From the game to the remote control and back, on the phone of whoever leads: nobody has to get up to
 * switch something in the app. The app sets it up; without it there is no such button.
 */
internal object GameRemote {
    /** Switches the remote control on if it is off, and tells where it is once that is known. */
    @Volatile var open: (() -> String?)? = null
}

/**
 * The phones' side of every game: one page and a few small questions to it, only in the home network
 * and only while the game is open. The room's code is part of the address.
 */
internal abstract class GameHttp(val code: String, ports: List<Int> = PORTS) {
    private val socket: ServerSocket = ports.firstNotNullOfOrNull { runCatching { ServerSocket(it) }.getOrNull() } ?: ServerSocket(0)
    private val workers = Executors.newCachedThreadPool { Thread(it, "game").apply { isDaemon = true } }

    private val clients: MutableSet<Socket> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    val port: Int get() = socket.localPort
    /** Looked up once: asking for the network adapters takes a while on some computers. */
    val address: String by lazy { "http://${lanAddress()}:$port/$code" }

    /** All players hold their phones only, there is no big screen: the page shows everything itself. */
    var handheld = false

    /** Changes with everything the phones have to show. */
    protected abstract val stamp: String

    /**
     * Answers as soon as there is something new, so every phone has a question at the same moment and
     * not whenever it happens to ask. [known]: what the phone shows now.
     */
    protected fun await(known: String?) {
        val until = System.nanoTime() + WAIT_MS * 1_000_000
        while (known == stamp && System.nanoTime() < until) Thread.sleep(8)
    }

    protected class Reply(val type: String, val bytes: ByteArray) {
        constructor(type: String, text: String) : this("$type; charset=utf-8", text.toByteArray(Charsets.UTF_8))
    }

    /** The game's logo, for the phones too. */
    protected abstract val logo: GameLogo

    protected abstract val page: String

    /** Only the phone of whoever leads the game may also control the app. */
    protected open fun leads(id: String): Boolean = false

    /** Null: there is no such thing. */
    protected abstract fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply?

    protected fun json(text: String) = Reply("application/json", text)
    protected fun done(ok: Boolean) = json("{\"ok\":$ok}")
    /** An id is only ever made of small letters and digits. */
    protected fun joined(id: String?) = json(if (id == null) "{\"id\":null}" else if (id[0] == '?' || id[0] == '!') "{\"id\":null,\"pin\":\"${id.drop(1)}\",\"wrong\":${id[0] == '!'}}" else "{\"id\":\"$id\"}")

    fun open() {
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                clients += client
                // More than a full room of phones ever needs is somebody else.
                if (clients.size > MAX_CLIENTS) { clients -= client; runCatching { client.close() }; continue }
                runCatching { workers.execute { runCatching { client.use { val input = it.getInputStream().buffered(); while (serve(it, input)) Unit } }; clients -= client } }.onFailure { clients -= client; runCatching { client.close() } }
            }
        }, "game-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { socket.close() }
        clients.forEach { runCatching { it.close() } }
        workers.shutdownNow()
    }

    /** One question on a line that stays open: a new one for every question costs time and, with a weak Wi-Fi, sometimes a second. False: the phone hung up. */
    private fun serve(client: Socket, input: java.io.InputStream): Boolean {
        client.soTimeout = 6_000
        client.tcpNoDelay = true
        fun line(): String {
            val out = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) out.append(c.toChar())
                if (out.length > 4_000) error("too long")
            }
            return out.toString()
        }
        val first = line()
        if (first.isEmpty()) return false
        val (method, target) = first.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        var length = 0
        for (i in 0 until 100) {
            val header = line()
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        if (length > MAX_BODY) return false
        val body = if (length > 0) {
            val bytes = ByteArray(length)
            var at = 0
            while (at < length) {
                val n = input.read(bytes, at, length - at)
                if (n < 0) break
                at += n
            }
            String(bytes, 0, at, Charsets.UTF_8)
        } else {
            ""
        }
        val path = target.substringBefore('?').trim('/').split('/')
        val post = method == "POST"
        val answer = when {
            path[0] != code -> null
            path.size == 1 -> Reply("text/html", page.replace("%BASE%", "/$code"))
            path[1] == "face" -> path.getOrNull(2)?.toIntOrNull()?.let(QuizFaces::bytes)?.let { Reply("image/webp", it) }
            path[1] == "font" -> font?.let { Reply("font/woff2", it) }
            path[1] == "karte" -> QuizMap.of(path.getOrNull(2))?.bytes?.let { Reply("text/plain", it) }
            path[1] == "song" -> QuizSongs.onAir?.sound?.let { Reply("audio/mpeg", it) }
            path[1] == "logo" -> logo.bytes?.let { Reply("image/webp", it) }
            path[1] == "remote" -> if (post && !handheld && leads(form(body)["id"].orEmpty())) json("{\"at\":\"${GameRemote.open?.invoke().orEmpty()}\"}") else null
            else -> handle(post, path[1], form(if (post) body else target.substringAfter('?', "")))
        }
        if (answer != null) reply(client, 200, answer)
        else reply(client, 404, Reply("text/plain", "Dieses Spiel gibt es nicht (mehr). Scann den QR-Code noch einmal."))
        return !client.isClosed
    }

    private fun form(text: String): Map<String, String> = text.split('&').filter { '=' in it }.associate {
        it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
    }

    private fun reply(client: Socket, status: Int, answer: Reply) {
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Not Found"}\r\nContent-Type: ${answer.type}\r\nContent-Length: ${answer.bytes.size}\r\n" +
            "Cache-Control: ${if (answer.type.startsWith("image/") || answer.type.startsWith("font/") || answer.type == "text/plain" && status == 200 && answer.bytes.size > 9_000) "private, max-age=86400" else "no-store"}\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: keep-alive\r\nKeep-Alive: timeout=5\r\n\r\n"
        client.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(answer.bytes)
            flush()
        }
    }

    companion object {
        /** Outfit, a free typeface (SIL Open Font License), so every phone looks the same. */
        private val font: ByteArray? by lazy { GameHttp::class.java.getResourceAsStream("/assets/games/show.woff2")?.use { it.readBytes() } }
        private val PORTS = listOf(8787, 8788, 8789)
        private const val CODE_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private const val MAX_BODY = 8_000
        private const val MAX_CLIENTS = 400
        /** Shorter than a phone may be silent before it counts as gone. */
        private const val WAIT_MS = 1_200L
        fun newCode(): String = (1..5).map { CODE_CHARS[java.security.SecureRandom().nextInt(CODE_CHARS.length)] }.joinToString("")
        private val Virtual = Regex("virtual|vmware|hyper-v|vethernet|docker|wsl|vpn|tap|tun|wireguard|tailscale|zerotier|loopback", RegexOption.IGNORE_CASE)

        /** This device's address in the home network, not the one of a VPN or a virtual machine. */
        fun lanAddress(): String {
            val home = runCatching {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                    .filterNot { Virtual.containsMatchIn(it.name + " " + it.displayName.orEmpty()) }
                    .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress }
            }.getOrDefault(emptyList())
            // With several, the one used for the way out.
            val out = runCatching {
                DatagramSocket().use { it.connect(InetAddress.getByName("192.0.2.1"), 9); it.localAddress.hostAddress }
            }.getOrNull()
            return home.firstOrNull { it == out } ?: home.firstOrNull() ?: out ?: "127.0.0.1"
        }
    }
}

internal fun <T : GameHttp> T.start(): T = apply { open() }
