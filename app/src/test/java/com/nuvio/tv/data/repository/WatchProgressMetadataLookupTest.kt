package com.nuvio.tv.data.repository

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchProgressSyncService
import com.nuvio.tv.core.sync.WatchStateMutationStore
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingHistoryWriterRegistry
import com.nuvio.tv.core.tracking.TrackingProgressProvider
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Empty/Loading-only metadata streams must continue to the next candidate, not throw. */
class WatchProgressMetadataLookupTest {
    @Test
    fun `empty metadata stream falls back to next candidate id`() = runBlocking {
        val contentId = "tmdb:12345"
        val providerProgress = MutableStateFlow(listOf(watchProgress(contentId)))
        val attemptsById = mutableMapOf<String, AtomicInteger>()
        val metaRepository = metaRepository(attemptsById) { id ->
            if (id == contentId) emptyFlow() else flowOf(NetworkResult.Success(meta("12345")))
        }
        val repository = repository(providerProgress, metaRepository)
        val emissions = Channel<List<WatchProgress>>(Channel.UNLIMITED)
        val collection = launch(Dispatchers.Default) { repository.allProgress.collect { emissions.send(it) } }
        try {
            var enriched: WatchProgress? = null
            withTimeout(5_000) {
                while (enriched == null) {
                    val list = emissions.receive()
                    enriched = list.firstOrNull { it.contentId == contentId && it.poster == "poster.jpg" }
                }
            }
            assertNotNull(enriched)
            assertEquals(1, attemptsById[contentId]?.get())
            assertEquals(1, attemptsById["12345"]?.get())
        } finally {
            collection.cancel()
        }
    }

    @Test
    fun `loading only metadata stream falls back and loading then success stops fallback`() = runBlocking {
        val fallbackId = "tmdb:loading-only"
        val fallbackNextId = "loading-only"
        val successId = "trakt:loading-then-success"
        val providerProgress = MutableStateFlow(
            listOf(watchProgress(fallbackId), watchProgress(successId))
        )
        val attemptsById = mutableMapOf<String, AtomicInteger>()
        val metaRepository = metaRepository(attemptsById) { id ->
            when (id) {
                fallbackId -> flowOf(NetworkResult.Loading)
                fallbackNextId -> flowOf(NetworkResult.Success(meta(fallbackNextId)))
                successId -> flow {
                    emit(NetworkResult.Loading)
                    emit(NetworkResult.Success(meta("loading-then-success")))
                }
                else -> flowOf(NetworkResult.Error("unexpected fallback for $id"))
            }
        }
        val repository = repository(providerProgress, metaRepository)
        val emissions = Channel<List<WatchProgress>>(Channel.UNLIMITED)
        val collection = launch(Dispatchers.Default) { repository.allProgress.collect { emissions.send(it) } }
        try {
            var enriched: List<WatchProgress>? = null
            withTimeout(5_000) {
                while (enriched == null) {
                    val list = emissions.receive()
                    if (list.count { it.poster == "poster.jpg" } == 2) enriched = list
                }
            }
            assertEquals(1, attemptsById[fallbackId]?.get())
            assertEquals(1, attemptsById[fallbackNextId]?.get())
            assertEquals(1, attemptsById[successId]?.get())
            assertEquals(null, attemptsById["loading-then-success"])
        } finally {
            collection.cancel()
        }
    }

    private fun metaRepository(
        attemptsById: MutableMap<String, AtomicInteger>,
        responseFor: (String) -> Flow<NetworkResult<Meta>>
    ): MetaRepository = mockk(relaxed = true) {
        every { getMetaFromPrimaryAddon(any(), any()) } answers {
            val id = secondArg<String>()
            attemptsById.getOrPut(id) { AtomicInteger() }.incrementAndGet()
            responseFor(id)
        }
    }

    private fun repository(
        providerProgress: MutableStateFlow<List<WatchProgress>>,
        metaRepository: MetaRepository
    ): WatchProgressRepositoryImpl {
        val activeProfile = MutableStateFlow(1)
        val profileManager = mockk<ProfileManager> { every { activeProfileId } returns activeProfile }
        val progressPreferences = mockk<WatchProgressPreferences>(relaxed = true) {
            every { observeAllProgress(1) } returns MutableStateFlow(emptyList())
        }
        val traktSettings = mockk<TraktSettingsDataStore>(relaxed = true) {
            every { watchProgressSource } returns MutableStateFlow(WatchProgressSource.SIMKL)
        }
        val repository = WatchProgressRepositoryImpl(
            watchProgressPreferences = progressPreferences,
            traktSettingsDataStore = traktSettings,
            layoutPreferenceDataStore = mockk<LayoutPreferenceDataStore>(relaxed = true),
            watchProgressSyncService = mockk<WatchProgressSyncService>(relaxed = true),
            watchedItemsPreferences = mockk<WatchedItemsPreferences>(relaxed = true),
            watchedItemsSyncService = mockk<WatchedItemsSyncService>(relaxed = true),
            authManager = mockk<AuthManager>(relaxed = true) { every { isAuthenticated } returns false },
            metaRepository = metaRepository,
            tmdbService = mockk<TmdbService>(relaxed = true),
            profileManager = profileManager,
            trackingProgressProviders = TrackingProgressProviderRegistry(setOf(FakeProgressProvider(providerProgress))),
            trackingHistoryWriters = TrackingHistoryWriterRegistry(emptySet()),
            mutationStore = mockk<WatchStateMutationStore>(relaxed = true),
            serverWatched = mockk(relaxed = true),
            addonEventDispatcher = mockk(relaxed = true)
        )
        repository.metadataRetryWindowMs = 0L
        return repository
    }

    private fun watchProgress(contentId: String) = WatchProgress(
        contentId = contentId,
        contentType = "movie",
        name = contentId,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = null,
        episode = null,
        episodeTitle = null,
        position = 30_000L,
        duration = 100_000L,
        lastWatched = 100L
    )

    private fun meta(contentId: String) = Meta(
        id = contentId,
        type = ContentType.MOVIE,
        name = "Lookup $contentId",
        poster = "poster.jpg",
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList(),
        runtime = null,
        director = emptyList(),
        cast = emptyList(),
        videos = emptyList(),
        country = null,
        awards = null,
        language = null,
        links = emptyList()
    )

    private class FakeProgressProvider(
        override val allProgress: MutableStateFlow<List<WatchProgress>>
    ) : TrackingProgressProvider {
        override val providerId = TrackingProviderId.SIMKL
        override val isAuthenticated = flowOf(true)
        override val remoteProgressLoaded = flowOf(true)
        override val nextUpSeeds = flowOf(emptyList<WatchProgress>())
        override val watchedMovieIds = flowOf(emptySet<String>())
        override val watchedItems = flowOf(emptyList<WatchedItem>())
        override fun episodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>> = flowOf(emptyMap())
        override fun airedEpisodeOrder(contentId: String): Flow<List<Pair<Int, Int>>> = flowOf(emptyList())
        override fun isWatched(contentId: String, videoId: String?, season: Int?, episode: Int?): Flow<Boolean> = flowOf(false)
        override suspend fun watchedShowEpisodes(): Map<String, Set<Pair<Int, Int>>> = emptyMap()
        override suspend fun showIdSiblings(): Map<String, Set<String>> = emptyMap()
        override suspend fun refresh(intent: TrackingRefreshIntent) = Unit
        override suspend fun removeProgress(contentId: String, season: Int?, episode: Int?) = Unit
        override fun applyOptimisticProgress(progress: WatchProgress, quiet: Boolean) = Unit
        override fun applyOptimisticRemoval(contentId: String, season: Int?, episode: Int?) = Unit
        override fun clearOptimistic() = Unit
        override fun isHiddenFromProgress(contentId: String): Boolean = false
        override suspend fun prepareNextUpSeed(progress: WatchProgress): WatchProgress = progress
    }
}
