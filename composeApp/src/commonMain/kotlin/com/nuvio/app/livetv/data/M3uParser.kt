package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.CatchupInfo
import io.ktor.http.decodeURLQueryComponent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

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
    val drm: com.nuvio.app.livetv.model.DrmInfo? = null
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

    fun parse(lines: Sequence<String>, keepUrl: (String) -> Boolean = { true }): M3uPlaylist {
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

        lines.forEach { rawLine ->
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
                    // Some playlists quote the value (http-user-agent="Mozilla/5.0 …").
                    val value = opt.substringAfter('=', "").trim().removeSurrounding("\"").trim()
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
                    val o = Json.parseToJsonElement(line.substringAfter(':')).jsonObject
                    o.forEach { (k, v) ->
                        val value = (v as? JsonPrimitive)?.content ?: v.toString()
                        pendingHeaders[normalizeHeader(k)] = value
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val info = pendingInfo
                    if (info != null) {
                        // Request headers from Kodi lines: stream_headers, manifest_headers and
                        // common_headers ("User-Agent=…&Referer=…").
                        listOf("stream_headers", "manifest_headers", "common_headers").forEach { key ->
                            val v = pendingProps[key]
                            if (!v.isNullOrBlank()) v.split('&').forEach { part ->
                                val k = part.substringBefore('=').trim()
                                if (k.isNotEmpty()) pendingHeaders[normalizeHeader(k)] =
                                    runCatching { part.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true) }.getOrDefault(part.substringAfter('=', ""))
                            }
                        }
                        // Skip entries the caller doesn't need before building all their metadata.
                        // Large m3u_plus files can contain 100,000+ VOD entries alongside channels.
                        val pipe = line.indexOf('|')
                        val streamUrl = (if (pipe > 0) line.substring(0, pipe) else line).trim()
                        if (keepUrl(streamUrl)) {
                            val entry = buildEntry(info, pendingGroup, line, pendingHeaders.toMap(), headerCatchup)
                                .copy(drm = drmFrom(pendingProps))
                            entries.add(entry)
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
     * DRM from "#KODIPROP" lines: license_type, drm, drm_legacy (the older Kodi spelling, also
     * "<scheme>|<license>" in one value), license_key (URL, possibly "url|Header=…", or ClearKey
     * "kid:key" pairs / JSON key ids) and manifest_type.
     */
    private fun drmFrom(props: Map<String, String>): com.nuvio.app.livetv.model.DrmInfo? {
        val legacyValue = props["drm_legacy"]
        val drmValue = props["drm"]
        val drmJson = drmValue?.trim()?.takeIf { it.startsWith("{") }
        // drm_legacy is the older Kodi spelling of the same license type; newer playlists can
        // also pack "<scheme>|<license>" into that one value.
        val legacyType = legacyValue?.let { value ->
            if ('|' in value) value.substringBefore('|') else value
        }
        // First non-blank candidate, keeping the old precedence (license_type, drm, drm_legacy);
        // a blank legacy line must not hide a valid drm value.
        val type = listOfNotNull(props["license_type"], drmValue, legacyType, legacyValue)
            .firstOrNull { it.isNotBlank() }?.lowercase()?.trim() ?: return null
        val scheme = when {
            "clearkey" in type || "org.w3" in type -> "clearkey"
            "widevine" in type -> "widevine"
            "playready" in type -> "playready"
            else -> return null
        }
        var raw = props["license_key"].orEmpty()
        if (raw.isBlank()) {
            // Kodi's updated guideline puts the ClearKey key ids in the drm JSON itself, or
            // writes drm_legacy=org.w3.clearkey|kid:key with no separate license_key line.
            raw = when {
                scheme == "clearkey" && drmJson != null -> drmJson
                legacyValue != null && '|' in legacyValue -> legacyValue.substringAfter('|')
                else -> ""
            }
        }
        // "url|Header=value&Header2=value|R{SSM}|" (Kodi): the URL, then optional headers.
        val parts = raw.split('|')
        val license = parts.firstOrNull().orEmpty().trim()
        val headers = LinkedHashMap<String, String>()
        parts.getOrNull(1)?.takeIf { it.contains('=') }?.split('&')?.forEach { h ->
            val k = h.substringBefore('=').trim()
            if (k.isNotEmpty()) {
                headers[normalizeHeader(k)] = runCatching {
                    h.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true)
                }.getOrDefault(h.substringAfter('=', ""))
            }
        }
        // Newer Kodi style: license request headers on their own line.
        props["license_headers"]?.takeIf { it.isNotBlank() }?.split('&')?.forEach { h ->
            val k = h.substringBefore('=').trim()
            if (k.isNotEmpty()) headers[normalizeHeader(k)] =
                runCatching { h.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true) }
                    .getOrDefault(h.substringAfter('=', ""))
        }
        if (license.isBlank() && scheme != "clearkey") return null
        return com.nuvio.app.livetv.model.DrmInfo(
            scheme = scheme,
            license = if (scheme == "clearkey") {
                // Key ids can be in a JSON blob (which may itself contain no pipes) or kid:key
                // pairs; anything after a pipe is license headers, already parsed above.
                clearKeyLicense(if (raw.trimStart().startsWith("{")) raw.trim() else license)
            } else license,
            licenseHeaders = headers,
            manifestType = props["manifest_type"]?.lowercase()
        )
    }

    /**
     * ClearKey as playlists write it: "kid:key" pairs (kept, the builder encodes them), a JWK
     * key set (kept as is), or Kodi's JSON {"org.w3.clearkey":{"license":{"keyids":{kid:key}}}}
     * (turned into pairs, which the builder then encodes the same way).
     */
    private fun clearKeyLicense(raw: String): String {
        if (!raw.startsWith("{")) return raw
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return raw
        if (root.containsKey("keys")) return raw
        val keyids = ((root["org.w3.clearkey"] as? JsonObject)?.get("license") as? JsonObject)
            ?.get("keyids") as? JsonObject
            ?: (root["license"] as? JsonObject)?.get("keyids") as? JsonObject
            ?: root["keyids"] as? JsonObject
            ?: return raw
        val pairs = keyids.entries.mapNotNull { (kid, value) ->
            val key = (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (kid.isNotBlank() && key != null) "$kid:$key" else null
        }
        return pairs.joinToString(",").ifBlank { raw }
    }

    private fun buildEntry(
        info: String,
        extGroup: String?,
        urlLine: String,
        vlcHeaders: Map<String, String>,
        playlistCatchup: Map<String, String> = emptyMap()
    ): M3uEntry {
        // The channel's own attributes win over the playlist-wide catch-up defaults.
        val attrs = playlistCatchup + attributes(info)
        // Display name follows the first comma that is outside quotes.
        val name = displayName(info).ifBlank { attrs["tvg-name"].orEmpty() }.ifBlank { "Channel" }

        val headers = LinkedHashMap(vlcHeaders)
        var url = urlLine
        val pipe = urlLine.indexOf('|')
        if (pipe > 0) {
            url = urlLine.substring(0, pipe)
            urlLine.substring(pipe + 1).split('&').forEach { part ->
                val k = part.substringBefore('=').trim()
                val v = part.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true)
                if (k.isNotEmpty()) headers[normalizeHeader(k)] = v
            }
        }
        attrs["user-agent"]?.let { headers["User-Agent"] = it }
        attrs["http-user-agent"]?.let { headers["User-Agent"] = it }
        attrs["http-referrer"]?.let { headers["Referer"] = it }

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
        if (login != null) headers["Authorization"] = login
        return M3uEntry(
            name = name.trim(),
            tvgId = attrs["tvg-id"]?.trim()?.ifEmpty { null },
            tvgName = attrs["tvg-name"]?.trim()?.ifEmpty { null },
            logo = (attrs["tvg-logo"] ?: attrs["logo"])?.trim()?.ifEmpty { null },
            group = (attrs["group-title"]?.trim()?.ifEmpty { null } ?: extGroup)
                ?.split(';')?.firstOrNull()?.trim(),
            chno = (attrs["tvg-chno"] ?: attrs["channel-number"] ?: attrs["tvg-num"])?.trim()?.toIntOrNull(),
            url = address,
            headers = headers,
            catchup = catchup
        )
    }

    private fun normalizeHeader(key: String): String = when (key.lowercase()) {
        "user-agent" -> "User-Agent"
        "referer", "referrer" -> "Referer"
        "origin" -> "Origin"
        "cookie" -> "Cookie"
        else -> key
    }

    private fun isAttrKeyChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-'

    /**
     * Reads `key="quoted"` and `key=unquoted` attributes with a plain scanner. This is on the hot
     * path of every playlist line (thousands per load) and avoids regex engines that are slow on
     * Kotlin/Native; it is also immune to backtracking on malformed lines.
     */
    internal fun attributes(line: String): Map<String, String> {
        val map = HashMap<String, String>()
        val n = line.length
        var i = 0
        while (i < n) {
            if (!isAttrKeyChar(line[i])) {
                i++
                continue
            }
            val keyStart = i
            i++
            while (i < n && isAttrKeyChar(line[i])) i++
            val key = line.substring(keyStart, i).lowercase()
            var eq = i
            while (eq < n && line[eq].isWhitespace()) eq++
            if (eq >= n || line[eq] != '=') {
                // Not a `key=value` pair (e.g. the "EXTINF" prefix): continue at the next token.
                i = if (eq < n) eq else n
                continue
            }
            var valueStart = eq + 1
            while (valueStart < n && line[valueStart].isWhitespace()) valueStart++
            if (valueStart >= n) break
            if (line[valueStart] == '"') {
                val quotedStart = valueStart + 1
                val quotedEnd = line.indexOf('"', quotedStart)
                if (quotedEnd < 0) {
                    i = valueStart
                    continue
                }
                map[key] = line.substring(quotedStart, quotedEnd)
                i = quotedEnd + 1
            } else {
                var valueEnd = valueStart
                while (valueEnd < n) {
                    val ch = line[valueEnd]
                    if (ch.isWhitespace() || ch == '"' || ch == ',') break
                    valueEnd++
                }
                if (valueEnd > valueStart) {
                    if (key !in map && key != "extinf") map[key] = line.substring(valueStart, valueEnd)
                    i = valueEnd
                } else {
                    i = valueStart
                }
            }
        }
        return map
    }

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
