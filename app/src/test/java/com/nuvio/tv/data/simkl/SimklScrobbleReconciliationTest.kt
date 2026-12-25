package com.nuvio.tv.data.simkl

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklScrobbleReconciliationTest {
    @Test
    fun `rejected stop preserves sibling episodes and the same number in another season`() {
        val show = showMedia(simklId = 2090L, imdb = "tt1520211")
        fun session(season: Int, number: Int) = SimklPlaybackSession(
            type = "episode", show = show, progress = 30.0,
            episode = SimklPlaybackEpisode(season = season, number = number)
        )
        val stopped = session(1, 2)
        val siblings = listOf(session(1, 5), session(2, 2))
        val snapshot = SimklSyncSnapshot(isInitialized = true, playback = siblings + stopped)
        val updated = snapshot.applyScrobbleResult(
            SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE, playbackId = null, progress = 100.0,
                mediaType = SimklMediaType.SHOWS, media = show, episode = stopped.episode,
                rewatchStatus = SimklRewatchStatus.TOO_SOON
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )
        assertEquals(siblings, updated.playback)
    }

    @Test
    fun `pause replaces local playback without advancing the sync watermark`() {
        val media = showMedia(simklId = 2090L, imdb = "tt1520211")
        val snapshot = SimklSyncSnapshot(
            isInitialized = true,
            watermark = "v1",
            entries = listOf(
                SimklLibraryEntry(
                    mediaType = SimklMediaType.SHOWS,
                    status = SimklListStatus.WATCHING,
                    show = media
                )
            ),
            playback = listOf(
                SimklPlaybackSession(
                    id = 4L,
                    progress = 20.0,
                    pausedAt = "2023-11-14T21:00:00Z",
                    type = "episode",
                    episode = SimklPlaybackEpisode(season = 1, number = 2),
                    show = media
                )
            )
        )

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.PAUSE,
                playbackId = 8L,
                progress = 45.0,
                mediaType = SimklMediaType.SHOWS,
                media = media,
                episode = SimklPlaybackEpisode(season = 1, number = 2)
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals("v1", updated.watermark)
        assertEquals(1, updated.playback.size)
        assertEquals(8L, updated.playback.single().id)
        assertEquals(45.0, updated.playback.single().progress, 0.0)
        assertEquals("2023-11-14T22:13:20Z", updated.playback.single().pausedAt)
        assertTrue(updated.toSimklWatchedProjection().items.isEmpty())
    }

    @Test
    fun `completed stop records the exact episode and removes its playback`() {
        val media = showMedia(simklId = 2090L, imdb = "tt1520211")
        val snapshot = SimklSyncSnapshot(
            isInitialized = true,
            watermark = "v1",
            entries = listOf(
                SimklLibraryEntry(
                    mediaType = SimklMediaType.SHOWS,
                    status = SimklListStatus.WATCHING,
                    show = media,
                    seasons = listOf(
                        SimklSeason(
                            number = 1,
                            episodes = listOf(SimklEpisode(number = 2))
                        )
                    )
                )
            ),
            playback = listOf(
                SimklPlaybackSession(
                    id = 8L,
                    progress = 70.0,
                    pausedAt = "2023-11-14T21:00:00Z",
                    type = "episode",
                    episode = SimklPlaybackEpisode(season = 1, number = 2),
                    show = media
                )
            )
        )

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE,
                playbackId = 9L,
                progress = 90.0,
                mediaType = SimklMediaType.SHOWS,
                media = media,
                episode = SimklPlaybackEpisode(season = 1, number = 2)
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals("v1", updated.watermark)
        assertTrue(updated.playback.isEmpty())
        assertEquals(1, updated.entries.single().watchedEpisodesCount)
        val watched = updated.toSimklWatchedProjection().items.single()
        assertEquals(1, watched.season)
        assertEquals(2, watched.episode)
        assertEquals(1_700_000_000_000L, watched.watchedAt)
    }

    @Test
    fun `anime stop updates only the matching Simkl title when siblings share IMDb`() {
        val firstMedia = animeMedia(100L, "tt2560140", 16498L)
        val secondMedia = animeMedia(101L, "tt2560140", 25777L)
        val snapshot = SimklSyncSnapshot(
            entries = listOf(
                animeEntry(firstMedia, season = 1, episode = 3),
                animeEntry(secondMedia, season = 1, episode = 3, tvdbSeason = 2)
            )
        )

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE,
                playbackId = 12L,
                progress = 95.0,
                mediaType = SimklMediaType.ANIME,
                media = secondMedia,
                episode = SimklPlaybackEpisode(
                    season = 1,
                    number = 3,
                    tvdbSeason = 2,
                    tvdbNumber = 3
                )
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        val first = updated.entries.first { it.media?.ids?.simklIdValue() == "100" }
        val second = updated.entries.first { it.media?.ids?.simklIdValue() == "101" }
        assertNull(first.seasons.single().episodes.single().watchedAt)
        assertEquals(
            "2023-11-14T22:13:20Z",
            second.seasons.single().episodes.single().watchedAt
        )
        val watched = updated.toSimklWatchedProjection().items.single()
        assertEquals(2, watched.season)
        assertEquals(3, watched.episode)
    }

    @Test
    fun `completed movie stop creates watched state without an activities refresh`() {
        val media = SimklMedia(
            title = "Inception",
            year = 2010,
            ids = mapOf(
                "simkl" to JsonPrimitive(472214L),
                "imdb" to JsonPrimitive("tt1375666")
            )
        )

        val updated = SimklSyncSnapshot().applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE,
                playbackId = 15L,
                progress = 95.0,
                mediaType = SimklMediaType.MOVIES,
                media = media,
                episode = null,
                watchedAt = "2023-11-14T21:00:00Z"
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals(SimklListStatus.COMPLETED, updated.entries.single().status)
        assertEquals("2023-11-14T21:00:00Z", updated.entries.single().lastWatchedAt)
        assertEquals("tt1375666", updated.toSimklWatchedProjection().items.single().contentId)
    }

    @Test
    fun `rejected rewatch statuses keep prior history and only end the stopped playback`() {
        val media = movieMedia()
        val otherMedia = showMedia(2090L, "tt1520211")
        val priorMovieEntry = SimklLibraryEntry(
            mediaType = SimklMediaType.MOVIES,
            status = SimklListStatus.COMPLETED,
            lastWatchedAt = "2023-01-01T00:00:00Z",
            movie = media
        )
        val priorShowEntry = SimklLibraryEntry(
            mediaType = SimklMediaType.SHOWS,
            status = SimklListStatus.WATCHING,
            show = otherMedia
        )
        val snapshot = SimklSyncSnapshot(
            isInitialized = true,
            watermark = "v1",
            entries = listOf(priorMovieEntry, priorShowEntry),
            playback = listOf(
                SimklPlaybackSession(
                    id = 8L,
                    progress = 30.0,
                    pausedAt = "2023-11-14T21:00:00Z",
                    type = "movie",
                    movie = media
                ),
                SimklPlaybackSession(
                    id = 9L,
                    progress = 45.0,
                    pausedAt = "2023-11-14T21:00:00Z",
                    type = "episode",
                    episode = SimklPlaybackEpisode(season = 1, number = 2),
                    show = otherMedia
                )
            )
        )

        for (status in listOf(
            SimklRewatchStatus.TOO_SOON,
            SimklRewatchStatus.PRO_REQUIRED,
            SimklRewatchStatus.NOT_ELIGIBLE
        )) {
            val updated = snapshot.applyScrobbleResult(
                result = SimklScrobbleResult(
                    outcome = SimklScrobbleOutcome.SCROBBLE,
                    playbackId = 10L,
                    progress = 95.0,
                    mediaType = SimklMediaType.MOVIES,
                    media = media,
                    episode = null,
                    watchedAt = "2023-11-14T22:13:20Z",
                    rewatchId = 55L,
                    rewatchStatus = status
                ),
                committedAtEpochMs = 1_700_000_000_000L
            )

            assertEquals("v1", updated.watermark)
            assertEquals(2, updated.entries.size)
            assertEquals(priorMovieEntry, updated.entries.first { it.media == media })
            assertEquals(priorShowEntry, updated.entries.first { it.media == otherMedia })
            assertEquals("2023-01-01T00:00:00Z", updated.entries.first().lastWatchedAt)
            assertEquals(1, updated.playback.size)
            assertEquals(9L, updated.playback.single().id)
            val watched = updated.toSimklWatchedProjection().items
            assertEquals(1, watched.size)
            assertEquals(1_672_531_200_000L, watched.single().watchedAt)
        }
    }

    @Test
    fun `not eligible rewatch leaves a plan to watch movie unwatched`() {
        val media = movieMedia()
        val snapshot = SimklSyncSnapshot(
            entries = listOf(
                SimklLibraryEntry(
                    mediaType = SimklMediaType.MOVIES,
                    status = SimklListStatus.PLAN_TO_WATCH,
                    movie = media
                )
            )
        )

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE,
                playbackId = null,
                progress = 95.0,
                mediaType = SimklMediaType.MOVIES,
                media = media,
                episode = null,
                rewatchStatus = SimklRewatchStatus.NOT_ELIGIBLE
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals(1, updated.entries.size)
        assertEquals(SimklListStatus.PLAN_TO_WATCH, updated.entries.single().status)
        assertNull(updated.entries.single().lastWatchedAt)
        assertTrue(updated.toSimklWatchedProjection().items.isEmpty())
    }

    @Test
    fun `watch not recorded status keeps prior history`() {
        val media = movieMedia()
        val prior = SimklLibraryEntry(
            mediaType = SimklMediaType.MOVIES,
            status = SimklListStatus.COMPLETED,
            lastWatchedAt = "2023-01-01T00:00:00Z",
            movie = media
        )
        val snapshot = SimklSyncSnapshot(entries = listOf(prior))

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.SCROBBLE,
                playbackId = null,
                progress = 95.0,
                mediaType = SimklMediaType.MOVIES,
                media = media,
                episode = null,
                watchedAt = "2023-11-14T22:13:20Z",
                rewatchStatus = null,
                watchNotRecorded = true
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals(listOf(prior), updated.entries)
        assertEquals("2023-01-01T00:00:00Z", updated.entries.single().lastWatchedAt)
        assertEquals(1, updated.toSimklWatchedProjection().items.size)
    }

    @Test
    fun `first watch missing and unknown statuses still commit the ordinary watch`() {
        val media = movieMedia()
        val statuses = listOf(SimklRewatchStatus.FIRST_WATCH, null, SimklRewatchStatus.UNKNOWN)

        statuses.forEachIndexed { index, status ->
            val snapshot = SimklSyncSnapshot()
            val updated = snapshot.applyScrobbleResult(
                result = SimklScrobbleResult(
                    outcome = SimklScrobbleOutcome.SCROBBLE,
                    playbackId = null,
                    progress = 95.0,
                    mediaType = SimklMediaType.MOVIES,
                    media = media,
                    episode = null,
                    watchedAt = "2023-11-14T22:13:20Z",
                    rewatchId = null,
                    rewatchStatus = status
                ),
                committedAtEpochMs = 1_700_000_000_000L + index
            )

            assertEquals(1, updated.entries.size)
            assertEquals(SimklListStatus.COMPLETED, updated.entries.single().status)
            assertEquals("2023-11-14T22:13:20Z", updated.entries.single().lastWatchedAt)
            assertEquals(1, updated.toSimklWatchedProjection().items.size)
        }
    }

    @Test
    fun `rejected rewatch pause still commits ordinary playback progress`() {
        val media = showMedia(2090L, "tt1520211")
        val prior = SimklLibraryEntry(
            mediaType = SimklMediaType.SHOWS,
            status = SimklListStatus.COMPLETED,
            lastWatchedAt = "2023-01-01T00:00:00Z",
            show = media
        )
        val snapshot = SimklSyncSnapshot(entries = listOf(prior))

        val updated = snapshot.applyScrobbleResult(
            result = SimklScrobbleResult(
                outcome = SimklScrobbleOutcome.PAUSE,
                playbackId = 8L,
                progress = 45.0,
                mediaType = SimklMediaType.SHOWS,
                media = media,
                episode = SimklPlaybackEpisode(season = 1, number = 2),
                rewatchStatus = SimklRewatchStatus.TOO_SOON
            ),
            committedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals(listOf(prior), updated.entries)
        assertEquals(1, updated.playback.size)
        assertEquals(8L, updated.playback.single().id)
        assertEquals(45.0, updated.playback.single().progress, 0.0)
    }

    @Test
    fun `accepted rewatch and duplicate acknowledgments do not duplicate history`() {
        val media = showMedia(2090L, "tt1520211")
        val prior = SimklLibraryEntry(
            mediaType = SimklMediaType.SHOWS,
            status = SimklListStatus.WATCHING,
            lastWatchedAt = "2023-01-01T00:00:00Z",
            watchedEpisodesCount = 1,
            show = media,
            seasons = listOf(
                SimklSeason(
                    number = 1,
                    episodes = listOf(
                        SimklEpisode(number = 2, watchedAt = "2023-01-01T00:00:00Z")
                    )
                )
            )
        )
        val snapshot = SimklSyncSnapshot(entries = listOf(prior))
        val accepted = SimklScrobbleResult(
            outcome = SimklScrobbleOutcome.SCROBBLE,
            playbackId = 9L,
            progress = 95.0,
            mediaType = SimklMediaType.SHOWS,
            media = media,
            episode = SimklPlaybackEpisode(season = 1, number = 2),
            watchedAt = "2023-11-14T22:13:20Z",
            rewatchId = 77L,
            rewatchStatus = SimklRewatchStatus.COMPLETED
        )

        val once = snapshot.applyScrobbleResult(accepted, 1_700_000_000_000L)
        val twice = once.applyScrobbleResult(accepted, 1_700_000_000_000L)
        assertEquals(1, twice.entries.size)
        assertEquals(1, twice.entries.single().watchedEpisodesCount)
        assertEquals(1, twice.entries.single().seasons.single().episodes.size)
        assertEquals(
            "2023-11-14T22:13:20Z",
            twice.entries.single().seasons.single().episodes.single().watchedAt
        )
        assertEquals(1, twice.toSimklWatchedProjection().items.size)

        // A duplicate stop acknowledgement (409 soft success) has no rewatch fields and must stay
        // idempotent as well.
        val movie = movieMedia()
        val duplicateAck = SimklScrobbleResult(
            outcome = SimklScrobbleOutcome.SCROBBLE,
            playbackId = null,
            progress = 95.0,
            mediaType = SimklMediaType.MOVIES,
            media = movie,
            episode = null,
            watchedAt = "2023-11-14T22:13:20Z"
        )
        val afterFirstAck = SimklSyncSnapshot().applyScrobbleResult(duplicateAck, 1_700_000_000_000L)
        val afterSecondAck = afterFirstAck.applyScrobbleResult(duplicateAck, 1_700_000_100_000L)
        assertEquals(1, afterSecondAck.entries.size)
        assertEquals("2023-11-14T22:13:20Z", afterSecondAck.entries.single().lastWatchedAt)
        assertTrue(afterSecondAck.toSimklWatchedProjection().items.single().contentId == "tt1375666")
    }

    private fun movieMedia() = SimklMedia(
        title = "Inception",
        year = 2010,
        ids = mapOf(
            "simkl" to JsonPrimitive(472214L),
            "imdb" to JsonPrimitive("tt1375666")
        )
    )

    private fun showMedia(simklId: Long, imdb: String) = SimklMedia(
        title = "The Walking Dead",
        year = 2010,
        ids = mapOf(
            "simkl" to JsonPrimitive(simklId),
            "imdb" to JsonPrimitive(imdb)
        )
    )

    private fun animeMedia(simklId: Long, imdb: String, mal: Long) = SimklMedia(
        title = "Attack on Titan",
        year = 2013,
        ids = mapOf(
            "simkl" to JsonPrimitive(simklId),
            "imdb" to JsonPrimitive(imdb),
            "mal" to JsonPrimitive(mal)
        )
    )

    private fun animeEntry(
        media: SimklMedia,
        season: Int,
        episode: Int,
        tvdbSeason: Int? = null
    ) = SimklLibraryEntry(
        mediaType = SimklMediaType.ANIME,
        status = SimklListStatus.WATCHING,
        show = media,
        seasons = listOf(
            SimklSeason(
                number = season,
                episodes = listOf(
                    SimklEpisode(
                        number = episode,
                        tvdb = tvdbSeason?.let { value ->
                            SimklEpisodeMapping(value, episode)
                        }
                    )
                )
            )
        )
    )
}
