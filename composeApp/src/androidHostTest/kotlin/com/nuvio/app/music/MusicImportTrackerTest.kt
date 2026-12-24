package com.nuvio.app.music

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicImportTrackerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun fractionIsClampedAndZeroWithoutATotal() {
        assertEquals(0f, importFraction(5, 0), 0f)
        assertEquals(0.25f, importFraction(1, 4), 0.0001f)
        assertEquals(1f, importFraction(9, 4), 0f)
        assertEquals(0f, importFraction(-3, 4), 0f)
    }

    @Test
    fun summaryAddsMatchedAndNotFound() {
        val playlist = StoredPlaylist(
            id = "p",
            name = "Road trip",
            imported = true,
            sourceLabel = "Spotify",
            matchedCount = 118,
            notFoundCount = 8
        )
        val summary = playlist.importSummary()!!
        assertEquals(126, summary.total)
        assertEquals(118, summary.matched)
        assertEquals(8, summary.notFound)
        assertTrue(summary.hasMisses)
        assertFalse(summary.stopped)
    }

    @Test
    fun summaryWithNoMissesHasNoWarning() {
        val summary = StoredPlaylist(id = "p", name = "n", matchedCount = 64, notFoundCount = 0)
            .importSummary()!!
        assertEquals(64, summary.total)
        assertFalse(summary.hasMisses)
    }

    @Test
    fun missingNotFoundCountReadsAsZero() {
        val summary = StoredPlaylist(id = "p", name = "n", matchedCount = 10).importSummary()!!
        assertEquals(0, summary.notFound)
        assertEquals(10, summary.total)
    }

    @Test
    fun playlistsWithoutCountsHaveNoSummary() {
        assertNull(StoredPlaylist(id = "p", name = "n", imported = true).importSummary())
    }

    @Test
    fun stoppedFlagCarriesIntoTheSummary() {
        val summary = StoredPlaylist(
            id = "p", name = "n", matchedCount = 3, notFoundCount = 1, importStopped = true
        ).importSummary()!!
        assertTrue(summary.stopped)
    }

    @Test
    fun chipFallsBackWhenNoLabelWasStored() {
        assertEquals("Spotify", StoredPlaylist(id = "p", name = "n", sourceLabel = " Spotify ").sourceChipLabel("Imported"))
        assertEquals("Imported", StoredPlaylist(id = "p", name = "n").sourceChipLabel("Imported"))
        assertEquals("Imported", StoredPlaylist(id = "p", name = "n", sourceLabel = "  ").sourceChipLabel("Imported"))
    }

    @Test
    fun playlistsSavedBeforeTheNewFieldsStillLoad() {
        val old = """{"id":"a","name":"Old","songs":[],"createdAt":5,"imported":true}"""
        val loaded = json.decodeFromString<StoredPlaylist>(old)
        assertTrue(loaded.imported)
        assertNull(loaded.sourceLabel)
        assertNull(loaded.matchedCount)
        assertNull(loaded.notFoundCount)
        assertFalse(loaded.importStopped)
    }

    @Test
    fun importDetailsSurviveARoundTrip() {
        val saved = StoredPlaylist(
            id = "a", name = "New", imported = true, sourceLabel = "Spotify",
            matchedCount = 7, notFoundCount = 2, importStopped = true
        )
        assertEquals(saved, json.decodeFromString<StoredPlaylist>(json.encodeToString(saved)))
    }

    @Test
    fun cancelStopsTheJobAndMarksTheRow() = runBlocking {
        val id = "test-cancel"
        MusicImportTracker.begin(id, name = "Mix", source = "Spotify")
        MusicImportTracker.progress(id, 3, 10)
        val job: Job = async(start = CoroutineStart.LAZY) { delay(60_000) }
        MusicImportTracker.attach(id, job)
        job.start()

        val row = MusicImportTracker.running.value.first { it.id == id }
        assertEquals(0.3f, row.fraction, 0.0001f)
        assertFalse(row.cancelling)

        assertTrue(MusicImportTracker.cancel(id))
        assertTrue(MusicImportTracker.running.value.first { it.id == id }.cancelling)
        job.join()
        assertTrue(job.isCancelled)

        MusicImportTracker.end(id)
        assertTrue(MusicImportTracker.running.value.none { it.id == id })
        assertFalse(MusicImportTracker.cancel(id))
    }
}
