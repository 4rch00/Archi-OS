package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CwMetaStoreTest {

    private val nowMs = 1_700_000_000_000L

    private fun summary() = CwMetaSummary(
        id = "tt1234567",
        name = "A Show",
        poster = "https://img/poster.jpg",
        backdropUrl = null,
        logo = "https://img/logo.png",
        description = "Desc",
        genres = listOf("Drama", "Comedy"),
        releaseInfo = "2024",
        imdbRating = 8.5f,
        language = "en",
        country = "US",
        videos = listOf(
            CwVideoSummary(
                id = "tt1234567:1:1", title = "Pilot", released = "2024-01-01",
                thumbnail = "https://img/t1.jpg", season = 1, episode = 1,
                overview = "First", available = true, rating = 9.0
            ),
            CwVideoSummary(
                id = "tt1234567:1:2", title = null, released = null,
                thumbnail = null, season = 1, episode = 2,
                overview = null, available = null, rating = null
            )
        )
    )

    @Test
    fun `round trip preserves entries and video types`() {
        val entry = CwMetaStore.Entry("profile|en|true", nowMs + 60_000, summary())
        val parsed = CwMetaStore.parseEntries(
            CwMetaStore.serializeEntries(mapOf("tt1234567" to entry)), nowMs
        )
        val restored = parsed["tt1234567"]
        assertEquals("profile|en|true", restored?.context)
        assertEquals(nowMs + 60_000, restored?.expiresAtMs)
        assertEquals(summary(), restored?.summary)
        // The 5.6 crash: restored episodes must be real CwVideoSummary objects.
        assertTrue(restored!!.summary.videos.all { it is CwVideoSummary })
        assertEquals(1, restored.summary.videos[0].season)
        assertEquals(2, restored.summary.videos[1].episode)
    }

    @Test
    fun `unreadable and foreign-schema documents parse to nothing`() {
        assertTrue(CwMetaStore.parseEntries("not json", nowMs).isEmpty())
        assertTrue(CwMetaStore.parseEntries("", nowMs).isEmpty())
        assertTrue(CwMetaStore.parseEntries("""{"entries":{}}""", nowMs).isEmpty())
        assertTrue(CwMetaStore.parseEntries("""{"v":2,"entries":{}}""", nowMs).isEmpty())
        assertTrue(CwMetaStore.parseEntries("""{"v":1}""", nowMs).isEmpty())
        assertTrue(CwMetaStore.parseEntries("""[]""", nowMs).isEmpty())
    }

    @Test
    fun `expired entries are dropped`() {
        val entry = CwMetaStore.Entry("ctx", nowMs - 1, summary())
        val parsed = CwMetaStore.parseEntries(
            CwMetaStore.serializeEntries(mapOf("tt1234567" to entry)), nowMs
        )
        assertTrue(parsed.isEmpty())
    }

    @Test
    fun `one bad entry does not lose the good ones`() {
        val good = CwMetaStore.Entry("ctx", nowMs + 60_000, summary())
        val json = CwMetaStore.serializeEntries(mapOf("good" to good))
        // Inject a broken sibling: video element missing its id.
        val broken = json.replace(
            "\"entries\":{",
            "\"entries\":{\"broken\":{\"context\":\"ctx\",\"expiresAtMs\":${nowMs + 60_000}," +
                "\"summary\":{\"id\":\"tt9\",\"name\":\"Broken\",\"videos\":[{\"title\":\"no id\"}]}},"
        )
        val parsed = CwMetaStore.parseEntries(broken, nowMs)
        assertEquals(setOf("good"), parsed.keys)
    }

    @Test
    fun `non-finite ratings are skipped instead of failing the save`() {
        val broken = summary().copy(
            imdbRating = Float.NaN,
            videos = listOf(summary().videos[0].copy(rating = Double.POSITIVE_INFINITY))
        )
        val entry = CwMetaStore.Entry("ctx", nowMs + 60_000, broken)
        val parsed = CwMetaStore.parseEntries(
            CwMetaStore.serializeEntries(mapOf("tt1234567" to entry)), nowMs
        )
        val restored = parsed["tt1234567"]?.summary
        assertEquals(null, restored?.imdbRating)
        assertEquals(null, restored?.videos?.first()?.rating)
        assertEquals("tt1234567", restored?.id)
    }

    @Test
    fun `entry with a blank summary id is dropped`() {
        val json = """{"v":1,"entries":{"k":{"context":"ctx","expiresAtMs":${nowMs + 60_000},""" +
            """"summary":{"id":" ","name":"X","genres":[],"videos":[]}}}}"""
        assertTrue(CwMetaStore.parseEntries(json, nowMs).isEmpty())
    }

    @Test
    fun `entry with non-object video element is dropped`() {
        val json = """{"v":1,"entries":{"k":{"context":"ctx","expiresAtMs":${nowMs + 60_000},""" +
            """"summary":{"id":"tt1","name":"X","genres":[],"videos":["nope"]}}}}"""
        assertTrue(CwMetaStore.parseEntries(json, nowMs).isEmpty())
    }
}
