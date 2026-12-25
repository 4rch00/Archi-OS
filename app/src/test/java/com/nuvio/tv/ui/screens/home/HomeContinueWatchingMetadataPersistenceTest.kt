package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchProgressSyncService
import com.nuvio.tv.core.sync.WatchStateMutationStore
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tmdb.TmdbService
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
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeContinueWatchingMetadataPersistenceTest {
    private val activeProfile = MutableStateFlow(1)
    private val profileManager: ProfileManager = mockk()
    private val stores = mutableMapOf<String, TestPreferencesStore>()
    private val factory: ProfileDataStoreFactory = mockk()
    private val mutationStore: WatchStateMutationStore = mockk(relaxed = true)
    private val syncService: WatchProgressSyncService = mockk(relaxed = true)
    private val watchedPreferences: WatchedItemsPreferences = mockk(relaxed = true)
    private val progressPreferences: WatchProgressPreferences
    private val repository: WatchProgressRepositoryImpl

    init {
        every { profileManager.activeProfileId } returns activeProfile
        every { factory.get(any(), any()) } answers {
            val key = "${firstArg<Int>()}:${secondArg<String>()}"
            stores.getOrPut(key) { TestPreferencesStore() }
        }
        progressPreferences = WatchProgressPreferences(factory, profileManager)
        val traktSettings = mockk<TraktSettingsDataStore>(relaxed = true) {
            every { watchProgressSource } returns MutableStateFlow(WatchProgressSource.NUVIO_SYNC)
        }
        val authManager = mockk<AuthManager>(relaxed = true) {
            every { isAuthenticated } returns false
        }
        repository = WatchProgressRepositoryImpl(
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
    }

    @Test
    fun `stale home enrichment cannot roll back newer position source or timestamps`() = runBlocking {
        val initial = movie(position = 864_000L, lastWatched = 100L, name = "Old")
        progressPreferences.saveProgress(initial, profileId = 1)
        val latest = initial.copy(
            position = 3_600_000L,
            lastWatched = 200L,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK,
            progressPercent = 50f,
            traktPlaybackId = 77L,
            traktMovieId = 55
        )
        progressPreferences.saveProgress(latest, profileId = 1)
        val staleEnrichment = initial.copy(
            name = "Enriched Movie",
            poster = "poster.jpg",
            backdrop = "backdrop.jpg",
            logo = "logo.png"
        )

        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEnrichment),
            visibleItems = listOf(ContinueWatchingItem.InProgress(staleEnrichment)),
            pipelineProfileId = 1
        )

        val stored = reopenedPreferences().getAllRawEntries(1).getValue(MOVIE)
        assertEquals(3_600_000L, stored.position)
        assertEquals(DURATION, stored.duration)
        assertEquals(200L, stored.lastWatched)
        assertEquals(WatchProgress.SOURCE_TRAKT_PLAYBACK, stored.source)
        assertEquals(50f, stored.progressPercent ?: -1f, 0f)
        assertEquals(77L, stored.traktPlaybackId ?: -1L)
        assertEquals(55, stored.traktMovieId ?: -1)
        assertFalse(stored.isCompleted())
        assertEquals("Enriched Movie", stored.name)
        assertEquals("poster.jpg", stored.poster)
        assertEquals("backdrop.jpg", stored.backdrop)
        assertEquals("logo.png", stored.logo)
        assertNoRemoteWrites()
    }

    @Test
    fun `stale home enrichment cannot undo manual completion`() = runBlocking {
        val initial = movie(position = 864_000L, lastWatched = 100L, name = "Old")
        val completion = initial.copy(
            position = DURATION,
            duration = DURATION,
            lastWatched = 300L,
            progressPercent = 100f
        )
        progressPreferences.saveProgress(initial, profileId = 1)
        progressPreferences.saveProgress(completion, profileId = 1)
        val staleEnrichment = initial.copy(name = "Enriched", poster = "poster.jpg")

        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEnrichment),
            visibleItems = listOf(ContinueWatchingItem.InProgress(staleEnrichment)),
            pipelineProfileId = 1
        )

        val stored = reopenedPreferences().getAllRawEntries(1).getValue(MOVIE)
        assertEquals(DURATION, stored.position)
        assertEquals(DURATION, stored.duration)
        assertEquals(300L, stored.lastWatched)
        assertEquals(100f, stored.progressPercent ?: -1f, 0f)
        assertTrue(stored.isCompleted())
        assertEquals("Enriched", stored.name)
        assertEquals("poster.jpg", stored.poster)
        assertNoRemoteWrites()
    }

    @Test
    fun `stale home enrichment cannot recreate a removed item`() = runBlocking {
        val initial = movie(position = 864_000L, lastWatched = 100L, name = "Old")
        progressPreferences.saveProgress(initial, profileId = 1)
        progressPreferences.removeProgress(MOVIE, profileId = 1)
        val staleEnrichment = initial.copy(name = "Enriched", poster = "poster.jpg")

        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEnrichment),
            visibleItems = listOf(ContinueWatchingItem.InProgress(staleEnrichment)),
            pipelineProfileId = 1
        )

        assertEquals(emptySet<String>(), reopenedPreferences().getAllRawEntries(1).keys)
        assertNoRemoteWrites()
    }

    @Test
    fun `stale home enrichment cannot match sibling episode or recreate removed episode`() = runBlocking {
        val ep1 = episode(1, position = 864_000L, lastWatched = 100L, name = "Old E1")
        val ep2 = episode(
            2,
            position = 2_160_000L,
            lastWatched = 200L,
            name = "Old E2",
            poster = "ep2-old.jpg",
            episodeTitle = "Old ep2"
        )
        progressPreferences.saveProgress(ep1, profileId = 1)
        progressPreferences.saveProgress(ep2, profileId = 1)
        val staleEp1 = ep1.copy(
            name = "Enriched E1",
            poster = "ep1.jpg",
            episodeTitle = "Episode 1"
        )

        // Only sibling ep2 is visible: contentId alone must not match ep1.
        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEp1),
            visibleItems = listOf(ContinueWatchingItem.InProgress(ep2)),
            pipelineProfileId = 1
        )
        val afterVisibility = reopenedPreferences().getAllRawEntries(1)
        assertEquals(ep1, afterVisibility.getValue("${SHOW}_s1e1"))
        assertEquals(ep2, afterVisibility.getValue("${SHOW}_s1e2"))

        // ep1 is removed while ep2 stays visible; an old ep1 enrichment must not recreate it.
        progressPreferences.removeProgress(SHOW, season = 1, episode = 1, profileId = 1)
        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEp1),
            visibleItems = listOf(ContinueWatchingItem.InProgress(ep2)),
            pipelineProfileId = 1
        )
        val afterRemoval = reopenedPreferences().getAllRawEntries(1)
        assertFalse("${SHOW}_s1e1" in afterRemoval)
        assertEquals(ep2, afterRemoval.getValue("${SHOW}_s1e2"))
        assertNoRemoteWrites()
    }

    @Test
    fun `stale home enrichment writes only originating profile after profile switch`() = runBlocking {
        val first = movie(position = 864_000L, lastWatched = 100L, name = "Old P1")
        val second = movie(
            position = 5_040_000L,
            lastWatched = 400L,
            name = "Old P2",
            poster = "p2-old.jpg"
        )
        progressPreferences.saveProgress(first, profileId = 1)
        progressPreferences.saveProgress(second, profileId = 2)
        activeProfile.value = 2
        val staleFirst = first.copy(name = "Enriched P1", poster = "p1.jpg")

        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleFirst),
            visibleItems = listOf(ContinueWatchingItem.InProgress(staleFirst)),
            pipelineProfileId = 1
        )

        val reopened = reopenedPreferences()
        val storedFirst = reopened.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(864_000L, storedFirst.position)
        assertEquals(100L, storedFirst.lastWatched)
        assertEquals("Enriched P1", storedFirst.name)
        assertEquals("p1.jpg", storedFirst.poster)
        val storedSecond = reopened.getAllRawEntries(2).getValue(MOVIE)
        assertEquals(second, storedSecond)
        assertNoRemoteWrites()
    }

    @Test
    fun `home enrichment metadata updates exact existing episode without touching sibling`() = runBlocking {
        val ep1 = episode(1, position = 864_000L, lastWatched = 100L, name = "Old E1")
        val ep2 = episode(2, position = 2_160_000L, lastWatched = 200L, name = "Old E2")
        progressPreferences.saveProgress(ep1, profileId = 1)
        progressPreferences.saveProgress(ep2, profileId = 1)
        val staleEp1 = ep1.copy(name = "Enriched E1", poster = "ep1.jpg")

        persistLocalContinueWatchingProgress(
            repository = repository,
            localItems = listOf(staleEp1),
            visibleItems = listOf(ContinueWatchingItem.InProgress(staleEp1)),
            pipelineProfileId = 1
        )

        val stored = reopenedPreferences().getAllRawEntries(1)
        val storedEp1 = stored.getValue("${SHOW}_s1e1")
        assertNotNull(storedEp1)
        assertEquals(ep1.position, storedEp1.position)
        assertEquals(ep1.lastWatched, storedEp1.lastWatched)
        assertEquals("Enriched E1", storedEp1.name)
        assertEquals("ep1.jpg", storedEp1.poster)
        assertEquals(ep2, stored.getValue("${SHOW}_s1e2"))
        assertNoRemoteWrites()
    }

    private suspend fun assertNoRemoteWrites() {
        coVerify(exactly = 0) { mutationStore.queueProgressUpserts(any(), any()) }
        coVerify(exactly = 0) { mutationStore.queueWatchedUpserts(any(), any()) }
        coVerify(exactly = 0) { mutationStore.queueProgressDeletes(any(), any()) }
        coVerify(exactly = 0) { syncService.pushSingleToRemote(any(), any(), any()) }
        coVerify(exactly = 0) { watchedPreferences.markAsWatchedBatch(any(), any()) }
    }

    private fun reopenedPreferences(): WatchProgressPreferences =
        WatchProgressPreferences(factory, profileManager)

    private fun movie(
        position: Long,
        lastWatched: Long,
        name: String,
        poster: String? = null
    ) = WatchProgress(
        contentId = MOVIE,
        contentType = "movie",
        name = name,
        poster = poster,
        backdrop = null,
        logo = null,
        videoId = MOVIE,
        season = null,
        episode = null,
        episodeTitle = null,
        position = position,
        duration = DURATION,
        lastWatched = lastWatched
    )

    private fun episode(
        episode: Int,
        position: Long,
        lastWatched: Long,
        name: String,
        poster: String? = null,
        episodeTitle: String? = null
    ) = WatchProgress(
        contentId = SHOW,
        contentType = "series",
        name = name,
        poster = poster,
        backdrop = null,
        logo = null,
        videoId = "$SHOW:1:$episode",
        season = 1,
        episode = episode,
        episodeTitle = episodeTitle,
        position = position,
        duration = DURATION,
        lastWatched = lastWatched
    )

    private companion object {
        const val MOVIE = "tt0000001"
        const val SHOW = "tt1000001"
        const val DURATION = 7_200_000L
    }
}
