package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.livetv.platform.toLiveTvJsonElement
import com.nuvio.app.livetv.platform.xmltvUtcTimestamp
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject

/** One live channel from a Stalker (Ministra) portal. */
class StalkerChannel(
    val id: String,
    val name: String,
    val number: Int,
    /** What the portal wants back to give out a stream link (for example "ffrt http://localhost/ch/12"). */
    val cmd: String,
    val logo: String?,
    val genreId: String,
    /** The id its guide uses, when it has one. */
    val epgId: String?,
    val archiveDays: Int,
)

class StalkerProgram(val startSec: Long, val stopSec: Long, val title: String, val description: String?)

class StalkerException(message: String) : Exception(message)

/**
 * Talks to a Stalker / Ministra IPTV portal the way a MAG set-top box does: a handshake gives a token, the
 * token goes with every request, and each channel's stream link is asked for just before it plays (the links
 * are temporary).
 */
class StalkerClient internal constructor(
    portal: String,
    mac: String,
    private val http: HttpClient = newStalkerHttpClient(),
    private val userAgent: String = STB_USER_AGENT,
) {
    private val origin: String
    private val prefix: String
    private val candidates: List<String>
    val mac: String = normalizeMac(mac)

    @Volatile private var api: String? = null
    @Volatile private var token: String = ""
    private val loginMutex = Mutex()

    init {
        val parts = splitPortal(portal)
        origin = parts.first
        prefix = parts.second
        candidates = endpointCandidates(portal)
    }

    private val serial: String = sha256(this.mac).take(13).uppercase()
    private val deviceId: String = sha256(this.mac + "id")

    /** Where logos with just a file name live. */
    private val logoBase: String get() = "$origin$prefix/misc/logos/320/"

    private fun query(endpoint: String, vararg params: Pair<String, String>): String =
        endpoint + (if (endpoint.contains('?')) "&" else "?") +
            params.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter(spaceToPlus = true)}" } + "&JsHttpRequest=1-xml"

    private suspend fun call(url: String): JsonObject {
        val response = http.get(url) {
            header("User-Agent", userAgent)
            header("X-User-Agent", "Model: MAG250; Link: WiFi")
            header("Accept", "*/*")
            header("Referer", "$origin$prefix/c/")
            header("Cookie", "mac=$mac; stb_lang=en; timezone=GMT")
            if (token.isNotEmpty()) header("Authorization", "Bearer $token")
        }
        val code = response.status.value
        if (code == 401 || code == 403) throw StalkerException("The portal refused this device (HTTP $code). Check the MAC address.")
        if (code !in 200..299) throw StalkerException("The portal answered HTTP $code")
        val text = response.bodyAsText().trim().removePrefix("\uFEFF")
        return parseJson(text) ?: throw StalkerException("The portal didn't answer like a Stalker portal")
    }

    /** Finds the portal's address for requests, and signs in. Done again when the token stops working. */
    suspend fun login(force: Boolean = false) {
        loginMutex.withLock { loginLocked(force) }
    }

    private suspend fun loginLocked(force: Boolean) {
        if (!force && api != null && token.isNotEmpty()) return
        var failure: Exception? = null
        var refused: Exception? = null
        for (endpoint in (api?.let { listOf(it) } ?: candidates)) {
            try {
                token = ""
                val hello = call(query(endpoint, "type" to "stb", "action" to "handshake", "token" to "", "prehash" to ""))
                val fresh = hello.jsonObject("js")?.jsonString("token").orEmpty()
                if (fresh.isBlank()) throw StalkerException("No token from the portal")
                token = fresh
                api = endpoint
                // Introduces this "box"; many portals refuse channel requests until it has been done.
                runCatching {
                    val metrics = buildJsonObject {
                        put("mac", mac)
                        put("sn", serial)
                        put("type", "STB")
                        put("model", "MAG250")
                        put("uid", "")
                        put("random", "")
                    }.toString()
                    call(query(endpoint,
                        "type" to "stb", "action" to "get_profile", "hd" to "1",
                        "ver" to "ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; PORTAL version: 5.5.0; API Version: JS API version: 343; STB API version: 146; Player Engine version: 0x58c",
                        "num_banks" to "2", "sn" to serial, "stb_type" to "MAG250", "client_type" to "STB",
                        "image_version" to "218", "video_out" to "hdmi", "device_id" to deviceId, "device_id2" to deviceId,
                        "signature" to "", "auth_second_step" to "1", "hw_version" to "1.7-BD-00", "not_valid_token" to "0",
                        "api_signature" to "262", "prehash" to "", "metrics" to metrics,
                    ))
                }
                return
            } catch (e: Exception) {
                failure = e
                // A portal that answered but turned this device away says more than the addresses that were just wrong.
                if (e.message?.contains("refused this device") == true) refused = e
            }
        }
        token = ""
        api = null
        throw StalkerException((refused ?: failure)?.message ?: "Couldn't reach the portal")
    }

    /** Runs a request, signing in first, and again once if the portal says the token is no good. */
    private suspend fun <T> withSession(block: suspend (String) -> T): T {
        login()
        return try {
            block(api!!)
        } catch (e: StalkerException) {
            login(force = true)
            block(api!!)
        }
    }

    suspend fun genres(): Map<String, String> = withSession { endpoint ->
        val js = call(query(endpoint, "type" to "itv", "action" to "get_genres"))["js"]
        val out = LinkedHashMap<String, String>()
        val arr = (js as? JsonArray) ?: ((js as? JsonObject)?.get("data") as? JsonArray)
        if (arr != null) for (element in arr) {
            val g = element as? JsonObject ?: continue
            out[g.jsonString("id")] = g.jsonString("title").ifBlank { g.jsonString("name") }
        }
        out
    }

    suspend fun channels(): List<StalkerChannel> = withSession { endpoint ->
        val js = call(query(endpoint, "type" to "itv", "action" to "get_all_channels"))["js"]
        parseChannels(js, logoBase)
    }

    /** A playable address for [cmd]; links are temporary, so this is asked for just before playing. */
    suspend fun createLink(cmd: String): String = withSession { endpoint ->
        val js = call(query(endpoint, "type" to "itv", "action" to "create_link", "cmd" to cmd, "series" to "",
            "forced_storage" to "undefined", "disable_ad" to "0", "download" to "0", "force_ch_link_check" to "0")).jsonObject("js")
        val link = cleanLink(js?.jsonString("cmd").orEmpty())
        if (link.isBlank()) throw StalkerException("The portal gave no stream link for this channel")
        link
    }

    /** What's on, for every channel, from now for [hours]. Some portals don't offer it: then an empty map. */
    suspend fun guide(hours: Int = 24): Map<String, List<StalkerProgram>> = runCatching {
        withSession { endpoint ->
            val js = call(query(endpoint, "type" to "itv", "action" to "get_epg_info", "period" to hours.toString()))["js"]
            parseGuide(js)
        }
    }.getOrDefault(emptyMap())

    companion object {
        const val STB_USER_AGENT =
            "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"

        /** "00:1A:79:AB:CD:EF" from whatever way it was typed. */
        fun normalizeMac(raw: String): String {
            val hex = raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
            return if (hex.length == 12) hex.chunked(2).joinToString(":") else raw.trim().uppercase()
        }

        fun isValidMac(raw: String): Boolean = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(normalizeMac(raw))

        private fun sha256(s: String): String = LiveTvPlatform.sha256Hex(s.encodeToByteArray())

        /** scheme://host:port, and the part of the path in front of "/c" ("/stalker_portal", or nothing). */
        fun splitPortal(raw: String): Pair<String, String> {
            var s = PlaylistSource.tidyLink(raw)
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            val url = runCatching { Url(s) }.getOrNull()
                ?: throw StalkerException("That doesn't look like a portal address")
            val scheme = url.protocol.name.lowercase()
            val defaultPort = if (scheme == "https") 443 else 80
            val port = url.specifiedPort.takeIf { it > 0 && it != defaultPort }
            val origin = "$scheme://${url.host}" + (port?.let { ":$it" } ?: "")
            val segments = url.pathSegments.filter { it.isNotEmpty() }
            val cut = segments.indexOfFirst { it == "c" || it.endsWith(".php") || it == "server" }
            val keep = if (cut >= 0) segments.take(cut) else segments
            return origin to keep.joinToString("") { "/$it" }
        }

        /** The addresses a portal's requests can go to, most likely first. */
        fun endpointCandidates(raw: String): List<String> {
            val (origin, prefix) = splitPortal(raw)
            val out = LinkedHashSet<String>()
            val typed = PlaylistSource.tidyLink(raw)
            if (typed.contains("load.php", true) || typed.contains("portal.php", true)) out += typed.substringBefore('?')
            out += "$origin$prefix/portal.php"
            out += "$origin$prefix/server/load.php"
            if (prefix.isEmpty()) out += "$origin/stalker_portal/server/load.php"
            return out.toList()
        }

        /** The JSON a portal answers with; null when it isn't JSON (a web page, an error). */
        internal fun parseJson(text: String): JsonObject? = runCatching {
            liveTvJson.parseToJsonElement(text) as? JsonObject
        }.getOrNull()

        /** "ffmpeg http://host/stream" or "auto http://…" into just the address. */
        fun cleanLink(raw: String): String {
            val t = raw.trim()
            val at = t.indexOf("://")
            if (at < 0) return ""
            val start = t.lastIndexOf(' ', at).let { if (it < 0) 0 else it + 1 }
            return t.substring(start).trim()
        }

        fun parseChannels(js: Any?, logoBase: String): List<StalkerChannel> {
            val root = toLiveTvJsonElement(js)
            val arr = (root as? JsonArray) ?: ((root as? JsonObject)?.get("data") as? JsonArray) ?: return emptyList()
            val out = ArrayList<StalkerChannel>(arr.size)
            for ((i, element) in arr.withIndex()) {
                val o = element as? JsonObject ?: continue
                val id = o.jsonString("id")
                val cmd = o.jsonString("cmd")
                if (id.isBlank() || cmd.isBlank()) continue
                val logo = o.jsonString("logo").trim().takeIf { it.isNotBlank() && it != "null" }
                out += StalkerChannel(
                    id = id,
                    name = o.jsonString("name").ifBlank { "Channel $id" }.replace("\n", " ").trim(),
                    number = o.jsonString("number").toIntOrNull() ?: (i + 1),
                    cmd = cmd,
                    logo = logo?.let { if (it.startsWith("http", true)) it else logoBase + it },
                    genreId = o.jsonString("tv_genre_id"),
                    epgId = o.jsonString("xmltv_id").takeIf { it.isNotBlank() && it != "null" },
                    archiveDays = if (o.jsonString("tv_archive") == "1" || o.jsonInt("tv_archive") == 1) {
                        o.jsonString("tv_archive_duration").toIntOrNull()?.takeIf { it > 0 } ?: 1
                    } else 0,
                )
            }
            return out
        }

        fun parseGuide(js: Any?): Map<String, List<StalkerProgram>> {
            val root = toLiveTvJsonElement(js)
            val data = (root as? JsonObject)?.get("data") ?: root
            val out = LinkedHashMap<String, List<StalkerProgram>>()
            fun readList(arr: JsonArray?): List<StalkerProgram> {
                if (arr == null) return emptyList()
                val list = ArrayList<StalkerProgram>(arr.size)
                for (element in arr) {
                    val p = element as? JsonObject ?: continue
                    val start = p.jsonString("start_timestamp").toLongOrNull() ?: p.jsonString("start").toLongOrNull() ?: continue
                    val stop = p.jsonString("stop_timestamp").toLongOrNull() ?: p.jsonString("stop").toLongOrNull() ?: continue
                    val title = p.jsonString("name").ifBlank { p.jsonString("title") }
                    if (title.isBlank() || stop <= start) continue
                    list += StalkerProgram(start, stop, title, p.jsonString("descr").ifBlank { p.jsonString("description") }.takeIf { it.isNotBlank() })
                }
                return list
            }
            if (data is JsonObject) {
                data.keys.forEach { channelId -> out[channelId] = readList(data[channelId] as? JsonArray) }
            }
            return out.filterValues { it.isNotEmpty() }
        }

        /** The guide as an XMLTV file, so it goes through the same matching as any other guide. */
        fun xmltv(channels: List<Pair<String, StalkerChannel>>, guide: Map<String, List<StalkerProgram>>): String {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
            val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
            for ((tvgId, ch) in channels) {
                if (guide[ch.id].isNullOrEmpty()) continue
                sb.append("<channel id=\"").append(esc(tvgId)).append("\"><display-name>").append(esc(ch.name)).append("</display-name></channel>\n")
            }
            for ((tvgId, ch) in channels) {
                for (p in guide[ch.id].orEmpty()) {
                    sb.append("<programme start=\"").append(xmltvUtcTimestamp(p.startSec * 1000))
                        .append("\" stop=\"").append(xmltvUtcTimestamp(p.stopSec * 1000))
                        .append("\" channel=\"").append(esc(tvgId)).append("\"><title>").append(esc(p.title)).append("</title>")
                    p.description?.let { sb.append("<desc>").append(esc(it)).append("</desc>") }
                    sb.append("</programme>\n")
                }
            }
            return sb.append("</tv>\n").toString()
        }

        /** The id a channel has in the playlist and the guide. */
        fun tvgId(ch: StalkerChannel): String = ch.epgId ?: "stalker.${ch.id}"

        /** The pseudo link a channel is saved under; it becomes a real link only when played. */
        fun channelUrl(sourceId: String, ch: StalkerChannel, format: String = "auto"): String =
            "${StalkerLinks.SCHEME}$sourceId/${ch.id}?fmt=$format&cmd=${ch.cmd.encodeURLParameter(spaceToPlus = true)}"

        /** "hls" or "ts" for a real stream link, going by its address. */
        fun formatOf(link: String): String = if (link.substringBefore('?').lowercase().endsWith(".m3u8") || link.lowercase().contains(".m3u8")) "hls" else "ts"
    }
}

/** The Ktor client portal requests use: connects in 15 s, waits 25 s between bytes and 40 s for the whole call. */
private fun newStalkerHttpClient(): HttpClient = HttpClient(createMusicHttpClientEngine()) {
    install(HttpTimeout) {
        requestTimeoutMillis = 40_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 25_000
    }
}

/**
 * The bridge between the saved channel links (stalker://source/channel?cmd=…) and the real, temporary
 * stream links the portal hands out. Asked from the player's loading thread, so it may block.
 */
object StalkerLinks {
    const val SCHEME = "stalker://"
    const val EPG_SCHEME = "stalker-epg://"

    private class Config(val portal: String, val mac: String)
    private class Cached(val link: String, val at: Long)

    private val lock = SynchronizedObject()
    private val configs = HashMap<String, Config>()
    private val clients = HashMap<String, StalkerClient>()
    private val recent = HashMap<String, Cached>()

    @Volatile private var shared: HttpClient? = null

    /** Uses [client] for portal requests (for example a Ktor client with its own engine or timeouts). */
    internal fun useHttp(client: HttpClient) {
        shared = client
    }

    private val http: HttpClient
        get() = shared ?: synchronized(lock) {
            shared ?: newStalkerHttpClient().also { shared = it }
        }

    fun isStalker(url: String?): Boolean = url != null && url.startsWith(SCHEME)

    /** Keeps the portals' details current as sources are added, changed and removed. */
    fun configure(playlists: List<PlaylistSource>) {
        val live = playlists.filter { it.isStalker }.associateBy { it.id }
        synchronized(lock) {
            configs.keys.filter { it !in live }.forEach { configs.remove(it); clients.remove(it) }
            live.forEach { (id, p) ->
                val next = Config(p.stalkerPortal, p.stalkerMac)
                val old = configs[id]
                if (old == null || old.portal != next.portal || old.mac != next.mac) {
                    configs[id] = next
                    clients.remove(id)
                }
            }
        }
    }

    fun client(sourceId: String): StalkerClient? {
        val httpClient = http
        return synchronized(lock) {
            val c = configs[sourceId]
            if (c == null) null else clients.getOrPut(sourceId) { StalkerClient(c.portal, c.mac, httpClient) }
        }
    }

    /** Parts of a saved link: the source and the portal's command. */
    fun parse(url: String): Pair<String, String>? {
        if (!isStalker(url)) return null
        val rest = url.removePrefix(SCHEME)
        val sourceId = rest.substringBefore('/')
        val cmd = rest.substringAfter("&cmd=", "").takeIf { it.isNotEmpty() }
            ?.let { runCatching { it.decodeURLQueryComponent(plusIsSpace = true) }.getOrNull() } ?: return null
        return sourceId to cmd
    }

    /** "application/x-mpegURL" or "video/mp2t" when the portal's streams are known to be one or the other; else null. */
    fun mimeHint(url: String): String? = when (url.substringAfter("?fmt=", "").substringBefore('&')) {
        "hls" -> "application/x-mpegURL"
        "ts" -> "video/mp2t"
        else -> null
    }

    /** The real stream link for a saved one. Links are good for a short while, so they're reused for a few seconds. */
    fun resolve(url: String): String =
        if (!isStalker(url)) url else runBlocking(musicIoDispatcher) { resolveSuspend(url) }

    /** Suspending form of [resolve] for callers that are already in a coroutine. */
    suspend fun resolveAsync(url: String): String =
        if (!isStalker(url)) url else resolveSuspend(url)

    private suspend fun resolveSuspend(url: String): String {
        val now = Clock.System.now().toEpochMilliseconds()
        synchronized(lock) { recent[url]?.takeIf { now - it.at < REUSE_MS } }?.let { return it.link }
        val (sourceId, cmd) = parse(url) ?: throw StalkerException("Not a portal link")
        val client = client(sourceId) ?: throw StalkerException("This portal isn't set up any more")
        val link = client.createLink(cmd)
        synchronized(lock) { recent[url] = Cached(link, Clock.System.now().toEpochMilliseconds()) }
        return link
    }

    /** [resolve] from any thread, the main one included (the request is made through [musicIoDispatcher]). */
    fun resolveOffMain(url: String): String =
        if (!isStalker(url)) url else runBlocking(musicIoDispatcher) { resolveOrSelfSuspend(url) }

    /** [resolve], or the link as it is when the portal can't be reached (so callers can try and fail in their own way). */
    fun resolveOrSelf(url: String): String =
        if (!isStalker(url)) url else runCatching { resolve(url) }.getOrDefault(url)

    private suspend fun resolveOrSelfSuspend(url: String): String =
        if (!isStalker(url)) url else runCatching { resolveSuspend(url) }.getOrDefault(url)

    private const val REUSE_MS = 15_000L
}
