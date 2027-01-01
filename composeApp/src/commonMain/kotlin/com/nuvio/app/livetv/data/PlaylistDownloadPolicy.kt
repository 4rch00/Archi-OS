package com.nuvio.app.livetv.data

import io.ktor.http.Url

/** The server answered with an error status (the code is kept so callers can retry selectively). */
internal class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

/** A playlist link answered 2xx but sent a web page, a media file or another non-playlist body. */
internal class NotAPlaylistException(val what: String) : Exception(what)

/**
 * Why [bytes] cannot be an M3U playlist, or null when it looks like one (or is inconclusive).
 * Only the first 16 KB are examined, like the TV app. Mirrors the iOS/Android check in
 * NuvioPlusIPTV: HTML and binary/media answers must not be saved as an empty playlist.
 */
internal fun notAPlaylistReason(bytes: ByteArray): String? {
    val count = minOf(bytes.size, 16 * 1024)
    if (count == 0) return null
    val text = bytes.decodeToString(0, count)
    if (text.contains("#EXTM3U", ignoreCase = true) || text.contains("#EXTINF", ignoreCase = true)) return null
    val binary = (0 until minOf(count, 1024)).any { index ->
        val value = bytes[index].toInt() and 0xFF
        value == 0 || value < 0x09
    }
    if (binary) return "a video or other file"
    if (text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("<")) return "a web page"
    return null
}

/** One M3U download attempt: the agent to send and what to remember as the learned fallback afterwards. */
internal data class PlaylistAgentAttempt(
    val userAgent: String,
    val fallbackUserAgent: String,
)

/**
 * The two User-Agents to try for an M3U link with no explicit agent: the remembered fallback (or
 * the app default), then the other one. A media-player agent (VLC) is what gets remembered when
 * it succeeds; the default agent means nothing needs remembering.
 */
internal fun playlistAgentAttempts(
    fallbackUserAgent: String,
    defaultUserAgent: String,
    playerUserAgent: String,
    /** Asked last, such as Kodi: some servers know only that one. */
    others: List<String> = emptyList(),
): List<PlaylistAgentAttempt> {
    val first = fallbackUserAgent.ifBlank { defaultUserAgent }
    val second = if (first == defaultUserAgent) playerUserAgent else defaultUserAgent
    fun attempt(agent: String) = PlaylistAgentAttempt(
        userAgent = agent,
        fallbackUserAgent = if (agent == defaultUserAgent) "" else agent,
    )
    return (listOf(first, second) + others + listOf(defaultUserAgent, playerUserAgent)).distinct().take(2 + others.size).map(::attempt)
}

/**
 * Resolves an HTTP redirect `Location` (absolute, protocol-relative, root-relative or relative
 * path, query-only) against [baseUrl]. Some IPTV servers answer 301/302, and Ktor's built-in
 * redirect plugin refuses HTTPS-to-HTTP downgrades and resolves query-only locations against
 * the directory instead of the full path, so Live TV follows redirects explicitly.
 *
 * Characters that are not allowed in a URL (spaces, control characters, non-ASCII text, angle
 * brackets) are percent-encoded, the way a browser or VLC tolerates them in a Location header.
 */
internal fun resolveHttpRedirect(baseUrl: String, location: String): String {
    val loc = sanitizeRedirectLocation(location)
    if (loc.isEmpty()) return baseUrl
    if (loc.startsWith("http://", ignoreCase = true) || loc.startsWith("https://", ignoreCase = true)) {
        return loc
    }
    val base = runCatching { Url(baseUrl) }.getOrNull() ?: return loc
    val scheme = base.protocol.name
    if (loc.startsWith("//")) return "$scheme:$loc"
    val host = if (base.host.contains(':') && !base.host.startsWith("[")) "[${base.host}]" else base.host
    val authority = buildString {
        append(scheme).append("://").append(host)
        if (base.specifiedPort > 0) append(':').append(base.specifiedPort)
    }
    val path = base.encodedPath.ifEmpty { "/" }
    if (loc.startsWith("/")) return authority + normalizeRedirectTarget(loc)
    if (loc.startsWith("?")) return authority + path + loc
    if (loc.startsWith("#")) {
        val query = base.encodedQuery
        return authority + path + (if (query.isNotEmpty()) "?$query" else "") + loc
    }
    val directory = path.substringBeforeLast('/', "")
    return authority + normalizeRedirectTarget("$directory/$loc")
}

/** Trims a Location header, removes the optional `<...>` wrapper and percent-encodes unsafe characters. */
internal fun sanitizeRedirectLocation(location: String): String {
    var raw = location.trim()
    if (raw.length >= 2 && raw.startsWith("<") && raw.endsWith(">")) {
        raw = raw.substring(1, raw.length - 1).trim()
    }
    if (raw.isEmpty()) return raw
    val out = StringBuilder(raw.length + 16)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        var end = i + 1
        if (ch.isHighSurrogate() && end < raw.length && raw[end].isLowSurrogate()) end++
        val code = ch.code
        val needsEncoding = code <= 0x20 || code >= 0x7F ||
            ch == '"' || ch == '<' || ch == '>' || ch == '\\' || ch == '^' || ch == '`' || ch == '{' || ch == '|' || ch == '}'
        if (needsEncoding) {
            val bytes = raw.substring(i, end).encodeToByteArray()
            for (b in bytes) {
                out.append('%')
                out.append(HEX_DIGITS[(b.toInt() shr 4) and 0xF])
                out.append(HEX_DIGITS[b.toInt() and 0xF])
            }
        } else {
            out.append(ch)
        }
        i = end
    }
    return out.toString()
}

private const val HEX_DIGITS = "0123456789ABCDEF"

private fun normalizeRedirectTarget(raw: String): String {
    val split = raw.indexOfFirst { it == '?' || it == '#' }
    val pathPart = if (split >= 0) raw.substring(0, split) else raw
    val suffix = if (split >= 0) raw.substring(split) else ""
    val trailingSlash = pathPart.endsWith("/")
    val segments = ArrayList<String>()
    for (segment in pathPart.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
            else -> segments += segment
        }
    }
    val path = "/" + segments.joinToString("/")
    return (if (trailingSlash && path.length > 1) "$path/" else path) + suffix
}
