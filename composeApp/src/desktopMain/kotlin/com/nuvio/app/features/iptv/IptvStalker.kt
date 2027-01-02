package com.nuvio.app.features.iptv

import com.nuvio.app.features.iptv.IptvLoader.stableId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/**
 * Channels from a Stalker (Ministra) portal: the address and the MAC address your provider
 * registered. A channel's link is made by the portal when it is opened and is only good for a
 * short time, so it is asked for then ([resolve]), like an add-on channel's.
 */
internal object IptvStalker {
    private const val AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(20))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    private class Session(val endpoint: String, val token: String)

    /** Source address and MAC -> its open session. */
    private val sessions = ConcurrentHashMap<String, Session>()

    private val Mac = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")

    /** "00-1a-79-…" or without separators, as AA:BB:CC:DD:EE:FF; null when it is no MAC address. */
    fun cleanMac(text: String): String? {
        val hex = text.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        return hex.chunked(2).joinToString(":").takeIf { hex.length == 12 && Mac.matches(it) }
    }

    /** Where a portal may answer, the most likely first. People copy the address with or without "/c/". */
    fun endpoints(url: String): List<String> {
        val plain = url.trim().substringBefore('?').trimEnd('/')
        if (plain.endsWith(".php")) return listOf(plain)
        val root = plain.removeSuffix("/index.html").removeSuffix("/c")
        val origin = runCatching { URI(root).let { "${it.scheme}://${it.authority}" } }.getOrDefault(root)
        return listOf(
            "$root/portal.php", "$root/server/load.php",
            "$origin/stalker_portal/server/load.php", "$origin/portal.php",
        ).distinct()
    }

    suspend fun load(source: IptvSource): List<LiveChannel> = withContext(Dispatchers.IO) {
        val groups = (call(source, "itv", "get_genres") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .associate { it.text("id") to it.text("title") }
        val list = call(source, "itv", "get_all_channels")
        channels(source, groups, (list as? JsonObject)?.get("data") as? JsonArray ?: list as? JsonArray ?: JsonArray(emptyList()))
    }

    internal fun channels(source: IptvSource, groups: Map<String, String>, list: JsonArray): List<LiveChannel> =
        list.mapNotNull { it as? JsonObject }.mapIndexedNotNull { index, o ->
            val name = o.text("name").ifBlank { return@mapIndexedNotNull null }
            val command = o.text("cmd").ifBlank { return@mapIndexedNotNull null }
            LiveChannel(
                key = source.id + ":" + stableId("stalker|${o.text("id").ifBlank { name }}"),
                sourceId = source.id,
                sourceName = source.name,
                name = name,
                tvgId = o.text("xmltv_id").ifBlank { null },
                tvgName = null,
                logo = logo(source.url, o.text("logo")),
                group = groups[o.text("tv_genre_id")]?.ifBlank { null } ?: "Other",
                number = o.text("number").toIntOrNull() ?: (index + 1),
                url = "",
                headers = emptyMap(),
                catchup = null,
                drm = null,
                stalkerCommand = command,
            )
        }.distinctBy { it.key }

    private fun logo(portal: String, value: String): String? = when {
        value.isBlank() -> null
        value.startsWith("http", ignoreCase = true) -> value
        else -> runCatching {
            val u = URI(portal)
            "${u.scheme}://${u.authority}/stalker_portal/misc/logos/320/${value.substringAfterLast('/')}"
        }.getOrNull()
    }

    /** The link the portal gives for this channel now, or null. */
    suspend fun resolve(channel: LiveChannel): String? {
        val command = channel.stalkerCommand ?: return null
        val source = IptvSourceStore.load().firstOrNull { it.id == channel.sourceId } ?: return null
        val made = withContext(Dispatchers.IO) {
            runCatching {
                call(source, "itv", "create_link", mapOf("cmd" to command, "series" to "0", "forced_storage" to "0", "disable_ad" to "0"))
            }.getOrNull()
        }
        return link((made as? JsonObject)?.text("cmd").orEmpty()) ?: link(command)?.takeIf { "localhost" !in it }
    }

    /** "ffmpeg http://…" -> the address in it. */
    internal fun link(command: String): String? =
        command.trim().split(' ').firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("rtmp", true) }

    private fun call(source: IptvSource, type: String, action: String, more: Map<String, String> = emptyMap()): JsonElement? {
        val key = source.url.trim() + "|" + source.username.trim()
        var session = sessions[key] ?: open(source).also { sessions[key] = it }
        val query = mapOf("type" to type, "action" to action) + more + ("JsHttpRequest" to "1-xml")
        var answer = request(session.endpoint, query, source, session.token)
        if (answer == null) {
            // The portal closes a session after a while (or when the MAC is used elsewhere).
            session = open(source).also { sessions[key] = it }
            answer = request(session.endpoint, query, source, session.token)
        }
        return answer ?: throw IOException("the portal did not answer. Check the address and the MAC address.")
    }

    private fun open(source: IptvSource): Session {
        cleanMac(source.username) ?: throw IOException("the MAC address is not valid.")
        var refused: IOException? = null
        for (endpoint in endpoints(source.url)) {
            val token = try {
                (request(endpoint, mapOf("type" to "stb", "action" to "handshake", "token" to "", "JsHttpRequest" to "1-xml"), source, "") as? JsonObject)
                    ?.text("token").orEmpty()
            } catch (e: IOException) {
                refused = e
                continue
            }
            if (token.isBlank()) continue
            // Portals only answer further questions once the box has introduced itself.
            runCatching {
                request(endpoint, mapOf("type" to "stb", "action" to "get_profile", "hd" to "1", "stb_type" to "MAG250", "JsHttpRequest" to "1-xml"), source, token)
            }
            return Session(endpoint, token)
        }
        throw refused ?: IOException("no portal found at this address.")
    }

    /** The answer's "js" part; null when the portal refused it. */
    private fun request(endpoint: String, query: Map<String, String>, source: IptvSource, token: String): JsonElement? {
        fun enc(v: String) = URLEncoder.encode(v, Charsets.UTF_8)
        val request = HttpRequest.newBuilder(URI(endpoint + "?" + query.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }))
            .timeout(Duration.ofSeconds(90))
            .header("User-Agent", AGENT)
            .header("X-User-Agent", "Model: MAG250; Link: WiFi")
            .header("Referer", endpoint.substringBeforeLast('/').removeSuffix("/server") + "/c/")
            .header("Cookie", "mac=${enc(cleanMac(source.username).orEmpty())}; stb_lang=en; timezone=${enc(ZoneId.systemDefault().id)}")
        if (token.isNotBlank()) request.header("Authorization", "Bearer $token")
        val response = http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) return null
        return parse(response.body())
    }

    internal fun parse(body: String): JsonElement? =
        runCatching { (json.parseToJsonElement(body.trim()) as? JsonObject)?.get("js") }.getOrNull()
            ?.takeUnless { it is JsonPrimitive && it.contentOrNull.isNullOrBlank() }

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}

/** The stream of a channel whose link is only made when it is opened (add-on lists and portals). */
internal object IptvStreamLinks {
    fun needsLink(channel: LiveChannel) = channel.url.isBlank() && (channel.addonManifestUrl != null || channel.stalkerCommand != null)

    suspend fun resolve(channel: LiveChannel): String? = when {
        channel.url.isNotBlank() -> channel.url
        channel.stalkerCommand != null -> IptvStalker.resolve(channel)
        else -> IptvAddonChannels.resolveStreamUrl(channel)
    }

    /** The link to record: a planned recording of such a channel has none until it starts. */
    suspend fun toRecord(url: String, channelKey: String): String = url.ifBlank {
        val channel = IptvSession.guide.channels.firstOrNull { it.key == channelKey }
        channel?.let { runCatching { resolve(it) }.getOrNull() }.orEmpty()
    }
}
