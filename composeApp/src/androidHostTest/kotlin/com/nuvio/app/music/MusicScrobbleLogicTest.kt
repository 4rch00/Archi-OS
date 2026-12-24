package com.nuvio.app.music

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** The shared Last.fm / Libre.fm rules: when a listen counts, signing, queueing, retrying. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicScrobbleLogicTest {
    @Test
    fun tracksUnderThirtySecondsNeverCount() {
        assertNull(ScrobbleRules.thresholdMs(29_999L))
        assertNull(ScrobbleRules.thresholdMs(0L))
    }

    @Test
    fun aTrackCountsAtHalfItsLengthOrFourMinutes() {
        assertEquals(15_000L, ScrobbleRules.thresholdMs(30_000L))
        assertEquals(90_000L, ScrobbleRules.thresholdMs(180_000L))
        assertEquals(240_000L, ScrobbleRules.thresholdMs(480_000L))
        assertEquals(240_000L, ScrobbleRules.thresholdMs(3_600_000L))
    }

    @Test
    fun retryWaitsDoubleFromThirtySecondsAndStopAtThirtyMinutes() {
        assertEquals(30_000L, ScrobbleRules.retryDelayMs(0))
        assertEquals(60_000L, ScrobbleRules.retryDelayMs(1))
        assertEquals(120_000L, ScrobbleRules.retryDelayMs(2))
        assertEquals(1_800_000L, ScrobbleRules.retryDelayMs(6))
        assertEquals(1_800_000L, ScrobbleRules.retryDelayMs(500))
        assertEquals(30_000L, ScrobbleRules.retryDelayMs(-3))
    }

    @Test
    fun trackerAnnouncesOnceThenCountsOnceAtTheThreshold() {
        val tracker = ListenTracker()
        assertEquals(listOf(ListenSignal.NOW_PLAYING), tracker.update("a", true, 1_000L, 200_000L))
        assertEquals(emptyList<ListenSignal>(), tracker.update("a", true, 50_000L, 200_000L))
        assertEquals(listOf(ListenSignal.SCROBBLE), tracker.update("a", true, 100_000L, 200_000L))
        assertEquals(emptyList<ListenSignal>(), tracker.update("a", true, 150_000L, 200_000L))
    }

    @Test
    fun trackerCountsNothingWhilePausedOrForShortTracks() {
        val tracker = ListenTracker()
        assertEquals(emptyList<ListenSignal>(), tracker.update("a", false, 150_000L, 200_000L))
        val short = ListenTracker()
        assertEquals(listOf(ListenSignal.NOW_PLAYING), short.update("s", true, 20_000L, 25_000L))
        assertEquals(emptyList<ListenSignal>(), short.update("s", true, 24_000L, 25_000L))
    }

    @Test
    fun seekingBackToTheStartIsAFreshListen() {
        val tracker = ListenTracker()
        tracker.update("a", true, 0L, 200_000L)
        assertEquals(listOf(ListenSignal.SCROBBLE), tracker.update("a", true, 100_000L, 200_000L))
        assertEquals(listOf(ListenSignal.NOW_PLAYING), tracker.update("a", true, 1_000L, 200_000L))
        assertEquals(listOf(ListenSignal.SCROBBLE), tracker.update("a", true, 100_000L, 200_000L))
    }

    @Test
    fun aNewSongStartsFresh() {
        val tracker = ListenTracker()
        tracker.update("a", true, 0L, 200_000L)
        tracker.update("a", true, 100_000L, 200_000L)
        assertEquals(listOf(ListenSignal.NOW_PLAYING), tracker.update("b", true, 1_000L, 200_000L))
    }

    @Test
    fun resetMakesTheCurrentSongAnnounceAgain() {
        val tracker = ListenTracker()
        tracker.update("a", true, 0L, 200_000L)
        tracker.reset()
        assertEquals(listOf(ListenSignal.NOW_PLAYING), tracker.update("a", true, 10_000L, 200_000L))
    }

    @Test
    fun signatureMatchesTheDocumentedRecipe() {
        val params = mapOf(
            "method" to "track.scrobble",
            "api_key" to "KEY",
            "sk" to "SK",
            "artist" to "Daft Punk",
            "track" to "One More Time",
            "timestamp" to "1700000000"
        )
        assertEquals("e3efe516840f47fd6dceafa388d2ebc4", audioscrobblerSignature(params, "SECRET"))
        assertEquals(audioscrobblerSignature(params, "SECRET"), MusicScrobbler.signature(params, "SECRET"))
    }

    @Test
    fun libreFmTokenIsMd5OfNameAndMd5OfPassword() {
        assertEquals("15cc5d7346e11cf15b78e4d71df66a8e", libreFmAuthToken("alice", "secret"))
    }

    @Test
    fun libreFmSessionIsReadFromTheAnswer() {
        val body = """{"session":{"name":"Alice","key":"abc123","subscriber":0}}"""
        assertEquals("Alice" to "abc123", parseLibreFmSession(body, "typed"))
        val unnamed = """{"session":{"key":"abc123"}}"""
        assertEquals("typed" to "abc123", parseLibreFmSession(unnamed, "typed"))
    }

    @Test
    fun scrobbleRequestCarriesTheListen() {
        val entry = QueuedScrobble(
            artist = "Daft Punk",
            title = "One More Time",
            album = "Discovery",
            trackNumber = 1,
            durationSec = 320L,
            timestampSec = 1_700_000_000L
        )
        val params = scrobbleParams("KEY", "SK", entry)
        assertEquals("track.scrobble", params["method"])
        assertEquals("1700000000", params["timestamp"])
        assertEquals("320", params["duration"])
        assertEquals("Discovery", params["album"])
        assertEquals("1", params["trackNumber"])
        assertEquals("SK", params["sk"])
    }

    @Test
    fun optionalFieldsAreLeftOutWhenMissing() {
        val entry = QueuedScrobble(artist = "A", title = "T", timestampSec = 5L)
        val params = scrobbleParams("KEY", "SK", entry)
        assertFalse(params.containsKey("album"))
        assertFalse(params.containsKey("trackNumber"))
        assertFalse(params.containsKey("duration"))
        val now = nowPlayingParams("KEY", "SK", entry)
        assertEquals("track.updateNowPlaying", now["method"])
        assertFalse(now.containsKey("timestamp"))
    }

    @Test
    fun loveAndUnloveUseTheirOwnMethods() {
        assertEquals("track.love", loveParams("K", "S", "A", "T", loved = true)["method"])
        assertEquals("track.unlove", loveParams("K", "S", "A", "T", loved = false)["method"])
    }

    @Test
    fun queueSurvivesASaveAndLoad() {
        val items = listOf(
            QueuedScrobble("A", "T", "Alb", 3, 200L, 1_700_000_000L),
            QueuedScrobble("B", "U", null, null, 0L, 1_700_000_100L)
        )
        assertEquals(items, ScrobbleQueueCodec.decode(ScrobbleQueueCodec.encode(items)))
    }

    @Test
    fun aDamagedQueueReadsAsEmptyAndBadRowsAreSkipped() {
        assertEquals(emptyList<QueuedScrobble>(), ScrobbleQueueCodec.decode(null))
        assertEquals(emptyList<QueuedScrobble>(), ScrobbleQueueCodec.decode("not json"))
        val mixed = """[{"a":"A","t":"T","ts":10},{"a":"","t":"T","ts":10},{"a":"A","t":"T"}]"""
        assertEquals(1, ScrobbleQueueCodec.decode(mixed).size)
    }

    @Test
    fun errorBodiesBecomeApiExceptionsWithTheServiceMessage() {
        try {
            parseScrobbleResponse(403, """{"error":4,"message":"Invalid authentication token supplied"}""", "Libre.fm")
            fail("expected an exception")
        } catch (e: ScrobbleApiException) {
            assertEquals(4, e.code)
            assertEquals("Invalid authentication token supplied", e.message)
        }
        try {
            parseScrobbleResponse(200, """{"error":11}""", "Libre.fm")
            fail("expected an exception")
        } catch (e: ScrobbleApiException) {
            assertEquals("Libre.fm rejected the request.", e.message)
        }
    }

    @Test
    fun httpFailuresWithoutABodyAreReported() {
        try {
            parseScrobbleResponse(502, "<html>bad gateway</html>", "Libre.fm")
            fail("expected an exception")
        } catch (e: ScrobbleHttpException) {
            assertEquals(502, e.status)
        }
        assertEquals("""{"scrobbles":{}}""", parseScrobbleResponse(200, """{"scrobbles":{}}""", "Libre.fm"))
    }

    @Test
    fun failuresAreSortedIntoRetryDropAndSignInAgain() {
        assertEquals(ScrobbleFailure.RETRY, classifyScrobbleFailure(IOException("offline")))
        assertEquals(ScrobbleFailure.RETRY, classifyScrobbleFailure(ScrobbleApiException(16, "down")))
        assertEquals(ScrobbleFailure.RETRY, classifyScrobbleFailure(ScrobbleApiException(29, "rate")))
        assertEquals(ScrobbleFailure.RETRY, classifyScrobbleFailure(ScrobbleHttpException(503, "x")))
        assertEquals(ScrobbleFailure.RETRY, classifyScrobbleFailure(ScrobbleHttpException(429, "x")))
        assertEquals(ScrobbleFailure.DROP, classifyScrobbleFailure(ScrobbleHttpException(400, "x")))
        assertEquals(ScrobbleFailure.DROP, classifyScrobbleFailure(ScrobbleApiException(6, "bad params")))
        assertEquals(ScrobbleFailure.SESSION_EXPIRED, classifyScrobbleFailure(ScrobbleApiException(9, "session")))
        assertEquals(ScrobbleFailure.DROP, classifyScrobbleFailure(IllegalStateException("bug")))
        assertTrue(classifyScrobbleFailure(ScrobbleApiException(4, "auth")) == ScrobbleFailure.SESSION_EXPIRED)
    }
}
