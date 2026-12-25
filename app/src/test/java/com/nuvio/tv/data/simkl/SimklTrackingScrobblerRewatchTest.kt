package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklTrackingScrobblerRewatchTest {
    private val json = Json

    @Test
    fun `automatic scrobbles never ask Simkl for a rewatch and commit ordinary progress`() = runBlocking {
        val engine = RecordingEngine(
            response(201, """{"action":"start","progress":0}"""),
            response(201, """{"action":"pause","progress":45}"""),
            response(201, """{"action":"pause","progress":30}"""),
            response(201, """{"action":"scrobble","progress":100}"""),
            response(
                201,
                """{"id":9,"action":"scrobble","progress":100,"show":{"title":"The Walking Dead","year":2010,"ids":{"simkl":2090}},"episode":{"season":1,"number":2}}"""
            ),
            response(409, """{"watched_at":"2026-05-14T23:46:29Z","expires_at":"2026-05-14T00:46:29Z"}""")
        )
        val harness = ProviderHarness(engine)

        harness.scrobbler.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie(), 0.0))
        harness.scrobbler.scrobble(TrackingScrobbleAction.PAUSE, TrackingScrobbleEvent(movie(), 45.0))
        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 30.0))
        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))
        harness.scrobbler.scrobble(
            TrackingScrobbleAction.STOP,
            TrackingScrobbleEvent(showEpisode(), 100.0)
        )
        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))

        assertEquals(6, engine.urls.size)
        assertTrue(engine.urls.all { url -> !url.contains("allow_rewatch") })
        assertTrue(engine.urls.all { url -> !url.contains("token") })
        assertEquals(
            listOf(
                "/scrobble/start",
                "/scrobble/pause",
                "/scrobble/stop",
                "/scrobble/stop",
                "/scrobble/stop",
                "/scrobble/stop"
            ),
            engine.paths
        )
        // First watch, early exit, natural completion and the duplicate stop acknowledgement all
        // commit ordinary progress; no rewatch fields are invented when Simkl did not send them.
        assertEquals(5, harness.committed.size)
        assertEquals(SimklScrobbleOutcome.PAUSE, harness.committed[0].outcome)
        assertEquals(SimklScrobbleOutcome.PAUSE, harness.committed[1].outcome)
        assertEquals(30.0, harness.committed[1].progress, 0.0)
        assertEquals(SimklScrobbleOutcome.SCROBBLE, harness.committed[2].outcome)
        assertEquals(SimklScrobbleOutcome.SCROBBLE, harness.committed[3].outcome)
        assertEquals(1, harness.committed[3].episode?.season)
        assertEquals(2, harness.committed[3].episode?.number)
        assertEquals("2026-05-14T23:46:29Z", harness.committed[4].watchedAt)
        assertTrue(harness.committed.all { result ->
            result.rewatchId == null && result.rewatchStatus == null && !result.watchNotRecorded
        })

        val episodeBody = engine.bodies[4].asObject()
        assertEquals(100.0, episodeBody.getValue("progress").jsonPrimitive.content.toDouble(), 0.0)
        assertEquals(
            2,
            episodeBody.getValue("episode").jsonObject.getValue("number").jsonPrimitive.content.toInt()
        )
        assertFalse(engine.bodies[0].contains("allow_rewatch"))
    }

    @Test
    fun `rejected rewatch statuses still commit so reconciliation can suppress only the rewatch`() = runBlocking {
        val cases = listOf(
            "too_soon" to SimklRewatchStatus.TOO_SOON,
            "not_eligible" to SimklRewatchStatus.NOT_ELIGIBLE,
            "pro_required" to SimklRewatchStatus.PRO_REQUIRED
        )
        for ((wireStatus, expectedStatus) in cases) {
            val engine = RecordingEngine(
                response(
                    201,
                    """{"id":42,"action":"scrobble","progress":100,"rewatch_id":55,"rewatch_status":"$wireStatus","movie":{"title":"Heat","year":1995,"ids":{"simkl":53536}}}"""
                )
            )
            val harness = ProviderHarness(engine)

            harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))

            assertFalse(engine.urls.single().contains("allow_rewatch"))
            assertEquals(1, harness.committed.size)
            val result = harness.committed.single()
            assertEquals(SimklScrobbleOutcome.SCROBBLE, result.outcome)
            assertEquals(expectedStatus, result.rewatchStatus)
            // The raw id of an already running session is preserved as sent; acceptance is decided by
            // rewatchStatus, and reconciliation preserves prior history for these rejected statuses.
            assertEquals(55L, result.rewatchId)
            assertTrue(result.suppressesCanonicalHistory)
            assertTrue(expectedStatus.isRejectedRewatch)
        }
    }

    @Test
    fun `accepted and first watch statuses commit without fabricating missing ids`() = runBlocking {
        val engine = RecordingEngine(
            response(
                201,
                """{"id":1,"action":"scrobble","progress":100,"rewatch_id":77,"rewatch_status":"completed","movie":{"title":"Heat","year":1995,"ids":{"simkl":53536}}}"""
            ),
            response(
                201,
                """{"id":2,"action":"scrobble","progress":100,"rewatch_id":null,"rewatch_status":"first_watch","movie":{"title":"Heat","year":1995,"ids":{"simkl":53536}}}"""
            ),
            response(
                201,
                """{"id":3,"action":"scrobble","progress":100,"movie":{"title":"Heat","year":1995,"ids":{"simkl":53536}}}"""
            )
        )
        val harness = ProviderHarness(engine)

        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))
        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))
        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))

        assertEquals(3, harness.committed.size)
        assertEquals(SimklRewatchStatus.COMPLETED, harness.committed[0].rewatchStatus)
        assertEquals(77L, harness.committed[0].rewatchId)
        assertFalse(harness.committed[0].suppressesCanonicalHistory)
        assertEquals(SimklRewatchStatus.FIRST_WATCH, harness.committed[1].rewatchStatus)
        assertNull(harness.committed[1].rewatchId)
        assertFalse(harness.committed[1].suppressesCanonicalHistory)
        assertNull(harness.committed[2].rewatchStatus)
        assertNull(harness.committed[2].rewatchId)
        assertFalse(harness.committed[2].suppressesCanonicalHistory)
        assertTrue(engine.urls.all { url -> !url.contains("allow_rewatch") })
    }

    @Test
    fun `offline stop failure is not retried and commits nothing`() {
        val engine = ThrowingEngine()
        val harness = ProviderHarness(engine)

        val error = assertThrows(SimklApiException::class.java) {
            runBlocking {
                harness.scrobbler.scrobble(
                    TrackingScrobbleAction.STOP,
                    TrackingScrobbleEvent(movie(), 100.0)
                )
            }
        }

        assertEquals(1, engine.attempts)
        assertNull(error.status)
        assertEquals("transport_failure", error.errorCode)
        assertTrue(harness.committed.isEmpty())
    }

    @Test
    fun `unknown status keeps ordinary watch progress without a fabricated rewatch id`() = runBlocking {
        val engine = RecordingEngine(
            response(
                201,
                """{"id":42,"action":"scrobble","progress":100,"rewatch_status":"future_state","movie":{"title":"Heat","year":1995,"ids":{"simkl":53536}}}"""
            )
        )
        val harness = ProviderHarness(engine)

        harness.scrobbler.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))

        val result = harness.committed.single()
        assertEquals(SimklRewatchStatus.UNKNOWN, result.rewatchStatus)
        assertNull(result.rewatchId)
        assertFalse(result.suppressesCanonicalHistory)
        assertEquals(SimklScrobbleOutcome.SCROBBLE, result.outcome)
    }

    private inner class ProviderHarness(
        val engine: SimklHttpEngine,
        snapshot: SimklSyncSnapshot = SimklSyncSnapshot()
    ) {
        val committed = mutableListOf<SimklScrobbleResult>()
        val authRepository = mockk<SimklAuthRepository>()
        val syncRepository = mockk<SimklSyncRepository>()
        val scrobbler: SimklTrackingScrobbler

        init {
            every { authRepository.state } returns MutableStateFlow(SimklAuthState(isAuthenticated = true))
            every { syncRepository.state } returns MutableStateFlow(
                SimklSyncState(snapshot = snapshot, hasLoaded = true)
            )
            every { syncRepository.currentEntryIndex() } returns null
            coEvery { syncRepository.ensureLoaded() } returns Unit
            coEvery { syncRepository.commitScrobble(any()) } coAnswers {
                committed += arg<SimklScrobbleResult>(0)
            }
            val service = SimklMutationService(
                SimklApiClient(
                    engine = engine,
                    configuration = SimklApiConfiguration("client-id", "nuvio", "1.0"),
                    authorization = { testSimklAuthorization() },
                    onUnauthorized = {},
                    nowEpochMs = { 0L },
                    sleep = {},
                    retryJitterMs = { 0L }
                )
            )
            scrobbler = SimklTrackingScrobbler(authRepository, syncRepository, service)
        }
    }

    private fun String.asObject() = json.parseToJsonElement(this).jsonObject

    private fun movie() = TrackingMediaReference(
        kind = TrackingMediaKind.MOVIE,
        title = "Heat",
        year = 1995,
        ids = TrackingExternalIds(simkl = 53536, imdb = "tt0113277")
    )

    private fun showEpisode() = TrackingMediaReference(
        kind = TrackingMediaKind.SHOW,
        title = "The Walking Dead",
        year = 2010,
        ids = TrackingExternalIds(simkl = 2090, imdb = "tt1520211"),
        episode = TrackingEpisode(season = 1, number = 2)
    )

    private class RecordingEngine(vararg responses: SimklRawHttpResponse) : SimklHttpEngine {
        private val queued = responses.toMutableList()
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val paths: List<String>
            get() = urls.map { url -> url.substringAfter("api.simkl.com").substringBefore('?') }

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String
        ): SimklRawHttpResponse {
            urls += url
            bodies += body
            return queued.removeAt(0)
        }
    }

    private class ThrowingEngine : SimklHttpEngine {
        var attempts = 0
        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String
        ): SimklRawHttpResponse {
            attempts += 1
            throw IOException("offline")
        }
    }

    private companion object {
        fun response(status: Int, body: String = "{}") = SimklRawHttpResponse(status, body)
    }
}
