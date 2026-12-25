package com.nuvio.tv.data.repository

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchProgressSyncService
import com.nuvio.tv.core.sync.WatchStateMutationStore
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tracking.TrackingHistoryWriterRegistry
import com.nuvio.tv.core.tracking.TrackingProgressProvider
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterization coverage for the verified official/fork tracking behavior, plus the #113
 * position-only local recovery exception. Linked providers decide watched state; local progress
 * is only projected for content the provider does not own.
 */
class WatchProgressReconciliationRepositoryTest {

    @Test
    fun `position only save stays local and never invents percent completion or provider writes`() = runBlocking {
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(
            source = WatchProgressSource.TRAKT,
            provider = provider,
            authenticated = true
        )
        val repository = env.newRepository()
        env.awaitProviderActive(repository)

        repository.saveProgress(
            progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
            profileId = 1,
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(0L, stored.duration)
        assertNull(stored.progressPercent)
        assertTrue(stored.isInProgress())
        assertFalse(stored.isCompleted())

        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }
        verify(exactly = 0) { provider.mock.applyOptimisticProgress(any(), any()) }
        coVerify(exactly = 0) { env.syncService.pushSingleToRemote(any(), any(), any()) }
    }

    @Test
    fun `position only save reuses an existing reliable duration and resumes normal sync`() = runBlocking {
        val env = TestEnv()
        val repository = env.newRepository()
        val duration = 7_200_000L
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = 60_000L, duration = duration, lastWatched = 50L),
            profileId = 1
        )

        repository.saveProgress(
            progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
            profileId = 1,
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(duration, stored.duration)
        assertNull(stored.progressPercent)
        assertFalse(stored.isCompleted())
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { entries ->
                    val saved = entries.getValue(MOVIE)
                    saved.position == 120_000L && saved.duration == duration
                },
                1
            )
        }
    }

    @Test
    fun `position only save does not overwrite a newer manual completion`() = runBlocking {
        val env = TestEnv()
        val repository = env.newRepository()
        val duration = 7_200_000L
        val manualCompleted = progress(
            MOVIE,
            position = duration,
            duration = duration,
            lastWatched = 200L,
            progressPercent = 100f
        )
        env.progressPreferences.saveProgress(manualCompleted, profileId = 1)

        repository.saveProgress(
            progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
            profileId = 1,
            syncRemote = true
        )

        assertEquals(manualCompleted, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }
    }

    @Test
    fun `normal syncable save is not suppressed by an older or newer local timestamp`() = runBlocking {
        val env = TestEnv(authenticated = true)
        val repository = env.newRepository()
        val duration = 7_200_000L
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = 300_000L, duration = duration, lastWatched = 999L),
            profileId = 1
        )

        repository.saveProgress(
            progress(MOVIE, position = 120_000L, duration = duration, lastWatched = 100L),
            profileId = 1,
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(100L, stored.lastWatched)
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.getValue(MOVIE).position == 120_000L },
                1
            )
        }
        coVerify(timeout = 2_000, exactly = 1) { env.syncService.pushSingleToRemote(any(), any(), 1) }
    }

    @Test
    fun `position only progress survives restart and later valid duration syncs normally`() = runBlocking {
        val env = TestEnv(authenticated = true)
        val repository = env.newRepository()
        val duration = 7_200_000L
        repository.saveProgress(
            progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
            profileId = 1,
            syncRemote = false
        )

        val restarted = env.newRepository(env.newProgressPreferences())
        val resumed = restarted.getProgress(MOVIE, 1).first()!!
        assertEquals(120_000L, resumed.position)
        assertEquals(0L, resumed.duration)
        assertTrue(resumed.isInProgress())
        assertEquals(120_000L, resumed.resolveResumePosition(actualDuration = duration))
        assertEquals(120_000L, resumed.resolveResumePosition(actualDuration = 0L))

        restarted.saveProgress(
            progress(MOVIE, position = 180_000L, duration = duration, lastWatched = 200L),
            profileId = 1,
            syncRemote = true
        )

        val afterRestart = env.newRepository(env.newProgressPreferences())
        val updated = afterRestart.getProgress(MOVIE, 1).first()!!
        assertEquals(180_000L, updated.position)
        assertEquals(duration, updated.duration)
        assertTrue(updated.isInProgress())
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.getValue(MOVIE).position == 180_000L },
                1
            )
        }
    }

    @Test
    fun `batch save keeps invalid or position only entries local while filtering remote queue`() = runBlocking {
        val env = TestEnv()
        val repository = env.newRepository()
        repository.saveProgressBatch(
            listOf(
                progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
                progress("tt0000002", position = 200_000L, duration = 7_200_000L, lastWatched = 100L)
            ),
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1)
        assertEquals(120_000L, stored.getValue(MOVIE).position)
        assertEquals(200_000L, stored.getValue("tt0000002").position)
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.keys == setOf("tt0000002") },
                1
            )
        }
    }

    @Test
    fun `batch position only rejects stale and equal time writes over manual completion`() = runBlocking {
        val duration = 7_200_000L
        val env = TestEnv(authenticated = true)
        val repository = env.newRepository()
        val completion = progress(
            MOVIE,
            position = duration,
            duration = duration,
            lastWatched = 200L,
            progressPercent = 100f
        )
        env.progressPreferences.saveProgress(completion, profileId = 1)

        repository.saveProgressBatch(
            listOf(
                progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
                progress(MOVIE, position = 180_000L, duration = 0L, lastWatched = 200L)
            ),
            syncRemote = true
        )

        assertEquals(completion, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }
        coVerify(exactly = 0) { env.syncService.pushSingleToRemote(any(), any(), any()) }
    }

    @Test
    fun `batch position only newer partial replay reuses trusted duration and syncs normally`() = runBlocking {
        val duration = 7_200_000L
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        env.progressPreferences.saveProgress(
            progress(
                MOVIE,
                position = duration,
                duration = duration,
                lastWatched = 200L,
                progressPercent = 100f
            ),
            profileId = 1
        )

        val replay = progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 300L)
        repository.saveProgressBatch(listOf(replay), syncRemote = true)

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(duration, stored.duration)
        assertEquals(300L, stored.lastWatched)
        assertFalse(stored.isCompleted())
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { entries ->
                    val saved = entries.getValue(MOVIE)
                    saved.position == 120_000L &&
                        saved.duration == duration &&
                        saved.lastWatched == 300L
                },
                1
            )
        }
        verify(exactly = 1) {
            provider.mock.applyOptimisticProgress(
                match { saved ->
                    saved.position == 120_000L &&
                        saved.duration == duration &&
                        saved.lastWatched == 300L
                },
                false
            )
        }
    }

    @Test
    fun `batch unknown duration without valid percent stays local even on linked provider`() = runBlocking {
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        val valid = progress("tt0000002", position = 200_000L, duration = 7_200_000L, lastWatched = 100L)

        repository.saveProgressBatch(
            listOf(
                progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
                valid
            ),
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1)
        assertEquals(120_000L, stored.getValue(MOVIE).position)
        assertEquals(0L, stored.getValue(MOVIE).duration)
        assertEquals(valid, stored.getValue("tt0000002"))
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.keys == setOf("tt0000002") },
                1
            )
        }
        verify(exactly = 1) {
            provider.mock.applyOptimisticProgress(match { it.contentId == "tt0000002" }, false)
        }
        verify(exactly = 0) {
            provider.mock.applyOptimisticProgress(match { it.contentId == MOVIE }, any())
        }
    }

    @Test
    fun `batch position only never reuses an incompatible trusted duration`() = runBlocking {
        val env = TestEnv(authenticated = true)
        val repository = env.newRepository()
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = 50_000L, duration = 100_000L, lastWatched = 50L),
            profileId = 1
        )

        repository.saveProgressBatch(
            listOf(progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L)),
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(0L, stored.duration)
        assertEquals(100L, stored.lastWatched)
        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }
    }

    @Test
    fun `batch position only progress stays local until a later reliable duration arrives`() = runBlocking {
        val duration = 7_200_000L
        val env = TestEnv(authenticated = true)
        val first = env.newRepository()
        first.saveProgressBatch(
            listOf(progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L)),
            syncRemote = true
        )
        assertEquals(0L, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE).duration)
        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }

        val restarted = env.newRepository(env.newProgressPreferences())
        restarted.saveProgressBatch(
            listOf(progress(MOVIE, position = 180_000L, duration = duration, lastWatched = 200L)),
            syncRemote = true
        )

        val stored = env.newProgressPreferences().getAllRawEntries(1).getValue(MOVIE)
        assertEquals(180_000L, stored.position)
        assertEquals(duration, stored.duration)
        assertEquals(200L, stored.lastWatched)
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { entries ->
                    val saved = entries.getValue(MOVIE)
                    saved.position == 180_000L && saved.duration == duration
                },
                1
            )
        }
    }

    @Test
    fun `batch rejects malformed samples while valid mixed records still persist and sync`() = runBlocking {
        val duration = 7_200_000L
        val env = TestEnv()
        val repository = env.newRepository()
        val existing = progress(MOVIE, position = 3_600_000L, duration = duration, lastWatched = 100L)
        env.progressPreferences.saveProgress(existing, profileId = 1)
        val malformedSameKey = progress(MOVIE, position = -1L, duration = duration, lastWatched = 200L)
        val malformedNegativeDuration = progress("ttBad1", position = 120_000L, duration = -5L, lastWatched = 200L)
        val malformedNaNPercent = progress(
            "ttBad2",
            position = 120_000L,
            duration = 0L,
            lastWatched = 200L,
            progressPercent = Float.NaN
        )
        val malformedNegativePercent = progress(
            "ttBad3",
            position = 120_000L,
            duration = 0L,
            lastWatched = 200L,
            progressPercent = -1f
        )
        val malformedPastDuration = progress(
            "ttBad4",
            position = 120_000L,
            duration = 100_000L,
            lastWatched = 200L,
            progressPercent = 10f
        )
        val malformedOutOfRange = progress(
            "ttBad5",
            position = 120_000L,
            duration = 1_000_000_000_000L,
            lastWatched = 200L
        )
        val valid = progress("ttValid", position = 120_000L, duration = duration, lastWatched = 200L)

        repository.saveProgressBatch(
            listOf(
                malformedSameKey,
                malformedNegativeDuration,
                malformedNaNPercent,
                malformedNegativePercent,
                malformedPastDuration,
                malformedOutOfRange,
                valid
            ),
            syncRemote = true
        )

        val stored = env.progressPreferences.getAllRawEntries(1)
        assertEquals(existing, stored.getValue(MOVIE))
        assertEquals(setOf(MOVIE, "ttValid"), stored.keys)
        assertEquals(valid, stored.getValue("ttValid"))
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.keys == setOf("ttValid") },
                1
            )
        }
    }

    @Test
    fun `batch rejects negative percent with duration but keeps percentage only progress`() = runBlocking {
        val env = TestEnv()
        val invalid = progress(MOVIE, position = 100L, duration = 500L, lastWatched = 100L, progressPercent = -1f)
        val valid = progress("ttValid", position = 0L, duration = 0L, lastWatched = 200L, progressPercent = 25f)
        env.newRepository().saveProgressBatch(listOf(invalid, valid), syncRemote = true)
        assertEquals(mapOf("ttValid" to valid), env.progressPreferences.getAllRawEntries(1))
        coVerify(exactly = 1) { env.mutationStore.queueProgressUpserts(mapOf("ttValid" to valid), 1) }
    }

    @Test
    fun `batch completion superseded by replay only publishes the replay`() = runBlocking {
        val duration = 7_200_000L
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        val completed = progress(MOVIE, position = duration, duration = duration, lastWatched = 100L)
        val replay = progress(MOVIE, position = 240_000L, duration = duration, lastWatched = 200L)
        repository.saveProgressBatch(listOf(completed, replay), syncRemote = true)
        assertEquals(replay, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 0) { env.mutationStore.queueWatchedUpserts(any(), any()) }
        verify(exactly = 1) { provider.mock.applyOptimisticProgress(any(), any()) }
        verify { provider.mock.applyOptimisticProgress(replay, false) }
    }

    @Test
    fun `batch duplicate keys deterministically keep the last accepted record`() = runBlocking {
        val duration = 7_200_000L
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        val first = progress(MOVIE, position = 120_000L, duration = duration, lastWatched = 100L)
        val second = progress(MOVIE, position = 240_000L, duration = duration, lastWatched = 100L)

        repository.saveProgressBatch(listOf(first, second), syncRemote = true)

        assertEquals(second, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { entries -> entries.getValue(MOVIE).position == 240_000L },
                1
            )
        }
        verify(exactly = 1) {
            provider.mock.applyOptimisticProgress(match { it.position == 240_000L }, false)
        }
    }

    @Test
    fun `batch duplicate keys guard stale position only against an earlier accepted entry`() = runBlocking {
        val duration = 7_200_000L
        val env = TestEnv(authenticated = true)
        val repository = env.newRepository()
        val completion = progress(
            MOVIE,
            position = duration,
            duration = duration,
            lastWatched = 200L,
            progressPercent = 100f
        )
        val staleEqualTime = progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 200L)

        repository.saveProgressBatch(listOf(completion, staleEqualTime), syncRemote = true)

        assertEquals(completion, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { entries ->
                    val saved = entries.getValue(MOVIE)
                    saved.position == duration && saved.lastWatched == 200L
                },
                1
            )
        }
    }

    @Test
    fun `batch rejected records never queue or reach linked provider optimistic state`() = runBlocking {
        val duration = 7_200_000L
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        val completion = progress(
            MOVIE,
            position = duration,
            duration = duration,
            lastWatched = 200L,
            progressPercent = 100f
        )
        env.progressPreferences.saveProgress(completion, profileId = 1)

        repository.saveProgressBatch(
            listOf(
                progress(MOVIE, position = 120_000L, duration = 0L, lastWatched = 100L),
                progress(MOVIE, position = 180_000L, duration = 0L, lastWatched = 200L),
                progress(MOVIE, position = -1L, duration = duration, lastWatched = 300L)
            ),
            syncRemote = true
        )

        assertEquals(completion, env.progressPreferences.getAllRawEntries(1).getValue(MOVIE))
        coVerify(exactly = 0) { env.mutationStore.queueProgressUpserts(any(), any()) }
        coVerify(exactly = 0) { env.mutationStore.queueWatchedUpserts(any(), any()) }
        verify(exactly = 0) { provider.mock.applyOptimisticProgress(any(), any()) }
        coVerify(exactly = 0) { env.syncService.pushSingleToRemote(any(), any(), any()) }
    }

    @Test
    fun `batch valid syncable writes ignore older timestamps and syncRemote false stays silent`() = runBlocking {
        val duration = 7_200_000L
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL)))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider, authenticated = true)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = 300_000L, duration = duration, lastWatched = 999L),
            profileId = 1
        )
        val incoming = progress(MOVIE, position = 120_000L, duration = duration, lastWatched = 100L)

        repository.saveProgressBatch(listOf(incoming), syncRemote = true)

        val stored = env.progressPreferences.getAllRawEntries(1).getValue(MOVIE)
        assertEquals(120_000L, stored.position)
        assertEquals(100L, stored.lastWatched)
        coVerify(exactly = 1) {
            env.mutationStore.queueProgressUpserts(
                match { it.getValue(MOVIE).position == 120_000L },
                1
            )
        }
        verify(exactly = 1) {
            provider.mock.applyOptimisticProgress(match { it.position == 120_000L }, false)
        }

        val silent = progress("ttSilent", position = 240_000L, duration = duration, lastWatched = 50L)
        repository.saveProgressBatch(listOf(silent), syncRemote = false)

        val silentStored = env.progressPreferences.getAllRawEntries(1).getValue("ttSilent")
        assertEquals(silent, silentStored)
        coVerify(exactly = 1) { env.mutationStore.queueProgressUpserts(any(), any()) }
        verify(exactly = 1) { provider.mock.applyOptimisticProgress(any(), any()) }
        coVerify(exactly = 0) { env.syncService.pushSingleToRemote(any(), any(), any()) }
    }

    @Test
    fun `local only watched movie hides on active partial replay and returns when completed`() = runBlocking {
        val env = TestEnv()
        val duration = 7_200_000L
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = duration, duration = duration, lastWatched = 20L, progressPercent = 100f),
            profileId = 1
        )
        val repository = env.newRepository()
        assertTrue(MOVIE in repository.observeWatchedMovieIds().first())
        assertTrue(repository.isWatched(MOVIE).first())

        repository.saveProgress(
            progress(MOVIE, position = 864_000L, duration = duration, lastWatched = 40L),
            profileId = 1,
            syncRemote = false
        )
        assertFalse(withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { MOVIE !in it }
        } == null)
        assertFalse(repository.isWatched(MOVIE).first())
        assertTrue(repository.getProgress(MOVIE, 1).first()!!.isInProgress())

        repository.saveProgress(
            progress(MOVIE, position = duration, duration = duration, lastWatched = 60L, progressPercent = 100f),
            profileId = 1,
            syncRemote = false
        )
        assertTrue(withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { MOVIE in it }
        } != null)
        assertTrue(repository.isWatched(MOVIE).first())
    }

    @Test
    fun `linked provider movie watched state is provider driven and pending marks remain additive`() = runBlocking {
        val duration = 7_200_000L
        val providerPlayback = progress(
            MOVIE,
            position = 720_000L,
            duration = duration,
            lastWatched = 10L,
            progressPercent = 10f,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK
        )
        val provider = ProviderStub(
            watchedIds = MutableStateFlow(setOf(SENTINEL, MOVIE)),
            progress = MutableStateFlow(listOf(providerPlayback)),
            watchedItemsFlow = MutableStateFlow(
                listOf(WatchedItem(MOVIE, "movie", "Movie", null, null, watchedAt = 30L))
            )
        )
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
        env.progressPreferences.saveProgress(
            progress(MOVIE, position = 1_440_000L, duration = duration, lastWatched = 40L),
            profileId = 1
        )
        env.progressPreferences.saveProgress(
            progress("ttLocalOnly", position = 600_000L, duration = duration, lastWatched = 20L),
            profileId = 1
        )
        val repository = env.newRepository()
        env.awaitProviderActive(repository)

        // Verified upstream: linked movie IDs and pending marks decide watched state.
        val watchedIds = repository.observeWatchedMovieIds().first()
        assertTrue(MOVIE in watchedIds)
        assertFalse("ttLocalOnly" in watchedIds)
        assertTrue(repository.isWatched(MOVIE).first())
        assertFalse(repository.isWatched("ttLocalOnly").first())

        // Verified upstream provider reads return provider progress; local is only projected when retained.
        val providerProgress = repository.getProgress(MOVIE, 1).first()!!
        assertEquals(providerPlayback, providerProgress)
        assertEquals(listOf(providerPlayback), repository.allProgress.first())
        assertNotNull(repository.continueWatching.first().firstOrNull { it.contentId == MOVIE })

        val pendingId = "ttPending"
        repository.markAsCompleted(
            progress(pendingId, position = duration, duration = duration, lastWatched = 0L, progressPercent = 100f),
            profileId = 1,
            broadcastTrackingHistory = false
        )
        val withPending = withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { pendingId in it }
        }
        assertNotNull(withPending)
        assertTrue(pendingId in withPending!!)
    }

    @Test
    fun `conflicting provider playback local replay and history remain provider driven`() = runBlocking {
        val duration = 7_200_000L
        val providerPlayback = progress(
            MOVIE,
            position = 720_000L,
            duration = duration,
            lastWatched = 10L,
            progressPercent = 10f,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK
        )
        listOf(0L, 1_440_000L, 2_880_000L).forEach { localPosition ->
            val provider = ProviderStub(
                watchedIds = MutableStateFlow(setOf(SENTINEL, MOVIE)),
                progress = MutableStateFlow(listOf(providerPlayback)),
                watchedItemsFlow = MutableStateFlow(
                    listOf(WatchedItem(MOVIE, "movie", "Movie", null, null, watchedAt = 30L))
                )
            )
            val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
            if (localPosition > 0L) {
                env.progressPreferences.saveProgress(
                    progress(MOVIE, position = localPosition, duration = duration, lastWatched = 40L),
                    profileId = 1
                )
            }
            val repository = env.newRepository()
            env.awaitProviderActive(repository)

            assertTrue(MOVIE in repository.observeWatchedMovieIds().first())
            assertTrue(repository.isWatched(MOVIE).first())
            assertEquals(providerPlayback, repository.getProgress(MOVIE, 1).first())
            assertEquals(listOf(providerPlayback), repository.allProgress.first())
            assertNotNull(repository.continueWatching.first().firstOrNull { it.contentId == MOVIE })
        }
    }

    @Test
    fun `linked provider episode state is delegated to provider and sibling episodes stay exact`() = runBlocking {
        val duration = 2_400_000L
        val show = "tt1000001"
        val providerPartial = episodeProgress(show, 1, 2, 240_000L, duration, 10L, 10f, WatchProgress.SOURCE_TRAKT_PLAYBACK)
        val localReplay = providerPartial.copy(
            position = 960_000L,
            progressPercent = null,
            source = WatchProgress.SOURCE_LOCAL,
            lastWatched = 40L
        )
        val localSibling = episodeProgress(show, 1, 3, 1_200_000L, duration, 50L)
        val provider = ProviderStub(
            watchedIds = MutableStateFlow(setOf(SENTINEL)),
            episodeProgressFlow = MutableStateFlow(mapOf((1 to 2) to providerPartial)),
            episodeWatchedByEpisode = MutableStateFlow(mapOf((1 to 2) to true, (1 to 3) to false))
        )
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
        env.progressPreferences.saveProgress(localReplay, profileId = 1)
        env.progressPreferences.saveProgress(localSibling, profileId = 1)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)

        assertTrue(repository.isWatched(show, season = 1, episode = 2).first())
        assertFalse(repository.isWatched(show, season = 1, episode = 3).first())
        assertEquals(providerPartial, repository.getEpisodeProgress(show, 1, 2, 1).first())
        // Verified upstream provider branch owns linked episode projection: local sibling is not
        // injected into a provider-backed episode map. The provider flow emits an initial empty
        // map from onStart before the provider's episode map arrives.
        assertNull(repository.getEpisodeProgress(show, 1, 3, 1).first())
        val allEpisodes = withTimeoutOrNull(TIMEOUT_MS) {
            repository.getAllEpisodeProgress(show, 1).first { it.containsKey(1 to 2) }
        }
        assertNotNull(allEpisodes)
        assertEquals(setOf(1 to 2), allEpisodes!!.keys)
        assertEquals(providerPartial, allEpisodes[1 to 2])
    }

    @Test
    fun `pending manual marks and optimistic overrides preserve original id spelling`() = runBlocking {
        val provider = ProviderStub(watchedIds = MutableStateFlow(setOf(SENTINEL, "TT100")))
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)

        repository.applyOptimisticWatchedMovie(setOf("OptCase"), add = true)
        val withAdd = withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { "OptCase" in it }
        }
        assertNotNull(withAdd)
        assertTrue("OptCase" in withAdd!!)

        repository.applyOptimisticWatchedMovie(setOf("TT100"), add = false)
        val withRemove = withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { "TT100" !in it }
        }
        assertNotNull(withRemove)
        assertFalse("TT100" in withRemove!!)
        assertTrue("OptCase" in withRemove)
    }

    @Test
    fun `provider watched movie ids preserve empty mixed case duplicate and overlapping spellings`() = runBlocking {
        run {
            val provider = ProviderStub(watchedIds = MutableStateFlow(emptySet()))
            val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
            val repository = env.newRepository()
            env.awaitProviderActiveOnly(repository)
            assertTrue(repository.observeWatchedMovieIds().first().isEmpty())
        }
        run {
            val provider = ProviderStub(watchedIds = MutableStateFlow(linkedSetOf("TT100", "tt200")))
            val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
            val repository = env.newRepository()
            env.awaitProviderActiveOnly(repository)
            assertEquals(setOf("TT100", "tt200"), repository.observeWatchedMovieIds().first())
        }
        run {
            val provider = ProviderStub(watchedIds = MutableStateFlow(linkedSetOf("TT100", "tt100")))
            val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
            val repository = env.newRepository()
            env.awaitProviderActiveOnly(repository)
            assertEquals(setOf("TT100", "tt100"), repository.observeWatchedMovieIds().first())
        }
        run {
            val provider = ProviderStub(watchedIds = MutableStateFlow(setOf("TT100")))
            val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
            env.progressPreferences.saveProgress(
                progress("tt100", position = 1_440_000L, duration = 7_200_000L, lastWatched = 20L),
                profileId = 1
            )
            val repository = env.newRepository()
            env.awaitProviderActiveOnly(repository)
            // Verified upstream: when a provider is active, local progress is not added to
            // provider.watchedMovieIds.
            assertEquals(setOf("TT100"), repository.observeWatchedMovieIds().first())
        }
    }

    @Test
    fun `provider flow updates are reflected after removal readd and restart`() = runBlocking {
        val provider = ProviderStub(
            watchedIds = MutableStateFlow(setOf(SENTINEL, MOVIE)),
            progress = MutableStateFlow(
                listOf(
                    progress(
                        MOVIE,
                        position = 720_000L,
                        duration = 7_200_000L,
                        lastWatched = 10L,
                        progressPercent = 10f,
                        source = WatchProgress.SOURCE_TRAKT_PLAYBACK
                    )
                )
            )
        )
        val env = TestEnv(source = WatchProgressSource.TRAKT, provider = provider)
        val repository = env.newRepository()
        env.awaitProviderActive(repository)
        assertTrue(MOVIE in repository.observeWatchedMovieIds().first())

        provider.watchedIds.value = setOf(SENTINEL)
        val removed = withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { MOVIE !in it }
        }
        assertNotNull(removed)
        assertFalse(repository.isWatched(MOVIE).first())

        provider.watchedIds.value = setOf(SENTINEL, MOVIE)
        val readded = withTimeoutOrNull(TIMEOUT_MS) {
            repository.observeWatchedMovieIds().first { MOVIE in it }
        }
        assertNotNull(readded)
        assertTrue(repository.isWatched(MOVIE).first())

        val restarted = env.newRepository(env.newProgressPreferences())
        env.awaitProviderActive(restarted)
        assertTrue(restarted.isWatched(MOVIE).first())
    }

    private fun episodeProgress(
        contentId: String,
        season: Int,
        episode: Int,
        position: Long,
        duration: Long,
        lastWatched: Long,
        progressPercent: Float? = null,
        source: String = WatchProgress.SOURCE_LOCAL
    ) = WatchProgress(
        contentId = contentId,
        contentType = "series",
        name = contentId,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "$contentId:$season:$episode",
        season = season,
        episode = episode,
        episodeTitle = null,
        position = position,
        duration = duration,
        lastWatched = lastWatched,
        progressPercent = progressPercent,
        source = source
    )

    private class ProviderStub(
        val watchedIds: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet()),
        val progress: MutableStateFlow<List<WatchProgress>> = MutableStateFlow(emptyList()),
        val watchedItemsFlow: MutableStateFlow<List<WatchedItem>> = MutableStateFlow(emptyList()),
        val episodeProgressFlow: MutableStateFlow<Map<Pair<Int, Int>, WatchProgress>> = MutableStateFlow(emptyMap()),
        val episodeWatchedByEpisode: MutableStateFlow<Map<Pair<Int, Int>, Boolean>>? = null
    ) {
        val mock: TrackingProgressProvider = mockk(relaxed = true)
        init {
            every { mock.providerId } returns TrackingProviderId.TRAKT
            every { mock.isAuthenticated } returns MutableStateFlow(true)
            every { mock.allProgress } returns progress
            every { mock.watchedMovieIds } returns watchedIds
            every { mock.reportedWatchedMovieIds } returns watchedIds
            every { mock.watchedItems } returns watchedItemsFlow
            every { mock.episodeProgress(any()) } returns episodeProgressFlow
            every { mock.airedEpisodeOrder(any()) } returns flowOf(emptyList())
            every { mock.isWatched(any(), any(), any(), any()) } answers {
                val contentId = firstArg<String>()
                val season = thirdArg<Int?>()
                val episode = invocation.args.getOrNull(3) as? Int
                if (season != null || episode != null) {
                    val byEpisode = episodeWatchedByEpisode
                    if (byEpisode != null) {
                        val key = (season ?: -1) to (episode ?: -1)
                        byEpisode.map { it[key] == true }
                    } else {
                        MutableStateFlow(false)
                    }
                } else {
                    watchedIds.map { ids ->
                        ids.any { id -> id.equals(contentId, ignoreCase = true) }
                    }
                }
            }
            every { mock.retainsLocalProgress(any()) } returns false
            every { mock.retainsLocalWatchedEpisode(any()) } returns false
            every { mock.isHiddenFromProgress(any()) } returns false
            every { mock.normalizeParentContentId(any(), any()) } answers { firstArg() }
        }
    }

    private class TestEnv(
        private val source: WatchProgressSource = WatchProgressSource.NUVIO_SYNC,
        private val provider: ProviderStub? = null,
        authenticated: Boolean = false
    ) {
        val activeProfile = MutableStateFlow(1)
        val profileManager: ProfileManager = mockk()
        private val stores = mutableMapOf<String, TestPreferencesStore>()
        private val factory: ProfileDataStoreFactory = mockk()
        val progressPreferences: WatchProgressPreferences
        private val watchedPreferences: WatchedItemsPreferences
        val mutationStore: WatchStateMutationStore = mockk(relaxed = true)
        val syncService: WatchProgressSyncService = mockk(relaxed = true)
        private val authManager: AuthManager = mockk(relaxed = true)
        private val traktSettings: TraktSettingsDataStore = mockk(relaxed = true)

        init {
            every { profileManager.activeProfileId } returns activeProfile
            every { factory.get(any(), any()) } answers {
                val key = "${firstArg<Int>()}:${secondArg<String>()}"
                stores.getOrPut(key) { TestPreferencesStore() }
            }
            progressPreferences = WatchProgressPreferences(factory, profileManager)
            watchedPreferences = WatchedItemsPreferences(factory, profileManager)
            every { authManager.isAuthenticated } returns authenticated
            every { traktSettings.watchProgressSource } returns MutableStateFlow(source)
            coEvery { syncService.pushSingleToRemote(any(), any(), any()) } returns Result.success(Unit)
        }

        fun newProgressPreferences(): WatchProgressPreferences = WatchProgressPreferences(factory, profileManager)

        fun newRepository(
            preferences: WatchProgressPreferences = progressPreferences
        ): WatchProgressRepositoryImpl = WatchProgressRepositoryImpl(
            watchProgressPreferences = preferences,
            traktSettingsDataStore = traktSettings,
            layoutPreferenceDataStore = mockk(relaxed = true),
            watchProgressSyncService = syncService,
            watchedItemsPreferences = watchedPreferences,
            watchedItemsSyncService = mockk<WatchedItemsSyncService>(relaxed = true),
            authManager = authManager,
            metaRepository = mockk(relaxed = true),
            tmdbService = mockk(relaxed = true),
            profileManager = profileManager,
            trackingProgressProviders = TrackingProgressProviderRegistry(
                provider?.let { setOf<TrackingProgressProvider>(it.mock) }
                    ?: emptySet<TrackingProgressProvider>()
            ),
            trackingHistoryWriters = TrackingHistoryWriterRegistry(emptySet()),
            mutationStore = mutationStore,
            serverWatched = mockk(relaxed = true),
            addonEventDispatcher = mockk(relaxed = true)
        )

        suspend fun awaitProviderActive(repository: WatchProgressRepositoryImpl) {
            val active = withTimeoutOrNull(TIMEOUT_MS) {
                repository.observeWatchedMovieIds().first { SENTINEL in it }
            }
            assertTrue("provider never became active", active != null)
        }

        suspend fun awaitProviderActiveOnly(repository: WatchProgressRepositoryImpl) {
            val active = withTimeoutOrNull(TIMEOUT_MS) {
                while (!repository.hasActiveTrackingProgressProvider()) delay(10)
                true
            }
            assertTrue("provider never became active", active == true)
        }
    }

    private companion object {
        const val MOVIE = "tt0000001"
        const val SENTINEL = "tt9999999"
        const val TIMEOUT_MS = 5_000L

        fun progress(
            contentId: String,
            position: Long,
            duration: Long,
            lastWatched: Long,
            progressPercent: Float? = null,
            source: String = WatchProgress.SOURCE_LOCAL
        ) = WatchProgress(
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
            position = position,
            duration = duration,
            lastWatched = lastWatched,
            progressPercent = progressPercent,
            source = source
        )
    }
}
