package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingListStatus
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleAction
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklMutationServiceTest {
    private val json = Json

    @Test
    fun `list mutation batches types and puts destination on every item`() {
        val body = buildSimklListMutationBody(
            listOf(
                movie().copy(posterUrl = "https://catalog.example/poster.webp"),
                anime()
            ),
            TrackingListStatus.PLAN_TO_WATCH
        ).asObject()

        assertNull(body["to"])
        val movie = body.getValue("movies").jsonArray.single().jsonObject
        val anime = body.getValue("shows").jsonArray.single().jsonObject
        assertEquals("plantowatch", movie.getValue("to").jsonPrimitive.content)
        assertEquals("plantowatch", anime.getValue("to").jsonPrimitive.content)
        assertEquals(53536L, movie.getValue("ids").jsonObject.getValue("simkl").jsonPrimitive.content.toLong())
        assertEquals("tt0181852", movie.getValue("ids").jsonObject.getValue("imdb").jsonPrimitive.content)
        assertNull(movie.getValue("ids").jsonObject["trakt"])
        assertNull(movie["poster"])
        assertNull(movie["posterUrl"])
        assertEquals(16498L, anime.getValue("ids").jsonObject.getValue("mal").jsonPrimitive.content.toLong())
    }

    @Test
    fun `history mutation groups show episodes and keeps timestamps at event granularity`() {
        val first = show(TrackingEpisode(season = 1, number = 1))
        val second = first.copy(episode = TrackingEpisode(season = 1, number = 2))
        val body = buildSimklHistoryMutationBody(
            listOf(
                TrackingHistoryItem(first, 1_700_000_000_000L),
                TrackingHistoryItem(second, 1_700_003_600_000L),
                TrackingHistoryItem(movie(), 1_700_000_000_000L)
            )
        ).asObject()

        val showItem = body.getValue("shows").jsonArray.single().jsonObject
        val episodes = showItem.getValue("seasons").jsonArray.single().jsonObject
            .getValue("episodes").jsonArray
        assertEquals(2, episodes.size)
        assertNull(episodes[0].jsonObject["season"])
        assertEquals("2023-11-14T22:13:20Z", episodes[0].jsonObject.getValue("watched_at").jsonPrimitive.content)
        assertEquals("2023-11-14T23:13:20Z", episodes[1].jsonObject.getValue("watched_at").jsonPrimitive.content)
        assertEquals(
            "2023-11-14T22:13:20Z",
            body.getValue("movies").jsonArray.single().jsonObject
                .getValue("watched_at").jsonPrimitive.content
        )
    }

    @Test
    fun `anime history uses tvdb mapping flag only for seasonal coordinates`() {
        val seasonal = buildSimklHistoryMutationBody(
            listOf(TrackingHistoryItem(anime(TrackingEpisode(2, 4)), 1_700_000_000_000L))
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertTrue(seasonal.getValue("use_tvdb_anime_seasons").jsonPrimitive.content.toBoolean())

        val flat = buildSimklHistoryMutationBody(
            listOf(TrackingHistoryItem(anime(TrackingEpisode(number = 4)), 1_700_000_000_000L))
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertNull(flat["use_tvdb_anime_seasons"])

        val regularShow = buildSimklHistoryMutationBody(
            listOf(TrackingHistoryItem(show(TrackingEpisode(2, 4)), 1_700_000_000_000L))
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertNull(regularShow["use_tvdb_anime_seasons"])
    }

    @Test
    fun `anime removal uses shows and excludes watch fields`() {
        val item = buildSimklHistoryRemovalBody(
            listOf(anime(TrackingEpisode(number = 4)))
        ).asObject().getValue("shows").jsonArray.single().jsonObject

        assertNull(item["watched_at"])
        assertNull(item["status"])
        assertEquals(4, item.getValue("episodes").jsonArray.single().jsonObject
            .getValue("number").jsonPrimitive.content.toInt())

        val seasonal = buildSimklHistoryRemovalBody(
            listOf(anime(TrackingEpisode(2, 4)))
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertTrue(seasonal.getValue("use_tvdb_anime_seasons").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `scrobble payload clamps progress and uses type specific wrappers`() {
        val movieBody = buildSimklScrobbleBody(
            TrackingScrobbleEvent(movie(), 105.129)
        ).asObject()
        assertEquals(100.0, movieBody.getValue("progress").jsonPrimitive.content.toDouble(), 0.0)
        assertTrue("movie" in movieBody)
        assertFalse("show" in movieBody)

        val earlyPauseBody = buildSimklScrobbleBody(
            TrackingScrobbleEvent(movie(), 0.42984203)
        ).asObject()
        assertEquals(0.43, earlyPauseBody.getValue("progress").jsonPrimitive.content.toDouble(), 0.0)

        val seasonalAnime = buildSimklScrobbleBody(
            TrackingScrobbleEvent(anime(TrackingEpisode(2, 4)), 42.236)
        ).asObject()
        assertEquals(42.24, seasonalAnime.getValue("progress").jsonPrimitive.content.toDouble(), 0.0)
        assertTrue("show" in seasonalAnime)
        assertFalse("anime" in seasonalAnime)
        assertEquals(2, seasonalAnime.getValue("episode").jsonObject
            .getValue("season").jsonPrimitive.content.toInt())

        val flatAnime = buildSimklScrobbleBody(
            TrackingScrobbleEvent(anime(TrackingEpisode(number = 4)), 42.236)
        ).asObject()
        assertTrue("anime" in flatAnime)
        assertFalse("show" in flatAnime)
        assertNull(flatAnime.getValue("episode").jsonObject["season"])
    }

    @Test
    fun `service reports partial not found and duplicate stop as scrobbled`() = runBlocking {
        val engine = RecordingEngine(
            response(201, """{"added":{"movies":[{"to":"completed"}]},"not_found":{"movies":[{"title":"Missing"}],"shows":[]}}"""),
            response(409, """{"watched_at":"2026-05-14T23:46:29Z","expires_at":"2026-05-15T00:46:29Z"}""")
        )
        var now = 0L
        var committed = 0
        val client = SimklApiClient(
            engine = engine,
            configuration = configuration,
            authorization = { testSimklAuthorization() },
            onUnauthorized = {},
            nowEpochMs = { now },
            sleep = { duration -> now += duration },
            retryJitterMs = { 0L }
        )
        val testedService = SimklMutationService(client) { committed += 1 }

        val result = testedService.moveToList(
            listOf(movie(), movie().copy(title = "Missing", ids = TrackingExternalIds())),
            TrackingListStatus.PLAN_TO_WATCH
        )
        val scrobbleResult = testedService.scrobble(
            TrackingScrobbleAction.STOP,
            TrackingScrobbleEvent(movie(), 90.0)
        )

        assertEquals(2, result.attemptedCount)
        assertEquals(1, result.notFoundCount)
        assertEquals(listOf(TrackingListStatus.COMPLETED), result.resolvedListStatuses)
        assertFalse(result.isComplete)
        assertEquals(listOf("/sync/add-to-list", "/scrobble/stop"), engine.paths)
        assertEquals(SimklScrobbleOutcome.SCROBBLE, scrobbleResult.outcome)
        assertEquals("2026-05-14T23:46:29Z", scrobbleResult.watchedAt)
        assertEquals(1, committed)
    }

    @Test
    fun `history response exposes status media kind and anime subtype`() = runBlocking {
        val engine = RecordingEngine(
            response(
                201,
                """{"added":{"statuses":[{"response":{"status":"watching","simkl_type":"anime","anime_type":"tv"}}]},"not_found":{"movies":[],"shows":[],"episodes":[]}}"""
            )
        )
        val result = SimklMutationService(client(engine)).addToHistory(
            listOf(TrackingHistoryItem(anime(TrackingEpisode(number = 1)), 1_700_000_000_000L))
        )

        assertEquals(listOf(TrackingListStatus.WATCHING), result.resolvedListStatuses)
        assertEquals(TrackingMediaKind.ANIME, result.resolutions.single().mediaKind)
        assertEquals("tv", result.resolutions.single().providerSubtype)
    }

    @Test
    fun `failed scrobble is not replayed`() {
        val engine = RecordingEngine(response(503), response(200))
        val service = SimklMutationService(client(engine))

        assertThrows(SimklApiException::class.java) {
            runBlocking {
                service.scrobble(
                    TrackingScrobbleAction.PAUSE,
                    TrackingScrobbleEvent(movie(), 45.0)
                )
            }
        }
        assertEquals(listOf("/scrobble/pause"), engine.paths)
    }

    @Test
    fun `successful pause uses pause endpoint`() = runBlocking {
        val engine = RecordingEngine(response(201, """{"action":"pause","progress":45}"""))
        var committed = 0
        val service = SimklMutationService(client(engine)) { committed += 1 }

        val result = service.scrobble(
            TrackingScrobbleAction.PAUSE,
            TrackingScrobbleEvent(movie(), 45.0)
        )

        assertEquals(listOf("/scrobble/pause"), engine.paths)
        assertEquals(SimklScrobbleOutcome.PAUSE, result.outcome)
        assertEquals(45.0, result.progress, 0.0)
        assertEquals(0, committed)
    }

    @Test
    fun `low progress stop returns a paused playback without invalidating sync`() = runBlocking {
        val engine = RecordingEngine(
            response(
                201,
                """{"id":42,"action":"pause","progress":30,"movie":{"title":"Terminator 3: Rise of the Machines","year":2003,"ids":{"simkl":53536}}}"""
            )
        )
        var committed = 0
        val service = SimklMutationService(client(engine)) { committed += 1 }

        val result = service.scrobble(
            TrackingScrobbleAction.STOP,
            TrackingScrobbleEvent(movie(), 30.0)
        )

        assertEquals(listOf("/scrobble/stop"), engine.paths)
        assertEquals(SimklScrobbleOutcome.PAUSE, result.outcome)
        assertEquals(42L, result.playbackId)
        assertEquals(30.0, result.progress, 0.0)
        assertEquals(0, committed)
    }

    @Test
    fun `rewatch stop asks Simkl to record it and reads the session back`() = runBlocking {
        val engine = RecordingEngine(
            response(
                201,
                """{"id":42,"action":"scrobble","progress":100,"rewatch_id":77,"rewatch_status":"completed","movie":{"title":"Heat","year":1995,"ids":{"simkl":1}}}"""
            )
        )
        val service = SimklMutationService(client(engine))

        val result = service.scrobble(
            TrackingScrobbleAction.STOP,
            TrackingScrobbleEvent(movie(), 100.0),
            recordRewatch = true
        )

        assertTrue(engine.urls.single().contains("allow_rewatch=yes"))
        assertEquals(77L, result.rewatchId)
        assertEquals(SimklRewatchStatus.COMPLETED, result.rewatchStatus)

        val plain = SimklMutationService(client(RecordingEngine(response(201, """{"action":"scrobble","progress":100}"""))))
        val plainResult = plain.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 100.0))
        assertNull(plainResult.rewatchId)
        assertNull(plainResult.rewatchStatus)
    }

    @Test
    fun `history rewatch sends is_rewatch and rewatch id only when flagged`() = runBlocking {
        val flagged = buildSimklHistoryMutationBody(
            listOf(
                TrackingHistoryItem(
                    media = movie(),
                    watchedAtEpochMs = 1_700_000_000_000L,
                    rewatchId = 7L,
                    isRewatch = true
                )
            )
        ).asObject().getValue("movies").jsonArray.single().jsonObject
        assertTrue(flagged.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(7, flagged.getValue("rewatch_id").jsonPrimitive.content.toInt())

        val plain = buildSimklHistoryMutationBody(
            listOf(TrackingHistoryItem(movie(), 1_700_000_000_000L))
        ).asObject().getValue("movies").jsonArray.single().jsonObject
        assertNull(plain["is_rewatch"])
        assertNull(plain["rewatch_id"])

        val engine = RecordingEngine(response(201, """{"added":{"movies":[{"to":"completed"}]}}"""))
        SimklMutationService(client(engine)).addToHistory(
            listOf(TrackingHistoryItem(movie(), 1_700_000_000_000L, rewatchId = 7L, isRewatch = true))
        )
        assertTrue(engine.urls.single().contains("allow_rewatch=yes"))
        val requestBody = json.parseToJsonElement(engine.bodies.single()).jsonObject
        assertTrue(
            requestBody.getValue("movies").jsonArray.single().jsonObject
                .getValue("is_rewatch").jsonPrimitive.content.toBoolean()
        )
    }

    @Test
    fun `mixed history batch pins plain items and scopes show rewatch flags`() {
        val normalMovie = TrackingHistoryItem(movie(), 1_700_000_000_000L)
        val rewatchMovie = TrackingHistoryItem(
            media = movie().copy(title = "Heat", ids = TrackingExternalIds(simkl = 1)),
            watchedAtEpochMs = 1_700_000_000_000L,
            rewatchId = 77L,
            isRewatch = true
        )
        val normalEpisode = TrackingHistoryItem(show(TrackingEpisode(1, 1)), 1_700_000_000_000L)
        val rewatchEpisode = TrackingHistoryItem(
            media = show(TrackingEpisode(1, 2)),
            watchedAtEpochMs = 1_700_000_000_000L,
            rewatchId = 88L,
            isRewatch = true
        )

        val moviesBody = buildSimklHistoryMutationBody(
            listOf(normalMovie, rewatchMovie, normalEpisode, rewatchEpisode)
        ).asObject().getValue("movies").jsonArray.map { it.jsonObject }
        assertEquals(2, moviesBody.size)
        // The query flag owns the whole request, so every plain film must opt out explicitly.
        assertFalse(moviesBody[0].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertNull(moviesBody[0]["rewatch_id"])
        assertTrue(moviesBody[1].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(77, moviesBody[1].getValue("rewatch_id").jsonPrimitive.content.toInt())

        // One show entry cannot mix repeat and first-watch episodes; it travels as plain watches
        // and drops the conflicting session id.
        val mixedShow = buildSimklHistoryMutationBody(
            listOf(
                TrackingHistoryItem(show(TrackingEpisode(1, 1)), 1_700_000_000_000L)
                    .copy(isRewatch = true, rewatchId = 99L),
                TrackingHistoryItem(show(TrackingEpisode(1, 2)), 1_700_000_000_000L)
            )
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertFalse(mixedShow.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertNull(mixedShow["rewatch_id"])
        assertEquals(
            listOf(1, 2),
            mixedShow.getValue("seasons").jsonArray.single().jsonObject
                .getValue("episodes").jsonArray
                .map { it.jsonObject.getValue("number").jsonPrimitive.content.toInt() }
        )

        // Every episode in the show group is a repeat and agrees on the session, so it stays pinned.
        val allRepeatShow = buildSimklHistoryMutationBody(
            listOf(
                TrackingHistoryItem(show(TrackingEpisode(1, 1)), 1_700_000_000_000L)
                    .copy(isRewatch = true, rewatchId = 99L),
                TrackingHistoryItem(show(TrackingEpisode(1, 2)), 1_700_000_000_000L)
                    .copy(isRewatch = true, rewatchId = 99L)
            )
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertTrue(allRepeatShow.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(99, allRepeatShow.getValue("rewatch_id").jsonPrimitive.content.toInt())

        // A group that disagrees on its id never guesses or invents one.
        val conflictingIds = buildSimklHistoryMutationBody(
            listOf(
                TrackingHistoryItem(show(TrackingEpisode(1, 1)), 1_700_000_000_000L)
                    .copy(isRewatch = true, rewatchId = 99L),
                TrackingHistoryItem(show(TrackingEpisode(1, 2)), 1_700_000_000_000L)
                    .copy(isRewatch = true, rewatchId = 100L)
            )
        ).asObject().getValue("shows").jsonArray.single().jsonObject
        assertTrue(conflictingIds.getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertNull(conflictingIds["rewatch_id"])

        // A plain mark with no rewatch in the request keeps the old payload without the field.
        val plain = buildSimklHistoryMutationBody(listOf(normalMovie))
            .asObject().getValue("movies").jsonArray.single().jsonObject
        assertNull(plain["is_rewatch"])
        assertNull(plain["rewatch_id"])
    }

    @Test
    fun `addToHistory scopes allow rewatch query to batches with an explicit rewatch`() = runBlocking {
        val added = """{"added":{"movies":[{"to":"completed"}],"statuses":[]}}"""
        val plainEngine = RecordingEngine(response(201, added))
        SimklMutationService(client(plainEngine)).addToHistory(
            listOf(TrackingHistoryItem(movie(), 1_700_000_000_000L))
        )
        assertFalse(plainEngine.urls.single().contains("allow_rewatch"))
        assertNull(
            plainEngine.bodies.single().asObject().getValue("movies").jsonArray.single().jsonObject["is_rewatch"]
        )

        val mixedEngine = RecordingEngine(response(201, added))
        SimklMutationService(client(mixedEngine)).addToHistory(
            listOf(
                TrackingHistoryItem(movie(), 1_700_000_000_000L),
                TrackingHistoryItem(
                    movie().copy(title = "Heat", ids = TrackingExternalIds(simkl = 1)),
                    1_700_000_000_000L,
                    rewatchId = 77L,
                    isRewatch = true
                )
            )
        )
        val url = mixedEngine.urls.single()
        assertTrue(url.contains("/sync/history"))
        assertTrue(url.contains("allow_rewatch=yes"))
        assertFalse(url.contains("token"))
        val movies = mixedEngine.bodies.single().asObject()
            .getValue("movies").jsonArray.map { it.jsonObject }
        assertFalse(movies[0].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertTrue(movies[1].getValue("is_rewatch").jsonPrimitive.content.toBoolean())
        assertEquals(77, movies[1].getValue("rewatch_id").jsonPrimitive.content.toInt())
    }

    @Test
    fun `scrobble asks for a rewatch only on a stop at or above eighty percent`() = runBlocking {
        val engine = RecordingEngine(
            response(201, """{"action":"start","progress":0}"""),
            response(201, """{"action":"pause","progress":95}"""),
            response(201, """{"action":"pause","progress":30}"""),
            response(201, """{"action":"pause","progress":79.99}"""),
            response(201, """{"action":"scrobble","progress":80}"""),
            response(201, """{"action":"scrobble","progress":100,"rewatch_id":5,"rewatch_status":"completed"}""")
        )
        val service = SimklMutationService(client(engine))

        service.scrobble(TrackingScrobbleAction.START, TrackingScrobbleEvent(movie(), 0.0), recordRewatch = true)
        service.scrobble(TrackingScrobbleAction.PAUSE, TrackingScrobbleEvent(movie(), 95.0), recordRewatch = true)
        service.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 30.0), recordRewatch = true)
        service.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 79.99), recordRewatch = true)
        service.scrobble(TrackingScrobbleAction.STOP, TrackingScrobbleEvent(movie(), 80.0), recordRewatch = true)
        val completed = service.scrobble(
            TrackingScrobbleAction.STOP,
            TrackingScrobbleEvent(movie(), 100.0),
            recordRewatch = true
        )

        assertEquals(6, engine.urls.size)
        assertFalse(engine.urls[0].contains("allow_rewatch"))
        assertFalse(engine.urls[1].contains("allow_rewatch"))
        assertFalse(engine.urls[2].contains("allow_rewatch"))
        assertFalse(engine.urls[3].contains("allow_rewatch"))
        assertTrue(engine.urls[4].contains("allow_rewatch=yes"))
        assertTrue(engine.urls[5].contains("allow_rewatch=yes"))
        assertTrue(engine.urls.all { url -> !url.contains("token") })
        assertEquals(5L, completed.rewatchId)
        assertEquals(SimklRewatchStatus.COMPLETED, completed.rewatchStatus)
    }

    @Test
    fun `scrobble result reads every rewatch status without inventing missing ids`() {
        fun resultFor(body: String): SimklScrobbleResult = SimklApiResponse(
            status = 201,
            body = body,
            headers = emptyMap()
        ).toSimklScrobbleResult(
            requestedAction = TrackingScrobbleAction.STOP,
            event = TrackingScrobbleEvent(movie(), 100.0),
            json = json
        )

        val active = resultFor("""{"action":"scrobble","progress":100,"rewatch_id":11,"rewatch_status":" ACTIVE "}""")
        assertEquals(SimklRewatchStatus.ACTIVE, active.rewatchStatus)
        assertEquals(11L, active.rewatchId)
        assertFalse(active.watchNotRecorded)

        val completed = resultFor("""{"action":"scrobble","progress":100,"rewatch_id":12,"rewatch_status":"completed"}""")
        assertEquals(SimklRewatchStatus.COMPLETED, completed.rewatchStatus)

        val closed = resultFor("""{"action":"scrobble","progress":100,"rewatch_id":13,"rewatch_status":"closed"}""")
        assertEquals(SimklRewatchStatus.CLOSED, closed.rewatchStatus)

        val firstWatch = resultFor("""{"action":"scrobble","progress":100,"rewatch_id":null,"rewatch_status":"first_watch"}""")
        assertEquals(SimklRewatchStatus.FIRST_WATCH, firstWatch.rewatchStatus)
        assertNull(firstWatch.rewatchId)

        // A running session may be echoed with its id even when its watch was rejected; the id is
        // read as sent, never invented, and the status is what decides whether it was accepted.
        val tooSoon = resultFor("""{"action":"scrobble","progress":100,"rewatch_id":55,"rewatch_status":"too_soon"}""")
        assertEquals(SimklRewatchStatus.TOO_SOON, tooSoon.rewatchStatus)
        assertEquals(55L, tooSoon.rewatchId)
        assertTrue(tooSoon.rewatchStatus!!.isRejectedRewatch)

        val notEligible = resultFor("""{"action":"scrobble","progress":100,"rewatch_status":"not_eligible"}""")
        assertEquals(SimklRewatchStatus.NOT_ELIGIBLE, notEligible.rewatchStatus)
        assertNull(notEligible.rewatchId)

        val proRequired = resultFor("""{"action":"scrobble","progress":100,"rewatch_status":"pro_required"}""")
        assertEquals(SimklRewatchStatus.PRO_REQUIRED, proRequired.rewatchStatus)
        assertTrue(proRequired.rewatchStatus!!.isRejectedRewatch)

        val unknown = resultFor("""{"action":"scrobble","progress":100,"rewatch_status":"something_new"}""")
        assertEquals(SimklRewatchStatus.UNKNOWN, unknown.rewatchStatus)
        assertNull(unknown.rewatchId)

        val missing = resultFor("""{"action":"scrobble","progress":100}""")
        assertNull(missing.rewatchStatus)
        assertNull(missing.rewatchId)
        assertFalse(missing.watchNotRecorded)
        assertFalse(missing.suppressesCanonicalHistory)

        val emptyStatus = resultFor("""{"action":"scrobble","progress":100,"rewatch_status":""}""")
        assertNull(emptyStatus.rewatchStatus)
        assertFalse(emptyStatus.watchNotRecorded)

        // An explicit JSON null is the documented "watch itself failed to record" value, distinct
        // from the field being absent.
        val nullStatus = resultFor(
            """{"action":"scrobble","progress":100,"rewatch_id":null,"rewatch_status":null}"""
        )
        assertNull(nullStatus.rewatchStatus)
        assertNull(nullStatus.rewatchId)
        assertTrue(nullStatus.watchNotRecorded)
        assertTrue(nullStatus.suppressesCanonicalHistory)
    }

    @Test
    fun `failed rewatch scrobble is not retried`() {
        var attempts = 0
        val engine = object : SimklHttpEngine {
            override suspend fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                body: String
            ): SimklRawHttpResponse {
                attempts += 1
                throw java.io.IOException("offline")
            }
        }
        val service = SimklMutationService(
            SimklApiClient(
                engine = engine,
                configuration = configuration,
                authorization = { testSimklAuthorization() },
                onUnauthorized = {},
                nowEpochMs = { 0L },
                sleep = {},
                retryJitterMs = { 0L }
            )
        )

        val error = assertThrows(SimklApiException::class.java) {
            runBlocking {
                service.scrobble(
                    TrackingScrobbleAction.STOP,
                    TrackingScrobbleEvent(movie(), 100.0),
                    recordRewatch = true
                )
            }
        }
        assertEquals(1, attempts)
        assertNull(error.status)
        assertEquals("transport_failure", error.errorCode)
    }

    @Test
    fun `history rewatch transient failure retries the same request and commits once`() = runBlocking {
        val engine = RecordingEngine(
            response(503),
            response(201, """{"added":{"movies":[{"to":"completed"}],"statuses":[]}}""")
        )
        var committed = 0
        val result = SimklMutationService(client(engine)) { committed += 1 }.addToHistory(
            listOf(
                TrackingHistoryItem(
                    movie(),
                    watchedAtEpochMs = 1_700_000_000_000L,
                    rewatchId = 77L,
                    isRewatch = true
                )
            )
        )

        assertEquals(1, result.attemptedCount)
        assertEquals(2, engine.urls.size)
        assertEquals(engine.urls[0], engine.urls[1])
        assertEquals(engine.bodies[0], engine.bodies[1])
        assertTrue(engine.urls[1].contains("allow_rewatch=yes"))
        assertEquals(1, committed)
    }

    @Test
    fun `invalid mutation identity fails before network access`() {
        val engine = RecordingEngine(response(200))
        val service = SimklMutationService(client(engine))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                service.moveToList(
                    listOf(TrackingMediaReference(TrackingMediaKind.MOVIE)),
                    TrackingListStatus.COMPLETED
                )
            }
        }
        assertTrue(engine.paths.isEmpty())
    }

    private fun client(engine: RecordingEngine, now: () -> Long = { 0L }): SimklApiClient =
        SimklApiClient(
            engine = engine,
            configuration = configuration,
            authorization = { testSimklAuthorization() },
            onUnauthorized = {},
            nowEpochMs = now,
            sleep = {},
            retryJitterMs = { 0L }
        )

    private fun String.asObject() = json.parseToJsonElement(this).jsonObject

    private fun movie() = TrackingMediaReference(
        kind = TrackingMediaKind.MOVIE,
        title = "Terminator 3: Rise of the Machines",
        year = 2003,
        ids = TrackingExternalIds(simkl = 53536, imdb = "tt0181852", tmdb = 296, trakt = 123)
    )

    private fun show(episode: TrackingEpisode? = null) = TrackingMediaReference(
        kind = TrackingMediaKind.SHOW,
        title = "The Walking Dead",
        year = 2010,
        ids = TrackingExternalIds(simkl = 2090, imdb = "tt1520211", tvdb = "153021"),
        episode = episode
    )

    private fun anime(episode: TrackingEpisode? = null) = TrackingMediaReference(
        kind = TrackingMediaKind.ANIME,
        title = "Attack on Titan",
        year = 2013,
        ids = TrackingExternalIds(simkl = 39687, mal = 16498, anidb = 9541),
        episode = episode
    )

    private class RecordingEngine(vararg responses: SimklRawHttpResponse) : SimklHttpEngine {
        private val queued = responses.toMutableList()
        val paths = mutableListOf<String>()
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String
        ): SimklRawHttpResponse {
            paths += url.substringAfter("api.simkl.com").substringBefore('?')
            urls += url
            bodies += body
            return queued.removeAt(0)
        }
    }

    private companion object {
        val configuration = SimklApiConfiguration("client-id", "nuvio", "1.0")
        fun response(status: Int, body: String = "{}") = SimklRawHttpResponse(status, body)
    }
}
