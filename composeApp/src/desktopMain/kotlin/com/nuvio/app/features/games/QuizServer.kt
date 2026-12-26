package com.nuvio.app.features.games

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The phones' side of the quiz: one page and three small questions to it, only in the home network
 * and only while the quiz is open. The room's code is part of the address.
 */
internal class QuizServer(private val game: QuizGame, val code: String = newCode(), private val now: () -> Long = System::currentTimeMillis) {
    private val socket: ServerSocket = PORTS.firstNotNullOfOrNull { runCatching { ServerSocket(it) }.getOrNull() } ?: ServerSocket(0)
    private val workers = Executors.newFixedThreadPool(24) { Thread(it, "quiz").apply { isDaemon = true } }

    val port: Int get() = socket.localPort
    /** Looked up once: asking for the network adapters takes a while on some computers. */
    val address: String by lazy { "http://${lanAddress()}:$port/$code" }

    fun start(): QuizServer {
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                runCatching { workers.execute { runCatching { client.use(::serve) } } }.onFailure { runCatching { client.close() } }
            }
        }, "quiz-accept").apply { isDaemon = true }.start()
        return this
    }

    fun stop() {
        runCatching { socket.close() }
        workers.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = 5_000
        val input = client.getInputStream().buffered()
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
        val (method, target) = line().split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        var length = 0
        for (i in 0 until 100) {
            val header = line()
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val body = if (length in 1..2_000) String(input.readNBytes(length), Charsets.UTF_8) else ""
        val path = target.substringBefore('?').trim('/').split('/')
        val fields = form(if (method == "POST") body else target.substringAfter('?', ""))
        when {
            path[0] != code -> reply(client, 404, "text/plain", "Dieses Spiel gibt es nicht (mehr). Scann den QR-Code noch einmal.")
            path.size == 1 -> reply(client, 200, "text/html", QuizPage.html)
            method == "POST" && path[1] == "join" -> {
                val id = game.join(fields["name"].orEmpty(), fields["key"].orEmpty(), fields["avatar"].orEmpty())
                reply(client, 200, "application/json", buildJsonObject { put("id", id?.let(::JsonPrimitive) ?: JsonNull) }.toString())
            }
            method == "POST" && path[1] == "answer" -> {
                val ok = game.answer(fields["id"].orEmpty(), fields["round"]?.toIntOrNull() ?: -1, fields["choice"]?.toIntOrNull() ?: -1)
                reply(client, 200, "application/json", buildJsonObject { put("ok", ok) }.toString())
            }
            method == "POST" && path[1] == "guess" -> {
                val ok = game.guess(fields["id"].orEmpty(), fields["round"]?.toIntOrNull() ?: -1, fields["number"]?.toLongOrNull() ?: -1)
                reply(client, 200, "application/json", buildJsonObject { put("ok", ok) }.toString())
            }
            method == "POST" && path[1] == "control" -> {
                val ok = control(fields["id"].orEmpty(), fields["do"].orEmpty(), fields["value"].orEmpty())
                reply(client, 200, "application/json", buildJsonObject { put("ok", ok) }.toString())
            }
            // The page was closed or put away; it says so itself, so the game stops at once.
            method == "POST" && path[1] == "bye" -> {
                game.away(fields["id"].orEmpty())
                reply(client, 200, "text/plain", "")
            }
            path[1] == "state" -> {
                val id = fields["id"].orEmpty()
                if (game.view.players.any { it.id == id }) game.seen(id)
                reply(client, 200, "application/json", state(id))
            }
            else -> reply(client, 404, "text/plain", "")
        }
    }

    /** The leader's phone sets the game up; everyone else may stop it for a moment and leave. */
    internal fun control(id: String, what: String, value: String): Boolean {
        val v = game.view
        if (v.players.none { it.id == id }) return false
        when {
            what == "pause" -> return true.also { game.pause(id) }
            what == "leave" -> return true.also { game.leave(id) }
            what == "resume" && v.pausedBy == id -> return true.also { game.resume() }
        }
        if (v.leader != id) return false
        val s = v.settings
        // Other people are named, their ids stay secret.
        fun person() = v.players.firstOrNull { it.name == value }?.id
        when (what) {
            "start" -> game.start()
            "next" -> game.next()
            "lobby" -> game.lobby()
            "finish" -> game.finish()
            "resume" -> game.resume()
            "rounds" -> value.toIntOrNull()?.takeIf { it in ROUNDS }?.let { game.change(s.copy(rounds = it, minutes = 0)) }
            "minutes" -> value.toIntOrNull()?.takeIf { it in QuizBoard.MINUTES }?.let { game.change(s.copy(minutes = it)) }
            "estimates" -> game.change(s.copy(estimates = value == "1"))
            "bomb" -> game.change(s.copy(bomb = value == "1"))
            "seconds" -> value.toIntOrNull()?.takeIf { it in SECONDS }?.let { game.change(s.copy(seconds = it)) }
            "level" -> value.toIntOrNull()?.takeIf { it in 0..3 }?.let { game.change(s.copy(level = it)) }
            "tone" -> value.toIntOrNull()?.takeIf { it in 0..QuizTone.entries.size }?.let { game.change(s.copy(tone = QuizTone.entries.getOrNull(it))) }
            "teams" -> game.change(s.copy(teams = value == "1"))
            "category" -> if (value.isEmpty()) game.change(s.copy(categories = emptySet())) else if (value in QuizQuestions.categories) {
                game.change(s.copy(categories = if (value in s.categories) s.categories - value else s.categories + value))
            }
            "team" -> person()?.let(game::changeTeam)
            "lead" -> person()?.let(game::lead)
            "remove" -> person()?.takeIf { it != id }?.let(game::remove)
            else -> return false
        }
        return true
    }

    /** What one phone may know: the right answer only once the question is over, nobody else's id. */
    internal fun state(id: String): String {
        val v = game.view
        val me = v.players.firstOrNull { it.id == id }
        return buildJsonObject {
            put("phase", v.phase.name)
            put("known", me != null)
            put("removed", game.wasRemoved(id))
            put("round", v.round)
            put("rounds", game.rounds)
            put("teams", v.settings.teams)
            put("players", v.players.size)
            put("left", v.left(now()))
            put("paused", v.paused)
            put("goesOn", v.countdown(now()) ?: 0)
            put("pausedBy", v.players.firstOrNull { it.id == v.pausedBy }?.name.orEmpty())
            put("mine", v.pausedBy != null && v.pausedBy == id)
            put("missing", JsonArray(v.missing.map { JsonPrimitive(it.name) }))
            put("leadName", v.players.firstOrNull { it.id == v.leader }?.let { it.avatar + " " + it.name }.orEmpty())
            put("total", if (v.phase == QuizPhase.READY) QuizGame.READY_MS else v.settings.seconds * 1000L)
            // Nobody gets more time to think while the game stands still.
            if (!v.paused && (v.phase == QuizPhase.QUESTION || v.phase == QuizPhase.REVEAL)) {
                put("choices", JsonArray(v.choices.map(::JsonPrimitive)))
            }
            put("estimate", v.estimate != null)
            put("minutesLeft", if (v.settings.minutes > 0) (v.playLeft(now()) + 59_999) / 60_000 else -1L)
            put("bomb", v.bomb != null && v.bomb == id)
            put("bombName", v.players.firstOrNull { it.id == v.bomb }?.name.orEmpty())
            put("boom", v.players.firstOrNull { it.id == v.boom }?.name.orEmpty())
            if (v.phase == QuizPhase.LOBBY) {
                put("faces", JsonArray(QuizFaces.all.map { f -> JsonArray(listOf(f, QuizFaces.title(f), if (v.players.any { it.avatar == f && it.id != id }) "1" else "").map(::JsonPrimitive)) }))
            }
            put("category", v.category)
            put("double", v.double)
            if (v.phase == QuizPhase.LOBBY || v.phase == QuizPhase.READY && v.round == 0) put("rules", JsonArray(game.rules.map(::JsonPrimitive)))
            if (v.phase == QuizPhase.REVEAL) {
                put("next", game.upNext)
                v.estimate?.let { put("solution", it.written(it.number)) }
                put("remark", v.remarks[id].orEmpty())
            }
            if (v.phase == QuizPhase.REVEAL) put("right", v.rightChoice ?: -1)
            if (me != null && v.leader == id) {
                put("leader", true)
                if (v.phase == QuizPhase.LOBBY) {
                    put("people", JsonArray(v.players.map { p -> JsonArray(listOf(p.name, p.avatar, "${p.team}", if (p.away) "1" else "", if (p.id == id) "1" else "").map(::JsonPrimitive)) }))
                    put("roundsSet", v.settings.rounds)
                    put("seconds", v.settings.seconds)
                    put("minutes", v.settings.minutes)
                    put("estimates", v.settings.estimates)
                    put("bombs", v.settings.bomb)
                    put("level", v.settings.level)
                    put("tone", v.settings.tone?.ordinal ?: QuizTone.entries.size)
                    put("categories", JsonArray(QuizQuestions.categories.map(::JsonPrimitive)))
                    put("chosen", JsonArray(v.settings.categories.map(::JsonPrimitive)))
                }
            }
            if (me != null) {
                put("name", me.name)
                put("avatar", me.avatar)
                put("streak", if (v.phase == QuizPhase.QUESTION) 0 else me.streak)
                put("team", me.team)
                put("score", me.score)
                put("choice", me.choice ?: -1)
                // Whether it was right shows only together with everyone else's.
                put("gained", if (v.phase == QuizPhase.QUESTION) 0 else me.lastPoints + me.lost)
                put("lost", me.lost)
                put("title", QuizFaces.title(me.avatar))
                v.estimate?.let { e -> me.guess?.let { put("guess", e.written(it)) } }
                put("score", if (v.phase == QuizPhase.QUESTION) me.score - me.lastPoints else me.score)
                put("rank", v.ranking.indexOfFirst { it.id == id } + 1)
            }
        }.toString()
    }

    private fun form(text: String): Map<String, String> = text.split('&').filter { '=' in it }.associate {
        it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
    }

    private fun reply(client: Socket, status: Int, type: String, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Not Found"}\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        client.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    companion object {
        val ROUNDS = listOf(5, 10, 15, 20)
        val SECONDS = listOf(10, 20, 30)
        private val PORTS = listOf(8787, 8788, 8789)
        private const val CODE_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        fun newCode(): String = (1..5).map { CODE_CHARS[java.security.SecureRandom().nextInt(CODE_CHARS.length)] }.joinToString("")
        private val Virtual = Regex("virtual|vmware|hyper-v|vethernet|docker|wsl|vpn|tap|tun|wireguard|tailscale|zerotier|loopback", RegexOption.IGNORE_CASE)

        /** This computer's address in the home network, not the one of a VPN or a virtual machine. */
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
