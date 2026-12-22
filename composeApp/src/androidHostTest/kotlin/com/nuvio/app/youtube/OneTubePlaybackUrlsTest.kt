package com.nuvio.app.youtube

import com.nuvio.app.core.youtube.YtPlayerResult
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OneTubePlaybackUrlsTest {
    private val vrUa =
        "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1) gzip"
    private val iosUa = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)"

    private fun stream(
        itag: Int,
        mime: String,
        url: String?,
        bitrate: Int = 1_000_000,
        height: Int? = null,
    ) = YtStreamFormat(
        itag = itag,
        url = url,
        mimeType = mime,
        bitrate = bitrate,
        height = height,
    )

    @Test
    fun `adaptive playback carries the answering client user agent and chosen format`() {
        val video1080 = stream(137, "video/mp4; codecs=\"avc1.640028\"", "https://cdn/v1080", height = 1080)
        val video720 = stream(136, "video/mp4; codecs=\"avc1.4D401F\"", "https://cdn/v720", height = 720)
        val audio = stream(140, "audio/mp4; codecs=\"mp4a.40.2\"", "https://cdn/a140", bitrate = 130_000)
        val result = YtPlayerResult(
            videoId = "dQw4w9WgXcQ",
            status = "OK",
            clientName = "IOS",
            userAgent = iosUa,
            adaptiveFormats = listOf(video1080, video720, audio),
        )

        val urls = YtPlayerClient.playbackUrlsFrom(result, maxHeight = 720).getOrThrow()

        assertEquals("https://cdn/v720", urls.videoUrl)
        assertEquals("https://cdn/a140", urls.audioUrl)
        assertEquals(iosUa, urls.headers["User-Agent"])
        assertEquals("IOS", urls.clientName)
    }

    @Test
    fun `hls and muxed fallbacks keep the user agent header`() {
        val hls = YtPlayerResult(
            videoId = "live1234567",
            status = "OK",
            clientName = "ANDROID_VR",
            userAgent = vrUa,
            hlsManifestUrl = "https://cdn/live.m3u8",
        )
        val hlsUrls = YtPlayerClient.playbackUrlsFrom(hls).getOrThrow()
        assertEquals("https://cdn/live.m3u8", hlsUrls.videoUrl)
        assertEquals(vrUa, hlsUrls.headers["User-Agent"])

        val muxed = YtPlayerResult(
            videoId = "dQw4w9WgXcQ",
            status = "OK",
            clientName = "IOS",
            userAgent = iosUa,
            formats = listOf(stream(18, "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", "https://cdn/muxed")),
        )
        val muxedUrls = YtPlayerClient.playbackUrlsFrom(muxed).getOrThrow()
        assertEquals("https://cdn/muxed", muxedUrls.videoUrl)
        assertEquals(iosUa, muxedUrls.headers["User-Agent"])
    }

    @Test
    fun `hls master playlist stays available alongside adaptive formats`() {
        val result = YtPlayerResult(
            videoId = "dQw4w9WgXcQ",
            status = "OK",
            clientName = "VISIONOS",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 Safari/605.1.15",
            adaptiveFormats = listOf(
                stream(137, "video/mp4; codecs=\"avc1.640028\"", "https://cdn/v1080", height = 1080),
                stream(140, "audio/mp4; codecs=\"mp4a.40.2\"", "https://cdn/a140", bitrate = 130_000),
            ),
            hlsManifestUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/x",
        )

        val urls = YtPlayerClient.playbackUrlsFrom(result).getOrThrow()

        assertEquals("https://cdn/v1080", urls.videoUrl)
        assertEquals("https://cdn/a140", urls.audioUrl)
        assertEquals("https://manifest.googlevideo.com/api/manifest/hls_variant/x", urls.hlsUrl)
        assertEquals("VISIONOS", urls.clientName)
    }

    @Test
    fun `a response without a user agent has no forced header`() {
        val result = YtPlayerResult(
            videoId = "dQw4w9WgXcQ",
            status = "OK",
            clientName = "TEST",
            adaptiveFormats = listOf(
                stream(137, "video/mp4; codecs=\"avc1\"", "https://cdn/v", height = 1080),
                stream(140, "audio/mp4; codecs=\"mp4a.40.2\"", "https://cdn/a"),
            ),
        )
        val urls = YtPlayerClient.playbackUrlsFrom(result).getOrThrow()
        assertTrue(urls.headers.isEmpty())
    }
}
