// Adapted from Mochy Music's Monochrome module tests (https://github.com/realidkroo/Mochy-Music), GPL-3.0. Lossless streams come from Monochrome (https://monochrome.st), a third-party service.

package com.nuvio.app.music

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicMonochromeTest {

    private val requests = ArrayList<MonochromeRequest>()
    private var challengeCalls = 0

    @Before
    fun reset() {
        MusicMonochrome.resetForTest()
        requests.clear()
        challengeCalls = 0
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("monochrome/$name")) { "missing fixture $name" }.readText()

    // the default answers: a conductor search, a passed check, a play link and the file's head
    private fun setUp(routes: (MonochromeRequest) -> MonochromeResponse? = { null }) {
        MusicMonochrome.enabled = true
        MusicMonochrome.challenge = MonochromeChallenge { _, _ ->
            challengeCalls++
            "turnstile-token"
        }
        MusicMonochrome.runReport = { block -> block() }
        MusicMonochrome.transport = { request ->
            requests += request
            routes(request) ?: defaultRoutes(request)
        }
    }

    private fun defaultRoutes(request: MonochromeRequest): MonochromeResponse = when {
        "/catalog/search/tracks?" in request.url ->
            MonochromeResponse(200, resource("search_eastside_conductor.json").toByteArray(), emptyMap())
        "/session" in request.url -> session("abc")
        "/v2/play/" in request.url -> playResponse()
        "/v2/report/" in request.url -> MonochromeResponse(204, ByteArray(0), emptyMap())
        "/a/" in request.url -> MonochromeResponse(206, eastsideHead, mapOf("x-lossless" to "1"))
        else -> MonochromeResponse(404, ByteArray(0), emptyMap())
    }

    // monochrome's api trading a passed check for a session good for an hour
    private fun session(value: String) = MonochromeResponse(
        200,
        """{"session":"$value","expires":${System.currentTimeMillis() / 1000 + 3600}}""".toByteArray(),
        emptyMap(),
    )

    private fun playResponse(url: String = "https://node.example.monochrome.st/a/OPAQUE_TOKEN", rid: String = "rid-1") = MonochromeResponse(
        200,
        """{"url":"$url","rid":"$rid","exp":${System.currentTimeMillis() / 1000 + 600},"quality":"lossless","lossless":true,"format":"flac","source":"node-a"}""".toByteArray(),
        emptyMap(),
    )

    // the real first 42 bytes of Eastside's FLAC
    private val eastsideHead = byteArrayOf(
        0x66, 0x4c, 0x61, 0x43, 0x00, 0x00, 0x00, 0x22, 0x04, 0x80.toByte(), 0x04, 0x80.toByte(), 0x00, 0x00, 0x0e, 0x00,
        0x11, 0x2d, 0x0a, 0xc4.toByte(), 0x42, 0xf0.toByte(), 0x00, 0x74, 0xf3.toByte(), 0xbf.toByte(), 0xdc.toByte(), 0xee.toByte(),
        0xc0.toByte(), 0x89.toByte(), 0xf2.toByte(), 0x89.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    )

    private suspend fun resolveEastside(videoId: String = "yt-eastside") = MusicMonochrome.resolve(videoId, "Eastside", "benny blanco", 173_000L)

    @Test
    fun `finds the song on conductor v2, streams its FLAC, and never reports playback`() = runBlocking {
        setUp()
        val stream = resolveEastside()
        assertNotNull(stream)
        assertEquals("yt-eastside", stream!!.videoId)
        assertEquals("https://node.example.monochrome.st/a/OPAQUE_TOKEN", stream.url)
        assertEquals("audio/flac", stream.mimeType)
        assertEquals("Monochrome", stream.sourceName)

        // searched on the catalogue, then the check's token traded for a session
        assertTrue(requests.any { it.url.startsWith("https://conductor.monochrome.st/catalog/search/tracks?q=") })
        assertTrue(requests.any {
            it.method == "POST" && it.url == "https://conductor.monochrome.st/session" &&
                it.body!!.decodeToString().contains("turnstile-token")
        })
        // the session rides on the play call, never on the signed audio link
        assertTrue(requests.any { it.url.startsWith("https://conductor.monochrome.st/v2/play/") && it.url.endsWith("?q=lossless&s=abc") })
        val audio = requests.first { it.url == "https://node.example.monochrome.st/a/OPAQUE_TOKEN" }
        assertFalse("s=" in audio.url)
        assertEquals("bytes=0-41", audio.headers["Range"])

        // what the listener plays is never reported back to the server
        assertTrue(requests.none { "/v2/report/" in it.url })
    }

    @Test
    fun `resolves relative playback URLs against the conductor base URL`() = runBlocking {
        setUp { request ->
            if ("/v2/play/" in request.url) playResponse(url = "/a/REL_TOKEN", rid = "rid-rel") else null
        }
        val stream = resolveEastside()
        assertEquals("https://conductor.monochrome.st/a/REL_TOKEN", stream?.url)
    }

    @Test
    fun `every request says it's Nuvio, never a browser`() = runBlocking {
        setUp()
        val stream = resolveEastside()
        assertNotNull(stream)
        assertTrue(requests.size >= 4)
        requests.forEach { assertEquals("NuvioOne/1.0", it.headers["User-Agent"]) }
        assertEquals("NuvioOne/1.0", stream!!.headers["User-Agent"])
        assertTrue((requests.flatMap { it.headers.values } + stream.headers.values).none { "Mozilla" in it })
    }

    @Test
    fun `fails over with the failed rid when a node link fails`() = runBlocking {
        setUp { request ->
            when {
                "/v2/play/" in request.url && "failed=rid-1" in request.url ->
                    playResponse(url = "https://node2.example.monochrome.st/a/GOOD_TOKEN", rid = "rid-2")
                "/v2/play/" in request.url ->
                    playResponse(url = "https://node1.example.monochrome.st/a/EXPIRED_TOKEN", rid = "rid-1")
                "/a/EXPIRED_TOKEN" in request.url ->
                    MonochromeResponse(410, """{"error":"EXPIRED"}""".toByteArray(), emptyMap())
                "/a/GOOD_TOKEN" in request.url ->
                    MonochromeResponse(206, eastsideHead, emptyMap())
                else -> null
            }
        }
        val stream = resolveEastside()
        assertEquals("https://node2.example.monochrome.st/a/GOOD_TOKEN", stream?.url)
        assertTrue(requests.none { "/v2/report/" in it.url })
        assertTrue(requests.any { "failed=rid-1" in it.url && "q=lossless" in it.url })
    }

    @Test
    fun `respects 429 Retry-After without rotating sessions or hammering`() = runBlocking {
        setUp { request ->
            if ("/v2/play/" in request.url) {
                MonochromeResponse(429, """{"error":"RATE_LIMITED","retryAfter":30}""".toByteArray(), mapOf("retry-after" to "30"))
            } else null
        }
        assertNull(resolveEastside())
        assertEquals(1, challengeCalls)

        val callsBefore = requests.size
        assertNull(resolveEastside())
        // the server is resting, so nothing is sent at all
        assertEquals(callsBefore, requests.size)
        assertEquals(1, challengeCalls)
    }

    @Test
    fun `a 404 from v2 play is not failed over`() = runBlocking {
        setUp { request ->
            if ("/v2/play/" in request.url) MonochromeResponse(404, """{"error":"NOT_AVAILABLE"}""".toByteArray(), emptyMap()) else null
        }
        assertNull(resolveEastside())
        assertEquals(0, requests.count { "failed=" in it.url })
    }

    @Test
    fun `a file that isn't FLAC isn't played`() = runBlocking {
        setUp { request ->
            if ("/a/" in request.url) MonochromeResponse(200, "<html".toByteArray(), emptyMap()) else null
        }
        assertNull(resolveEastside())
        assertTrue(requests.none { "/v2/report/" in it.url })
    }

    @Test
    fun `a song it doesn't have is a miss, remembered`() = runBlocking {
        setUp()
        assertNull(MusicMonochrome.resolve("yt-other", "Some Song Nobody Has", "Nobody", 200_000L))
        val searches = requests.size
        assertNull(MusicMonochrome.resolve("yt-other", "Some Song Nobody Has", "Nobody", 200_000L))
        assertEquals(searches, requests.size)
    }

    @Test
    fun `nothing is requested while it is off`() = runBlocking {
        setUp()
        MusicMonochrome.enabled = false
        assertNull(resolveEastside())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a session that can't be checked fails soft, and gated lookups stop there`() = runBlocking {
        setUp()
        MusicMonochrome.challenge = null
        assertNull(resolveEastside())
        assertTrue(requests.none { "/v2/play/" in it.url })
    }

    @Test
    fun `a server that doesn't answer gives no stream and no crash`() = runBlocking {
        setUp { throw java.io.IOException("no route to host") }
        assertNull(resolveEastside())
        assertEquals(MonochromeConnection.Unreachable, MusicMonochrome.checkConnection())
    }

    @Test
    fun `the connection check reads a rate limit as busy`() = runBlocking {
        setUp { request ->
            if ("/catalog/search/tracks?" in request.url) MonochromeResponse(429, ByteArray(0), mapOf("retry-after" to "9")) else null
        }
        assertEquals(MonochromeConnection.Busy, MusicMonochrome.checkConnection())
    }

    @Test
    fun `the connection check reads an answer as reachable`() = runBlocking {
        setUp()
        assertEquals(MonochromeConnection.Reachable, MusicMonochrome.checkConnection())
    }

    // the audio relay some forks run, as it answered on 2026-11-01
    private val relaySearch =
        """{"data":[{"id":"r1","title":"Eastside","artist":"benny blanco&Halsey&Khalid","album":"Eastside","duration":173,"subtitle":""}]}"""

    private fun relay(request: MonochromeRequest): MonochromeResponse? {
        if (!request.url.startsWith("https://audio-relay.example.dev")) return null
        // like the real one, it turns away anyone who doesn't say which api they speak
        if (request.headers["X-Relay-Client"] != "relay/2") return MonochromeResponse(404, """{"error":"not found"}""".toByteArray(), emptyMap())
        return when {
            "/search?" in request.url -> MonochromeResponse(200, relaySearch.toByteArray(), emptyMap())
            "/s/r1?q=flac" in request.url ->
                MonochromeResponse(206, eastsideHead, mapOf("x-relay-stream" to "https://audio-relay.example.dev/s/token"))
            else -> MonochromeResponse(404, ByteArray(0), emptyMap())
        }
    }

    // a monochrome fork: a page that answers every path with itself, and a script naming its relay
    private fun site(request: MonochromeRequest): MonochromeResponse? = when {
        request.url.startsWith("https://audio-relay.example.dev") -> relay(request)
        request.url == "https://fork.example.dev/assets/index-abc.js" ->
            MonochromeResponse(
                200,
                """const a="https://fonts.googleapis.com",b="https://audio-relay.example.dev",c="https://canvas-relay.example.dev";""".toByteArray(),
                emptyMap(),
            )
        request.url.startsWith("https://fork.example.dev") ->
            MonochromeResponse(
                200,
                """<!doctype html><html><head><script type="module" crossorigin src="./assets/index-abc.js"></script></head></html>""".toByteArray(),
                emptyMap(),
            )
        request.url.startsWith("https://canvas-relay.example.dev") -> MonochromeResponse(404, ByteArray(0), emptyMap())
        else -> null
    }

    @Test
    fun `a relay server is found from its own link and plays from the link it hands back`() = runBlocking {
        setUp(::relay)
        assertNull(MusicMonochrome.addServer("audio-relay.example.dev"))
        val stream = resolveEastside()
        assertEquals("https://audio-relay.example.dev/s/token", stream?.url)
        assertEquals("Monochrome", stream?.sourceName)
    }

    @Test
    fun `a custom legacy streamer server still works`() = runBlocking {
        setUp { request ->
            when {
                request.url.startsWith("https://tracks.fork.example.dev/search/tracks?") ->
                    MonochromeResponse(200, resource("search_eastside.json").toByteArray(), emptyMap())
                request.url == "https://tracks.fork.example.dev/track/157948484734181376" ->
                    MonochromeResponse(206, eastsideHead, emptyMap())
                request.url.startsWith("https://tracks.fork.example.dev") ->
                    MonochromeResponse(404, ByteArray(0), emptyMap())
                else -> null
            }
        }
        assertNull(MusicMonochrome.addServer("https://tracks.fork.example.dev"))
        val stream = resolveEastside()
        assertEquals("https://tracks.fork.example.dev/track/157948484734181376", stream?.url)
    }

    @Test
    fun `a site link finds the server its scripts name, and it's remembered`() = runBlocking {
        setUp(::site)
        assertNull(MusicMonochrome.addServer("https://fork.example.dev/search/what%20if%20i%20call"))
        assertEquals(
            listOf(
                MonochromeServer("https://audio-relay.example.dev", "fork.example.dev", builtIn = false),
                MonochromeServer("https://conductor.monochrome.st", "conductor.monochrome.st", builtIn = true),
            ),
            MusicMonochrome.servers,
        )
        assertEquals(MonochromeServerProblem.AlreadyAdded, MusicMonochrome.addServer("fork.example.dev"))
        MusicMonochrome.removeServer("https://audio-relay.example.dev")
        assertEquals(1, MusicMonochrome.servers.size)
    }

    @Test
    fun `a conductor fork site is discovered from its preconnect link`() = runBlocking {
        setUp { request ->
            when {
                request.url.startsWith("https://conductor.fork.example.dev/catalog/search/tracks?") ->
                    MonochromeResponse(200, resource("search_eastside_conductor.json").toByteArray(), emptyMap())
                request.url.startsWith("https://conductor.fork.example.dev/v2/play/") ->
                    playResponse(url = "https://conductor.fork.example.dev/a/FORK_TOKEN", rid = "rid-fork")
                request.url == "https://conductor.fork.example.dev/a/FORK_TOKEN" ->
                    MonochromeResponse(206, eastsideHead, emptyMap())
                request.url.startsWith("https://conductor.fork.example.dev/v2/report/") ->
                    MonochromeResponse(204, ByteArray(0), emptyMap())
                request.url == "https://v2fork.example.dev" ->
                    MonochromeResponse(
                        200,
                        """<!doctype html><html><head><link rel="preconnect" href="https://conductor.fork.example.dev" crossorigin /></head></html>""".toByteArray(),
                        emptyMap(),
                    )
                request.url.startsWith("https://v2fork.example.dev") ->
                    MonochromeResponse(404, ByteArray(0), emptyMap())
                else -> null
            }
        }
        assertNull(MusicMonochrome.addServer("https://v2fork.example.dev"))
        val stream = resolveEastside()
        assertEquals("https://conductor.fork.example.dev/a/FORK_TOKEN", stream?.url)
    }

    @Test
    fun `links that aren't servers are refused`() = runBlocking {
        setUp { request ->
            if (request.url.startsWith("https://plain.example.dev")) MonochromeResponse(200, "<html>hi</html>".toByteArray(), emptyMap()) else null
        }
        assertEquals(MonochromeServerProblem.NotAServer, MusicMonochrome.addServer("plain.example.dev"))
        assertEquals(MonochromeServerProblem.NotALink, MusicMonochrome.addServer("   "))
        assertEquals(MonochromeServerProblem.NotALink, MusicMonochrome.addServer("http://plain.example.dev"))
        assertEquals(1, MusicMonochrome.servers.size)
    }

    @Test
    fun `a FLAC file is recognised from its first bytes only`() {
        assertTrue(MusicMonochrome.isFlac(eastsideHead))
        assertFalse(MusicMonochrome.isFlac("<html".toByteArray()))
        assertFalse(MusicMonochrome.isFlac("fLaC".toByteArray() + ByteArray(4)))
    }

    @Test
    fun `durations in milliseconds and seconds both read right, and artists array works without artistNames`() {
        val tracks = MusicMonochrome.tracksIn(
            """{"tracks":[
                {"id":"x:1","title":"A","artists":[{"artistId":"a1","name":"Daft Punk","displayName":"Daft Punk"}],"duration":173799},
                {"trackId":"2","title":"B","artistNames":["X"],"duration":174},
                {"trackId":"3","title":"C","playable":false}
            ]}""",
        )
        assertEquals(listOf("x:1", "2"), tracks.map { it.id })
        assertEquals(listOf("Daft Punk", "X"), tracks.map { it.artist })
        assertEquals(listOf(173_799L, 174_000L), tracks.map { it.durationMs })
    }
}
