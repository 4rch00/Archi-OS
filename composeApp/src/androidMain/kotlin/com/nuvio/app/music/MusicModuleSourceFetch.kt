package com.nuvio.app.music

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One answer from the wire, before anything has been decided about it. Headers are lower case. */
internal class MusicRawResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
    /** True when the answer was cut off at the size cap. */
    val tooBig: Boolean = false,
)

/** Sends one GET. Swapped for a fake in tests. Redirects are not followed here; the fetcher decides about them. */
internal fun interface MusicRawTransport {
    suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): MusicRawResponse
}

internal sealed interface MusicFetchResult {
    class Ok(val body: ByteArray, val finalUrl: String) : MusicFetchResult

    class Failed(
        val failure: MusicSourceFailure,
        val detail: String? = null,
        val retryAfterMs: Long? = null,
        /** The HTTP status, when the failure came with one. */
        val code: Int? = null,
    ) : MusicFetchResult {
        /** The module answered, but has nothing for this: the service says the thing is not there. */
        val isMissing: Boolean get() = code == 404 || code == 410
    }
}

/** The address behind a name was a private or local one. */
internal class MusicBlockedAddressException(message: String) : IOException(message)

/**
 * Every request a source module makes goes through here. A request is checked against the module's own site list
 * before it leaves ([MusicModuleHostRules]); it carries only an Accept and a User-Agent header, never a login,
 * token or cookie; a redirect is followed only to another place on the same host over https, and at most
 * [maxRedirects] times; an answer over the size cap is thrown away.
 */
internal class MusicSafeFetcher(
    private val transport: MusicRawTransport,
    private val maxRedirects: Int = MAX_REDIRECTS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun get(url: String, allowedHosts: Set<String>, maxBytes: Int = MAX_JSON_BYTES): MusicFetchResult {
        var current = url
        var hops = 0
        while (true) {
            val verdict = MusicModuleHostRules.check(current, allowedHosts)
            if (verdict != MusicSourceUrlVerdict.OK) return MusicFetchResult.Failed(MusicSourceFailure.BLOCKED_REQUEST, verdict.name)
            val response = try {
                transport.get(current, REQUEST_HEADERS, maxBytes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (blocked: MusicBlockedAddressException) {
                return MusicFetchResult.Failed(MusicSourceFailure.BLOCKED_REQUEST, "private address")
            } catch (failed: Exception) {
                return MusicFetchResult.Failed(MusicSourceFailure.UNREACHABLE, failed.javaClass.simpleName)
            }
            if (response.code in REDIRECTS) {
                val next = redirectTarget(current, response.headers["location"])
                    ?: return MusicFetchResult.Failed(MusicSourceFailure.REDIRECT_REFUSED, "redirect", code = response.code)
                hops++
                if (hops > maxRedirects) return MusicFetchResult.Failed(MusicSourceFailure.REDIRECT_REFUSED, "too many redirects", code = response.code)
                current = next
                continue
            }
            if (response.code == 429) {
                return MusicFetchResult.Failed(
                    MusicSourceFailure.RATE_LIMITED, "HTTP 429",
                    retryAfterMs = parseRetryAfterMs(response.headers["retry-after"], clock()), code = 429,
                )
            }
            if (response.code !in 200..299) {
                return MusicFetchResult.Failed(MusicSourceFailure.HTTP_ERROR, "HTTP ${response.code}", code = response.code)
            }
            if (response.tooBig || response.body.size > maxBytes) {
                return MusicFetchResult.Failed(MusicSourceFailure.TOO_BIG, "over ${maxBytes / 1024} KB", code = response.code)
            }
            return MusicFetchResult.Ok(response.body, current)
        }
    }

    /**
     * Where a redirect goes, or null when it must be refused: no place given, not https, or a different host than
     * the one that was asked (another site, a CDN, a mirror: all refused, whatever the manifest lists).
     */
    private fun redirectTarget(current: String, location: String?): String? {
        val from = current.toHttpUrlOrNull() ?: return null
        val target = location?.trim()?.takeIf { it.isNotEmpty() }?.let { from.resolve(it) } ?: return null
        if (!target.isHttps) return null
        if (target.host != from.host) return null
        return target.toString()
    }

    companion object {
        const val MAX_REDIRECTS = 3
        const val MAX_JSON_BYTES = 512 * 1024
        const val MAX_TEXT_BYTES = 256 * 1024
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)

        /** The only headers a module's service ever sees. */
        val REQUEST_HEADERS: Map<String, String> = mapOf(
            "Accept" to "application/json",
            "User-Agent" to "NuvioOne/1.0",
        )

        /** `Retry-After` as seconds or as an HTTP date; null when it is neither. */
        fun parseRetryAfterMs(value: String?, nowMs: Long): Long? {
            val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            text.toLongOrNull()?.let { return if (it < 0) null else it * 1000 }
            return runCatching {
                ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMs
            }.getOrNull()?.takeIf { it > 0 }
        }
    }
}

/**
 * The real transport. Its own client, not the app's: no cookie jar, no authenticator, no interceptor that adds an
 * account header, no redirects, and a name lookup that refuses private addresses (so a public name pointed at a
 * home address still goes nowhere). Calls give up in 11 seconds, inside the 12-second limit.
 */
internal object MusicModuleSourceHttp : MusicRawTransport {
    private object SafeDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val found = Dns.SYSTEM.lookup(hostname)
            if (found.isEmpty() || found.any(MusicModuleHostRules::isBlockedAddress)) {
                throw MusicBlockedAddressException("blocked address")
            }
            return found
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .dns(SafeDns)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(11, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): MusicRawResponse =
        suspendCancellableCoroutine { cont ->
            val builder = Request.Builder().url(url)
            headers.forEach { (name, value) -> builder.header(name, value) }
            val call = client.newCall(builder.build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            val answer = read(response, maxBytes)
                            if (cont.isActive) cont.resume(answer)
                        } catch (e: IOException) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }
                    }
                }
            })
        }

    private fun read(response: Response, maxBytes: Int): MusicRawResponse {
        val headers = HashMap<String, String>()
        for (name in response.headers.names()) headers[name.lowercase()] = response.header(name).orEmpty()
        val body = response.body
        val declared = body?.contentLength() ?: -1L
        if (declared > maxBytes) return MusicRawResponse(response.code, headers, ByteArray(0), tooBig = true)
        val out = ByteArrayOutputStream()
        val stream = body?.byteStream() ?: return MusicRawResponse(response.code, headers, ByteArray(0))
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) return MusicRawResponse(response.code, headers, ByteArray(0), tooBig = true)
            out.write(buffer, 0, count)
        }
        return MusicRawResponse(response.code, headers, out.toByteArray())
    }
}
