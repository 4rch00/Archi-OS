package com.nuvio.tv.livetv.data

import android.app.Application
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class LiveTvAdaptiveMemoryRepositoryTest {
    private lateinit var app: Application
    private lateinit var preferences: LiveTvPreferences
    private lateinit var db: EpgDatabase
    private lateinit var repository: LiveTvRepository
    private val profileFlow = MutableStateFlow(1)

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("livetv_guide2.db")
        File(app.filesDir, "livetv").deleteRecursively()
        BackgroundWork.updatePlaybackRoute("")
        val profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns profileFlow
            every { profiles } returns MutableStateFlow(
                listOf(UserProfile(id = 1, name = "One", avatarColorHex = "#1E88E5"))
            )
        }
        preferences = LiveTvPreferences(app, profileManager)
        db = EpgDatabase(app)
        repository = LiveTvRepository(
            app,
            preferences,
            db,
            mockk(relaxed = true),
            mockk<MetaRepository>(relaxed = true)
        )
        repository.useWindowedGuideForTest(false)
        PlaybackMemory.navigate(PlaybackMemory.Destination.OTHER)
    }

    @After
    fun tearDown() {
        PlaybackMemory.navigate(PlaybackMemory.Destination.OTHER)
        BackgroundWork.updatePlaybackRoute("")
        runCatching { repository.releaseGuideViewport() }
        runCatching { repository.cancelScopeForTest() }
        runCatching { db.close() }
        app.deleteDatabase("livetv_guide2.db")
        File(app.filesDir, "livetv").deleteRecursively()
    }

    private fun channel(key: String, index: Int) = LiveChannel(
        key = key,
        sourceId = "p",
        sourceName = "Playlist",
        name = "Channel $index",
        tvgId = null,
        tvgName = null,
        logo = null,
        groupId = "g",
        group = "Group",
        number = index,
        url = "https://example.test/$key"
    )

    private fun seedMappedGuides(
        keys: List<String>,
        guideChannelsWithListings: Set<Int>,
        includeAuto: Boolean = true,
        baseNow: Long = System.currentTimeMillis()
    ) {
        val dbh = db.writableDatabase
        val chan = dbh.compileStatement("INSERT OR REPLACE INTO chan (ch, gid, sh) VALUES (?, ?, 0)")
        val gch = dbh.compileStatement(
            "INSERT OR REPLACE INTO guide_ch (gid, src, xid, cnt, last_stop, placeholders, state) VALUES (?, ?, ?, ?, ?, 0, 1)"
        )
        val listing = dbh.compileStatement("INSERT INTO listings (gid, start, stop, title) VALUES (?, ?, ?, ?)")
        val auto = dbh.compileStatement("INSERT OR REPLACE INTO auto (ch, source, xmltv) VALUES (?, ?, ?)")
        dbh.beginTransaction()
        try {
            keys.forEachIndexed { i, key ->
                val gid = i + 1L
                val withListings = i in guideChannelsWithListings
                val show1Start = baseNow - 30 * 60_000L
                // Show 1 is on now and lasts ten more minutes; Show 2 starts at its end.
                val show1Stop = baseNow + 10 * 60_000L
                val show2Start = show1Stop
                val show2Stop = show2Start + 3600_000L
                gch.clearBindings()
                gch.bindLong(1, gid)
                gch.bindString(2, "guide")
                gch.bindString(3, "x$i")
                gch.bindLong(4, if (withListings) 2L else 0L)
                gch.bindLong(5, if (withListings) show2Stop else 0L)
                gch.executeInsert()
                chan.clearBindings()
                chan.bindString(1, key)
                chan.bindLong(2, gid)
                chan.executeInsert()
                if (withListings) {
                    listing.clearBindings(); listing.bindLong(1, gid); listing.bindLong(2, show1Start); listing.bindLong(3, show1Stop); listing.bindString(4, "Show 1"); listing.executeInsert()
                    listing.clearBindings(); listing.bindLong(1, gid); listing.bindLong(2, show2Start); listing.bindLong(3, show2Stop); listing.bindString(4, "Show 2"); listing.executeInsert()
                }
                if (includeAuto) {
                    auto.clearBindings(); auto.bindString(1, key); auto.bindString(2, "guide"); auto.bindString(3, "x$i"); auto.executeInsert()
                }
            }
            dbh.setTransactionSuccessful()
        } finally {
            dbh.endTransaction()
            chan.close(); gch.close(); listing.close(); auto.close()
        }
    }

    private suspend fun awaitTrue(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(10L)
        assertTrue("timed out waiting for condition", condition())
    }

    @Test
    fun `197k channels startup and periodic reads stay bounded to selected baseline keys`() = runBlocking {
        val channelCount = 197_281
        val mappedCount = 7_853
        val channels = ArrayList<LiveChannel>(channelCount)
        repeat(channelCount) { i -> channels += channel("c$i", i) }
        val mappedKeys = (0 until mappedCount).map { "c$it" }
        seedMappedGuides(mappedKeys, mappedKeys.indices.toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, channelCount)
        repository.seedStateForTest(channels)

        // Demand: playing, 40 visible, focused, 600 persisted priority, then recent newest-first.
        repository.notePlayingChannel("c7000")
        val viewport = (7001..7040).map { "c$it" }
        repository.seedGuideViewportForTest(viewport, System.currentTimeMillis() - 3_600_000L, System.currentTimeMillis() + 12 * 3_600_000L)
        repository.noteGuideFocus("c7041")
        repository.seedPriorityForTest((0 until 600).map { "c$it" })
        val recentOldestToNewest = (600..1623).map { "c$it" }
        repository.seedRecentDemandForTest(recentOldestToNewest)

        val selection = repository.selectionForTest(repository.liveGuideKeysForTest(), repository.priorityKeysForTest())
        assertEquals("baseline bounded to target", 1_024, selection.size)
        assertEquals("playing channel is first", "c7000", selection.first())
        assertTrue("visible rows next", selection.subList(1, 41).containsAll(viewport))
        assertTrue("focused item prioritised", "c7041" in selection.take(43))
        assertTrue("priority keys included", (0 until 600).all { "c$it" in selection })
        assertTrue("recent newest first", "c1623" in selection)
        assertFalse("older recent keys beyond the bound evicted", "c1241" in selection)
        assertEquals("live mapped set is not expanded", mappedCount, repository.liveGuideKeysForTest().size)

        val queries = java.util.Collections.synchronizedList(mutableListOf<List<String>?>())
        db.nowNextQueryObserver = { queries += it?.toList() }
        val rangeQueries = java.util.Collections.synchronizedList(mutableListOf<List<String>?>())
        db.rangeQueryObserver = { rangeQueries += it?.toList() }

        repository.showStoredGuideForTest(checkGaps = false)
        repository.awaitGuideIdleForTest(10_000L)

        assertTrue("startup read ran", queries.isNotEmpty())
        assertTrue("never an unrestricted all-channel nowNext query", queries.none { it == null })
        assertTrue("startup query bounded to 1024 selected keys", queries.maxOf { it!!.size } <= 1_024)
        assertEquals("startup selected read size", 1_024, queries.first()!!.size)
        val published = repository.publishedProgramsForTest()
        assertEquals("only bounded baseline kept", 1_024, published.size)
        assertTrue(published.containsKey("c7000"))
        assertTrue(published.containsKey("c1623"))
        assertFalse("unselected mapped channel not materialised", published.containsKey("c5000"))
        assertTrue("pending requests cleared", repository.pendingBaselineKeysForTest().isEmpty())

        // Move the guide clock past Show 1 (via a temporary EPG offset): the periodic tick
        // refills only the due selected keys, in small batches, still bounded.
        preferences.updateSettings { it.copy(epgOffsetMinutes = -30) }
        queries.clear()
        repository.ensureRange(System.currentTimeMillis() - 3 * 3_600_000L, System.currentTimeMillis() + 12 * 3_600_000L)
        repository.awaitGuideIdleForTest(10_000L)
        assertTrue("periodic read ran", queries.isNotEmpty())
        assertTrue("periodic read never queries all channels", queries.none { it == null })
        assertTrue("periodic batches are small", queries.all { it!!.size <= 60 })
        assertTrue("periodic reads stay within baseline target", repository.publishedProgramsForTest().size <= 1_024)
        assertEquals("periodic fill retained selected baseline", 1_024, repository.publishedProgramsForTest().size)
        assertTrue("periodic refill moved to the next show", repository.publishedProgramsForTest()["c7000"]?.firstOrNull()?.title == "Show 2")
        preferences.updateSettings { it.copy(epgOffsetMinutes = 0) }

        // An oversized caller collection is still capped at the repository bound and batched.
        queries.clear()
        repository.notePlayingChannel("c7002")
        repository.loadChannelsNow(channels.map { it.key })
        awaitTrue {
            queries.isNotEmpty() && queries.all { it != null } &&
                repository.publishedProgramsForTest().containsKey("c600")
        }
        repository.awaitGuideIdleForTest(10_000L)
        assertTrue("never all-channel on oversized request", queries.none { it == null })
        assertTrue("oversized direct request still batch/selection bounded", queries.all { it!!.size <= 1_024 })
        assertTrue(repository.publishedProgramsForTest().size <= 1_024)

        // Visible viewport range reads are bounded to the visible slice, never a group scan.
        rangeQueries.clear()
        repository.ensureRange(
            System.currentTimeMillis() - 3 * 3_600_000L,
            System.currentTimeMillis() + 12 * 3_600_000L,
            viewport
        )
        awaitTrue { rangeQueries.any { it != null && "c7001" in it } }
        repository.awaitGuideIdleForTest(10_000L)
        assertTrue("browse range never unrestricted", rangeQueries.none { it == null })
        assertTrue("browse range limited to visible rows", rangeQueries.all { it!!.size <= 60 })

        // Profile reset clears demand/recent bookkeeping as well as retained guide keys.
        repository.dropProfileStateForTest()
        assertTrue(repository.channels.value.isEmpty())
        assertTrue(repository.publishedProgramsForTest().isEmpty())
        assertTrue(repository.pendingBaselineKeysForTest().isEmpty())
    }

    @Test
    fun `empty demand never turns into an all-channel guide query`() = runBlocking {
        val keys = (0 until 120).map { "e$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(keys, keys.indices.toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        val queries = mutableListOf<List<String>?>()
        db.nowNextQueryObserver = { queries += it?.toList() }
        repository.ensureRange(System.currentTimeMillis() - 3600_000L, System.currentTimeMillis() + 12 * 3600_000L)
        repository.awaitGuideIdleForTest(2_000L)
        assertTrue("empty selection must not query SQLite with null/all", queries.isEmpty())
        repository.showStoredGuideForTest(checkGaps = false)
        repository.awaitGuideIdleForTest(2_000L)
        assertTrue("empty demand startup read skipped", queries.isEmpty())
        assertTrue(repository.publishedProgramsForTest().isEmpty())
    }

    @Test
    fun `partial empty sample is checked against stored listings before declaring guide empty`() = runBlocking {
        val keys = (0 until 100).map { "m$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        // Only c10..c99 have listings; the two selected keys m0/m1 do not. The stored guide is
        // not empty; a partial sample must not trigger the storedGuideEmpty refresh.
        val withListings = (10 until 100).toSet()
        seedMappedGuides(keys, withListings)
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        val epgFile = File(app.filesDir, "livetv/epg/target1.xml")
        epgFile.parentFile?.mkdirs()
        epgFile.writeText("<tv/>")
        epgFile.setLastModified(System.currentTimeMillis())
        repository.notePlayingChannel("m0")
        repository.noteGuideFocus("m1")
        repository.showStoredGuideForTest(checkGaps = true, targetFileIds = listOf("target1"))
        repository.awaitGuideIdleForTest(5_000L)
        assertTrue("database has relevant listings", db.hasRelevantListings(System.currentTimeMillis()))
        assertFalse("partial sample must not declare stored guide empty", repository.storedGuideEmptyForTest())
        assertTrue(repository.publishedProgramsForTest().isEmpty())
    }

    @Test
    fun `genuinely expired stored guide still triggers recovery`() = runBlocking {
        val keys = (0 until 100).map { "x$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        // Mapped channels with only expired rows (last_stop in the past; no current listings).
        seedMappedGuides(keys, keys.indices.toSet(), baseNow = System.currentTimeMillis() - 30L * 24 * 3600_000L)
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        val epgFile = File(app.filesDir, "livetv/epg/target1.xml")
        epgFile.parentFile?.mkdirs()
        epgFile.writeText("<tv/>")
        epgFile.setLastModified(System.currentTimeMillis())
        repository.notePlayingChannel("x0")
        repository.noteGuideFocus("x1")
        val reportStart = LiveTvLoadReport.lines.value.size
        repository.showStoredGuideForTest(checkGaps = true, targetFileIds = listOf("target1"))
        repository.awaitGuideIdleForTest(5_000L)
        assertFalse("no relevant listings remain", db.hasRelevantListings(System.currentTimeMillis()))
        // The recovery job consumes storedGuideEmpty/guideHoles as it starts, so check the
        // durable report evidence that recovery was triggered.
        assertTrue("expired guide triggers recovery: ${LiveTvLoadReport.lines.value.drop(reportStart)}",
            LiveTvLoadReport.lines.value.drop(reportStart).any {
                "Stored guide has no listings for now: reading the guides again" in it
            })
    }

    @Test
    fun `pressure trim retains active now-next and evicts offscreen extra hours`() = runBlocking {
        val keys = (0 until 80).map { "p$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        // p2..p10 and p78 have no listings; p78/p79 start as visible viewport demand but are
        // off-screen and outside priority once pressure arrives.
        val withListings = keys.indices.filter { it !in 2..10 && it != 78 }.toSet()
        seedMappedGuides(keys, withListings)
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        repository.seedPriorityForTest(keys.take(60))
        repository.seedGuideViewportForTest(listOf("p0", "p1", "p78", "p79"))
        val queries = mutableListOf<List<String>?>()
        db.nowNextQueryObserver = { queries += it?.toList() }
        repository.showStoredGuideForTest(checkGaps = false)
        repository.awaitGuideIdleForTest(5_000L)
        val before = repository.publishedProgramsForTest()
        assertTrue("priority baseline loaded within limit", before.keys.size <= 1_024)
        assertTrue("visible offscreen channel listing loaded", "p79" in before.keys)
        assertTrue("confirmed empty includes offscreen channel",
            "p78" in repository.confirmedEmptyGuideKeys.value)
        assertTrue(repository.confirmedEmptyGuideKeys.value.containsAll((2..10).map { "p$it" }))
        repository.seedGuideViewportForTest(listOf("p0", "p1"))
        repository.notePlayingChannel(null)
        repository.releaseOffScreenGuideForTest()
        val after = repository.publishedProgramsForTest()
        assertTrue("active visible kept", after.keys.containsAll(listOf("p0", "p1")))
        assertTrue("trimmed offscreen listing evicted under pressure", "p79" !in after.keys)
        assertTrue("active baseline kept", after.keys.size <= 1_024)
        val empties = repository.confirmedEmptyGuideKeys.value
        assertTrue("active confirmed-empty keys retained",
            empties.containsAll((2..10).map { "p$it" }))
        assertTrue("pruned confirmed-empty key dropped from state", "p78" !in empties)
        assertTrue("queries never all-channel", queries.none { it == null })
    }

    @Test
    fun `pre-read only listings count toward guide hole detection and recovery`() = runBlocking {
        val keys = (0 until 120).map { "h$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        // Only h0 has listings in the database; the other 119 matched channels are missing.
        seedMappedGuides(keys, setOf(0))
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        repository.seedGuideViewportForTest(keys)
        val now = System.currentTimeMillis()
        val preWindow = mapOf(keys[0] to listOf(EpgProgram(now - 60_000L, now + 3_600_000L, "Pre-read Show")))
        val reportStart = LiveTvLoadReport.lines.value.size
        repository.showStoredGuideWithPreForTest(
            preKeys = keys,
            preWindow = preWindow,
            checkGaps = true,
            targetFileIds = listOf("target1")
        )
        repository.awaitGuideIdleForTest(5_000L)
        // No second read is due: every pre-read key was either filled or recorded as empty at
        // the same clock. The gap check must still count the pre-read window.
        assertTrue(repository.publishedProgramsForTest().containsKey(keys[0]))
        val report = LiveTvLoadReport.lines.value.drop(reportStart)
        assertTrue("pre-read result counted in report: $report",
            report.any { "Now and next ready: 1 of 120 requested channels had listings" in it })
        assertTrue("missing pre-read listings trigger hole refresh: $report",
            report.any { "Stored guide has no listings now for 119 of 120 queried matched channels: updating the guides" in it })
        assertTrue("hole refresh attempted", repository.holeRefreshTriedForTest())
        assertFalse("partial pre-read sample does not claim the whole guide is empty",
            repository.storedGuideEmptyForTest())
    }

    @Test
    fun `pre-read only empty sample validates against stored listings`() = runBlocking {
        // Valid stored listings elsewhere in the database: an empty sample for the first two
        // channels must not mark the guide expired.
        val keys = (0 until 100).map { "e$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(keys, (10 until 100).toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        val preKeys = keys.take(2)
        repository.seedGuideViewportForTest(preKeys)
        val reportStart = LiveTvLoadReport.lines.value.size
        repository.showStoredGuideWithPreForTest(
            preKeys = preKeys,
            preWindow = emptyMap(),
            checkGaps = true,
            targetFileIds = listOf("target1")
        )
        repository.awaitGuideIdleForTest(5_000L)
        assertTrue("pre-read report saw both empty channels",
            LiveTvLoadReport.lines.value.drop(reportStart)
                .any { "Now and next ready: 0 of 2 requested channels had listings" in it })
        assertFalse("valid stored listings elsewhere keep the guide valid",
            repository.storedGuideEmptyForTest())
    }

    @Test
    fun `pre-read only empty sample on an expired guide triggers recovery`() = runBlocking {
        val oldKeys = (0 until 80).map { "o$it" }
        val oldChannels = oldKeys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(oldKeys, oldKeys.indices.toSet(), baseNow = System.currentTimeMillis() - 30L * 24 * 3_600_000L)
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(oldChannels)
        val oldPre = oldKeys.take(2)
        repository.seedGuideViewportForTest(oldPre)
        val reportStart = LiveTvLoadReport.lines.value.size
        repository.showStoredGuideWithPreForTest(
            preKeys = oldPre,
            preWindow = emptyMap(),
            checkGaps = true,
            targetFileIds = listOf("target1")
        )
        repository.awaitGuideIdleForTest(5_000L)
        assertTrue("expired stored guide triggers recovery from pre-read-only emptiness",
            LiveTvLoadReport.lines.value.drop(reportStart).any {
                "Stored guide has no listings for now: reading the guides again" in it
            })
    }

    @Test
    fun `windowed guide starts demand only and trims old rows on the next window request`() = runBlocking {
        val keys = (0 until 320).map { "w$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(keys, keys.indices.toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.useWindowedGuideForTest(true)
        repository.seedStateForTest(channels)
        PlaybackMemory.navigate(PlaybackMemory.Destination.GUIDE)
        val queries = java.util.Collections.synchronizedList(mutableListOf<List<String>?>())
        db.nowNextQueryObserver = { queries += it?.toList() }

        repository.showStoredGuideForTest(checkGaps = false)
        repository.awaitGuideIdleForTest(2_000L)
        assertTrue("windowed startup must not pre-read saved priorities", queries.isEmpty())
        assertTrue("windowed guide starts partial", repository.guideIsPartial.value)
        assertTrue(repository.publishedProgramsForTest().isEmpty())

        repository.loadChannelWindow(listOf("w3"))
        assertTrue(repository.publishedProgramsForTest().containsKey("w3"))
        assertEquals(listOf("w3"), queries.single())
        queries.clear()

        repository.loadChannelWindow(keys.take(300))
        repository.loadChannelWindow(keys.drop(300))
        assertTrue("windowed reads never query all channels", queries.none { it == null })
        assertTrue("windowed reads stay in bounded batches", queries.all { it!!.size <= 60 })
        val published = repository.publishedProgramsForTest()
        assertEquals("old rows beyond the window are dropped", 256, published.size)
        assertTrue("latest requested rows stay loaded", keys.drop(300).all { it in published })
        assertTrue("oldest rows were evicted", "w0" !in published)
        assertTrue("windowed guide remains partial until a complete filter opens", repository.guideIsPartial.value)
    }

    @Test
    fun `windowed complete guide filter expands the baseline then releases it when closed`() = runBlocking {
        val keys = (0 until 1081).map { "g$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(keys, keys.indices.toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.useWindowedGuideForTest(true)
        repository.seedStateForTest(channels)
        PlaybackMemory.navigate(PlaybackMemory.Destination.GUIDE)
        val queries = java.util.Collections.synchronizedList(mutableListOf<List<String>?>())
        db.nowNextQueryObserver = { queries += it?.toList() }

        repository.showStoredGuideForTest(checkGaps = false)
        repository.awaitGuideIdleForTest(2_000L)
        assertTrue(queries.isEmpty())
        assertTrue(repository.guideIsPartial.value)

        val release = repository.useCompleteGuide()
        val second = repository.useCompleteGuide()
        second()
        second()
        awaitTrue(8_000L) {
            !repository.guideIsPartial.value && repository.publishedProgramsForTest().size == keys.size
        }
        assertTrue(queries.none { it == null })
        assertTrue(queries.all { it!!.size <= 60 })
        release()
        awaitTrue(8_000L) {
            repository.guideIsPartial.value && repository.publishedProgramsForTest().isEmpty()
        }
    }

    @Test
    fun `direct demand reads keys in displayed priority order and keeps that recent order`() = runBlocking {
        val keys = (0 until 130).map { "d$it" }
        val channels = keys.mapIndexed { i, k -> channel(k, i) }
        seedMappedGuides(keys, keys.indices.toSet())
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 100_000)
        repository.seedStateForTest(channels)
        val queries = java.util.Collections.synchronizedList(mutableListOf<List<String>?>())
        db.nowNextQueryObserver = { queries += it?.toList() }
        repository.loadChannelsNow(keys)
        awaitTrue { queries.size >= 3 }
        repository.awaitGuideIdleForTest(10_000L)
        assertEquals("first read is the first visible/priority batch", keys.take(60), queries[0])
        assertEquals("second read continues priority order", keys.drop(60).take(60), queries[1])
        assertEquals("third read gets the remainder", keys.drop(120), queries[2])
        val selection = repository.selectionForTest(repository.liveGuideKeysForTest(), emptyList())
        assertEquals("recent demand stays newest/priority first", keys.take(30), selection.take(30))
    }
}
