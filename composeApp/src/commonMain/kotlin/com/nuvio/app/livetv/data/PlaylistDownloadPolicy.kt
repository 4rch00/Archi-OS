package com.nuvio.app.livetv.data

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
): List<PlaylistAgentAttempt> {
    val first = fallbackUserAgent.ifBlank { defaultUserAgent }
    val second = if (first == defaultUserAgent) playerUserAgent else defaultUserAgent
    fun attempt(agent: String) = PlaylistAgentAttempt(
        userAgent = agent,
        fallbackUserAgent = if (agent == defaultUserAgent) "" else agent,
    )
    return listOf(attempt(first), attempt(second))
}
