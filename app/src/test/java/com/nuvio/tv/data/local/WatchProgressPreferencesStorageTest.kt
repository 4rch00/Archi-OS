package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchProgressPreferencesStorageTest {
    private val gson = Gson()

    @Test
    fun `empty legacy storage initializes without writing bucket files`() = runTest {
        val harness = harness(emptyMap())

        val result = harness.preferences.getAllRawEntries()

        assertTrue(result.isEmpty())
        assertEquals(0, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
        assertEquals(1, harness.metadata.updateCount)
    }

    @Test
    fun `first save writes only the recent store`() = runTest {
        val harness = harness(emptyMap())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.saveProgress(progress("item", lastWatched = 1L))

        assertEquals(setOf("item"), harness.recent.keys())
        assertTrue(harness.archive.keys().isEmpty())
        assertEquals(1, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
    }

    @Test
    fun `legacy snapshot migrates into recent and archive stores`() = runTest {
        val harness = harness(legacyEntries())

        val result = harness.preferences.getAllRawEntries()

        assertEquals(250, result.size)
        assertEquals(200, harness.recent.keys().size)
        assertEquals(50, harness.archive.keys().size)
        assertNull(harness.metadata.value[watchProgressEntriesKey])
        assertEquals(
            WATCH_PROGRESS_STORAGE_VERSION,
            harness.metadata.value[watchProgressStorageVersionKey]
        )
        assertEquals(1, harness.recent.updateCount)
        assertEquals(1, harness.archive.updateCount)
        assertEquals(1, harness.metadata.updateCount)
    }

    @Test
    fun `migration preserves a fifteen thousand item library`() = runTest {
        val entries = (0 until 15_000).associate { index ->
            "large$index" to progress("large$index", lastWatched = index.toLong())
        }
        val harness = harness(entries)

        val result = harness.preferences.getAllRawEntries()

        assertEquals(15_000, result.size)
        assertEquals(WATCH_PROGRESS_RECENT_LIMIT, harness.recent.keys().size)
        assertEquals(14_800, harness.archive.keys().size)
        assertTrue("large14999" in harness.recent.keys())
        assertTrue("large0" in harness.archive.keys())
        harness.resetUpdateCounts()

        harness.preferences.saveProgress(
            entries.getValue("large14999").copy(position = 5_000L, lastWatched = 20_000L)
        )

        assertEquals(1, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
    }

    @Test
    fun `migration is idempotent after storage version is recorded`() = runTest {
        val harness = harness(legacyEntries())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val second = WatchProgressPreferences(harness.factory, harness.profileManager)

        val result = second.getAllRawEntries()

        assertEquals(250, result.size)
        assertEquals(0, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
        assertEquals(0, harness.metadata.updateCount)
    }

    @Test
    fun `saving an existing recent item writes only the recent store`() = runTest {
        val entries = legacyEntries()
        val harness = harness(entries)
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.saveProgress(
            entries.getValue("item249").copy(position = 5_000L, lastWatched = 1_000L)
        )

        assertEquals(1, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
        assertEquals(0, harness.metadata.updateCount)
        assertEquals(5_000L, harness.preferences.getAllRawEntries().getValue("item249").position)
    }

    @Test
    fun `saving an archived item promotes it and evicts the oldest recent item`() = runTest {
        val entries = legacyEntries()
        val harness = harness(entries)
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.saveProgress(
            entries.getValue("item0").copy(position = 5_000L, lastWatched = 1_000L)
        )

        val recentKeys = harness.recent.keys()
        val archiveKeys = harness.archive.keys()
        assertEquals(200, recentKeys.size)
        assertEquals(50, archiveKeys.size)
        assertTrue("item0" in recentKeys)
        assertTrue("item50" in archiveKeys)
        assertFalse("item0" in archiveKeys)
        assertEquals(1, harness.recent.updateCount)
        assertEquals(1, harness.archive.updateCount)
    }

    @Test
    fun `removing an archived item does not rewrite the recent store`() = runTest {
        val harness = harness(legacyEntries())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.removeProgress("item0")

        assertEquals(0, harness.recent.updateCount)
        assertEquals(1, harness.archive.updateCount)
        assertFalse("item0" in harness.preferences.getAllRawEntries())
    }

    @Test
    fun `batch saves preserve the recent limit and merged reads`() = runTest {
        val entries = legacyEntries()
        val harness = harness(entries)
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val updates = (0 until 5).map { index ->
            entries.getValue("item$index").copy(lastWatched = 2_000L + index)
        }

        harness.preferences.saveProgressBatch(updates)

        assertEquals(WATCH_PROGRESS_RECENT_LIMIT, harness.recent.keys().size)
        assertEquals(250, harness.preferences.getAllRawEntries().size)
        updates.forEach { update ->
            assertTrue(update.contentId in harness.recent.keys())
        }
        assertEquals(1, harness.recent.updateCount)
        assertEquals(1, harness.archive.updateCount)
    }

    @Test
    fun `remote merge rebalances new entries across both buckets`() = runTest {
        val harness = harness(legacyEntries())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val remote = progress("remote", lastWatched = 2_000L)

        harness.preferences.mergeRemoteEntries(
            remoteEntries = mapOf("remote" to remote),
            removeMissingRemoteEntries = false
        )

        val result = harness.preferences.getAllRawEntries()
        assertEquals(251, result.size)
        assertEquals(remote, result["remote"])
        assertTrue("remote" in harness.recent.keys())
        assertEquals(WATCH_PROGRESS_RECENT_LIMIT, harness.recent.keys().size)
        assertEquals(51, harness.archive.keys().size)
        assertEquals(1, harness.recent.updateCount)
        assertEquals(1, harness.archive.updateCount)
    }

    @Test
    fun `remote delta deletes archived entries and promotes new progress`() = runTest {
        val harness = harness(legacyEntries())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val remote = progress("remote", lastWatched = 2_000L)

        harness.preferences.applyRemoteChanges(
            upserts = mapOf("remote" to remote),
            deletes = listOf("item0")
        )

        val result = harness.preferences.getAllRawEntries()
        assertEquals(250, result.size)
        assertFalse("item0" in result)
        assertEquals(remote, result["remote"])
        assertTrue("remote" in harness.recent.keys())
        assertEquals(WATCH_PROGRESS_RECENT_LIMIT, harness.recent.keys().size)
    }

    @Test
    fun `empty remote replacement clears non-pending local progress`() = runTest {
        val harness = harness(legacyEntries())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.replaceWithRemoteEntries(emptyMap())

        assertTrue(harness.preferences.getAllRawEntries().isEmpty())
    }

    @Test
    fun `pending progress upsert survives an empty snapshot`() = runTest {
        val harness = harness(mapOf("item" to progress("item", 100L)))
        harness.preferences.getAllRawEntries()

        val preserved = harness.preferences.replaceWithRemoteEntries(
            remoteEntries = emptyMap(),
            pendingUpsertKeys = setOf("item")
        )

        assertTrue(preserved)
        assertEquals(setOf("item"), harness.preferences.getAllRawEntries().keys)
    }

    @Test
    fun `pending progress delete suppresses a snapshot upsert`() = runTest {
        val harness = harness(emptyMap())
        val remote = progress("item", 100L)

        harness.preferences.replaceWithRemoteEntries(
            remoteEntries = mapOf("item" to remote),
            pendingDeleteKeys = setOf("item")
        )

        assertTrue(harness.preferences.getAllRawEntries().isEmpty())
    }

    @Test
    fun `remote delta delete cannot remove a pending progress upsert`() = runTest {
        val local = progress("item", 100L)
        val harness = harness(mapOf("item" to local))
        harness.preferences.getAllRawEntries()

        val preserved = harness.preferences.applyRemoteChanges(
            upserts = emptyMap(),
            deletes = listOf("item"),
            pendingUpsertKeys = setOf("item")
        )

        assertTrue(preserved)
        assertEquals(local, harness.preferences.getAllRawEntries()["item"])
    }

    @Test
    fun `remote delta upsert cannot restore a pending progress delete`() = runTest {
        val harness = harness(emptyMap())

        harness.preferences.applyRemoteChanges(
            upserts = mapOf("item" to progress("item", 100L)),
            deletes = emptyList(),
            pendingDeleteKeys = setOf("item")
        )

        assertTrue(harness.preferences.getAllRawEntries().isEmpty())
    }

    @Test
    fun `explicit progress flow remains bound after active profile changes`() = runTest {
        val harness = multiProfileHarness()
        val first = progress("first", 100L)
        val second = progress("second", 200L)
        harness.preferences.saveProgress(first, profileId = 1)
        harness.preferences.saveProgress(second, profileId = 2)
        val fixedProfileFlow = harness.preferences.getProgress("first", profileId = 1)

        harness.activeProfile.value = 2

        assertEquals(first, fixedProfileFlow.first())
    }

    @Test
    fun `clear preserving non trakt ids filters both buckets`() = runTest {
        val entries = legacyEntries().toMutableMap().apply {
            this["custom:recent"] = progress("custom:recent", lastWatched = 2_000L)
            this["custom:archive"] = progress("custom:archive", lastWatched = -1L)
        }
        val harness = harness(entries)
        harness.preferences.getAllRawEntries()

        harness.preferences.clearAllPreservingNonTraktIds { it.startsWith("custom:") }

        val result = harness.preferences.getAllRawEntries()
        assertEquals(setOf("custom:recent", "custom:archive"), result.keys)
        assertEquals(setOf("custom:recent", "custom:archive"), harness.recent.keys())
        assertTrue(harness.archive.keys().isEmpty())
    }

    @Test
    fun `progress flow merges both stores after migration`() = runTest {
        val harness = harness(legacyEntries())

        val result = harness.preferences.allRawProgress.first()

        assertEquals(250, result.size)
        assertEquals("item249", result.first().contentId)
        assertEquals("item0", result.last().contentId)
    }

    @Test
    fun `progress flow does not expose an intermediate bucket write`() = runTest {
        val entries = legacyEntries()
        val harness = harness(entries)
        harness.preferences.allRawProgress.first()
        val initialEmission = CompletableDeferred<Unit>()
        val nextEmission = async {
            var initialSeen = false
            harness.preferences.allRawProgress.first {
                if (!initialSeen) {
                    initialSeen = true
                    initialEmission.complete(Unit)
                    false
                } else {
                    true
                }
            }
        }
        initialEmission.await()

        harness.preferences.saveProgress(
            entries.getValue("item0").copy(position = 5_000L, lastWatched = 1_000L)
        )
        val result = nextEmission.await()

        assertEquals(250, result.size)
        assertEquals(5_000L, result.first { it.contentId == "item0" }.position)
    }

    @Test
    fun `metadata update merges only display fields into latest progress record`() = runTest {
        val initial = progress("item", lastWatched = 100L)
        val harness = harness(mapOf("item" to initial))
        harness.preferences.getAllRawEntries()
        val latest = initial.copy(
            position = 5_000L,
            lastWatched = 200L,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK,
            progressPercent = 50f,
            traktPlaybackId = 9L
        )
        harness.preferences.saveProgress(latest, profileId = 1)
        harness.resetUpdateCounts()

        harness.preferences.updateProgressMetadata(
            listOf(
                initial.copy(
                    position = 1_000L,
                    lastWatched = 100L,
                    name = "Enriched",
                    poster = "poster.jpg",
                    backdrop = "backdrop.jpg",
                    logo = "logo.png",
                    episodeTitle = "Episode"
                )
            ),
            profileId = 1
        )

        val stored = harness.preferences.getAllRawEntries().getValue("item")
        assertEquals("Enriched", stored.name)
        assertEquals("poster.jpg", stored.poster)
        assertEquals("backdrop.jpg", stored.backdrop)
        assertEquals("logo.png", stored.logo)
        assertEquals("Episode", stored.episodeTitle)
        assertEquals(5_000L, stored.position)
        assertEquals(200L, stored.lastWatched)
        assertEquals(WatchProgress.SOURCE_TRAKT_PLAYBACK, stored.source)
        assertEquals(9L, stored.traktPlaybackId ?: -1L)
        assertEquals(50f, stored.progressPercent ?: -1f, 0f)
        assertEquals(1, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
    }

    @Test
    fun `metadata update never recreates removed or missing rows`() = runTest {
        val keep = progress("keep", lastWatched = 100L)
        val gone = progress("gone", lastWatched = 200L)
        val harness = harness(mapOf("keep" to keep, "gone" to gone))
        harness.preferences.getAllRawEntries()
        harness.preferences.removeProgress("gone")
        harness.resetUpdateCounts()

        harness.preferences.updateProgressMetadata(
            listOf(
                gone.copy(name = "Enriched", poster = "poster.jpg"),
                progress("never", lastWatched = 300L).copy(name = "Never", poster = "never.jpg")
            ),
            profileId = 1
        )

        val entries = harness.preferences.getAllRawEntries()
        assertEquals(setOf("keep"), entries.keys)
        assertEquals(keep, entries.getValue("keep"))
        assertEquals(0, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
        assertEquals(0, harness.metadata.updateCount)
    }

    @Test
    fun `metadata update matches the exact episode key and leaves sibling untouched`() = runTest {
        val ep1 = progress("show", lastWatched = 100L).copy(
            contentType = "series",
            season = 1,
            episode = 1,
            videoId = "show:1:1",
            name = "Old 1"
        )
        val ep2 = progress("show", lastWatched = 200L).copy(
            contentType = "series",
            season = 1,
            episode = 2,
            videoId = "show:1:2",
            name = "Old 2",
            poster = "old2.jpg"
        )
        val harness = harness(mapOf("show_s1e1" to ep1, "show_s1e2" to ep2))
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        harness.preferences.updateProgressMetadata(
            listOf(
                ep1.copy(
                    position = 50L,
                    lastWatched = 1L,
                    name = "New 1",
                    poster = "new1.jpg",
                    episodeTitle = "Episode One"
                )
            ),
            profileId = 1
        )

        val entries = harness.preferences.getAllRawEntries()
        assertEquals(
            ep1.copy(name = "New 1", poster = "new1.jpg", episodeTitle = "Episode One"),
            entries.getValue("show_s1e1")
        )
        assertEquals(ep2, entries.getValue("show_s1e2"))
        assertEquals(1, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
    }

    @Test
    fun `metadata update writes only the requested profile`() = runTest {
        val harness = multiProfileHarness()
        val first = progress("item", lastWatched = 100L)
        val second = progress("item", lastWatched = 200L)
        harness.preferences.saveProgress(first, profileId = 1)
        harness.preferences.saveProgress(second, profileId = 2)
        harness.activeProfile.value = 2

        harness.preferences.updateProgressMetadata(
            listOf(first.copy(name = "P1 Enriched", poster = "p1.jpg")),
            profileId = 1
        )

        assertEquals(
            first.copy(name = "P1 Enriched", poster = "p1.jpg"),
            harness.preferences.getAllRawEntries(1).getValue("item")
        )
        assertEquals(second, harness.preferences.getAllRawEntries(2).getValue("item"))
    }

    @Test
    fun `batch save returns only applied records and rejects stale equal completion and malformed`() = runTest {
        val duration = 10_000L
        val completion = progress("item", lastWatched = 200L).copy(
            position = duration,
            duration = duration,
            progressPercent = 100f
        )
        val harness = harness(mapOf("item" to completion))
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val stale = progress("item", lastWatched = 100L).copy(position = 1_000L, duration = 0L)
        val equalTime = progress("item", lastWatched = 200L).copy(position = 1_500L, duration = 0L)
        val newer = progress("item", lastWatched = 300L).copy(position = 2_000L, duration = 0L)
        val malformed = progress("bad", lastWatched = 400L).copy(position = 2_000L, duration = -1L)

        val applied = harness.preferences.saveProgressBatch(
            listOf(stale, equalTime, newer, malformed),
            profileId = 1
        )

        assertEquals(listOf(newer.copy(duration = duration)), applied)
        val entries = harness.preferences.getAllRawEntries()
        assertEquals(setOf("item"), entries.keys)
        assertEquals(newer.copy(duration = duration), entries.getValue("item"))
    }

    @Test
    fun `batch save duplicate keys apply accepted entries deterministically`() = runTest {
        val harness = harness(emptyMap())
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()
        val first = progress("item", lastWatched = 100L)
        val second = progress("item", lastWatched = 100L).copy(position = 2_000L)
        val malformedAfter = progress("item", lastWatched = 999L).copy(position = -1L)

        val applied = harness.preferences.saveProgressBatch(
            listOf(first, second, malformedAfter),
            profileId = 1
        )

        assertEquals(listOf(first, second), applied)
        assertEquals(second, harness.preferences.getAllRawEntries().getValue("item"))
    }

    @Test
    fun `batch save does not write stores when every record is rejected`() = runTest {
        val duration = 10_000L
        val completion = progress("item", lastWatched = 200L).copy(
            position = duration,
            duration = duration,
            progressPercent = 100f
        )
        val harness = harness(mapOf("item" to completion))
        harness.preferences.getAllRawEntries()
        harness.resetUpdateCounts()

        val applied = harness.preferences.saveProgressBatch(
            listOf(
                progress("item", lastWatched = 100L).copy(position = 1_000L, duration = 0L),
                progress("bad", lastWatched = 400L).copy(position = -1L)
            ),
            profileId = 1
        )

        assertTrue(applied.isEmpty())
        assertEquals(0, harness.recent.updateCount)
        assertEquals(0, harness.archive.updateCount)
        assertEquals(completion, harness.preferences.getAllRawEntries().getValue("item"))
    }

    // A pull deletes local entries the remote does not return, so the sync point decides
    // what counts as "already pushed". These pin that boundary, because a sync point taken
    // later than the data it describes silently deletes everything saved in between.

    @Test
    fun `progress saved after the sync point survives a pull that omits it`() = runTest {
        val harness = harness(emptyMap())
        harness.preferences.saveProgress(progress("unsynced", lastWatched = 200L))

        harness.preferences.mergeRemoteEntries(
            remoteEntries = mapOf("remote" to progress("remote", lastWatched = 50L)),
            lastSuccessfulPushMs = 100L
        )

        assertTrue(harness.preferences.getAllRawEntries().containsKey("unsynced"))
    }

    @Test
    fun `progress older than the sync point is dropped when the remote omits it`() = runTest {
        val harness = harness(emptyMap())
        harness.preferences.saveProgress(progress("synced", lastWatched = 50L))

        harness.preferences.mergeRemoteEntries(
            remoteEntries = mapOf("remote" to progress("remote", lastWatched = 50L)),
            lastSuccessfulPushMs = 100L
        )

        assertFalse(harness.preferences.getAllRawEntries().containsKey("synced"))
    }

    @Test
    fun `an entry saved exactly at the sync point counts as pushed`() = runTest {
        val harness = harness(emptyMap())
        harness.preferences.saveProgress(progress("boundary", lastWatched = 100L))

        harness.preferences.mergeRemoteEntries(
            remoteEntries = mapOf("remote" to progress("remote", lastWatched = 50L)),
            lastSuccessfulPushMs = 100L
        )

        assertFalse(harness.preferences.getAllRawEntries().containsKey("boundary"))
    }

    private fun harness(entries: Map<String, WatchProgress>): Harness {
        val metadata = TestPreferencesDataStore(preferences(entries = entries))
        val recent = TestPreferencesDataStore()
        val archive = TestPreferencesDataStore()
        val stores = mapOf(
            WATCH_PROGRESS_METADATA_FEATURE to metadata,
            WATCH_PROGRESS_RECENT_FEATURE to recent,
            WATCH_PROGRESS_ARCHIVE_FEATURE to archive
        )
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers {
            stores.getValue(secondArg<String>())
        }
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns MutableStateFlow(1)
        return Harness(
            preferences = WatchProgressPreferences(factory, profileManager),
            factory = factory,
            profileManager = profileManager,
            metadata = metadata,
            recent = recent,
            archive = archive
        )
    }

    private fun multiProfileHarness(): MultiProfileHarness {
        val activeProfile = MutableStateFlow(1)
        val stores = mutableMapOf<Pair<Int, String>, TestPreferencesDataStore>()
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers {
            stores.getOrPut(firstArg<Int>() to secondArg<String>()) {
                TestPreferencesDataStore()
            }
        }
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns activeProfile
        return MultiProfileHarness(
            preferences = WatchProgressPreferences(factory, profileManager),
            activeProfile = activeProfile
        )
    }

    private fun legacyEntries(): Map<String, WatchProgress> {
        return (0 until 250).associate { index ->
            "item$index" to progress("item$index", lastWatched = index.toLong())
        }
    }

    private fun progress(contentId: String, lastWatched: Long) = WatchProgress(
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
        position = 1_000L,
        duration = 10_000L,
        lastWatched = lastWatched
    )

    private fun preferences(entries: Map<String, WatchProgress>): Preferences {
        return emptyPreferences().toMutablePreferences().apply {
            this[watchProgressEntriesKey] = gson.toJson(entries)
        }.toPreferences()
    }

    private fun TestPreferencesDataStore.keys(): Set<String> {
        val json = value[watchProgressEntriesKey] ?: "{}"
        return gson.fromJson(json, JsonObject::class.java).keySet()
    }

    private data class Harness(
        val preferences: WatchProgressPreferences,
        val factory: ProfileDataStoreFactory,
        val profileManager: ProfileManager,
        val metadata: TestPreferencesDataStore,
        val recent: TestPreferencesDataStore,
        val archive: TestPreferencesDataStore
    ) {
        fun resetUpdateCounts() {
            metadata.resetUpdateCount()
            recent.resetUpdateCount()
            archive.resetUpdateCount()
        }
    }

    private data class MultiProfileHarness(
        val preferences: WatchProgressPreferences,
        val activeProfile: MutableStateFlow<Int>
    )

    private class TestPreferencesDataStore(
        initial: Preferences = emptyPreferences()
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(initial)

        override val data: Flow<Preferences> = state

        var updateCount: Int = 0
            private set

        val value: Preferences
            get() = state.value

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            return mutex.withLock {
                transform(state.value).also { updated ->
                    updateCount += 1
                    state.value = updated
                }
            }
        }

        fun resetUpdateCount() {
            updateCount = 0
        }
    }
}
