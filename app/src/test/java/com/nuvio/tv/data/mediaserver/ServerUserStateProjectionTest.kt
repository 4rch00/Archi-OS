package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchProgressSyncService
import com.nuvio.tv.core.sync.WatchStateMutationStore
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingHistoryWriterRegistry
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.repository.WatchProgressRepositoryImpl
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerUserStateProjectionTest {
    private val server = fakeServerRepository()
    private val connection = server.second
    private val progressRepository = mockk<WatchProgressRepository>(relaxed = true)
    private val progressPreferences = mockk<WatchProgressPreferences>()
    private val watchedPreferences = mockk<WatchedItemsPreferences>(relaxed = true)
    private val projection = ServerUserStateProjection(
        catalog = mockk(relaxed = true),
        repository = server.first,
        watchProgressRepository = progressRepository,
        watchProgressPreferences = progressPreferences,
        watchedItemsPreferences = watchedPreferences,
        profileManager = mockk { every { activeProfileId } returns MutableStateFlow(1) }
    )

    private val seriesId = ServerItemRef(connection.id, FakeServerProvider.SHOW_ID).encode()

    private fun state(episode: Int, played: Boolean, positionMs: Long = 0L, lastPlayed: Long? = 1_000L) = ServerUserState(
        videoId = ServerItemRef(connection.id, "ep$episode").encode(),
        positionMs = positionMs,
        durationMs = 60_000L,
        played = played,
        lastPlayedEpochMs = lastPlayed,
        season = 1,
        episode = episode,
        title = "Episode $episode"
    )

    @Test
    fun importsNothingUntilEnabled() = runBlocking {
        val details = ServerItemDetails(
            meta = meta(seriesId, ServerMediaKind.SERIES, "Show"),
            externalIds = TrackingExternalIds(),
            userStates = listOf(state(1, played = true), state(2, played = false, positionMs = 30_000L))
        )

        projection.apply(details)

        coVerify(exactly = 0) { watchedPreferences.markAsWatchedBatch(any(), any()) }
        coVerify(exactly = 0) { progressRepository.saveProgressBatch(any(), any()) }
    }

    @Test
    fun mirrorsServerStateIntoLocalHistory() = runBlocking {
        server.first.setImportWatchState(connection.id, true)
        every { watchedPreferences.getWatchedEpisodesForContent(seriesId, 1) } returns flowOf(setOf(1 to 2, 1 to 3))
        every { progressPreferences.getEpisodeProgress(seriesId, 1, 4, 1) } returns flowOf(null)
        every { progressPreferences.getEpisodeProgress(seriesId, 1, 5, 1) } returns flowOf(
            WatchProgress(seriesId, "series", "Show", null, null, null, "v", 1, 5, null, 1L, 2L, lastWatched = 9_000L)
        )
        val details = ServerItemDetails(
            meta = meta(seriesId, ServerMediaKind.SERIES, "Show"),
            externalIds = TrackingExternalIds(),
            userStates = listOf(
                state(1, played = true),
                state(2, played = true),
                state(3, played = false),
                state(4, played = false, positionMs = 30_000L),
                state(5, played = false, positionMs = 10_000L),
                state(6, played = false, positionMs = 10_000L, lastPlayed = null)
            )
        )

        projection.apply(details)

        val marked = slot<List<WatchedItem>>()
        coVerify { watchedPreferences.markAsWatchedBatch(capture(marked), 1) }
        assertEquals(listOf(1 to 1), marked.captured.map { it.season to it.episode })
        coVerify { watchedPreferences.unmarkAsWatchedBatch(seriesId, listOf(1 to 3), 1) }

        val saved = slot<List<WatchProgress>>()
        coVerify { progressRepository.saveProgressBatch(capture(saved), false) }
        assertEquals(listOf(4), saved.captured.map { it.episode })
        assertEquals(30_000L, saved.captured.single().position)
        assertEquals(ServerCatalog.baseUrl(connection.id), saved.captured.single().addonBaseUrl)
    }

    @Test
    fun ignoresItemsFromUnknownConnections() = runBlocking {
        val details = ServerItemDetails(
            meta = meta(ServerItemRef("missing", "1").encode(), ServerMediaKind.MOVIE, "Film"),
            externalIds = TrackingExternalIds(),
            userStates = listOf(state(1, played = true))
        )

        projection.apply(details)

        coVerify(exactly = 0) { watchedPreferences.markAsWatchedBatch(any(), any()) }
        coVerify(exactly = 0) { progressRepository.saveProgressBatch(any(), any()) }
    }

    @Test
    fun validServerProgressPersistsThroughRealBatchWithoutRemoteWrites() = runBlocking {
        server.first.setImportWatchState(connection.id, true)
        val activeProfile = MutableStateFlow(1)
        val profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns activeProfile
        }
        val stores = mutableMapOf<String, TestPreferencesStore>()
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers {
            val key = "${firstArg<Int>()}:${secondArg<String>()}"
            stores.getOrPut(key) { TestPreferencesStore() }
        }
        val progressPreferences = WatchProgressPreferences(factory, profileManager)
        val watchedPreferences = mockk<WatchedItemsPreferences>(relaxed = true) {
            every { getWatchedEpisodesForContent(seriesId, 1) } returns flowOf(emptySet<Pair<Int, Int>>())
            every { observeAllItems(1) } returns flowOf(emptyList<WatchedItem>())
        }
        val mutationStore = mockk<WatchStateMutationStore>(relaxed = true)
        val syncService = mockk<WatchProgressSyncService>(relaxed = true)
        val authManager = mockk<AuthManager>(relaxed = true) {
            every { isAuthenticated } returns true
        }
        val traktSettings = mockk<TraktSettingsDataStore>(relaxed = true) {
            every { watchProgressSource } returns MutableStateFlow(WatchProgressSource.NUVIO_SYNC)
        }
        val repository = WatchProgressRepositoryImpl(
            watchProgressPreferences = progressPreferences,
            traktSettingsDataStore = traktSettings,
            layoutPreferenceDataStore = mockk<LayoutPreferenceDataStore>(relaxed = true),
            watchProgressSyncService = syncService,
            watchedItemsPreferences = watchedPreferences,
            watchedItemsSyncService = mockk<WatchedItemsSyncService>(relaxed = true),
            authManager = authManager,
            metaRepository = mockk<MetaRepository>(relaxed = true),
            tmdbService = mockk<TmdbService>(relaxed = true),
            profileManager = profileManager,
            trackingProgressProviders = TrackingProgressProviderRegistry(emptySet()),
            trackingHistoryWriters = TrackingHistoryWriterRegistry(emptySet()),
            mutationStore = mutationStore,
            serverWatched = mockk(relaxed = true),
            addonEventDispatcher = mockk(relaxed = true)
        )
        progressPreferences.saveProgress(
            WatchProgress(
                contentId = seriesId,
                contentType = "series",
                name = "Show",
                poster = null,
                backdrop = null,
                logo = null,
                videoId = "old",
                season = 1,
                episode = 4,
                episodeTitle = "Episode 4",
                position = 10_000L,
                duration = 60_000L,
                lastWatched = 500L
            ),
            profileId = 1
        )
        val realProjection = ServerUserStateProjection(
            catalog = mockk(relaxed = true),
            repository = server.first,
            watchProgressRepository = repository,
            watchProgressPreferences = progressPreferences,
            watchedItemsPreferences = watchedPreferences,
            profileManager = profileManager
        )

        realProjection.apply(
            ServerItemDetails(
                meta = meta(seriesId, ServerMediaKind.SERIES, "Show"),
                externalIds = TrackingExternalIds(),
                userStates = listOf(state(4, played = false, positionMs = 30_000L, lastPlayed = 1_000L))
            )
        )

        val reopened = WatchProgressPreferences(factory, profileManager)
        val saved = reopened.getAllRawEntries(1).getValue("${seriesId}_s1e4")
        assertEquals(30_000L, saved.position)
        assertEquals(60_000L, saved.duration)
        assertEquals(1_000L, saved.lastWatched)
        assertEquals(ServerCatalog.baseUrl(connection.id), saved.addonBaseUrl)
        coVerify(exactly = 0) { mutationStore.queueProgressUpserts(any(), any()) }
        coVerify(exactly = 0) { syncService.pushSingleToRemote(any(), any(), any()) }
    }
}
