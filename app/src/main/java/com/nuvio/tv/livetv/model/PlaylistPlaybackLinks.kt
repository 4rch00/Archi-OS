package com.nuvio.tv.livetv.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/** Query encoding uses '+' for spaces. In a stream path a literal '+' is a different credential. */
internal fun streamSegment(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20")

internal fun PlaylistSource.streamPrefix(kind: String): String =
    "${xtreamBase()}/$kind/${streamSegment(xtreamUsername.trim())}/${streamSegment(xtreamPassword.trim())}/"

internal fun streamFile(id: String, extension: String?): String {
    val ext = extension?.trim()?.trimStart('.')?.takeUnless { it.isBlank() || it.equals("null", true) } ?: "mp4"
    val encoded = streamSegment(id)
    return if (encoded.endsWith(".$ext", ignoreCase = true)) encoded else "$encoded.${streamSegment(ext)}"
}

/** Preserve signed URLs byte-for-byte. Never turn a malformed direct_source into a local file,
 * playlist directive, or a set of injected headers. */
internal fun directStreamLink(raw: String?, base: String): String? {
    val link = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (link.any { it <= ' ' || it == '|' || it == '\\' }) return null
    val url = when {
        link.startsWith("/") -> base.toHttpUrlOrNull()?.resolve(link)?.toString()
        link.startsWith("https://", true) || link.startsWith("http://", true) -> link
        else -> null
    } ?: return null
    val parsed = url.toHttpUrlOrNull() ?: return null
    return url.takeIf { parsed.username.isEmpty() && parsed.password.isEmpty() }
}

private val fileExtension = Regex("[a-zA-Z0-9]{1,10}")

internal fun movieExtension(detail: String?, catalog: String?): String =
    sequenceOf(detail, catalog).filterNotNull().map { it.trim().trimStart('.') }
        .firstOrNull { it.matches(fileExtension) && !it.equals("null", true) } ?: "mp4"

/** Resolve relative editor exports without carrying the playlist's login query into each URL. */
internal fun resolvePlaylistEntry(base: String, entry: String): String {
    if (entry.startsWith("http://", true) || entry.startsWith("https://", true) ||
        entry.isBlank() || entry.startsWith('?') || entry.startsWith('#')) return entry
    return base.toHttpUrlOrNull()?.resolve(entry)?.toString() ?: entry
}

private val liveEndpoint = Regex("""/live/[^/]+/[^/]+/\d+\.(ts|m3u8)$""", RegexOption.IGNORE_CASE)

/** Only retry the initial live endpoint. A missing HLS segment must never retune the channel. */
internal fun alternateLiveLink(url: String, failedUrl: String, status: Int): String? {
    if (status != 404 || failedUrl != url || !liveEndpoint.containsMatchIn(url.substringBefore('?'))) return null
    val path = url.substringBefore('?')
    return path.substringBeforeLast('.') + (if (path.endsWith(".ts", true)) ".m3u8" else ".ts") +
        url.substring(path.length)
}
