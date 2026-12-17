package com.nuvio.tv.livetv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Some hosts reject a browser-style User-Agent on media requests with 428 or 403, while accepting
 * a plain player one. Kept in memory only (never persisted) so later range and segment requests
 * skip the rejected attempt; bounded so it can't grow forever.
 */
@OptIn(UnstableApi::class)
internal object LiveTvUserAgentFallback {
    const val FALLBACK_USER_AGENT = "NuvioPlayer/1.0"
    val rejectionCodes = setOf(428, 403)
    private const val MAX_HOSTS = 64
    private val fallbackHosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun isBrowser(userAgent: String?): Boolean =
        userAgent?.trim()?.startsWith("Mozilla/", ignoreCase = true) == true

    /** A 428 is always worth a retry with the player agent; a 403 only when a browser UA was sent. */
    fun shouldRetry(code: Int?, sentUserAgent: String?): Boolean {
        val ua = sentUserAgent?.trim().orEmpty()
        if (code !in rejectionCodes || ua.isEmpty() || ua == FALLBACK_USER_AGENT) return false
        return code == 428 || isBrowser(ua)
    }

    fun isFallbackHost(host: String?): Boolean =
        host != null && host.lowercase(Locale.ROOT) in fallbackHosts

    fun rememberHost(host: String?) {
        val clean = host?.lowercase(Locale.ROOT) ?: return
        if (clean.isBlank()) return
        if (fallbackHosts.size >= MAX_HOSTS) fallbackHosts.clear()
        fallbackHosts.add(clean)
    }

    fun forgetHost(host: String?) {
        fallbackHosts.remove(host?.lowercase(Locale.ROOT))
    }

    internal fun clearForTest() = fallbackHosts.clear()
}

/** Builds a data source that retries a rejected browser User-Agent once with the fallback agent. */
@OptIn(UnstableApi::class)
internal class FallbackUserAgentHttpDataSourceFactory(
    private val primaryFactory: HttpDataSource.Factory,
    private val fallbackFactory: HttpDataSource.Factory,
    private val primaryUserAgent: String,
) : HttpDataSource.Factory {
    override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory {
        primaryFactory.setDefaultRequestProperties(defaultRequestProperties)
        fallbackFactory.setDefaultRequestProperties(defaultRequestProperties)
        return this
    }

    override fun createDataSource(): HttpDataSource =
        FallbackUserAgentHttpDataSource(primaryFactory, fallbackFactory, primaryUserAgent)
}

@OptIn(UnstableApi::class)
private class FallbackUserAgentHttpDataSource(
    private val primaryFactory: HttpDataSource.Factory,
    private val fallbackFactory: HttpDataSource.Factory,
    private val primaryUserAgent: String,
) : HttpDataSource {
    private val listeners = ArrayList<TransferListener>()
    private val properties = LinkedHashMap<String, String>()
    private var active: HttpDataSource? = null

    private fun newSource(useFallback: Boolean): HttpDataSource {
        val source = if (useFallback) fallbackFactory.createDataSource() else primaryFactory.createDataSource()
        listeners.forEach(source::addTransferListener)
        properties.forEach { (key, value) -> source.setRequestProperty(key, value) }
        return source
    }

    private fun responseCode(failure: IOException): Int? {
        var cause: Throwable? = failure
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause is HttpDataSource.InvalidResponseCodeException) return cause.responseCode
            cause = cause.cause
        }
        return null
    }

    override fun open(dataSpec: DataSpec): Long {
        val host = dataSpec.uri.host
        val canFallback = primaryUserAgent.trim().isNotBlank() &&
            primaryUserAgent.trim() != LiveTvUserAgentFallback.FALLBACK_USER_AGENT
        val useFallbackFirst = canFallback && LiveTvUserAgentFallback.isFallbackHost(host)
        val first = newSource(useFallbackFirst)
        active = first
        try {
            return first.open(dataSpec)
        } catch (failure: IOException) {
            val rejectedCode = responseCode(failure)
            if (!canFallback || !LiveTvUserAgentFallback.shouldRetry(rejectedCode, primaryUserAgent)) throw failure
            runCatching { first.close() }
            if (useFallbackFirst) LiveTvUserAgentFallback.forgetHost(host)
            val second = newSource(!useFallbackFirst)
            active = second
            val length = second.open(dataSpec)
            if (!useFallbackFirst) LiveTvUserAgentFallback.rememberHost(host)
            return length
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun close() {
        active?.close()
        active = null
    }

    override fun getUri(): android.net.Uri? = active?.uri
    override fun getResponseCode(): Int = active?.responseCode ?: 0
    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        active?.addTransferListener(transferListener)
    }

    override fun setRequestProperty(name: String, value: String) {
        properties[name] = value
        active?.setRequestProperty(name, value)
    }

    override fun clearRequestProperty(name: String) {
        properties.remove(name)
        active?.clearRequestProperty(name)
    }

    override fun clearAllRequestProperties() {
        properties.clear()
        active?.clearAllRequestProperties()
    }
}
