package com.nuvio.app.music

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The locked-down fetcher every module call goes through, driven by a fake transport. */
class MusicModuleSourceFetchTest {

    private class FakeTransport(private val answer: suspend (String) -> MusicRawResponse) : MusicRawTransport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()

        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): MusicRawResponse {
            urls += url
            this.headers += headers
            return answer(url)
        }
    }

    private fun ok(text: String) = MusicRawResponse(200, emptyMap(), text.toByteArray())
    private fun redirect(to: String, code: Int = 302) = MusicRawResponse(code, mapOf("location" to to), ByteArray(0))
    private val hosts = setOf("api.example.com", "cdn.example.org")

    private fun failure(result: MusicFetchResult): MusicFetchResult.Failed {
        assertTrue("expected a failure, got $result", result is MusicFetchResult.Failed)
        return result as MusicFetchResult.Failed
    }

    @Test
    fun anAllowedRequestGoesOutWithOnlyAcceptAndUserAgent() = runTest {
        val transport = FakeTransport { ok("{}") }
        val result = MusicSafeFetcher(transport).get("https://api.example.com/search?q=a", hosts)
        assertTrue(result is MusicFetchResult.Ok)
        assertEquals(1, transport.urls.size)
        // never a cookie, an authorization header, a token or anything of the listener's
        assertEquals(setOf("Accept", "User-Agent"), transport.headers.single().keys)
        assertEquals("application/json", transport.headers.single()["Accept"])
    }

    @Test
    fun aRefusedRequestNeverReachesTheNetwork() = runTest {
        val transport = FakeTransport { ok("{}") }
        val fetcher = MusicSafeFetcher(transport)
        for (url in listOf(
            "http://api.example.com/x", "https://evil.example.net/x", "https://127.0.0.1/x", "https://[::1]/x",
            "https://localhost/x", "https://api.example.com:8443/x", "https://u:p@api.example.com/x", "file:///x", "",
        )) {
            assertEquals(url, MusicSourceFailure.BLOCKED_REQUEST, failure(fetcher.get(url, hosts + "127.0.0.1" + "localhost")).failure)
        }
        assertTrue(transport.urls.isEmpty())
    }

    @Test
    fun aRedirectOnTheSameHostIsFollowed() = runTest {
        val transport = FakeTransport { url ->
            when {
                url.endsWith("/old") -> redirect("/new?x=1")
                else -> ok("""{"fine": true}""")
            }
        }
        val result = MusicSafeFetcher(transport).get("https://api.example.com/old", hosts)
        assertTrue(result is MusicFetchResult.Ok)
        assertEquals("https://api.example.com/new?x=1", (result as MusicFetchResult.Ok).finalUrl)
        assertEquals(2, transport.urls.size)
        // the second request is as plain as the first
        assertTrue(transport.headers.all { it.keys == setOf("Accept", "User-Agent") })
    }

    @Test
    fun aRedirectToAnotherHostIsRefusedEvenWhenThatHostIsDeclared() = runTest {
        for (target in listOf(
            "https://cdn.example.org/a.flac", "https://evil.example.net/a", "https://127.0.0.1/a",
            "https://sub.api.example.com/a", "//cdn.example.org/a",
        )) {
            val transport = FakeTransport { redirect(target) }
            val result = failure(MusicSafeFetcher(transport).get("https://api.example.com/stream/1", hosts))
            assertEquals(target, MusicSourceFailure.REDIRECT_REFUSED, result.failure)
            // only the first request was ever sent
            assertEquals(1, transport.urls.size)
        }
    }

    @Test
    fun aRedirectDowngradingToHttpIsRefused() = runTest {
        val transport = FakeTransport { redirect("http://api.example.com/x") }
        assertEquals(MusicSourceFailure.REDIRECT_REFUSED, failure(MusicSafeFetcher(transport).get("https://api.example.com/x", hosts)).failure)
        assertEquals(1, transport.urls.size)
    }

    @Test
    fun aRedirectWithNoPlaceToGoIsRefused() = runTest {
        val transport = FakeTransport { MusicRawResponse(302, emptyMap(), ByteArray(0)) }
        assertEquals(MusicSourceFailure.REDIRECT_REFUSED, failure(MusicSafeFetcher(transport).get("https://api.example.com/x", hosts)).failure)
    }

    @Test
    fun aRedirectLoopStopsAfterThreeHops() = runTest {
        var count = 0
        val transport = FakeTransport { redirect("/loop${count++}") }
        val result = failure(MusicSafeFetcher(transport).get("https://api.example.com/start", hosts))
        assertEquals(MusicSourceFailure.REDIRECT_REFUSED, result.failure)
        // the first request and three hops, then no more
        assertEquals(4, transport.urls.size)
    }

    @Test
    fun anAnswerOverTheCapIsThrownAway() = runTest {
        val flagged = FakeTransport { MusicRawResponse(200, emptyMap(), ByteArray(0), tooBig = true) }
        assertEquals(MusicSourceFailure.TOO_BIG, failure(MusicSafeFetcher(flagged).get("https://api.example.com/x", hosts)).failure)
        // a transport that ignores the cap does not get past it either
        val big = FakeTransport { MusicRawResponse(200, emptyMap(), ByteArray(2000)) }
        assertEquals(MusicSourceFailure.TOO_BIG, failure(MusicSafeFetcher(big).get("https://api.example.com/x", hosts, maxBytes = 1000)).failure)
        val fits = FakeTransport { MusicRawResponse(200, emptyMap(), ByteArray(1000)) }
        assertTrue(MusicSafeFetcher(fits).get("https://api.example.com/x", hosts, maxBytes = 1000) is MusicFetchResult.Ok)
    }

    @Test
    fun statusCodesBecomeTheRightFailures() = runTest {
        suspend fun fetch(code: Int, headers: Map<String, String> = emptyMap()) =
            failure(MusicSafeFetcher(FakeTransport { MusicRawResponse(code, headers, ByteArray(0)) }, clock = { 1_000_000L }).get("https://api.example.com/x", hosts))

        val missing = fetch(404)
        assertEquals(MusicSourceFailure.HTTP_ERROR, missing.failure)
        assertTrue(missing.isMissing)
        assertTrue(fetch(410).isMissing)
        val broken = fetch(503)
        assertEquals(MusicSourceFailure.HTTP_ERROR, broken.failure)
        assertEquals("HTTP 503", broken.detail)
        assertTrue(!broken.isMissing)
        val limited = fetch(429, mapOf("retry-after" to "30"))
        assertEquals(MusicSourceFailure.RATE_LIMITED, limited.failure)
        assertEquals(30_000L, limited.retryAfterMs)
        assertNull(fetch(429).retryAfterMs)
    }

    @Test
    fun networkErrorsAndPrivateAddressesBecomeFailures() = runTest {
        val down = FakeTransport { throw IOException("connection reset") }
        assertEquals(MusicSourceFailure.UNREACHABLE, failure(MusicSafeFetcher(down).get("https://api.example.com/x", hosts)).failure)
        val rebound = FakeTransport { throw MusicBlockedAddressException("blocked address") }
        assertEquals(MusicSourceFailure.BLOCKED_REQUEST, failure(MusicSafeFetcher(rebound).get("https://api.example.com/x", hosts)).failure)
    }

    @Test
    fun retryAfterReadsSecondsAndDates() {
        assertEquals(5_000L, MusicSafeFetcher.parseRetryAfterMs("5", 0L))
        assertEquals(0L, MusicSafeFetcher.parseRetryAfterMs("0", 0L))
        assertNull(MusicSafeFetcher.parseRetryAfterMs("-3", 0L))
        assertNull(MusicSafeFetcher.parseRetryAfterMs("soon", 0L))
        assertNull(MusicSafeFetcher.parseRetryAfterMs(null, 0L))
        // 1 Jan 2030 00:01:00 GMT is a minute after the moment given
        val date = java.time.ZonedDateTime.parse("2030-01-01T00:00:00Z").toInstant().toEpochMilli()
        assertEquals(60_000L, MusicSafeFetcher.parseRetryAfterMs("Tue, 01 Jan 2030 00:01:00 GMT", date))
        assertNull(MusicSafeFetcher.parseRetryAfterMs("Tue, 01 Jan 2030 00:01:00 GMT", date + 120_000L))
    }
}
