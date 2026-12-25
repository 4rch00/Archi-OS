package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklTrackingHistoryWriterTest {
    private val json = Json

    @Test
    fun `mixed batch scopes rewatch flags and pins plain items on the wire`() = runBlocking {
        val engine = RecordingEngine(response(201, ADDED_RESPONSE))
        val writer = writer(engine)
        val result = writer.addToHistory(
            profileId = 1,
            items = listOf(
                TrackingHistoryItem(movie(title = "Plain Film", simkl = 10L), WATCHED_AT),
                TrackingHistoryItem(
                    media = movie(title = "Repeat Film", simkl = 11L),
                    watchedAtEpochMs = WATCHED_AT,
                    rewatchId = 77L,
                    isRewatch = true
                ),
                TrackingHistoryItem(show(1, 1), WATCHED_AT),
                TrackingHistoryItem(
                    media = show(1, 2),
                    watchedAtEpochMs = WATCHED_AT,
                    rewatchId = 88L,
                    isRewatch = true
                )
            )
        )

        assertEquals(1, engine.urls.size)
        assertEquals(4, result.attemptedCount)
        assertTrue(engine.urls.single().contains("/sync/history"))
        assertTrue(engine.urls.single().contains("allow_rewatch=yes"))
        assertFalse(engine.urls.single().contains("token"))

        val body = engine.bodies.single().asObject()
        val movies = body.getValue("movies").jsonArray.map { it.jsonObject }
        assertEquals(2, movies.size)
        assertEquals("Plain Film", movies[0].getValue("title").jsonPrimitive.content)
        assertFalse(movies[0].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertNull(movies[0]["rewatch_id"])
        assertEquals("Repeat Film", movies[1].getValue("title").jsonPrimitive.content)
        assertTrue(movies[1].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(77, movies[1].getValue("rewatch_id").jsonPrimitive.content.toInt())

        val shows = body.getValue("shows").jsonArray.single().jsonObject
        assertFalse(shows.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertNull(shows["rewatch_id"])
        assertEquals(
            listOf(1, 2),
            shows.getValue("seasons").jsonArray.single().jsonObject
                .getValue("episodes").jsonArray
                .map { it.jsonObject.getValue("number").jsonPrimitive.content.toInt() }
        )
    }

    @Test
    fun `plain batch keeps the old history payload without rewatch fields`() = runBlocking {
        val engine = RecordingEngine(response(201, ADDED_RESPONSE))
        val writer = writer(engine)
        writer.addToHistory(
            profileId = 1,
            items = listOf(
                TrackingHistoryItem(movie(title = "Plain Film", simkl = 10L), WATCHED_AT),
                TrackingHistoryItem(show(1, 1), WATCHED_AT)
            )
        )

        assertFalse(engine.urls.single().contains("allow_rewatch"))
        val body = engine.bodies.single().asObject()
        val movie = body.getValue("movies").jsonArray.single().jsonObject
        assertNull(movie["is_rewatch"])
        assertNull(movie["rewatch_id"])
        val showItem = body.getValue("shows").jsonArray.single().jsonObject
        assertNull(showItem["is_rewatch"])
        assertNull(showItem["rewatch_id"])
    }

    @Test
    fun `all rewatch batch carries flags and agreeing session ids`() = runBlocking {
        val engine = RecordingEngine(response(201, ADDED_RESPONSE))
        val writer = writer(engine)
        writer.addToHistory(
            profileId = 1,
            items = listOf(
                TrackingHistoryItem(
                    media = movie(title = "Repeat Film", simkl = 11L),
                    watchedAtEpochMs = WATCHED_AT,
                    rewatchId = 77L,
                    isRewatch = true
                ),
                TrackingHistoryItem(
                    media = show(1, 1),
                    watchedAtEpochMs = WATCHED_AT,
                    rewatchId = 88L,
                    isRewatch = true
                ),
                TrackingHistoryItem(
                    media = show(1, 2),
                    watchedAtEpochMs = WATCHED_AT,
                    rewatchId = 88L,
                    isRewatch = true
                )
            )
        )

        assertTrue(engine.urls.single().contains("allow_rewatch=yes"))
        val body = engine.bodies.single().asObject()
        val movie = body.getValue("movies").jsonArray.single().jsonObject
        assertTrue(movie.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(77, movie.getValue("rewatch_id").jsonPrimitive.content.toInt())
        val showItem = body.getValue("shows").jsonArray.single().jsonObject
        assertTrue(showItem.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(88, showItem.getValue("rewatch_id").jsonPrimitive.content.toInt())
    }

    @Test
    fun `partial failure commits accepted items and retry sends only pending items`() = runBlocking {
        val rewatch = TrackingHistoryItem(
            media = movie(title = "Accepted Rewatch", simkl = 11L),
            watchedAtEpochMs = WATCHED_AT,
            rewatchId = 77L,
            isRewatch = true
        )
        val pending = TrackingHistoryItem(
            media = movie(title = "Pending Film", simkl = 12L),
            watchedAtEpochMs = WATCHED_AT
        )
        val engine = RecordingEngine(
            response(
                201,
                """
                {
                  "added": {"movies": 1, "shows": 0, "episodes": 0, "statuses": []},
                  "not_found": {
                    "movies": [{"title": "Pending Film", "ids": {"simkl": 12}}],
                    "shows": []
                  }
                }
                """.trimIndent()
            ),
            response(201, ADDED_RESPONSE)
        )
        val committed = mutableListOf<SimklMutationReceipt>()
        val writer = writer(engine, committed)

        val first = writer.addToHistory(1, listOf(rewatch, pending))
        assertEquals(2, first.attemptedCount)
        assertEquals(1, first.notFoundCount)
        assertFalse(first.isComplete)
        assertEquals(1, committed.size)
        val firstAccepted = committed.single().mutation as SimklCommittedMutation.AddToHistory
        assertEquals(listOf("Accepted Rewatch"), firstAccepted.items.map { it.request.media.title })
        assertEquals(77L, firstAccepted.items.single().request.rewatchId)
        assertNull(firstAccepted.items.single().rewatchId)

        // Retrying only the pending item keeps the accepted rewatch untouched and stays a plain mark.
        val retry = writer.addToHistory(1, listOf(pending))
        assertEquals(1, retry.attemptedCount)
        assertEquals(0, retry.notFoundCount)
        assertTrue(retry.isComplete)
        assertEquals(2, engine.urls.size)
        assertTrue(engine.urls[0].contains("allow_rewatch=yes"))
        assertFalse(engine.urls[1].contains("allow_rewatch"))
        val retryBody = engine.bodies[1].asObject()
        val retryMovie = retryBody.getValue("movies").jsonArray.single().jsonObject
        assertEquals("Pending Film", retryMovie.getValue("title").jsonPrimitive.content)
        assertNull(retryMovie["is_rewatch"])
        assertNull(retryMovie["rewatch_id"])
        assertEquals(2, committed.size)
        val retryAccepted = committed[1].mutation as SimklCommittedMutation.AddToHistory
        assertEquals(listOf("Pending Film"), retryAccepted.items.map { it.request.media.title })
    }

    @Test
    fun `other profile does not send history writes`() = runBlocking {
        val engine = RecordingEngine()
        val writer = writer(engine)

        val result = writer.addToHistory(
            profileId = 2,
            items = listOf(TrackingHistoryItem(movie(title = "Plain Film", simkl = 10L), WATCHED_AT))
        )

        assertEquals(0, result.attemptedCount)
        assertTrue(engine.urls.isEmpty())
    }

    private fun writer(
        engine: RecordingEngine,
        committed: MutableList<SimklMutationReceipt> = mutableListOf(),
        snapshot: SimklSyncSnapshot = SimklSyncSnapshot()
    ): SimklTrackingHistoryWriter {
        val syncRepository = mockk<SimklSyncRepository>()
        every { syncRepository.state } returns MutableStateFlow(SimklSyncState(snapshot = snapshot))
        every { syncRepository.currentEntryIndex() } returns null
        coEvery { syncRepository.ensureLoaded() } returns Unit
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns MutableStateFlow(1)
        val service = SimklMutationService(client(engine)) { receipt -> committed += receipt }
        return SimklTrackingHistoryWriter(service, syncRepository, profileManager)
    }

    private fun client(engine: RecordingEngine): SimklApiClient = SimklApiClient(
        engine = engine,
        configuration = configuration,
        authorization = { testSimklAuthorization() },
        onUnauthorized = {},
        nowEpochMs = { 0L },
        sleep = {},
        retryJitterMs = { 0L }
    )

    private fun String.asObject() = json.parseToJsonElement(this).jsonObject

    private fun movie(title: String, simkl: Long) = TrackingMediaReference(
        kind = TrackingMediaKind.MOVIE,
        title = title,
        year = 2003,
        ids = TrackingExternalIds(simkl = simkl)
    )

    private fun show(season: Int, episode: Int) = TrackingMediaReference(
        kind = TrackingMediaKind.SHOW,
        title = "The Walking Dead",
        year = 2010,
        ids = TrackingExternalIds(simkl = 2090, imdb = "tt1520211"),
        episode = TrackingEpisode(season = season, number = episode)
    )

    private class RecordingEngine(vararg responses: SimklRawHttpResponse) : SimklHttpEngine {
        private val queued = responses.toMutableList()
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()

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

    private companion object {
        const val WATCHED_AT = 1_700_000_000_000L
        const val ADDED_RESPONSE =
            """{"added":{"movies":1,"shows":1,"episodes":2,"statuses":[]},"not_found":{"movies":[],"shows":[]}}"""
        val configuration = SimklApiConfiguration("client-id", "nuvio", "1.0")
        fun response(status: Int, body: String = "{}") = SimklRawHttpResponse(status, body)
    }
}
