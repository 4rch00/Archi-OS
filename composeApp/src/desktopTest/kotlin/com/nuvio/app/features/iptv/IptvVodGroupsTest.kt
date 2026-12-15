package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** VOD groups (Manage VOD Groups) and the TV's sort orders, as pure logic. */
class IptvVodGroupsTest {
    private fun item(
        name: String,
        kind: VodKind = VodKind.MOVIE,
        sourceId: String = "pl1",
        group: String = "Action",
        categoryId: String = "11",
        year: Int? = null,
        rating: Double? = null,
        addedEpochSec: Long = 0L,
        tmdbId: String = "",
    ) = VodItem(
        key = "$sourceId:$name",
        sourceId = sourceId,
        sourceName = sourceId,
        name = name,
        logo = null,
        group = group,
        number = 1,
        url = "http://x/$name",
        headers = emptyMap(),
        drm = null,
        kind = kind,
        categoryId = categoryId,
        year = year,
        rating = rating,
        addedEpochSec = addedEpochSec,
        tmdbId = tmdbId,
    )

    private val items = listOf(
        item("Alpha"),
        item("Beta"),
        item("Gamma", group = "Comedy", categoryId = "12"),
        item("Delta Show", kind = VodKind.SERIES, group = "Drama", categoryId = "21"),
        item("Echo Film", sourceId = "pl2", group = "Action", categoryId = "11"),
    )

    @Test
    fun `category uid follows the TV form`() {
        assertEquals("movie:pl1:11", items[0].categoryUid())
        assertEquals("series:pl1:21", items[3].categoryUid())
        // M3U entries carry the group title as their category id.
        assertEquals("movie:pl1:On demand", item("X", categoryId = "").copy(group = "On demand").categoryUid())
    }

    @Test
    fun `entries group by kind, playlist and category in provider order`() {
        val entries = IptvVodGroups.entries(items, IptvSettings())
        assertEquals(
            listOf("movie:pl1:11", "movie:pl1:12", "series:pl1:21", "movie:pl2:11"),
            entries.map { it.uid },
        )
        assertEquals(2, entries[0].count)
        assertEquals("Action", entries[0].defaultName)
        assertTrue(entries.all { it.visible })
    }

    @Test
    fun `entries honour order, names and hidden from settings`() {
        val settings = IptvSettings(
            vodHiddenCategories = listOf("movie:pl1:12"),
            vodGroupOrder = listOf("series:pl1:21", "movie:pl1:11"),
            vodGroupNames = mapOf("movie:pl1:11" to "Action & Adventure"),
            vodGroupSorts = mapOf("movie:pl1:11" to "NAME_AZ"),
        )
        val entries = IptvVodGroups.entries(items, settings)
        assertEquals("series:pl1:21", entries.first().uid)
        val action = entries.first { it.uid == "movie:pl1:11" }
        assertEquals("Action & Adventure", action.name)
        assertEquals("NAME_AZ", action.sort)
        assertFalse(entries.first { it.uid == "movie:pl1:12" }.visible)
        // Hidden groups' titles never reach a page.
        assertEquals(
            listOf("Alpha", "Beta", "Delta Show", "Echo Film"),
            IptvVodGroups.visibleItems(items, settings).map { it.name },
        )
    }

    @Test
    fun `saved form round trips through apply and reset`() {
        val entries = IptvVodGroups.entries(items, IptvSettings()).map { entry ->
            when (entry.uid) {
                "movie:pl1:11" -> entry.copy(name = "Action!", sort = "NEWEST")
                "movie:pl1:12" -> entry.copy(visible = false)
                else -> entry
            }
        }.reversed()
        val saved = IptvVodGroups.savedFrom(entries)
        assertEquals(listOf("movie:pl1:12"), saved.hidden)
        assertEquals(mapOf("movie:pl1:11" to "Action!"), saved.names)
        assertEquals(mapOf("movie:pl1:11" to "NEWEST"), saved.sorts)

        val applied = IptvVodGroups.applyTo(IptvSettings(), saved)
        val again = IptvVodGroups.entries(items, applied)
        assertEquals("Action!", again.first { it.uid == "movie:pl1:11" }.name)
        assertFalse(again.first { it.uid == "movie:pl1:12" }.visible)
        assertEquals("movie:pl2:11", again.first().uid, "the reversed order sticks")

        val reset = IptvVodGroups.reset(applied)
        assertTrue(IptvVodGroups.entries(items, reset).all { it.visible && it.sort == null })
        assertEquals("Action", IptvVodGroups.entries(items, reset).first().name)
    }

    @Test
    fun `group settings survive the settings file form`() {
        val settings = IptvSettings(
            vodHiddenCategories = listOf("movie:pl1:12"),
            vodGroupOrder = listOf("movie:pl1:11"),
            vodGroupNames = mapOf("movie:pl1:11" to "Action!"),
            vodGroupSorts = mapOf("movie:pl1:11" to "SHUFFLE:42"),
        )
        val parsed = IptvSettingsStore.parse(IptvSettingsStore.toJson(settings))
        assertEquals(settings.vodHiddenCategories, parsed.vodHiddenCategories)
        assertEquals(settings.vodGroupOrder, parsed.vodGroupOrder)
        assertEquals(settings.vodGroupNames, parsed.vodGroupNames)
        assertEquals(settings.vodGroupSorts, parsed.vodGroupSorts)
    }

    @Test
    fun `newest, oldest, recently added and rating put unknowns last`() {
        val catalog = listOf(
            item("No Year", rating = 9.0),
            item("Old", year = 1999, addedEpochSec = 300),
            item("New", year = 2024, rating = 7.5, addedEpochSec = 100),
            item("Mid", year = 2010, rating = 8.0, addedEpochSec = 200),
        )
        assertEquals(
            listOf("New", "Mid", "Old", "No Year"),
            IptvVodOrder.arrange(catalog, "NEWEST", merge = false).map { it.name },
        )
        assertEquals(
            listOf("Old", "Mid", "New", "No Year"),
            IptvVodOrder.arrange(catalog, "OLDEST", merge = false).map { it.name },
        )
        assertEquals(
            listOf("Old", "Mid", "New", "No Year"),
            IptvVodOrder.arrange(catalog, "RECENTLY_ADDED", merge = false).map { it.name },
        )
        assertEquals(
            listOf("No Year", "Mid", "New", "Old"),
            IptvVodOrder.arrange(catalog, "RATING", merge = false).map { it.name },
        )
    }

    @Test
    fun `merging counts copies and matches by TMDB id first`() {
        val catalog = listOf(
            item("Same Film (2020)", year = 2020, tmdbId = "55"),
            item("Same Film (2020) 4K", sourceId = "pl2", year = 2020, tmdbId = "55"),
            item("Same Film", year = 2021),
            item("Other", tmdbId = "55"),
        )
        val merged = IptvVodOrder.arrange(catalog, "DEFAULT", merge = true)
        assertEquals(2, merged.size)
        assertEquals(3, merged.first { it.tmdbId == "55" }.copies)
        assertEquals(1, merged.first { it.tmdbId.isEmpty() }.copies)
        // Without merging every copy shows.
        assertEquals(4, IptvVodOrder.arrange(catalog, "DEFAULT", merge = false).size)
    }

    @Test
    fun `a bogus zero tmdb id does not merge a whole category into one title`() {
        // Panels that send tmdb_id "0" for every title (the adult categories do): only a
        // positive number counts as an id, or everything collapses to a single "copy".
        assertEquals("", "0".validTmdbId())
        assertEquals("", "  ".validTmdbId())
        assertEquals("", "abc".validTmdbId())
        assertEquals("550", " 550 ".validTmdbId())

        val catalog = listOf(
            item("Adult One", tmdbId = "0"),
            item("Adult Two", tmdbId = "0"),
            item("Adult One", sourceId = "pl2", tmdbId = "0"),
        )
        val merged = IptvVodOrder.arrange(catalog, "DEFAULT", merge = true)
        assertEquals(2, merged.size)
        assertEquals(2, merged.first { it.name == "Adult One" }.copies)
        assertEquals(1, merged.first { it.name == "Adult Two" }.copies)
    }

    @Test
    fun `shuffle keeps a saved seed and encode renews it`() {
        val catalog = (1..8).map { item("Title $it") }
        val once = IptvVodOrder.arrange(catalog, "SHUFFLE:42", merge = false)
        val twice = IptvVodOrder.arrange(catalog, "SHUFFLE:42", merge = false)
        assertEquals(once.map { it.name }, twice.map { it.name })
        assertEquals("SHUFFLE", IptvVodOrder.nameOf("SHUFFLE:42"))
        assertEquals("A–Z", IptvVodOrder.label("NAME_AZ"))
        val encoded = IptvVodOrder.encode("SHUFFLE")
        assertTrue(encoded.startsWith("SHUFFLE:") && encoded.substringAfter(':').toLong() > 0, encoded)
        assertEquals("NAME_AZ", IptvVodOrder.encode("NAME_AZ"))
    }

    @Test
    fun `copies line up best quality first, then source and group`() {
        val copies = listOf(
            item("Film HD", sourceId = "pl2"),
            item("Film", sourceId = "pl1"),
            item("Film 4K", sourceId = "pl2"),
            item("Film FHD", sourceId = "pl1"),
            item("Film 4K", sourceId = "pl1", group = "Comedy", categoryId = "12"),
        )
        assertEquals(
            listOf("pl1:Comedy", "pl2:Action", "pl1:Action", "pl2:Action", "pl1:Action"),
            sortVodCopies(copies).map { "${it.sourceId}:${it.group}" },
        )
        assertEquals(
            listOf("Film 4K", "Film 4K", "Film FHD", "Film HD", "Film"),
            sortVodCopies(copies).map { it.name },
        )
    }

    @Test
    fun `quality badges read the name the TV way`() {
        assertEquals("4K HEVC", vodQualityOf("Some Film 2024 2160p HEVC"))
        assertEquals("Full HD", vodQualityOf("Some Film FHD"))
        assertEquals("HD", vodQualityOf("Some Film HD 720p"))
        assertEquals(null, vodQualityOf("Some Film"))
    }
}
