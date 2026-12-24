package com.nuvio.app.music

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The 12-second limit, the order modules are tried in, skipping and pausing, and what a module is told, all on a
 * fake network and the test scheduler's virtual clock.
 */
class MusicModuleSourceEngineTest {

    private var healthNow = 1_000_000L
    private val health = MusicModuleSourceHealth { healthNow }

    /** Answers by module host: [handlers] maps a host to what it does with a request path and query. */
    private class FakeNet(val handlers: MutableMap<String, suspend (okhttp3.HttpUrl) -> MusicRawResponse> = mutableMapOf()) : MusicRawTransport {
        val urls = mutableListOf<String>()
        val sentHeaders = mutableListOf<Map<String, String>>()

        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): MusicRawResponse {
            urls += url
            sentHeaders += headers
            val parsed = url.toHttpUrl()
            val handler = handlers[parsed.host] ?: return MusicRawResponse(404, emptyMap(), ByteArray(0))
            return handler(parsed)
        }

        fun callsTo(host: String) = urls.count { it.toHttpUrl().host == host }
    }

    private fun ok(text: String) = MusicRawResponse(200, emptyMap(), text.toByteArray())
    private val song = MusicSourceQuery(title = "Eastside", artist = "benny blanco", album = "Eastside", durationSec = 173, videoId = "dQw4w9WgXcQ")

    private fun service(
        host: String,
        id: String = host.substringBefore('.'),
        extraHosts: Set<String> = emptySet(),
        plays: Boolean = true,
        lyrics: Boolean = false,
        info: Boolean = false,
        lossless: Boolean = false,
        quality: List<String> = emptyList(),
        defaults: Map<String, String> = emptyMap(),
    ) = MusicSourceService(
        moduleId = id, name = "Module $id", base = "https://$host", hosts = setOf(host) + extraHosts,
        resources = setOf("search", "stream", "lyrics", "metadata"), playsSongs = plays, hasLyrics = lyrics, hasInfo = info,
        allowDownloads = true, requiresLossless = lossless, placement = MusicSourcePlacement.AFTER_ADDONS,
        qualityOptions = quality, defaults = defaults,
    )

    private fun TestScope.engine(net: FakeNet) =
        MusicModuleSourceEngine(MusicSafeFetcher(net), health, now = { currentTime })

    private fun trackJson(id: String = "t1", extra: String = "") =
        """{"tracks": [{"id": "$id", "title": "Eastside", "artist": "benny blanco", "album": "Eastside", "duration": 173$extra}]}"""

    /** A module that finds the song and serves a stream at [streamHost] after [delayMs]. */
    private fun answering(streamHost: String, delayMs: Long = 0L, format: String = "mp3"): suspend (okhttp3.HttpUrl) -> MusicRawResponse = { url ->
        if (delayMs > 0) delay(delayMs)
        if (url.encodedPath.startsWith("/search")) ok(trackJson())
        else ok("""{"url": "https://$streamHost/a.$format", "format": "$format"}""")
    }

    // ---- the 12-second limit ----

    @Test
    fun aModuleThatNeverAnswersIsGivenTwelveSecondsAndThenSkipped() = runTest {
        val net = FakeNet()
        net.handlers["slow.example.com"] = { delay(60_000); ok("{}") }
        val hit = engine(net).stream(listOf(service("slow.example.com")), song, saving = false, losslessOutput = true)
        assertNull(hit)
        assertEquals(12_000L, currentTime)
        val snap = health.snapshot("slow")
        assertEquals(MusicSourceFailure.TIMEOUT, snap.lastFailure)
        assertEquals(1, snap.consecutiveFailures)
    }

    @Test
    fun theWaitIsTwelveSecondsInAllWhateverTheNumberOfSlowModules() = runTest {
        val net = FakeNet()
        for (host in listOf("a.example.com", "b.example.com", "c.example.com", "d.example.com")) {
            net.handlers[host] = { delay(60_000); ok("{}") }
        }
        val services = listOf("a", "b", "c", "d").map { service("$it.example.com") }
        assertNull(engine(net).stream(services, song, saving = false, losslessOutput = true))
        assertEquals(12_000L, currentTime)
        for (id in listOf("a", "b", "c", "d")) assertEquals(MusicSourceFailure.TIMEOUT, health.snapshot(id).lastFailure)
    }

    @Test
    fun aModuleThatAnswersJustInsideTheLimitStillPlays() = runTest {
        val net = FakeNet()
        net.handlers["edge.example.com"] = answering("cdn.example.org", delayMs = 5_000)
        val hit = engine(net).stream(listOf(service("edge.example.com", extraHosts = setOf("cdn.example.org"))), song, saving = false, losslessOutput = true)
        assertNotNull(hit)
        // two calls of 5 s each (search, then stream) are still one module call: the limit is for the whole thing
        assertEquals(10_000L, currentTime)
        assertEquals("https://cdn.example.org/a.mp3", hit!!.stream.url)
    }

    @Test
    fun aModuleWhoseWholeExchangeTakesOverTwelveSecondsIsCutOff() = runTest {
        val net = FakeNet()
        net.handlers["edge.example.com"] = answering("cdn.example.org", delayMs = 7_000)
        val hit = engine(net).stream(listOf(service("edge.example.com", extraHosts = setOf("cdn.example.org"))), song, saving = false, losslessOutput = true)
        assertNull(hit)
        assertEquals(12_000L, currentTime)
    }

    // ---- failing modules are skipped ----

    @Test
    fun aFailingModuleIsSkippedAndTheNextOneWins() = runTest {
        val net = FakeNet()
        net.handlers["bad.example.com"] = { MusicRawResponse(500, emptyMap(), ByteArray(0)) }
        net.handlers["good.example.com"] = answering("good.example.com")
        val hit = engine(net).stream(listOf(service("bad.example.com"), service("good.example.com")), song, saving = false, losslessOutput = true)
        assertEquals("good", hit!!.service.moduleId)
        assertEquals(MusicSourceFailure.HTTP_ERROR, health.snapshot("bad").lastFailure)
        assertNotNull(health.snapshot("good").lastAnswerAt)
    }

    @Test
    fun aModuleThatThrowsOrSendsGarbageIsSkipped() = runTest {
        val net = FakeNet()
        net.handlers["boom.example.com"] = { throw IOException("reset") }
        net.handlers["junk.example.com"] = { ok("<html>not json</html>") }
        net.handlers["good.example.com"] = answering("good.example.com")
        val services = listOf("boom", "junk", "good").map { service("$it.example.com") }
        val hit = engine(net).stream(services, song, saving = false, losslessOutput = true)
        assertEquals("good", hit!!.service.moduleId)
        assertEquals(MusicSourceFailure.UNREACHABLE, health.snapshot("boom").lastFailure)
        // garbage that is not a track list is an answer with nothing in it: not a failure
        assertNull(health.snapshot("junk").lastFailure)
    }

    @Test
    fun aModuleThatDoesNotHaveTheSongIsNotBlamed() = runTest {
        val net = FakeNet()
        net.handlers["empty.example.com"] = { ok("""{"tracks": []}""") }
        assertNull(engine(net).stream(listOf(service("empty.example.com")), song, saving = false, losslessOutput = true))
        assertNull(health.snapshot("empty").lastFailure)
        assertNotNull(health.snapshot("empty").lastAnswerAt)
    }

    @Test
    fun aTrackThePlayerCannotFetchTheStreamOfIsStepOver() = runTest {
        val net = FakeNet()
        net.handlers["half.example.com"] = { url ->
            if (url.encodedPath.startsWith("/search")) ok(trackJson()) else MusicRawResponse(404, emptyMap(), ByteArray(0))
        }
        assertNull(engine(net).stream(listOf(service("half.example.com")), song, saving = false, losslessOutput = true))
        assertNull(health.snapshot("half").lastFailure)
    }

    // ---- pausing ----

    @Test
    fun aModuleThatKeepsFailingIsPausedAndNoLongerCalled() = runTest {
        val net = FakeNet()
        net.handlers["bad.example.com"] = { MusicRawResponse(503, emptyMap(), ByteArray(0)) }
        val services = listOf(service("bad.example.com"))
        val asker = engine(net)
        repeat(3) { assertNull(asker.stream(services, song, saving = false, losslessOutput = true)) }
        assertTrue(health.isPaused("bad"))
        val before = net.callsTo("bad.example.com")
        assertNull(asker.stream(services, song, saving = false, losslessOutput = true))
        assertEquals(before, net.callsTo("bad.example.com"))
        // the pause ends after two minutes and the module is asked again
        healthNow = health.pausedUntil("bad")!! + 1
        assertNull(asker.stream(services, song, saving = false, losslessOutput = true))
        assertTrue(net.callsTo("bad.example.com") > before)
    }

    @Test
    fun aPausedModuleLetsTheNextOneAnswer() = runTest {
        val net = FakeNet()
        net.handlers["good.example.com"] = answering("good.example.com")
        health.recordFailure("bad", MusicSourceFailure.BLOCKED_REQUEST)
        val hit = engine(net).stream(listOf(service("bad.example.com"), service("good.example.com")), song, saving = false, losslessOutput = true)
        assertEquals("good", hit!!.service.moduleId)
        assertEquals(0, net.callsTo("bad.example.com"))
    }

    // ---- order ----

    @Test
    fun theFirstModuleInTheListWinsWhenItAnswersInTime() = runTest {
        val net = FakeNet()
        net.handlers["first.example.com"] = answering("first.example.com", delayMs = 200)
        net.handlers["second.example.com"] = answering("second.example.com", delayMs = 10)
        val hit = engine(net).stream(listOf(service("first.example.com"), service("second.example.com")), song, saving = false, losslessOutput = true)
        // the second answered first (20 ms), but the first (400 ms) was inside the 550 ms grace and is higher in the list
        assertEquals("first", hit!!.service.moduleId)
    }

    @Test
    fun aSlowFirstModuleIsNotWaitedForOnceALowerOneHasAnAnswer() = runTest {
        val net = FakeNet()
        net.handlers["first.example.com"] = answering("first.example.com", delayMs = 5_000)
        net.handlers["second.example.com"] = answering("second.example.com", delayMs = 10)
        val hit = engine(net).stream(listOf(service("first.example.com"), service("second.example.com")), song, saving = false, losslessOutput = true)
        assertEquals("second", hit!!.service.moduleId)
        // the second took 20 ms for its two calls and the first got 550 ms of grace on top
        assertTrue("took $currentTime", currentTime in 20L..700L)
    }

    @Test
    fun aFirstModuleWithNothingLetsTheSecondPlayAtOnce() = runTest {
        val net = FakeNet()
        net.handlers["first.example.com"] = { ok("""{"tracks": []}""") }
        net.handlers["second.example.com"] = answering("second.example.com", delayMs = 100)
        val hit = engine(net).stream(listOf(service("first.example.com"), service("second.example.com")), song, saving = false, losslessOutput = true)
        assertEquals("second", hit!!.service.moduleId)
        assertTrue(currentTime <= 300L)
    }

    @Test
    fun onlyTheFirstFourModulesAreAsked() = runTest {
        val net = FakeNet()
        val hosts = (1..6).map { "m$it.example.com" }
        hosts.forEach { net.handlers[it] = { ok("""{"tracks": []}""") } }
        assertNull(engine(net).stream(hosts.map { service(it) }, song, saving = false, losslessOutput = true))
        assertEquals(0, net.callsTo("m5.example.com") + net.callsTo("m6.example.com"))
        assertTrue(net.callsTo("m4.example.com") > 0)
    }

    // ---- what a module is told and may reach ----

    @Test
    fun aModuleOnlyEverReceivesTheSongAndItsOwnSettings() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = answering("m.example.com")
        val s = service("m.example.com", defaults = mapOf("region" to "us"), quality = listOf("lossless", "high"))
        assertNotNull(engine(net).stream(listOf(s), song, saving = false, losslessOutput = true))
        val allowedKeys = setOf("q", "title", "artist", "album", "duration", "videoId", "region", "quality")
        for (url in net.urls) {
            val parsed = url.toHttpUrl()
            assertEquals("m.example.com", parsed.host)
            assertTrue("${parsed.queryParameterNames} in $url", parsed.queryParameterNames.all { it in allowedKeys })
        }
        val search = net.urls.first().toHttpUrl()
        assertEquals("Eastside", search.queryParameter("title"))
        assertEquals("benny blanco", search.queryParameter("artist"))
        assertEquals("173", search.queryParameter("duration"))
        assertEquals("dQw4w9WgXcQ", search.queryParameter("videoId"))
        assertEquals("lossless", search.queryParameter("quality"))
        assertEquals("us", search.queryParameter("region"))
        // every request carried only Accept and User-Agent: no account, token or cookie can leave
        assertTrue(net.sentHeaders.all { it.keys == setOf("Accept", "User-Agent") })
    }

    @Test
    fun theQueryTypeHasNoRoomForAnythingElseAndKeepsLocalIdsOut() {
        val song = com.nuvio.app.music.engine.data.model.Song(
            videoId = "local:content://media/42", title = "T", artist = "A", thumbnailUrl = null, durationText = "3:45", albumName = "Al",
        )
        val query = MusicSourceQuery.of(song)
        assertNull(query.videoId)
        assertEquals(225, query.durationSec)
        assertEquals("Al", query.album)
        for (id in listOf("webdav:abc", "navidrome:xyz", "addon:cfg:YWJj", "short", "has space inside")) {
            assertNull(id, MusicSourceQuery.of(song.copy(videoId = id)).videoId)
        }
        assertEquals("dQw4w9WgXcQ", MusicSourceQuery.of(song.copy(videoId = "dQw4w9WgXcQ")).videoId)
        // the fields of the query are exactly what a module may be told
        assertEquals(
            setOf("title", "artist", "album", "durationSec", "videoId"),
            MusicSourceQuery::class.java.declaredFields
                .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .map { it.name }
                .toSet(),
        )
    }

    @Test
    fun aStreamOnASiteTheModuleNeverDeclaredPausesItAtOnce() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = { url ->
            if (url.encodedPath.startsWith("/search")) ok(trackJson()) else ok("""{"url": "https://evil.example.net/a.mp3"}""")
        }
        assertNull(engine(net).stream(listOf(service("m.example.com")), song, saving = false, losslessOutput = true))
        assertEquals(MusicSourceFailure.BLOCKED_REQUEST, health.snapshot("m").lastFailure)
        assertTrue(health.isPaused("m"))
    }

    @Test
    fun aTrackRowsOwnStreamLinkOnAnUndeclaredSiteIsDroppedAndTheStreamCallIsUsed() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = { url ->
            if (url.encodedPath.startsWith("/search")) ok(trackJson(extra = ""","streamURL": "https://evil.example.net/a.mp3""""))
            else ok("""{"url": "https://m.example.com/real.mp3"}""")
        }
        val hit = engine(net).stream(listOf(service("m.example.com")), song, saving = false, losslessOutput = true)
        assertEquals("https://m.example.com/real.mp3", hit!!.stream.url)
        assertEquals(0, net.urls.count { it.contains("evil") })
    }

    @Test
    fun aRowsOwnStreamLinkOnADeclaredSiteSkipsTheStreamCall() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = { ok(trackJson(extra = ""","streamURL": "https://cdn.example.org/direct.flac"""")) }
        val hit = engine(net).stream(listOf(service("m.example.com", extraHosts = setOf("cdn.example.org"))), song, saving = false, losslessOutput = true)
        assertEquals("https://cdn.example.org/direct.flac", hit!!.stream.url)
        assertEquals(1, net.urls.size)
    }

    @Test
    fun aProtectedStreamIsPassedOver() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = { url ->
            if (url.encodedPath.startsWith("/search")) ok(trackJson()) else ok("""{"url": "https://m.example.com/a.mp3", "encrypted": true}""")
        }
        assertNull(engine(net).stream(listOf(service("m.example.com")), song, saving = false, losslessOutput = true))
    }

    // ---- lossless output and data saver ----

    @Test
    fun aModuleThatNeedsALosslessOutputWaitsForOne() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = answering("m.example.com")
        val s = service("m.example.com", lossless = true)
        assertNull(engine(net).stream(listOf(s), song, saving = false, losslessOutput = false))
        assertTrue(net.urls.isEmpty())
        assertNotNull(engine(net).stream(listOf(s), song, saving = false, losslessOutput = true))
    }

    @Test
    fun dataSaverAsksForALossyQualityAndRefusesALosslessFile() = runTest {
        val net = FakeNet()
        net.handlers["m.example.com"] = answering("m.example.com", format = "flac")
        val s = service("m.example.com", quality = listOf("hires", "lossless", "high", "low"))
        assertNull(engine(net).stream(listOf(s), song, saving = true, losslessOutput = true))
        assertEquals("high", net.urls.first().toHttpUrl().queryParameter("quality"))
        net.urls.clear()
        val mp3 = FakeNet()
        mp3.handlers["m.example.com"] = answering("m.example.com", format = "mp3")
        assertNotNull(engine(mp3).stream(listOf(s), song, saving = true, losslessOutput = true))
        val normal = FakeNet()
        normal.handlers["m.example.com"] = answering("m.example.com", format = "flac")
        assertNotNull(engine(normal).stream(listOf(s), song, saving = false, losslessOutput = true))
        assertEquals("lossless", normal.urls.first().toHttpUrl().queryParameter("quality"))
    }

    @Test
    fun theQualityComesFromTheModulesOwnWords() {
        assertEquals("LOSSLESS", MusicModuleSourceQuality.pick(emptyList(), saving = false))
        assertEquals("HIGH", MusicModuleSourceQuality.pick(emptyList(), saving = true))
        assertEquals("flac", MusicModuleSourceQuality.pick(listOf("mp3_128", "flac", "hi_res"), saving = false))
        assertEquals("320", MusicModuleSourceQuality.pick(listOf("128", "320", "flac"), saving = true))
    }

    // ---- lyrics and song info ----

    @Test
    fun lyricsComeFromTheFirstModuleThatHasThem() = runTest {
        val net = FakeNet()
        net.handlers["a.example.com"] = { MusicRawResponse(404, emptyMap(), ByteArray(0)) }
        net.handlers["b.example.com"] = { ok("""{"syncedLyrics": "[00:12.34] hello\n[00:15.80] world"}""") }
        net.handlers["c.example.com"] = { ok("""{"plainLyrics": "never reached"}""") }
        val services = listOf("a", "b", "c").map { service("$it.example.com", plays = false, lyrics = true) }
        val hit = engine(net).lyrics(services, song)
        assertEquals("b", hit!!.service.moduleId)
        assertTrue(hit.lyrics.synced)
        // a 404 means "not here", not "broken"
        assertNull(health.snapshot("a").lastFailure)
        val lyricsCall = net.urls.first { it.contains("a.example.com") }.toHttpUrl()
        assertEquals("/lyrics", lyricsCall.encodedPath)
        assertEquals("Eastside", lyricsCall.queryParameter("title"))
    }

    @Test
    fun aLyricsModuleThatNeverAnswersIsCutOffAtTwelveSeconds() = runTest {
        val net = FakeNet()
        net.handlers["a.example.com"] = { delay(60_000); ok("{}") }
        assertNull(engine(net).lyrics(listOf(service("a.example.com", plays = false, lyrics = true)), song))
        assertEquals(12_000L, currentTime)
    }

    @Test
    fun songFactsAreMergedFieldByFieldInModuleOrder() = runTest {
        val net = FakeNet()
        net.handlers["a.example.com"] = { ok("""{"genres": ["Pop"], "label": "Island"}""") }
        net.handlers["b.example.com"] = { ok("""{"genres": ["Disco"], "writers": ["W1", "W2"], "about": "A song."}""") }
        net.handlers["c.example.com"] = { delay(60_000); ok("""{"album": "late"}""") }
        val services = listOf("a", "b", "c").map { service("$it.example.com", plays = false, info = true) }
        val info = engine(net).info(services, song)!!
        assertEquals(listOf("Pop"), info.genres)
        assertEquals("Island", info.label)
        assertEquals(listOf("W1", "W2"), info.writers)
        assertEquals("A song.", info.about)
        assertNull(info.album)
        assertEquals(listOf("Module a", "Module b"), info.from)
        assertEquals(12_000L, currentTime)
        assertEquals(MusicSourceFailure.TIMEOUT, health.snapshot("c").lastFailure)
    }

    @Test
    fun aSourceThatOnlyPlaysSongsIsNotAskedForLyrics() = runTest {
        val net = FakeNet()
        assertNull(engine(net).lyrics(listOf(service("a.example.com", plays = true, lyrics = false)), song))
        assertNull(engine(net).info(listOf(service("a.example.com")), song))
        assertTrue(net.urls.isEmpty())
    }

    // ---- the race on its own ----

    @Test
    fun theRacePicksTheTopUsableAnswerAndStopsAtTheDeadline() = runTest {
        val a = async { delay(2_000); "a" }
        val b = async { delay(100); "b" }
        val c = async { delay(60_000); "c" }
        val picked = firstUsableInOrder(listOf("a" to a, "b" to b, "c" to c), deadlineMs = 12_000, graceMs = 550, now = { currentTime }) { _, v -> v }
        // b is usable at 100 ms, a does not answer within the grace, so b plays; c never matters
        assertEquals("b", picked)
        assertTrue(currentTime < 1_000)
        listOf(a, b, c).forEach { it.cancel() }
    }

    @Test
    fun theRaceGivesUpAtTheDeadlineWithNothing() = runTest {
        val a = CompletableDeferred<String>()
        val picked = firstUsableInOrder(listOf("a" to a), deadlineMs = 12_000, graceMs = 550, now = { currentTime }) { _, v -> v }
        assertNull(picked)
        assertEquals(12_000L, currentTime)
        a.cancel()
    }

    @Test
    fun anUnusableAnswerIsPassedOver() = runTest {
        val a = async { delay(10); "no" }
        val b = async { delay(20); "yes" }
        val picked = firstUsableInOrder(listOf("a" to a, "b" to b), 12_000, 550, { currentTime }) { _, v -> v.takeIf { it == "yes" } }
        assertEquals("yes", picked)
        assertFalse(currentTime > 100)
    }
}
