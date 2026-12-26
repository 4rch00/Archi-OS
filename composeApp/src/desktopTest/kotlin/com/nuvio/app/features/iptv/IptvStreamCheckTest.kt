package com.nuvio.app.features.iptv

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class IptvStreamCheckTest {
    private fun channel(id: String, source: String, url: String, addon: String? = null) =
        LiveChannel("$source:$id", source, source, id, null, null, null, "G", 1, url, emptyMap(), null, null, addonManifestUrl = addon)

    @Test
    fun theTallestVersionAndTheNewestPieceAreTried() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nhigh.m3u8\n"
        assertEquals("high.m3u8" to 1080, IptvStreamCheck.bestVariant(master))
        assertNull(IptvStreamCheck.bestVariant("#EXTM3U\n#EXTINF:6,\na.ts\n"))
        assertEquals(4.5 to "b.ts", IptvStreamCheck.lastSegment("#EXTM3U\n#EXTINF:6,\na.ts\n#EXTINF:4.5,\n#EXT-X-X\nb.ts\n"))
    }

    @Test
    fun theSourceThatIsPlayingIsLeftAlone() {
        val playing = channel("a", "one", "http://x/a")
        assertFalse(IptvStreamCheck.mayTry(channel("b", "one", "http://x/b"), playing))
        assertTrue(IptvStreamCheck.mayTry(channel("b", "two", "http://x/b"), playing))
        assertTrue(IptvStreamCheck.mayTry(channel("b", "one", "", addon = "https://a/manifest.json"), playing))
    }

    @Test
    fun workingAndDeadChannelsAreToldApart() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun serve(path: String, code: Int, body: ByteArray) = server.createContext(path) { exchange ->
            exchange.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty()) exchange.responseBody.use { it.write(body) }
            exchange.close()
        }
        serve("/good/live.m3u8", 200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1280x720\nmedia.m3u8\n".toByteArray())
        serve("/good/media.m3u8", 200, "#EXTM3U\n#EXTINF:6,\npiece.ts\n".toByteArray())
        serve("/good/piece.ts", 200, ByteArray(400_000))
        serve("/gone", 404, ByteArray(0))
        serve("/page", 200, "<html>Sorry</html>".toByteArray())
        server.start()
        try {
            val at = "http://127.0.0.1:${server.address.port}"
            val list = listOf(channel("gone", "t1", "$at/gone"), channel("page", "t2", "$at/page"), channel("good", "t3", "$at/good/live.m3u8"))
            IptvStreamCheck.run(list, null)
            assertEquals(IptvStreamCheck.Level.GOOD, IptvStreamCheck.results["t3:good"]?.level)
            assertEquals(720, IptvStreamCheck.results["t3:good"]?.height)
            assertEquals(IptvStreamCheck.Level.DEAD, IptvStreamCheck.results["t1:gone"]?.level)
            assertEquals(IptvStreamCheck.Level.DEAD, IptvStreamCheck.results["t2:page"]?.level)
            assertEquals("t3:good", IptvStreamCheck.sorted(list).first().key)
        } finally {
            server.stop(0)
        }
    }
}
