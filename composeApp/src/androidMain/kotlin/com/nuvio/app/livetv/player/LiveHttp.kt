package com.nuvio.app.livetv.player

import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.StalkerLinks
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Opens a provider link for recording, following redirects all the way, including between
 * http and https and to other servers (Android's built-in following stops at those, so a
 * provider that sends you on to its stream server answered "HTTP 302" and nothing was recorded).
 */
object LiveHttp {
    /** The connection after the last redirect (its [HttpURLConnection.getURL] is where it ended up). */
    fun open(url: String, headers: Map<String, String>, readTimeoutMs: Int = 20_000): HttpURLConnection {
        // A Stalker portal's channel: its real, temporary link is asked for now.
        var current = StalkerLinks.resolve(url)
        var hops = 0
        // Per-host User-Agent choice for this request: true = fallback agent, false = forced
        // primary after the remembered fallback failed. Each redirect host starts fresh.
        val hostModes = HashMap<String, Boolean>()
        val primaryRejected = HashSet<String>()
        while (true) {
            val host = runCatching { URL(current).host }.getOrNull()
            val hostKey = host?.lowercase(Locale.ROOT)
            val hostMode = if (hostKey != null) hostModes[hostKey] else null
            val useFallbackUa = host != null && (hostMode ?: LiveTvUserAgentFallback.isFallbackHost(host))
            val sentUa = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }
                ?.value?.trim()?.takeIf { it.isNotEmpty() } ?: LiveTvRepository.DEFAULT_UA
            val c = URL(current).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = readTimeoutMs
            c.instanceFollowRedirects = false
            headers.forEach { (k, v) ->
                if (!(useFallbackUa && k.equals("User-Agent", true))) c.setRequestProperty(k, v)
            }
            if (useFallbackUa) {
                c.setRequestProperty("User-Agent", LiveTvUserAgentFallback.FALLBACK_USER_AGENT)
            } else if (headers.keys.none { it.equals("User-Agent", true) }) {
                c.setRequestProperty("User-Agent", LiveTvRepository.DEFAULT_UA)
            }
            val code = try {
                c.responseCode
            } catch (failure: java.io.IOException) {
                c.disconnect()
                throw failure
            }
            if (host != null && hostKey != null) {
                if (useFallbackUa) {
                    if (code in LiveTvUserAgentFallback.rejectionCodes) {
                        // The fallback agent failed here too: forget the host, and if this came
                        // from memory rather than a primary rejection, try the primary agent once.
                        LiveTvUserAgentFallback.forgetHost(host)
                        if (hostKey !in primaryRejected) {
                            hostModes[hostKey] = false
                            c.disconnect()
                            continue
                        }
                    } else if (code in 200..399) {
                        // Accepted (including a redirect): remember the host that needed it,
                        // not the server the redirect points at.
                        LiveTvUserAgentFallback.rememberHost(host)
                    }
                } else if (hostMode == null && hostKey !in primaryRejected &&
                    LiveTvUserAgentFallback.shouldRetry(code, sentUa)
                ) {
                    primaryRejected += hostKey
                    hostModes[hostKey] = true
                    c.disconnect()
                    continue
                }
            }
            if (code in setOf(301, 302, 303, 307, 308) && hops < 8) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank()) return URL(current).openConnection() as HttpURLConnection
                current = runCatching { URL(URL(current), location).toString() }.getOrDefault(location)
                hops++
                continue
            }
            return c
        }
    }

    /** The text at [url], and where it was really served from (for links relative to it). */
    fun fetch(url: String, headers: Map<String, String>): Pair<String, String> {
        val c = open(url, headers)
        return try {
            c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } to c.url.toString()
        } finally {
            c.disconnect()
        }
    }
}
