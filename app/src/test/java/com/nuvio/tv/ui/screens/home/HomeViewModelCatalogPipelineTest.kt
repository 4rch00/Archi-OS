package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.livetv.home.mockHomeLiveRows
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Regression coverage for the catalog load lifecycle: queued cancellation cleanup, key
 * ownership, sweep/retry generation handling and profile-switch invalidation.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeViewModelCatalogPipelineTest {

    private val created = mutableListOf<HomeViewModel>()

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        created.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `cancellation while queued releases in-flight key and does not leak a permit`() = runBlocking {
        val addon = addon()
        val catalog = addon.catalogs.single()
        val gate = CompletableDeferred<Unit>()
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ ->
                flow {
                    gate.await()
                    emit(NetworkResult.Success(catalogRow()))
                }
            }
        )
        val key = viewModel.catalogKey(addon.id, catalog.apiType, catalog.id)

        repeat(5) { assertTrue(viewModel.catalogLoadSemaphore.tryAcquire()) }
        viewModel.pendingCatalogLoads = 1
        viewModel.loadCatalogPipeline(addon, catalog, viewModel.catalogLoadGeneration)

        val queued = viewModel.activeCatalogLoadJobs.single()
        assertTrue("the queued load should own its key", key in viewModel.catalogLoadInFlightKeys)

        queued.cancelAndJoin()

        assertFalse("cancelling while queued must release the key", key in viewModel.catalogLoadInFlightKeys)
        assertEquals(
            "cancelling while queued must not release a permit it never held",
            0,
            viewModel.catalogLoadSemaphore.availablePermits
        )

        repeat(5) { viewModel.catalogLoadSemaphore.release() }
        viewModel.loadCatalogPipeline(addon, catalog, viewModel.catalogLoadGeneration)
        val reload = viewModel.activeCatalogLoadJobs.single()
        assertTrue("the reload suspends inside its flow", reload.isActive)
        gate.complete(Unit)
        reload.join()
        assertFalse("a completed reload should release the key", key in viewModel.catalogLoadInFlightKeys)
    }

    @Test
    fun `a cancelled old load cannot remove a replacement load's key`() = runBlocking {
        val addon = addon()
        val catalog = addon.catalogs.single()
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ -> MutableSharedFlow<NetworkResult<CatalogRow>>() }
        )
        val key = viewModel.catalogKey(addon.id, catalog.apiType, catalog.id)

        viewModel.loadCatalogPipeline(addon, catalog, viewModel.catalogLoadGeneration)
        val first = viewModel.activeCatalogLoadJobs.single()

        viewModel.loadCatalogPipeline(addon, catalog, viewModel.catalogLoadGeneration)
        val second = viewModel.activeCatalogLoadJobs.first { it !== first }

        first.cancelAndJoin()
        assertTrue(
            "an old job must not remove the replacement job's key",
            key in viewModel.catalogLoadInFlightKeys
        )
        assertTrue("the replacement job should still be active", second.isActive)

        second.cancelAndJoin()
        assertFalse("the owning job releases its key on cleanup", key in viewModel.catalogLoadInFlightKeys)
    }

    @Test
    fun `failed final initial row still starts the lazy sweep`() = runBlocking {
        val addon = addon()
        val catalog = addon.catalogs.single()
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ ->
                flowOf<NetworkResult<CatalogRow>>(NetworkResult.Error("offline"))
            }
        )
        val key = viewModel.catalogKey(addon.id, catalog.apiType, catalog.id)

        viewModel.pendingCatalogLoads = 1
        viewModel.loadCatalogPipeline(addon, catalog, viewModel.catalogLoadGeneration)

        assertEquals(0, viewModel.pendingCatalogLoads)
        assertTrue(key in viewModel.failedCatalogKeys)
        assertFalse(viewModel.catalogsLoadInProgress)
        val sweep = viewModel.catalogSweepJob
        assertNotNull("a failed last eager row must still start the lazy sweep", sweep)
        assertTrue(sweep!!.isActive)
        assertEquals(viewModel.catalogLoadGeneration, viewModel.catalogSweepGeneration)
    }

    @Test
    fun `generation change cancels old sweep and retry jobs and clears failures`() = runBlocking {
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ -> flowOf<NetworkResult<CatalogRow>>() }
        )
        viewModel.markCatalogLoadFailed("failed-key")
        viewModel.scheduleFailedCatalogRetryPipeline()
        viewModel.startCatalogSweepPipeline()
        val oldSweep = viewModel.catalogSweepJob!!
        val oldRetry = viewModel.failedCatalogRetryJob!!
        val oldGeneration = viewModel.catalogLoadGeneration

        viewModel.loadAllCatalogsPipeline(emptyList())

        assertEquals(oldGeneration + 1, viewModel.catalogLoadGeneration)
        assertTrue(oldSweep.isCancelled)
        assertTrue(oldRetry.isCancelled)
        assertNull(viewModel.catalogSweepJob)
        assertNull(viewModel.failedCatalogRetryJob)
        assertTrue(viewModel.failedCatalogKeys.isEmpty())
        assertTrue(viewModel.catalogLoadInFlightKeys.isEmpty())
    }

    @Test
    fun `start sweep replaces an active sweep from an older generation`() = runBlocking {
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ -> flowOf<NetworkResult<CatalogRow>>() }
        )
        viewModel.catalogLoadGeneration = 1L
        viewModel.startCatalogSweepPipeline()
        val oldSweep = viewModel.catalogSweepJob!!
        assertEquals(1L, viewModel.catalogSweepGeneration)

        viewModel.catalogLoadGeneration = 2L
        viewModel.startCatalogSweepPipeline()

        val replacement = viewModel.catalogSweepJob
        assertTrue(oldSweep.isCancelled)
        assertNotNull(replacement)
        assertTrue(replacement !== oldSweep)
        assertTrue(replacement!!.isActive)
        assertEquals(2L, viewModel.catalogSweepGeneration)
    }

    @Test
    fun `loadAllCatalogsPipeline rethrows cancellation instead of reporting it as an error`() = runBlocking {
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ -> flowOf<NetworkResult<CatalogRow>>() }
        )
        val job = launch(Dispatchers.Unconfined) {
            viewModel.loadAllCatalogsPipeline(listOf(addon()))
        }
        job.cancelAndJoin()

        assertNull(
            "cancellation must not surface as a load error",
            viewModel._uiState.value.error
        )
    }

    @Test
    fun `profile switch reset cancels catalog work and clears cached catalog state`() = runBlocking {
        val viewModel = newViewModel(
            FakeCatalogRepository { _, _ -> flowOf<NetworkResult<CatalogRow>>() }
        )
        viewModel.catalogLoadGeneration = 7L
        viewModel.pendingCatalogLoads = 3
        viewModel.catalogsLoadInProgress = true
        viewModel.activeCatalogLoadSignature = "signature"
        viewModel.lastHomeCatalogRefreshAtMs = 123L
        viewModel.hasRenderedFirstCatalog = true
        viewModel.catalogLastFetchedAtMs["old"] = 99L
        viewModel.markCatalogLoadFailed("failed-key")
        viewModel.lazyLoadRequestedKeys += "lazy"
        viewModel.catalogLoadInFlightOwners["busy"] = HomeViewModel.CatalogLoadOwner(7L, 1L)
        synchronized(viewModel.catalogStateLock) {
            viewModel.catalogsMap["row"] = catalogRow()
            viewModel.catalogOrder += "row"
            viewModel.pendingLazyCatalogs["lazy"] = addon() to addon().catalogs.single()
        }
        viewModel._fullCatalogRows.value = listOf(catalogRow())
        viewModel._uiState.update {
            it.copy(catalogRows = listOf(catalogRow()), isLoading = false, error = "old profile")
        }
        viewModel.scheduleFailedCatalogRetryPipeline()
        viewModel.startCatalogSweepPipeline()
        val oldSweep = viewModel.catalogSweepJob!!
        val oldRetry = viewModel.failedCatalogRetryJob!!
        val loadJob = viewModel.viewModelScope.launch { awaitCancellation() }
        viewModel.registerCatalogLoadJob(loadJob)

        viewModel.resetCatalogPipelineStateForProfileSwitch()

        assertEquals(8L, viewModel.catalogLoadGeneration)
        assertTrue(loadJob.isCancelled)
        assertTrue(oldSweep.isCancelled)
        assertTrue(oldRetry.isCancelled)
        assertNull(viewModel.catalogSweepJob)
        assertNull(viewModel.failedCatalogRetryJob)
        assertTrue(viewModel.activeCatalogLoadJobs.isEmpty())
        assertTrue(viewModel.catalogLoadInFlightKeys.isEmpty())
        assertTrue(viewModel.failedCatalogKeys.isEmpty())
        assertTrue(viewModel.catalogLastFetchedAtMs.isEmpty())
        assertTrue(viewModel.lazyLoadRequestedKeys.isEmpty())
        assertTrue(viewModel.snapshotCatalogKeys().isEmpty())
        assertTrue(viewModel.catalogOrder.isEmpty())
        assertTrue(viewModel.pendingLazyCatalogs.isEmpty())
        assertTrue(viewModel.placeholderDescriptors.isEmpty())
        assertEquals(0, viewModel.pendingCatalogLoads)
        assertFalse(viewModel.catalogsLoadInProgress)
        assertNull(viewModel.activeCatalogLoadSignature)
        assertEquals(0L, viewModel.lastHomeCatalogRefreshAtMs)
        assertFalse(viewModel.hasRenderedFirstCatalog)
        assertTrue(viewModel._fullCatalogRows.value.isEmpty())
        assertTrue(viewModel._uiState.value.catalogRows.isEmpty())
        assertTrue(viewModel._uiState.value.isLoading)
        assertNull(viewModel._uiState.value.error)
    }

    @Test
    fun windowTracksReplacementsWithoutScrollingAndSkipsDistantRows() {
        var key = "A"
        val visited = mutableListOf<Int>()
        fun demand(lowRam: Boolean) = homeCatalogDemand(2, 3, lowRam) { index ->
            visited += index
            when (index) {
                2 -> null
                3 -> key
                else -> "row" + index
            }
        }
        assertEquals(HomeCatalogDemand(listOf("A"), listOf("row4", "row5")), demand(true))
        assertEquals(listOf(2, 3, 4, 5), visited)
        key = "B"
        assertEquals(listOf("B"), demand(true).visible)
        assertEquals(4, demand(false).ahead.size)
        assertTrue(homeCatalogDemand(-1, -1, false) { error("empty") }.ahead.isEmpty())
    }

    @Test
    fun identicalResponsesRetainIndexedRowAndMetadataChangesReplaceIt() {
        val vm = newViewModel(FakeCatalogRepository { _, _ -> flowOf<NetworkResult<CatalogRow>>() })
        val original = catalogRow()
        vm.replaceCatalogRow("key", original)
        vm.replaceCatalogRow("key", original.copy())
        assertTrue(original === vm.readCatalogRow("key"))
        vm.replaceCatalogRow("key", original.copy(catalogName = "Changed"))
        assertEquals("Changed", vm.readCatalogRow("key")?.catalogName)
    }

    @Test
    fun openingSnapshotWaitsForRefreshAfterCachedEmission() = runBlocking {
        val source = addon()
        val gate = CompletableDeferred<Unit>()
        val vm = newViewModel(FakeCatalogRepository { _, _ ->
            flow {
                emit(NetworkResult.Success(catalogRow()))
                gate.await()
                emit(NetworkResult.Success(catalogRow().copy(catalogName = "Fresh")))
            }
        })
        val key = vm.catalogKey(source.id, "movie", "top")
        val opening = OpeningCatalogLoad(listOf(key))
        vm.openingCatalogLoad = opening
        vm.pendingCatalogLoads = 1
        vm.loadCatalogPipeline(source, source.catalogs.single(), vm.catalogLoadGeneration)
        assertEquals("Top", vm.readCatalogRow(key)?.catalogName)
        assertTrue(opening.completed.isEmpty())
        gate.complete(Unit)
        assertEquals("Fresh", vm.readCatalogRow(key)?.catalogName)
        assertEquals(setOf(key), opening.completed)
        assertEquals(0, vm.pendingCatalogLoads)
    }

    private fun newViewModel(catalogRepository: CatalogRepository): HomeViewModel {
        val profileManager = mockk<com.nuvio.tv.core.profile.ProfileManager>(relaxed = true) {
            every { activeProfileReady } returns MutableStateFlow(false)
            every { activeProfileId } returns MutableStateFlow(1)
        }
        val cwEnrichmentCache =
            mockk<com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache>(relaxed = true) {
                every { cacheCleared } returns MutableStateFlow(0)
            }
        val viewModel = HomeViewModel(
            episodeShuffleStore = mockk(relaxed = true),
            episodeShuffle = com.nuvio.tv.domain.model.EpisodeShuffle(),
            appContext = mockk(relaxed = true),
            addonRepository = mockk(relaxed = true),
            startupSyncService = mockk(relaxed = true),
            catalogRepository = catalogRepository,
            watchProgressRepository = mockk(relaxed = true),
            libraryRepository = mockk(relaxed = true),
            metaRepository = mockk(relaxed = true),
            collectionsDataStore = mockk(relaxed = true),
            layoutPreferenceDataStore = mockk(relaxed = true),
            playerSettingsDataStore = mockk(relaxed = true),
            tmdbSettingsDataStore = mockk(relaxed = true),
            mdbListSettingsDataStore = mockk(relaxed = true),
            traktSettingsDataStore = mockk(relaxed = true),
            authSessionNoticeDataStore = mockk(relaxed = true),
            tmdbService = mockk(relaxed = true),
            tmdbMetadataService = mockk(relaxed = true),
            mdbListRepository = mockk(relaxed = true),
            imdbEpisodeRatingsRepository = mockk(relaxed = true),
            trailerService = mockk(relaxed = true),
            watchedSeriesStateHolder = mockk(relaxed = true),
            cwEnrichmentCache = cwEnrichmentCache,
            profileManager = profileManager,
            tvRecommendationManager = mockk(relaxed = true),
            serverCatalog = mockk(relaxed = true),
            onDemandRepository = mockk(relaxed = true),
            liveTvPreferences = mockk(relaxed = true),
            homeLiveRows = mockHomeLiveRows(),
            trailerPlayerPool = mockk(relaxed = true),
            backgroundTrailerController = mockk(relaxed = true),
            streamRepository = mockk(relaxed = true),
            directDebridResolver = mockk(relaxed = true)
        )
        created += viewModel
        return viewModel
    }

    private fun addon() = Addon(
        id = "test.addon",
        name = "Test Addon",
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = "https://addon.example",
        catalogs = listOf(
            CatalogDescriptor(
                type = ContentType.MOVIE,
                rawType = "movie",
                id = "top",
                name = "Top",
                showInHome = true,
                hasExplicitShowInHome = true
            )
        ),
        types = listOf(ContentType.MOVIE),
        resources = listOf(
            AddonResource(name = "catalog", types = listOf("movie"), idPrefixes = null)
        )
    )

    private fun catalogRow() = CatalogRow(
        addonId = "test.addon",
        addonName = "Test Addon",
        addonBaseUrl = "https://addon.example",
        catalogId = "top",
        catalogName = "Top",
        type = ContentType.MOVIE,
        rawType = "movie",
        items = emptyList()
    )

    private class FakeCatalogRepository(
        private val flowFor: (addonId: String, catalogId: String) -> Flow<NetworkResult<CatalogRow>>
    ) : CatalogRepository {
        override fun getCatalog(
            addonBaseUrl: String,
            addonId: String,
            addonName: String,
            catalogId: String,
            catalogName: String,
            type: String,
            skip: Int,
            skipStep: Int,
            extraArgs: Map<String, String>,
            supportsSkip: Boolean,
            posterScreen: CustomPosterScreen,
            forceRefresh: Boolean
        ): Flow<NetworkResult<CatalogRow>> = flowFor(addonId, catalogId)
    }
}
