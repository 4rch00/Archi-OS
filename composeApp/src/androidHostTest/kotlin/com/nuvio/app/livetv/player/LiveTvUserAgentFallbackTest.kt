@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.livetv.player

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveTvUserAgentFallbackTest {
    private val browserUa = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    @BeforeTest
    fun setUp() {
        LiveTvUserAgentFallback.clearForTest()
    }

    @AfterTest
    fun tearDown() {
        LiveTvUserAgentFallback.clearForTest()
    }

    @Test
    fun `browser user agent detection`() {
        assertTrue(LiveTvUserAgentFallback.isBrowser(browserUa))
        assertTrue(LiveTvUserAgentFallback.isBrowser("  mozilla/5.0"))
        assertFalse(LiveTvUserAgentFallback.isBrowser(LiveTvUserAgentFallback.FALLBACK_USER_AGENT))
        assertFalse(LiveTvUserAgentFallback.isBrowser("CustomPlayer/1.0"))
        assertFalse(LiveTvUserAgentFallback.isBrowser(""))
        assertFalse(LiveTvUserAgentFallback.isBrowser(null))
    }

    @Test
    fun `retry rules`() {
        assertTrue(LiveTvUserAgentFallback.shouldRetry(428, browserUa))
        assertTrue(LiveTvUserAgentFallback.shouldRetry(428, "CustomPlayer/1.0"))
        assertTrue(LiveTvUserAgentFallback.shouldRetry(403, browserUa))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(403, "CustomPlayer/1.0"))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(404, browserUa))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(428, null))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(428, "  "))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(403, LiveTvUserAgentFallback.FALLBACK_USER_AGENT))
        assertFalse(LiveTvUserAgentFallback.shouldRetry(428, LiveTvUserAgentFallback.FALLBACK_USER_AGENT))
    }

    @Test
    fun `hosts are remembered and forgotten case-insensitively`() {
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("example.com"))
        LiveTvUserAgentFallback.rememberHost("Example.COM")
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("example.com"))
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("EXAMPLE.COM"))
        LiveTvUserAgentFallback.forgetHost("eXaMpLe.CoM")
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("example.com"))
        LiveTvUserAgentFallback.rememberHost(null)
        LiveTvUserAgentFallback.rememberHost("  ")
        assertFalse(LiveTvUserAgentFallback.isFallbackHost(null))
    }

    @Test
    fun `remembered hosts are bounded`() {
        for (i in 1..64) LiveTvUserAgentFallback.rememberHost("host$i.example")
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("host1.example"))
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("host64.example"))
        LiveTvUserAgentFallback.rememberHost("host65.example")
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("host1.example"))
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("host64.example"))
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("host65.example"))
    }

    @Test
    fun `the data source retries a rejected browser agent once and remembers the host`() {
        val spec = DataSpec(Uri.parse("https://media.example/live.ts"))
        val primary = FakeHttpFactory { ds -> throw rejected(428, ds) }
        val fallback = FakeHttpFactory { 5L }
        val factory = FallbackUserAgentHttpDataSourceFactory(primary, fallback, browserUa)

        val first = factory.createDataSource()
        assertEquals(5L, first.open(spec))
        assertEquals(1, primary.sources.size)
        assertEquals(1, fallback.sources.size)
        assertTrue(primary.sources[0].closed)
        assertTrue(LiveTvUserAgentFallback.isFallbackHost("media.example"))

        // Later requests for the same host skip the rejected primary attempt.
        val second = factory.createDataSource()
        assertEquals(5L, second.open(spec))
        assertEquals(1, primary.sources.size)
        assertEquals(2, fallback.sources.size)
    }

    @Test
    fun `a non-browser 403 is not retried`() {
        val spec = DataSpec(Uri.parse("https://media.example/live.ts"))
        val primary = FakeHttpFactory { ds -> throw rejected(403, ds) }
        val fallback = FakeHttpFactory { 5L }
        val factory = FallbackUserAgentHttpDataSourceFactory(primary, fallback, "CustomPlayer/1.0")

        assertFailsWith<IOException> { factory.createDataSource().open(spec) }
        assertEquals(1, primary.sources.size)
        assertEquals(0, fallback.sources.size)
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("media.example"))
    }

    @Test
    fun `a remembered host refusing the fallback agent forgets it and tries the primary once`() {
        val spec = DataSpec(Uri.parse("https://media.example/live.ts"))
        LiveTvUserAgentFallback.rememberHost("media.example")
        val primary = FakeHttpFactory { 7L }
        val fallback = FakeHttpFactory { ds -> throw rejected(403, ds) }
        val factory = FallbackUserAgentHttpDataSourceFactory(primary, fallback, browserUa)

        assertEquals(7L, factory.createDataSource().open(spec))
        assertEquals(1, fallback.sources.size)
        assertEquals(1, primary.sources.size)
        assertTrue(fallback.sources[0].closed)
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("media.example"))
    }

    @Test
    fun `a successful primary is not remembered and fallback is untouched`() {
        val spec = DataSpec(Uri.parse("https://media.example/live.ts"))
        val primary = FakeHttpFactory { 9L }
        val fallback = FakeHttpFactory { 5L }
        val factory = FallbackUserAgentHttpDataSourceFactory(primary, fallback, browserUa)

        assertEquals(9L, factory.createDataSource().open(spec))
        assertEquals(1, primary.sources.size)
        assertEquals(0, fallback.sources.size)
        assertFalse(LiveTvUserAgentFallback.isFallbackHost("media.example"))
    }

    @Test
    fun `request properties and default properties are delegated to both factories`() {
        val spec = DataSpec(Uri.parse("https://media.example/live.ts"))
        val primary = FakeHttpFactory { 9L }
        val fallback = FakeHttpFactory { 5L }
        val factory = FallbackUserAgentHttpDataSourceFactory(primary, fallback, browserUa)
        factory.setDefaultRequestProperties(mapOf("X-Test" to "1"))
        assertEquals(mapOf("X-Test" to "1"), primary.defaultRequestProperties)
        assertEquals(mapOf("X-Test" to "1"), fallback.defaultRequestProperties)

        val source = factory.createDataSource()
        val listener = object : TransferListener {
            override fun onTransferInitializing(dataSource: androidx.media3.datasource.DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onTransferStart(dataSource: androidx.media3.datasource.DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onBytesTransferred(dataSource: androidx.media3.datasource.DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) = Unit
            override fun onTransferEnd(dataSource: androidx.media3.datasource.DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        }
        source.addTransferListener(listener)
        source.setRequestProperty("Referer", "https://portal.example")
        assertEquals(9L, source.open(spec))
        val created = primary.sources.single()
        assertEquals("https://portal.example", created.requestProperties["Referer"])
        assertTrue(created.listeners.contains(listener))
        assertEquals(Uri.parse("https://media.example/live.ts"), source.uri)
        assertEquals(200, source.responseCode)
        source.close()
        assertTrue(created.closed)
    }

    @Test
    fun `the shared factory wraps browser agents and leaves the fallback agent unwrapped`() {
        val defaultFactory = liveTvHttpFactory(mapOf("Referer" to "https://portal.example"))
        assertTrue(defaultFactory is FallbackUserAgentHttpDataSourceFactory)

        val fallbackFactory = liveTvHttpFactory(mapOf("User-Agent" to LiveTvUserAgentFallback.FALLBACK_USER_AGENT))
        assertFalse(fallbackFactory is FallbackUserAgentHttpDataSourceFactory)
    }

    private fun rejected(code: Int, dataSpec: DataSpec): IOException =
        HttpDataSource.InvalidResponseCodeException(
            code,
            "Rejected",
            null,
            emptyMap(),
            dataSpec,
            ByteArray(0),
        )

    private class FakeHttpFactory(
        private val onOpen: (DataSpec) -> Long,
    ) : HttpDataSource.Factory {
        val sources = ArrayList<FakeHttpDataSource>()
        var defaultRequestProperties: Map<String, String> = emptyMap()
            private set

        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory {
            this.defaultRequestProperties = defaultRequestProperties
            return this
        }

        override fun createDataSource(): HttpDataSource =
            FakeHttpDataSource(onOpen).also { sources += it }
    }

    private class FakeHttpDataSource(
        private val onOpen: (DataSpec) -> Long,
    ) : HttpDataSource {
        val requestProperties = LinkedHashMap<String, String>()
        val listeners = ArrayList<TransferListener>()
        var closed = false
        private var opened: DataSpec? = null

        override fun open(dataSpec: DataSpec): Long {
            opened = dataSpec
            return onOpen(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
        override fun close() { closed = true }
        override fun getUri(): Uri? = opened?.uri
        override fun getResponseCode(): Int = 200
        override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
        }

        override fun setRequestProperty(name: String, value: String) {
            requestProperties[name] = value
        }

        override fun clearRequestProperty(name: String) {
            requestProperties.remove(name)
        }

        override fun clearAllRequestProperties() {
            requestProperties.clear()
        }
    }
}
