package com.nuvio.tv.livetv.data

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EpgWorkingSetTest {
    private lateinit var database: EpgDatabase

    @Before fun createGuide() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("livetv_guide2.db")
        database = EpgDatabase(context)
        val db = database.writableDatabase
        db.execSQL("INSERT INTO chan (ch, gid, sh) VALUES ('a', 1, 0), ('alias', 1, 0), ('shifted', 1, 1000000)")
        db.beginTransaction()
        try {
            repeat(600) { i ->
                db.execSQL(
                    "INSERT INTO listings (gid, start, stop, title, descr, provider_id, provider_source) VALUES (1, ?, ?, ?, 'full detail', ?, 'provider')",
                    arrayOf<Any>(i * 1_000L, (i + 1) * 1_000L, "Show $i", "id-$i")
                )
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        BackgroundWork.updatePlaybackRoute("")
    }

    @After fun closeGuide() {
        BackgroundWork.updatePlaybackRoute("")
        database.close()
    }

    @Test fun `stored guide validity ignores the display window and respects shift and stop boundaries`() {
        val db = database.writableDatabase
        db.execSQL("INSERT INTO auto SELECT ch, 'source', 'id' FROM chan")
        db.execSQL("INSERT INTO auto VALUES ('unmapped', 'source', 'other')")
        // A future-only listing also satisfies nowNext. Several aliases can share one show.
        for (at in listOf(-1L, 0L, 599_999L, 600_000L, 1_599_999L, 1_600_000L)) {
            val keys = database.nowNext(at).filterValues { it.isNotEmpty() }.keys
            val full = requireNotNull(database.storedCoverage(at, true))
            assertEquals(keys.isNotEmpty(), full.hasListings)
            assertEquals(keys.size, full.matchedWithListings)
            assertEquals(keys.isNotEmpty(), database.storedCoverage(at, false)?.hasListings)
        }
        db.execSQL("DELETE FROM auto")
        assertEquals(EpgDatabase.StoredCoverage(true, 0), database.storedCoverage(0, true))
        db.execSQL("DELETE FROM listings")
        assertEquals(EpgDatabase.StoredCoverage(false, 0), database.storedCoverage(0, false))
    }

    @Test fun `coverage checks yield between pages and can be interrupted without reporting holes`() {
        val db = database.writableDatabase
        db.execSQL("INSERT INTO chan SELECT 'empty' || rowid, 999, 0 FROM listings")
        db.execSQL("INSERT INTO chan SELECT 'more' || rowid, 999, 0 FROM listings")
        db.execSQL("INSERT INTO chan VALUES ('last', 1, 0)")
        db.execSQL("INSERT INTO auto VALUES ('last', 'source', 'id')")
        var checkpoints = 0
        try {
            database.storedCoverage(0, true) {
                if (++checkpoints == 2) throw BackgroundWork.ProjectionReleased()
            }
            fail("Expected cancellation")
        } catch (_: BackgroundWork.ProjectionReleased) {
            assertEquals(2, checkpoints)
        }
        assertEquals(EpgDatabase.StoredCoverage(true, 1), database.storedCoverage(0, true))
    }

    @Test fun `now next can cancel during the channel link read and still shares aliases on retry`() {
        val keys = listOf("a") + List(800) { "missing-$it" } + "alias"
        var pages = 0
        org.junit.Assert.assertThrows(java.util.concurrent.CancellationException::class.java) {
            database.nowNext(1_500, channels = keys) {
                if (++pages == 2) throw java.util.concurrent.CancellationException()
            }
        }
        assertEquals(2, pages)
        val retried = database.nowNext(1_500, channels = keys)
        assertEquals(setOf("a", "alias"), retried.keys)
        assertSame(retried["a"], retried["alias"])
    }

    @Test fun `baseline has two shared models while the complete schedule stays in SQLite`() {
        val base = database.nowNext(1_500, channels = listOf("a", "alias"))
        assertEquals(listOf("Show 1", "Show 2"), base.getValue("a").map { it.title })
        assertSame(base["a"], base["alias"])
        assertNull(base.getValue("a").first().description)
        assertEquals("id-1", base.getValue("a").first().providerProgramId)
        assertEquals("provider", base.getValue("a").first().providerSourceIdentity)
        assertEquals("full detail", database.program("a", 1_000)?.description)
        assertEquals(600, database.channelRange("a", 0, 600_000).size)
        assertEquals(600_000L, database.channelEnd("a"))
    }

    @Test fun `priority aliases reuse their already read models only at the same database revision`() {
        val first = database.nowNext(1_500, channels = listOf("a"))
        val version = database.changes
        val rest = database.nowNext(1_500, channels = listOf("alias"), reusableChannels = listOf("a"),
            reuse = first, reuseRevision = version)
        // The repository's all-channel startup call includes the priority alias itself.
        val all = database.nowNext(1_500, channels = listOf("a", "alias"), reusableChannels = listOf("a"),
            reuse = first, reuseRevision = version)
        assertSame(first["a"], all["alias"])
        assertEquals(first["a"], rest["alias"])
        database.putChannelRange("a", 1_000, 2_000, listOf(first.getValue("a").first()))
        val replaced = database.nowNext(1_500, channels = listOf("a", "alias"), reusableChannels = listOf("a"),
            reuse = first, reuseRevision = version)
        assertNotSame(first["a"], replaced["a"])
        assertEquals(first["a"], replaced["a"])
    }

    @Test fun `shifted aliases and a changed global guide clock keep current next and search times correct`() {
        val shifted = database.nowNext(1_001_500, channels = listOf("shifted")).getValue("shifted")
        assertEquals(listOf(1_001_000L, 1_002_000L), shifted.map { it.startMs })
        val shiftedHits = database.titleMatches(1_001_500, 1_004_000, "show", listOf("shifted"))
        assertEquals(1_001_000L, shiftedHits.getValue("shifted").startMs)
        assertEquals(1_600_000L, database.channelEnd("shifted"))
        // The global UI offset changes the source clock rather than copying a global window.
        val offset = 1_000_000L
        assertEquals(shifted, database.nowNext(1_001_500 - offset, channels = listOf("a")).getValue("a")
            .map { it.copy(startMs = it.startMs + offset, stopMs = it.stopMs + offset) })
    }

    @Test fun `programme title search retains literal Unicode order and exact time cutoffs beyond baseline`() {
        val db = database.writableDatabase
        db.execSQL("UPDATE listings SET title = 'ÜBER %_ Event' WHERE gid = 1 AND start IN (100000, 200000)")
        val base = database.nowNext(0, channels = listOf("a"))
        assertTrue(base.getValue("a").none { it.title.contains("Event") })
        val found = database.titleMatches(0, 200_000, "über %_", listOf("a", "alias"))
        assertEquals(100_000L, found.getValue("a").startMs)
        assertSame(found["a"], found["alias"])
        assertTrue(database.titleMatches(101_000, 200_000, "über %_", listOf("a")).isEmpty())
        assertEquals(200_000L, database.titleMatches(101_000, 200_001, "über %_", listOf("a")).getValue("a").startMs)
    }
}
