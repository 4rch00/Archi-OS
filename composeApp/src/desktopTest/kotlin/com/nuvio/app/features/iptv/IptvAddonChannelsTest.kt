package com.nuvio.app.features.iptv

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IptvAddonChannelsTest {
    @Test
    fun `catalog response becomes channel entries and ignores unknown fields`() {
        val body = """{"metas":[
            {"id":"ch1","type":"tv","name":"News One FHD","poster":"http://x/p.png","extra":1},
            {"id":"","name":"No id"},
            {"id":"ch2","name":"","logo":"http://x/l.png"}
        ]}"""
        val metas = IptvAddonChannels.parseCatalogMetas(body)
        assertEquals(listOf("ch1", "", "ch2"), metas.map { it.id })
        assertEquals("News One FHD", metas[0].name)
        assertEquals("http://x/p.png", metas[0].poster)
        assertEquals("http://x/l.png", metas[2].logo)
    }

    @Test
    fun `a broken catalog response gives no channels rather than failing`() {
        assertEquals(emptyList(), IptvAddonChannels.parseCatalogMetas("<html>rate limited</html>"))
    }

    @Test
    fun `first stream with a link is used`() {
        val body = """{"streams":[{"name":"empty"},{"url":"  "},{"url":"https://cdn.example/live.m3u8"}]}"""
        assertEquals("https://cdn.example/live.m3u8", IptvAddonChannels.parseStreamUrl(body))
    }

    @Test
    fun `no stream gives no link`() {
        assertNull(IptvAddonChannels.parseStreamUrl("""{"streams":[]}"""))
        assertNull(IptvAddonChannels.parseStreamUrl("not json"))
    }

    private val pengu = listOf(
        com.nuvio.app.features.addons.AddonCatalog(type = "tv", id = "pg_drama", name = "USA 24 7 Drama - TV"),
        com.nuvio.app.features.addons.AddonCatalog(type = "tv", id = "pg_news", name = "USA News - TV"),
        com.nuvio.app.features.addons.AddonCatalog(type = "movie", id = "pg_movies", name = "Movies"),
    )

    private fun catalogless(name: String) = IptvSource(
        id = "a56ca3bc", name = name, url = "https://pengu.uk/x", kind = "addon", catalogId = "",
    )

    @Test
    fun `a catalog-less add-on source takes the live catalog named like its catalog part`() {
        val found = IptvAddonChannels.catalogFor(pengu, catalogless("PenguPlay · USA 24 7 Drama - TV"))
        assertEquals("pg_drama", found?.id)
    }

    @Test
    fun `a catalog-less source with no name match takes the only live catalog, and none when several`() {
        val only = listOf(pengu[0], pengu[2])
        assertEquals("pg_drama", IptvAddonChannels.catalogFor(only, catalogless("PenguPlay · Other"))?.id)
        assertNull(IptvAddonChannels.catalogFor(pengu, catalogless("PenguPlay · Other")))
    }

    @Test
    fun `a source with its catalog id reads that catalog, and a missing id gives none`() {
        val withId = IptvSource(id = "x", name = "P", url = "https://pengu.uk/x", kind = "addon", catalogId = "pg_news")
        assertEquals("pg_news", IptvAddonChannels.catalogFor(pengu, withId)?.id)
        val gone = withId.copy(catalogId = "pg_gone")
        assertNull(IptvAddonChannels.catalogFor(pengu, gone))
    }

    @Test
    fun `guide list page gives each channel its programmes and drops bad times`() {
        val body = """{"metasDetailed":[
            {"id":"pp-live:pengutv~a2_1600559","name":"📺 24/7: DAVE","videos":[
                {"title":"Rick Stein's Secret France","startTime":"2026-12-04T16:00:00.000Z","endTime":"2026-12-04T18:00:00.000Z","overview":"Food"},
                {"title":"Backwards","startTime":"2026-12-04T18:00:00.000Z","endTime":"2026-12-04T17:00:00.000Z"},
                {"title":"No times"}
            ]},
            {"id":"x","name":"Empty","videos":[]}
        ]}"""
        val page = IptvAddonChannels.parseGuideChannels(body)
        assertEquals(listOf("pp-live:pengutv~a2_1600559", "x"), page.map { it.id })
        val dave = page[0].programs
        assertEquals(1, dave.size)
        assertEquals("Rick Stein's Secret France", dave[0].title)
        assertEquals("Food", dave[0].description)
        assertEquals(2 * 60 * 60_000L, dave[0].stopMs - dave[0].startMs)
        assertEquals(emptyList(), page[1].programs)
    }

    @Test
    fun `source id is stable and ignores a trailing slash on the addon url`() {
        assertEquals(
            IptvAddonChannels.sourceId("https://addon.example/manifest.json", "tv_main", "tv"),
            IptvAddonChannels.sourceId("https://addon.example/manifest.json/", "tv_main", "tv"),
        )
    }

    @Test
    fun `source id is the shared hash, the same as the TV and phone write`() {
        // "addon_" + the first 32 hex characters of SHA-256("https://addon.example|tv_main|tv").
        val expected = "addon_76689490f1d4c44bff65d41d00440f1f"
        assertEquals(expected, IptvAddonChannels.sourceId("https://addon.example/manifest.json", "tv_main", "tv"))
        assertEquals(expected, IptvAddonChannels.sourceId("https://addon.example/MANIFEST.JSON", "tv_main", " TV "))
        assertEquals(expected, IptvAddonChannels.sourceId("https://addon.example", "tv_main", ""))
    }

    @Test
    fun `the addon address drops the manifest suffix in any letter case and keeps the query`() {
        assertEquals("https://addon.example", IptvAddonChannels.addonBaseUrl("https://addon.example/Manifest.json"))
        assertEquals("https://addon.example/cfg?x=1", IptvAddonChannels.addonBaseUrl(" https://addon.example/cfg/manifest.json?x=1 "))
    }

    /** An add-on with 40 genres of [perGenre] channels, answering at most [pageSize] at a time. */
    private class FakeAddon(private val perGenre: (Int) -> Int, private val pageSize: Int, private val featuredOnly: Boolean = false) {
        val genres = (1..40).map { "G$it" }
        val all = genres.flatMapIndexed { g, name ->
            (1..perGenre(g)).map { IptvAddonChannels.CatalogMeta(id = "$name-$it", name = "$name $it", genres = JsonArray(listOf(JsonPrimitive(name)))) }
        }
        var requests = 0
        val pager = IptvAddonChannels.CatalogPager { genre, skip ->
            synchronized(this) { requests++ }
            val from = when {
                genre.isNotEmpty() -> all.filter { it.id.startsWith("$genre-") }
                featuredOnly -> all.filter { it.id.endsWith("-1") }
                else -> all
            }
            from.drop(skip).take(pageSize)
        }
    }

    @Test
    fun `a list whose entries name their genres is read at once and completely`() = runBlocking {
        val addon = FakeAddon({ 500 }, pageSize = 2_000)
        val read = addon.pager.readWithoutGenres(addon.genres)
        assertEquals(addon.all.map { it.id }.toSet(), read?.map { it.second.id }?.toSet())
        assertEquals("G1", read?.first()?.first)
        assertTrue(addon.requests < 20, "requests: ${addon.requests}")
    }

    @Test
    fun `an answer that only shows some channels per genre is not taken for the whole list`() = runBlocking {
        val addon = FakeAddon({ 500 }, pageSize = 2_000, featuredOnly = true)
        assertNull(addon.pager.readWithoutGenres(addon.genres))
    }

    @Test
    fun `reading by genre skips the empty last pages and misses nothing`() = runBlocking {
        val addon = FakeAddon({ if (it == 0) 450 else 30 }, pageSize = 200)
        val ids = addon.genres.flatMap { addon.pager.read(it) }.map { it.id }
        assertEquals(addon.all.map { it.id }, ids)
        // 3 pages for the big genre and one for each other; before, every genre cost one more.
        assertEquals(42, addon.requests)
    }
}
