package com.nuvio.app.features.iptv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader

/** Raw channel entry as read from a playlist, before numbering and keying. */
data class M3uEntry(
    val name: String,
    val tvgId: String?,
    val tvgName: String?,
    val logo: String?,
    val group: String?,
    val chno: Int?,
    val url: String,
    val headers: Map<String, String>,
    val catchup: CatchupInfo?,
    val drm: DrmInfo? = null,
    val durationSeconds: Int? = null,
)

data class M3uPlaylist(
    val epgUrls: List<String>,
    val entries: List<M3uEntry>
)

/**
 * Streaming M3U / M3U8 (extended) parser. Handles the attributes IPTV providers
 * actually use: tvg-id, tvg-name, tvg-logo, group-title, tvg-chno, catchup*,
 * #EXTGRP, #EXTVLCOPT user agent / referrer and Kodi style "url|User-Agent=..".
 */
object M3uParser {

    /**
     * Parses a playlist. [skipUrl] is checked before an entry is built: a movie or episode
     * (see [IptvLoader.isVodEntry]) doesn't need channel attributes, and a playlist that
     * lists 100,000 of them spent most of its reading time on entries that were thrown away.
     */
    fun parse(
        reader: BufferedReader,
        skipUrl: ((String) -> Boolean)? = null,
        vodSink: ((M3uEntry) -> Unit)? = null,
    ): M3uPlaylist {
        val epgUrls = mutableListOf<String>()
        val entries = ArrayList<M3uEntry>(4096)

        var pendingInfo: String? = null
        var pendingGroup: String? = null
        val pendingHeaders = mutableMapOf<String, String>()
        // Kodi / TiviMate DRM lines ("#KODIPROP:inputstream.adaptive.license_type=…").
        val pendingProps = mutableMapOf<String, String>()
        // Catch-up set once for the whole playlist on its #EXTM3U line (TiviMate supports this):
        // used for every channel that doesn't set its own.
        val headerCatchup = mutableMapOf<String, String>()

        reader.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) return@forEach
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val attrs = attributes(line)
                    listOf("catchup", "catchup-type", "catchup-source", "catchup-days", "catchup-correction", "tvg-rec", "timeshift")
                        .forEach { k -> attrs[k]?.takeIf { it.isNotBlank() }?.let { headerCatchup[k] = it } }
                    listOf("url-tvg", "x-tvg-url", "tvg-url").forEach { key ->
                        attrs[key]?.split(',')?.map { it.trim() }?.filter { it.startsWith("http") }
                            ?.let { epgUrls.addAll(it) }
                    }
                }
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    pendingInfo = line
                    pendingGroup = null
                    // Header lines (#EXTVLCOPT, #EXTHTTP) can come before or after #EXTINF; DRM
                    // playlists usually put them before. They used to be thrown away here, so
                    // those channels were requested without their User-Agent and refused.
                    // They're cleared once the entry's link is read, instead.
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    pendingGroup = line.substringAfter(':').trim().ifEmpty { null }
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(':')
                    val key = opt.substringBefore('=').trim().lowercase()
                    val value = opt.substringAfter('=', "").trim()
                    when (key) {
                        "http-user-agent" -> pendingHeaders["User-Agent"] = value
                        "http-referrer", "http-referer" -> pendingHeaders["Referer"] = value
                        "http-origin" -> pendingHeaders["Origin"] = value
                    }
                }
                line.startsWith("#KODIPROP:", ignoreCase = true) -> {
                    val prop = line.substringAfter(':')
                    val key = prop.substringBefore('=').trim().lowercase()
                        .removePrefix("inputstream.adaptive.").removePrefix("inputstream.")
                    pendingProps[key] = prop.substringAfter('=', "").trim()
                }
                // TiviMate-style request headers: #EXTHTTP:{"User-Agent":"…","Referer":"…"}
                line.startsWith("#EXTHTTP:", ignoreCase = true) -> runCatching {
                    Json.parseToJsonElement(line.substringAfter(':')).jsonObject.forEach { (key, value) ->
                        pendingHeaders[normalizeHeader(key)] = value.jsonPrimitive.content
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val info = pendingInfo
                    if (info != null) {
                        val isVod = skipUrl?.invoke(line) == true
                        if (!isVod || vodSink != null) {
                            // Request headers from Kodi lines: stream_headers, manifest_headers and
                            // common_headers ("User-Agent=…&Referer=…").
                            listOf("stream_headers", "manifest_headers", "common_headers").forEach { key ->
                                val v = pendingProps[key]
                                if (!v.isNullOrBlank()) v.split('&').forEach { part ->
                                    val k = part.substringBefore('=').trim()
                                    if (k.isNotEmpty()) pendingHeaders[normalizeHeader(k)] =
                                        runCatching { java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrDefault(part.substringAfter('=', ""))
                                }
                            }
                            val drm = if (pendingProps.isEmpty()) null else drmFrom(pendingProps)
                            val headerSnapshot = if (pendingHeaders.isEmpty()) emptyMap() else pendingHeaders.toMap()
                            val entry = buildEntry(info, pendingGroup, line, headerSnapshot, headerCatchup, drm)
                            if (isVod) vodSink?.invoke(entry) else entries.add(entry)
                        }
                    }
                    pendingInfo = null
                    pendingGroup = null
                    pendingHeaders.clear()
                    pendingProps.clear()
                }
            }
        }
        return M3uPlaylist(epgUrls.distinct(), entries)
    }

    /**
     * DRM from "#KODIPROP" lines: license_type (clearkey / com.widevine.alpha /
     * com.microsoft.playready), license_key (URL, possibly "url|Header=…", or ClearKey
     * "kid:key" pairs / JSON), manifest_type.
     */
    private fun drmFrom(props: Map<String, String>): DrmInfo? {
        val manifestType = props["manifest_type"]?.lowercase()
        // Newer Kodi form, legacy: drm_legacy=org.w3.clearkey|kid:key[,kid:key]
        props["drm_legacy"]?.let { legacy ->
            val scheme = legacy.substringBefore('|').lowercase()
            val pairs = legacy.substringAfter('|', "").trim()
            if (("clearkey" in scheme || "org.w3" in scheme) && pairs.isNotBlank()) {
                return DrmInfo(scheme = "clearkey", license = pairs, manifestType = manifestType)
            }
        }
        // Newer Kodi form: drm={"org.w3.clearkey":{"license":{"keyids":{"kid":"key"}}}}
        props["drm"]?.takeIf { it.startsWith("{") }?.let { json ->
            val pairs = clearKeyPairsFromJson(json) ?: return null
            return DrmInfo(scheme = "clearkey", license = pairs, manifestType = manifestType)
        }
        val type = (props["license_type"] ?: props["drm"])?.lowercase() ?: return null
        val scheme = when {
            "clearkey" in type || "org.w3" in type -> "clearkey"
            "widevine" in type -> "widevine"
            "playready" in type -> "playready"
            else -> return null
        }
        val raw = props["license_key"].orEmpty()
        // "url|Header=value&Header2=value|R{SSM}|" (Kodi): the URL, then optional headers.
        val parts = raw.split('|')
        val license = parts.firstOrNull().orEmpty().trim()
        val headers = LinkedHashMap<String, String>()
        parts.getOrNull(1)?.takeIf { it.contains('=') }?.split('&')?.forEach { h ->
            val k = h.substringBefore('=').trim()
            if (k.isNotEmpty()) headers[normalizeHeader(k)] = java.net.URLDecoder.decode(h.substringAfter('=', ""), "UTF-8")
        }
        // Newer Kodi style: license request headers on their own line.
        props["license_headers"]?.takeIf { it.isNotBlank() }?.split('&')?.forEach { h ->
            val k = h.substringBefore('=').trim()
            if (k.isNotEmpty()) headers[normalizeHeader(k)] =
                runCatching { java.net.URLDecoder.decode(h.substringAfter('=', ""), "UTF-8") }.getOrDefault(h.substringAfter('=', ""))
        }
        if (license.isBlank() && scheme != "clearkey") return null
        return DrmInfo(
            scheme = scheme,
            license = if (scheme == "clearkey") raw.trim() else license,
            licenseHeaders = headers,
            manifestType = props["manifest_type"]?.lowercase()
        )
    }

    /** "kid:key,kid:key" from a ClearKey JSON value, or null when it isn't ClearKey (e.g. Widevine). */
    private fun clearKeyPairsFromJson(json: String): String? {
        return try {
            val keyids = Json.parseToJsonElement(json).jsonObject["org.w3.clearkey"]?.jsonObject
                ?.get("license")?.jsonObject?.get("keyids")?.jsonObject ?: return null
            keyids.entries.joinToString(",") { (kid, key) ->
                "${kid.trim().lowercase()}:${key.jsonPrimitive.content.trim().lowercase()}"
            }.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    private fun buildEntry(
        info: String,
        extGroup: String?,
        urlLine: String,
        vlcHeaders: Map<String, String>,
        playlistCatchup: Map<String, String> = emptyMap(),
        drm: DrmInfo? = null
    ): M3uEntry {
        // The channel's own attributes win over the playlist-wide catch-up defaults.
        val attrs = if (playlistCatchup.isEmpty()) attributes(info) else playlistCatchup + attributes(info)
        // Display name follows the first comma that is outside quotes.
        val name = displayName(info).ifBlank { attrs["tvg-name"].orEmpty() }.ifBlank { "Channel" }

        // Most entries have no request headers of their own: only allocate a map when a line
        // adds one (a playlist of 100,000 channels otherwise made 100,000 empty maps).
        var headerMap: LinkedHashMap<String, String>? = null
        fun putHeader(key: String, value: String) {
            val map = headerMap ?: LinkedHashMap<String, String>(vlcHeaders).also { headerMap = it }
            map[key] = value
        }
        var url = urlLine
        val pipe = urlLine.indexOf('|')
        if (pipe > 0) {
            url = urlLine.substring(0, pipe)
            urlLine.substring(pipe + 1).split('&').forEach { part ->
                val k = part.substringBefore('=').trim()
                val v = java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
                if (k.isNotEmpty()) putHeader(normalizeHeader(k), v)
            }
        }
        attrs["user-agent"]?.let { putHeader("User-Agent", it) }
        attrs["http-user-agent"]?.let { putHeader("User-Agent", it) }
        attrs["http-referrer"]?.let { putHeader("Referer", it) }

        val catchupType = attrs["catchup"] ?: attrs["catchup-type"]
        val catchupDays = (attrs["catchup-days"] ?: attrs["tvg-rec"] ?: attrs["timeshift"])?.toIntOrNull()
        val catchup = if (catchupType != null || (catchupDays ?: 0) > 0) {
            CatchupInfo(
                type = (catchupType ?: "default").lowercase(),
                source = attrs["catchup-source"],
                days = catchupDays ?: 1,
                correctionHours = attrs["catchup-correction"]?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
            )
        } else null

        val (address, login) = splitLogin(url.trim())
        if (login != null) putHeader("Authorization", login)
        return M3uEntry(
            name = name.trim(),
            tvgId = attrs["tvg-id"]?.trim()?.ifEmpty { null },
            tvgName = attrs["tvg-name"]?.trim()?.ifEmpty { null },
            logo = (attrs["tvg-logo"] ?: attrs["logo"])?.trim()?.ifEmpty { null },
            group = (attrs["group-title"]?.trim()?.ifEmpty { null } ?: extGroup)
                ?.split(';')?.firstOrNull()?.trim(),
            chno = (attrs["tvg-chno"] ?: attrs["channel-number"] ?: attrs["tvg-num"])?.trim()?.toIntOrNull(),
            url = address,
            headers = headerMap ?: vlcHeaders,
            catchup = catchup,
            drm = drm,
            durationSeconds = extinfDurationSeconds(info),
        )
    }

    /** The duration token on an #EXTINF line: "-1", "180" or "12.5". */
    private fun extinfDurationSeconds(info: String): Int? {
        val token = info.substringAfter(':', "").trimStart().substringBefore(' ').substringBefore(',')
        return token.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
    }

    private fun normalizeHeader(key: String): String = when (key.lowercase()) {
        "user-agent" -> "User-Agent"
        "referer", "referrer" -> "Referer"
        "origin" -> "Origin"
        "cookie" -> "Cookie"
        else -> key
    }

    internal fun attributes(line: String): Map<String, String> {
        var map: HashMap<String, String>? = null
        var i = 0
        val n = line.length
        while (i < n) {
            val start = i
            if (!isAttrKeyChar(line[i])) {
                i++
                continue
            }
            i++
            while (i < n && isAttrKeyChar(line[i])) i++
            val end = i
            var j = i
            while (j < n && isAttrSpace(line[j])) j++
            if (j >= n || line[j] != '=') {
                i = end
                continue
            }
            j++
            while (j < n && isAttrSpace(line[j])) j++
            if (j >= n) break
            val quoted = line[j] == '"'
            val valueStart: Int
            val valueEnd: Int
            if (quoted) {
                valueStart = j + 1
                var k = valueStart
                while (k < n && line[k] != '"') k++
                valueEnd = k
                i = if (k < n) k + 1 else n
            } else {
                valueStart = j
                var k = j
                while (k < n && !isAttrSpace(line[k]) && line[k] != ',' && line[k] != '"') k++
                if (k == valueStart) {
                    i = j
                    continue
                }
                valueEnd = k
                i = k
            }
            val key = line.substring(start, end).lowercase()
            val value = line.substring(valueStart, valueEnd)
            val attrs = map ?: HashMap<String, String>(16).also { map = it }
            // Old behaviour: quoted attributes were read first and always won; unquoted ones
            // only filled in keys no quoted attribute had set.
            if (quoted) attrs[key] = value
            else if (key != "extinf" && key !in attrs) attrs[key] = value
        }
        return map ?: emptyMap()
    }

    private fun isAttrKeyChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-'

    private fun isAttrSpace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C'

    internal fun displayName(info: String): String {
        var inQuotes = false
        for (i in info.indices) {
            val c = info[i]
            if (c == '"') inQuotes = !inQuotes
            else if (c == ',' && !inQuotes) return info.substring(i + 1).trim()
        }
        return ""
    }
}
