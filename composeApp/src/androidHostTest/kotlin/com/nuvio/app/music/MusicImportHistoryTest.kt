package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicImportHistoryTest {
    private val spotify = LastImport("Spotify", ImportOutcome.DONE, at = 2_000L, matched = 1640, total = 1735)
    private val apple = LastImport("Apple Music", ImportOutcome.FAILED, at = 5_000L, matched = 0, total = 0)
    private val tidal = LastImport("Tidal", ImportOutcome.STOPPED, at = 3_000L, matched = 786, total = 1735)

    @Test
    fun whatWasSavedComesBackTheSame() {
        val all = listOf(spotify, apple, tidal).associateBy { it.source }
        assertEquals(all, MusicImportHistory.decode(MusicImportHistory.encode(all)))
    }

    @Test
    fun nothingSavedMeansNoTag() {
        assertTrue(MusicImportHistory.decode(null).isEmpty())
        assertTrue(MusicImportHistory.decode("").isEmpty())
    }

    @Test
    fun damagedDataIsIgnoredAndNeverCrashes() {
        assertTrue(MusicImportHistory.decode("not json").isEmpty())
        assertTrue(MusicImportHistory.decode("[{\"source\":\"Spotify\",\"outcome\":\"NOPE\"}]").isEmpty())
        val kept = MusicImportHistory.decode(
            "[{\"outcome\":\"DONE\"},{\"source\":\"Tidal\",\"outcome\":\"DONE\",\"at\":9,\"matched\":2,\"total\":3}]"
        )
        assertEquals(setOf("Tidal"), kept.keys)
        assertEquals(LastImport("Tidal", ImportOutcome.DONE, 9L, 2, 3), kept["Tidal"])
    }

    @Test
    fun theLatestIsTheOneThatEndedMostRecently() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        MusicImportHistory.record(context, "Spotify", ImportOutcome.DONE, matched = 10, total = 12, now = 1_000L)
        MusicImportHistory.record(context, "Tidal", ImportOutcome.FAILED, now = 9_000L)
        val latest = MusicImportHistory.latest()
        assertEquals("Tidal", latest?.source)
        assertEquals(ImportOutcome.FAILED, latest?.outcome)
        assertEquals(10, MusicImportHistory.all.value["Spotify"]?.matched)
        assertNull(MusicImportHistory.all.value["Apple Music"])
    }
}
