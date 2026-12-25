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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeCatalogRetrySchedulerTest {

    @Test
    fun healthyFirstRowDoesNotDrainPendingCatalogs() = runTest {
        val source = addon(catalog("first"), catalog("distant"))
        val calls = mutableListOf<String>()
        val item = mockk<com.nuvio.tv.domain.model.MetaPreview>(relaxed = true) {
            every { id } returns "item1"
            every { apiType } returns "movie"
        }
        withHome(Repo { _, id ->
            flow {
                calls.add(id)
                val result = NetworkResult.Success(row(source.id, id).copy(items = listOf(item)))
                emit(result)
                emit(result)
            }
        }) { vm ->
            val key = vm.catalogKey(source.id, "movie", "distant")
            vm.pendingLazyCatalogs[key] = source to source.catalogs.last()
            startLoad(vm, source, source.catalogs.first())
            assertNull(vm.catalogSweepJob)
            assertEquals(0, vm.pendingCatalogLoads)
            assertEquals(listOf("first"), calls)
            assertTrue(key in vm.pendingLazyCatalogs)
            vm.requestLazyCatalogLoad(key)
            vm.requestLazyCatalogLoad(key)
            runCurrent()
            assertEquals(listOf("first", "distant"), calls)
            assertTrue(vm.pendingLazyCatalogs.isEmpty())
        }
    }

    private fun addon(vararg catalogs: CatalogDescriptor) = Addon(
        id = "test.addon",
        name = "Test Addon",
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = "https://addon.example",
        catalogs = catalogs.toList(),
        types = listOf(ContentType.MOVIE),
        resources = listOf(AddonResource(name = "catalog", types = listOf("movie"), idPrefixes = null))
    )

    private fun catalog(id: String, name: String = id) = CatalogDescriptor(
        type = ContentType.MOVIE,
        rawType = "movie",
        id = id,
        name = name,
        showInHome = true,
        hasExplicitShowInHome = true
    )

    private fun row(addonId: String, catalogId: String) = CatalogRow(
        addonId = addonId,
        addonName = "Test Addon",
        addonBaseUrl = "https://addon.example",
        catalogId = catalogId,
        catalogName = catalogId,
        type = ContentType.MOVIE,
        rawType = "movie",
        items = emptyList()
    )

    private fun TestScope.newViewModel(repo: CatalogRepository): HomeViewModel {
        val profileManager = mockk<com.nuvio.tv.core.profile.ProfileManager>(relaxed = true) {
            every { activeProfileReady } returns MutableStateFlow(false)
            every { activeProfileId } returns MutableStateFlow(1)
        }
        val cwEnrichmentCache =
            mockk<com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache>(relaxed = true) {
                every { cacheCleared } returns MutableStateFlow(0)
            }
        return HomeViewModel(
            episodeShuffleStore = mockk(relaxed = true),
            episodeShuffle = com.nuvio.tv.domain.model.EpisodeShuffle(),
            appContext = mockk(relaxed = true),
            addonRepository = mockk(relaxed = true),
            startupSyncService = mockk(relaxed = true),
            catalogRepository = repo,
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
    }

    private class Repo(private val flowFor: (addonId: String, catalogId: String) -> Flow<NetworkResult<CatalogRow>>) : CatalogRepository {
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

    private suspend fun TestScope.withHome(repo: CatalogRepository, block: suspend TestScope.(HomeViewModel) -> Unit) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = newViewModel(repo)
        try {
            vm.failedCatalogRetryClock = { testScheduler.currentTime }
            runCurrent()
            block(vm)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.startLoad(vm: HomeViewModel, addon: Addon, catalog: CatalogDescriptor) {
        vm.pendingCatalogLoads += 1
        vm.loadCatalogPipeline(addon, catalog, vm.catalogLoadGeneration)
        runCurrent()
    }

    @Test
    fun `successive failures back off 30 60 120 240 480 600 and cap at 600`() = runTest {
        val addon = addon(catalog("bad"))
        val calls = ArrayList<Long>()
        withHome(Repo { _, catalogId ->
            flow {
                calls += testScheduler.currentTime
                emit(NetworkResult.Error("offline"))
            }.also { if (catalogId != "bad") error("unexpected") }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            val key = vm.catalogKey(addon.id, "movie", "bad")
            startLoad(vm, addon, addon.catalogs.single())
            val expectedTimes = longArrayOf(0L, 30_000L, 90_000L, 210_000L, 450_000L, 930_000L, 1_530_000L, 2_130_000L)
            var last = 0L
            for (i in 1 until expectedTimes.size) {
                val delta = expectedTimes[i] - expectedTimes[i - 1]
                advanceTimeBy(delta - 1)
                runCurrent()
                assertEquals("not before ${expectedTimes[i]}", i, calls.size)
                advanceTimeBy(1)
                runCurrent()
                assertEquals("retry $i at exact virtual time", expectedTimes[i], calls.last())
                last = expectedTimes[i]
            }
            assertEquals(expectedTimes.toList(), calls)
            assertEquals("failures counted per key", 8, vm.failedCatalogStates[key]?.failures)
            advanceTimeBy(600_000)
            runCurrent()
            assertEquals(2_730_000L, calls.last())
            assertTrue(last > 0L)
        }
    }

    @Test
    fun `success of a healthy catalog does not reset a failing catalog backoff`() = runTest {
        val addon = addon(catalog("bad"), catalog("good"))
        val calls = ArrayList<Pair<String, Long>>()
        withHome(Repo { _, catalogId ->
            flow {
                calls += catalogId to testScheduler.currentTime
                if (catalogId == "bad") emit(NetworkResult.Error("offline"))
                else emit(NetworkResult.Success(row("test.addon", catalogId)))
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            val bad = addon.catalogs[0]
            val good = addon.catalogs[1]
            // Both initial loads fail/succeed at t=0.
            vm.pendingCatalogLoads += 2
            vm.loadCatalogPipeline(addon, bad, vm.catalogLoadGeneration)
            vm.loadCatalogPipeline(addon, good, vm.catalogLoadGeneration)
            runCurrent()
            val badKey = vm.catalogKey(addon.id, "movie", "bad")
            assertEquals(1, vm.failedCatalogStates[badKey]?.failures)
            assertFalse(vm.catalogKey(addon.id, "movie", "good") in vm.failedCatalogKeys)

            // A healthy catalog completing while the failed one waits must not reset its timer.
            advanceTimeBy(10_000)
            vm.pendingCatalogLoads += 1
            vm.loadCatalogPipeline(addon, good, vm.catalogLoadGeneration, requestedByUser = true)
            runCurrent()
            assertEquals(1, vm.failedCatalogStates[badKey]?.failures)
            advanceTimeBy(19_999)
            runCurrent()
            assertEquals("the bad catalog has not retried before 30s", 1, calls.count { it.first == "bad" })
            advanceTimeBy(1)
            runCurrent()
            assertEquals("first retry exactly at 30s", 30_000L, calls.filter { it.first == "bad" }.last().second)
            // Next retry is 60s later (90s total), not reset by the healthy catalog.
            advanceTimeBy(59_999)
            runCurrent()
            assertEquals(2, calls.count { it.first == "bad" })
            advanceTimeBy(1)
            runCurrent()
            assertEquals(90_000L, calls.filter { it.first == "bad" }.last().second)
        }
    }

    @Test
    fun `two failing catalogs are every-each retried independently and never duplicated`() = runTest {
        val addon = addon(catalog("one"), catalog("two"))
        val times = java.util.Collections.synchronizedMap(mutableMapOf<String, MutableList<Long>>())
        withHome(Repo { _, catalogId ->
            flow {
                times.getOrPut(catalogId) { java.util.Collections.synchronizedList(mutableListOf()) } += testScheduler.currentTime
                emit(NetworkResult.Error("offline"))
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            vm.pendingCatalogLoads += 2
            vm.loadCatalogPipeline(addon, addon.catalogs[0], vm.catalogLoadGeneration)
            vm.loadCatalogPipeline(addon, addon.catalogs[1], vm.catalogLoadGeneration)
            runCurrent()
            val keyOne = vm.catalogKey(addon.id, "movie", "one")
            val keyTwo = vm.catalogKey(addon.id, "movie", "two")
            assertEquals(listOf(0L), times["one"])
            assertEquals(listOf(0L), times["two"])
            assertEquals(1, vm.failedCatalogStates[keyOne]?.failures)
            assertEquals(1, vm.failedCatalogStates[keyTwo]?.failures)
            for (expected in listOf(30_000L, 90_000L, 210_000L, 450_000L)) {
                val delta = expected - (times["one"]!!.last())
                advanceTimeBy(delta - 1)
                runCurrent()
                val before = times["one"]!!.size
                assertTrue("not early at $expected", times["one"]!!.last() < expected)
                advanceTimeBy(1)
                runCurrent()
                assertEquals("one due $expected", expected, times["one"]!!.last())
                assertEquals("two due $expected", expected, times["two"]!!.last())
                assertEquals("one single retry $expected", before + 1, times["one"]!!.size)
                assertEquals("one/two same count",
                    times["one"]!!.size, times["two"]!!.size)
            }
        }
    }

    @Test
    fun `eventual recovery clears only the successful key`() = runTest {
        val addon = addon(catalog("recover"), catalog("keepFailing"))
        var recoverAttempts = 0
        val calls = ArrayList<Pair<String, Long>>()
        withHome(Repo { _, catalogId ->
            flow {
                calls += catalogId to testScheduler.currentTime
                if (catalogId == "recover") {
                    recoverAttempts++
                    if (recoverAttempts <= 2) emit(NetworkResult.Error("offline"))
                    else emit(NetworkResult.Success(row("test.addon", catalogId)))
                } else {
                    emit(NetworkResult.Error("offline"))
                }
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            vm.pendingCatalogLoads += 2
            vm.loadCatalogPipeline(addon, addon.catalogs[0], vm.catalogLoadGeneration)
            vm.loadCatalogPipeline(addon, addon.catalogs[1], vm.catalogLoadGeneration)
            runCurrent()
            val recoverKey = vm.catalogKey(addon.id, "movie", "recover")
            val keepKey = vm.catalogKey(addon.id, "movie", "keepFailing")
            // t=0 both fail; t=30 both retry; recover still fails (attempt 2), keep fails.
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, recoverAttempts)
            assertTrue(recoverKey in vm.failedCatalogKeys)
            // t=90 both retry; recover succeeds, keep keeps failing.
            advanceTimeBy(60_000); runCurrent()
            assertEquals(3, recoverAttempts)
            assertFalse(recoverKey in vm.failedCatalogKeys)
            assertNull(vm.failedCatalogStates[recoverKey])
            assertTrue(keepKey in vm.failedCatalogKeys)
            assertEquals(3, vm.failedCatalogStates[keepKey]?.failures)
            // Keep failing retries at 60s then 120s; recovered key is never requested again.
            advanceTimeBy(120_000); runCurrent() // t=210
            assertEquals(4, vm.failedCatalogStates[keepKey]?.failures)
            assertEquals(3, calls.count { it.first == "recover" })
            assertEquals(listOf(0L, 30_000L, 90_000L, 210_000L), calls.filter { it.first == "keepFailing" }.map { it.second })
        }
    }

    @Test
    fun `cancellation during a retry is not a failure and does not strand the key`() = runTest {
        val addon = addon(catalog("suspend"))
        var attempts = 0
        val times = ArrayList<Long>()
        withHome(Repo { _, _ ->
            flow {
                attempts++
                times += testScheduler.currentTime
                when (attempts) {
                    1 -> emit(NetworkResult.Error("offline"))
                    2 -> awaitCancellation()
                    else -> emit(NetworkResult.Success(row("test.addon", "suspend")))
                }
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            startLoad(vm, addon, addon.catalogs.single())
            val key = vm.catalogKey(addon.id, "movie", "suspend")
            assertEquals(1, vm.failedCatalogStates[key]?.failures)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(2, attempts)
            assertEquals(1, vm.failedCatalogStates[key]?.failures)
            val hanging = vm.activeCatalogLoadJobs.lastOrNull { it.isActive }
            assertNotNull("retry job should be running", hanging)
            hanging!!.cancelAndJoin()
            runCurrent()
            // Cancellation released ownership without incrementing failures; the same due
            // timestamp retries immediately at t=30s and succeeds.
            assertEquals(3, attempts)
            assertEquals(listOf(0L, 30_000L, 30_000L), times)
            assertNull(vm.failedCatalogStates[key])
            assertFalse(key in vm.failedCatalogKeys)
            assertEquals(0, vm.pendingCatalogLoads)
            // No further retries after success.
            advanceTimeBy(1_000_000); runCurrent()
            assertEquals(3, attempts)
        }
    }

    @Test
    fun `profile switch invalidates per-key retry timers and clears failures`() = runTest {
        val addon = addon(catalog("bad"))
        val calls = ArrayList<Long>()
        withHome(Repo { _, _ ->
            flow {
                calls += testScheduler.currentTime
                emit(NetworkResult.Error("offline"))
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            startLoad(vm, addon, addon.catalogs.single())
            assertNotNull(vm.failedCatalogRetryJob)
            assertTrue(vm.failedCatalogStates.isNotEmpty())
            vm.resetCatalogPipelineStateForProfileSwitch()
            runCurrent()
            assertTrue(vm.failedCatalogStates.isEmpty())
            assertTrue(vm.failedCatalogKeys.isEmpty())
            assertNull(vm.failedCatalogRetryJob)
            advanceTimeBy(2_000_000); runCurrent()
            assertEquals("no retries after profile switch", listOf(0L), calls)
        }
    }

    @Test
    fun `manual refresh failure advances only that key and success clears only that key`() = runTest {
        val addon = addon(catalog("a"), catalog("b"))
        var aFail = true
        val calls = ArrayList<Pair<String, Long>>()
        withHome(Repo { _, catalogId ->
            flow {
                calls += catalogId to testScheduler.currentTime
                if (catalogId == "a" && aFail) emit(NetworkResult.Error("offline"))
                else emit(NetworkResult.Success(row("test.addon", catalogId)))
            }
        }) { vm ->
            vm.addonsCache = listOf(addon)
            vm.pendingCatalogLoads += 2
            vm.loadCatalogPipeline(addon, addon.catalogs[0], vm.catalogLoadGeneration)
            vm.loadCatalogPipeline(addon, addon.catalogs[1], vm.catalogLoadGeneration)
            runCurrent()
            val a = vm.catalogKey(addon.id, "movie", "a")
            val b = vm.catalogKey(addon.id, "movie", "b")
            assertTrue(a in vm.failedCatalogKeys)
            assertFalse(b in vm.failedCatalogKeys)
            advanceTimeBy(10_000)
            // Manual refresh of a fails: confirmed failure advances its attempt/backoff.
            vm.pendingCatalogLoads += 1
            vm.loadCatalogPipeline(addon, addon.catalogs[0], vm.catalogLoadGeneration, isRefresh = true, requestedByUser = true)
            runCurrent()
            assertEquals(2, vm.failedCatalogStates[a]?.failures)
            assertEquals(10_000L + 60_000L, vm.failedCatalogStates[a]?.nextDueAtMs)
            // Manual refresh of b succeeds and doesn't touch a's state.
            vm.pendingCatalogLoads += 1
            vm.loadCatalogPipeline(addon, addon.catalogs[1], vm.catalogLoadGeneration, isRefresh = true, requestedByUser = true)
            runCurrent()
            assertEquals(2, vm.failedCatalogStates[a]?.failures)
            assertFalse(b in vm.failedCatalogKeys)
            // Manual refresh of a succeeds: clears only a; b has no failure state.
            aFail = false
            vm.pendingCatalogLoads += 1
            vm.loadCatalogPipeline(addon, addon.catalogs[0], vm.catalogLoadGeneration, isRefresh = true, requestedByUser = true)
            runCurrent()
            assertNull(vm.failedCatalogStates[a])
            assertFalse(a in vm.failedCatalogKeys)
            assertTrue(calls.count { it.first == "a" } >= 3)
            advanceTimeBy(1_000_000); runCurrent()
            assertEquals("no scheduled retry after manual success", 3, calls.count { it.first == "a" })
        }
    }
}
