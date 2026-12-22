package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.PlaylistSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaylistDownloadPolicyTest {
    private val defaultUa = "Mozilla/5.0 (Linux; Android 12; Android TV) Chrome/120.0"
    private val playerUa = "VLC/3.0.20 LibVLC/3.0.20"

    @Test
    fun `playlist body accepts m3u headers and rejects html or binary media`() {
        assertNull(notAPlaylistReason("#EXTM3U\n#EXTINF:-1,Channel\nhttp://example.test/live.ts".encodeToByteArray()))
        assertNull(notAPlaylistReason("  #extinf:-1,Channel".encodeToByteArray()))
        assertEquals("a web page", notAPlaylistReason("<!DOCTYPE html><html>blocked</html>".encodeToByteArray()))
        assertEquals("a video or other file", notAPlaylistReason(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
        assertNull(notAPlaylistReason(ByteArray(0)))
    }

    @Test
    fun `no explicit agent tries default then vlc and remembers vlc only`() {
        val attempts = playlistAgentAttempts("", defaultUa, playerUa)
        assertEquals(defaultUa, attempts[0].userAgent)
        assertEquals("", attempts[0].fallbackUserAgent)
        assertEquals(playerUa, attempts[1].userAgent)
        assertEquals(playerUa, attempts[1].fallbackUserAgent)
    }

    @Test
    fun `remembered vlc agent is tried first and cleared if default succeeds`() {
        val attempts = playlistAgentAttempts(playerUa, defaultUa, playerUa)
        assertEquals(playerUa, attempts[0].userAgent)
        assertEquals(playerUa, attempts[0].fallbackUserAgent)
        assertEquals(defaultUa, attempts[1].userAgent)
        assertEquals("", attempts[1].fallbackUserAgent)
    }

    @Test
    fun `effective user agent prefers explicit over learned fallback`() {
        val learned = PlaylistSource(id = "1", name = "P", url = "https://example.test/list.m3u", fallbackUserAgent = playerUa)
        assertEquals(playerUa, learned.effectiveUserAgent)
        assertEquals("Custom/1.0", learned.copy(userAgent = "Custom/1.0").effectiveUserAgent)
    }

    @Test
    fun `http redirect locations resolve absolute and relative forms`() {
        val base = "http://provider.test:8080/iptv/get.php?username=u&password=p"
        assertEquals("https://cdn.test/list.m3u", resolveHttpRedirect(base, "https://cdn.test/list.m3u"))
        assertEquals("http://cdn.test/list.m3u", resolveHttpRedirect(base, "//cdn.test/list.m3u"))
        assertEquals("http://provider.test:8080/other/list.m3u", resolveHttpRedirect(base, "/other/list.m3u"))
        assertEquals("http://provider.test:8080/iptv/next.m3u", resolveHttpRedirect(base, "next.m3u"))
        assertEquals("http://provider.test:8080/next.m3u", resolveHttpRedirect(base, "../next.m3u"))
        assertEquals("http://provider.test:8080/iptv/get.php?token=2", resolveHttpRedirect(base, "?token=2"))
    }

    @Test
    fun `https to http downgrade redirects are followed`() {
        val base = "https://provider.test/get.php?username=u&password=p"
        assertEquals("http://provider.test/get.php?username=u&password=p", resolveHttpRedirect(base, "http://provider.test/get.php?username=u&password=p"))
        // A protocol-relative Location inherits the scheme of the URL that redirected (still https here).
        assertEquals("https://provider.test:8080/live/list.m3u", resolveHttpRedirect(base, "//provider.test:8080/live/list.m3u"))
    }

    @Test
    fun `redirect location tolerates angle brackets, spaces and non-ascii text`() {
        assertEquals("https://cdn.test/list.m3u", resolveHttpRedirect("http://a.test/x", "<https://cdn.test/list.m3u>"))
        assertEquals("https://cdn.test/my list.m3u", sanitizeRedirectLocation("https://cdn.test/my list.m3u").replace("%20", " "))
        assertEquals("http://a.test/a%20b/c.m3u", resolveHttpRedirect("http://a.test/x", "/a b/c.m3u"))
        assertEquals("https://cdn.test/caf%C3%A9.m3u", resolveHttpRedirect("https://cdn.test/x", "caf\u00e9.m3u"))
        assertEquals("https://cdn.test/%E2%82%AC/x.m3u", resolveHttpRedirect("http://a.test/x", "https://cdn.test/\u20ac/x.m3u"))
    }

    @Test
    fun `query only redirect keeps the redirecting path`() {
        val base = "https://provider.test:8443/iptv/get.php?username=u"
        assertEquals("https://provider.test:8443/iptv/get.php?token=2", resolveHttpRedirect(base, "?token=2"))
        assertEquals("https://provider.test:8443/iptv/get.php?username=u#top", resolveHttpRedirect(base, "#top"))
    }
}
