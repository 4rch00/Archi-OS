package com.nuvio.tv.livetv.multiview

import android.app.Application
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.nuvio.tv.core.vpn.protectHttpFactory
import com.nuvio.tv.livetv.player.LiveTvUserAgentFallback
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class LiveTvUserAgentFallbackTest {
    @Before
    fun setUp() {
        mockkStatic("com.nuvio.tv.core.vpn.PlaybackVpnKt")
        every { protectHttpFactory(any(), any(), any()) } answers { firstArg() }
        LiveTvUserAgentFallback.clearForTest()
    }

    @After
    fun tearDown() {
        unmockkStatic("com.nuvio.tv.core.vpn.PlaybackVpnKt")
        LiveTvUserAgentFallback.clearForTest()
    }

    @Test
    fun `a host rejecting the browser user agent with 428 plays with the fallback agent and remembers it`() {
        val seen = CopyOnWriteArrayList<String?>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen += request.getHeader("User-Agent")
                    return if (request.getHeader("User-Agent")?.startsWith("Mozilla/") == true) {
                        MockResponse().setResponseCode(428).setBody("Precondition Required")
                    } else {
                        MockResponse().setResponseCode(200).setBody("video")
                    }
                }
            }
            server.start()
            val url = server.url("/episode.mp4").toString()
            val source = LiveTvMediaSourceBuilder().build(url, emptyMap(), isLive = false) as ProgressiveMediaSource
            val factory = field(source, "dataSourceFactory") as DataSource.Factory

            val transport = factory.createDataSource()
            try {
                assertEquals(5L, transport.open(DataSpec(Uri.parse(url))))
            } finally {
                transport.close()
            }
            assertEquals(
                listOf("Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36", LiveTvUserAgentFallback.FALLBACK_USER_AGENT),
                seen.toList()
            )
            assertTrue(LiveTvUserAgentFallback.isFallbackHost(Uri.parse(url).host))

            val again = factory.createDataSource()
            try {
                assertEquals(5L, again.open(DataSpec(Uri.parse(url))))
            } finally {
                again.close()
            }
            assertEquals(3, seen.size)
            assertEquals(LiveTvUserAgentFallback.FALLBACK_USER_AGENT, seen[2])
        }
    }

    @Test
    fun `a lowercase user-agent header is used instead of the default`() {
        val seen = CopyOnWriteArrayList<String?>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen += request.getHeader("User-Agent")
                    return MockResponse().setResponseCode(200).setBody("video")
                }
            }
            server.start()
            val url = server.url("/episode.mp4").toString()
            val source = LiveTvMediaSourceBuilder().build(url, mapOf("user-agent" to "CustomPlayer/1.0"), isLive = false) as ProgressiveMediaSource
            val factory = field(source, "dataSourceFactory") as DataSource.Factory

            val transport = factory.createDataSource()
            try {
                assertEquals(5L, transport.open(DataSpec(Uri.parse(url))))
            } finally {
                transport.close()
            }
            assertEquals(listOf("CustomPlayer/1.0"), seen.toList())
        }
    }

    private fun field(owner: Any, name: String): Any =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
}
