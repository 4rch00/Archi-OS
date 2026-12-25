package com.nuvio.tv.livetv.model

import com.nuvio.tv.livetv.data.M3uParser
import org.junit.Assert.*
import org.junit.Test

class PlaylistPlaybackLinksTest {
    private val base = "https://editor.example/api/get.php?username=test&password=secret"

    @Test fun relativePlaylistKeepsCategoryAndHeaders() {
        val entry = M3uParser.parse("""#EXTM3U
#EXTINF:-1 group-title="My picks",Station
#EXTVLCOPT:http-user-agent=TestPlayer
../feed/42?token=a%2Fb+c
""".reader().buffered()).entries.single()
        assertEquals("My picks", entry.group)
        assertTrue(entry.headers.containsValue("TestPlayer"))
        assertEquals("https://editor.example/feed/42?token=a%2Fb+c", resolvePlaylistEntry(base, entry.url))
    }

    @Test fun xtreamUsesServerPrefixAndPathEncoding() {
        val source = PlaylistSource("a", "Test", "", xtreamServer = base,
            xtreamUsername = "a b+", xtreamPassword = "p/a?#")
        assertEquals("https://editor.example/api/movie/a%20b%2B/p%2Fa%3F%23/42.mkv",
            source.streamPrefix("movie") + streamFile("42.mkv", ".mkv"))
        assertEquals("42.mp4", streamFile("42", "null"))
        assertEquals("mkv", movieExtension(".mkv", "mp4"))
        assertEquals("avi", movieExtension("null", "avi"))
        assertEquals("mp4", movieExtension("../file", null))
        assertEquals("https://editor.example", PlaylistSource.cleanXtreamServer("https://editor.example/live/u/p/42.ts"))
    }

    @Test fun preservesSignedLinksAndRejectsInvalidDirectSources() {
        val signed = "https://cdn.example/play?id=1&token=a%2Fb+c=="
        assertEquals(signed, directStreamLink(signed, base))
        assertEquals(signed, resolvePlaylistEntry(base, signed))
        assertEquals("https://editor.example/play/1", directStreamLink("/play/1", base))
        for (bad in listOf("", "null", "file:///a", "https://x/a|Extra=b", "https://x/a\n#EXTINF", "https://u:p@x/a"))
            assertNull(directStreamLink(bad, base))
    }

    @Test fun retryOnlyMissingLiveEndpoint() {
        val ts = "https://editor.example/api/live/u/p/42.ts?key=a+b"
        val hls = ts.replace(".ts", ".m3u8")
        assertEquals(hls, alternateLiveLink(ts, ts, 404))
        assertEquals(ts, alternateLiveLink(hls, hls, 404))
        assertNull(alternateLiveLink(hls, ts, 404))
        assertNull(alternateLiveLink(ts, ts, 403))
        val movie = ts.replace("/live/", "/movie/")
        assertNull(alternateLiveLink(movie, movie, 404))
    }
}
