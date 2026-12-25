package com.nuvio.tv.livetv.data

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.junit.Assert.*
import org.junit.Test

/** Same-named movies with different stories get their own poster and Find & stream match. */
class LiveTvPosterResolverSameNameTest {
    private fun emptyStore() = mockk<LiveTvPosterStore>(relaxed = true).also { db ->
        every { db.get(any()) } returns null
    }

    @Test fun emptyBackgroundSearchSurvivesRestartButAllowsUrgentAndNewProvider() = runBlocking {
        val catalogs = Catalogs(ContentType.MOVIE, emptyList())
        val db = emptyStore()
        val keys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        every { db.put(any(), null) } answers { keys.add(firstArg<String>()); Unit }
        every { db.get(any()) } answers { if (firstArg<String>() in keys) "" else null }
        suspend fun search(provider: String = "fixture", urgent: Boolean = false) {
            assertNull(resolver(catalogs, ContentType.MOVIE, db, provider)
                .matchFor("Dune", series = false, year = 2021, urgent = urgent))
        }
        search()
        search()
        assertEquals(1, catalogs.requests)
        assertTrue(keys.single().startsWith(VOD_EMPTY_PREFIX))
        assertFalse(keys.single().contains("fixture"))
        search(urgent = true)
        assertEquals(2, catalogs.requests)
        search(provider = "changed")
        assertEquals(3, catalogs.requests)
    }

    @Test fun overlappingBackgroundRequestsShareOneMovieSearch() = runBlocking {
        val film = movie("tt1160419", "Dune", "https://fixture.invalid/dune.png", "Arrakis", "2021")
        val catalogs = Catalogs(ContentType.MOVIE, listOf(film))
        val resolver = resolver(catalogs, ContentType.MOVIE)
        val hits = List(12) { async { resolver.matchFor("Dune", series = false, year = 2021) } }.awaitAll()
        assertTrue(hits.all { it?.meta?.id == film.id })
        assertEquals(1, catalogs.requests)
    }

    @Test fun `same-name movies with different descriptions do not share a cached poster`() = runBlocking {
        val first = movie(
            id = "tt1978", name = "Dune", poster = "https://fixture.invalid/1978.png",
            description = "A young duke travels to a desert planet to secure a priceless spice.", year = "1984"
        )
        val second = movie(
            id = "tt2018", name = "Dune", poster = "https://fixture.invalid/2018.png",
            description = "A woman inherits her grandmother's seaside boarding house and uncovers a secret.", year = "2021"
        )
        val catalogs = Catalogs(ContentType.MOVIE, listOf(first, second))
        val resolver = resolver(catalogs, ContentType.MOVIE)

        val a = resolver.posterFor("Dune", cluesIn = LiveTvPosterResolver.Clues(description = first.description), urgent = true)
        val b = resolver.posterFor("Dune", cluesIn = LiveTvPosterResolver.Clues(description = second.description), urgent = true)

        assertEquals(first.poster, a)
        assertEquals("the second film must not reuse the first film's poster", second.poster, b)
        assertEquals("each description gets its own lookup", 2, catalogs.requests)
    }

    @Test fun `series with different episode descriptions keep one cached poster`() = runBlocking {
        val show = movie(
            id = "ttshow", name = "Fargo", poster = "https://fixture.invalid/show.png",
            description = "A mild-mannered insurance salesman gets entangled in a bizarre crime scheme.", year = "2014", type = ContentType.SERIES
        )
        val catalogs = Catalogs(ContentType.SERIES, listOf(show))
        val resolver = resolver(catalogs, ContentType.SERIES)
        val hint = LiveTvPosterResolver.TypeHint(LiveTvPosterResolver.Kind.SERIES, strong = true)

        val a = resolver.posterFor(
            "Fargo", hint,
            LiveTvPosterResolver.Clues(description = "The first episode brings a drifter to a snowy Minnesota town with a deadly secret."), urgent = true
        )
        val b = resolver.posterFor(
            "Fargo", hint,
            LiveTvPosterResolver.Clues(description = "Another episode follows a grocery store dispute that escalates into chaos."), urgent = true
        )

        assertEquals(show.poster, a)
        assertEquals(show.poster, b)
        assertEquals("a show is looked up once per episode, not once per description", 1, catalogs.requests)
    }

    @Test fun `titleFor uses different descriptions for same-name movies`() = runBlocking {
        val first = movie(
            id = "tt1978", name = "Dune", poster = "https://fixture.invalid/1978.png",
            description = "A young duke travels to a desert planet to secure a priceless spice.", year = "1984"
        )
        val second = movie(
            id = "tt2018", name = "Dune", poster = "https://fixture.invalid/2018.png",
            description = "A woman inherits her grandmother's seaside boarding house and uncovers a secret.", year = "2021"
        )
        val catalogs = Catalogs(ContentType.MOVIE, listOf(first, second))
        val resolver = resolver(catalogs, ContentType.MOVIE)

        val a = resolver.titleFor("Dune", cluesIn = LiveTvPosterResolver.Clues(description = first.description), urgent = true)
        val b = resolver.titleFor("Dune", cluesIn = LiveTvPosterResolver.Clues(description = second.description), urgent = true)

        assertEquals("tt1978", a?.meta?.id)
        assertEquals("tt2018", b?.meta?.id)
        assertEquals("Find & stream looks each film up by its own description", 2, catalogs.requests)
    }

    @Test fun `a clearly shared description gets a strong score bonus`() {
        val catalogs = Catalogs(ContentType.MOVIE, emptyList())
        val resolver = resolver(catalogs, ContentType.MOVIE)
        val score = LiveTvPosterResolver::class.java.getDeclaredMethod(
            "score", MetaPreview::class.java, LiveTvPosterResolver.Clues::class.java
        ).apply { isAccessible = true }
        val guide = "Masked killer stalks babysitters in Haddonfield on Halloween night"
        val sameStory = movie(
            id = "tt1", name = "Halloween", poster = "p1",
            description = "A masked killer stalks babysitters in Haddonfield on Halloween night.", year = "1978"
        )
        val sharedTwo = movie(
            id = "tt2", name = "Halloween", poster = "p2",
            description = "Masked killer returns home.", year = "2018"
        )

        // 7 shared words out of 7: 60 * 1.0 plus the +100 "clearly the same story" bonus.
        assertEquals(160.0, score.invoke(resolver, sameStory, LiveTvPosterResolver.Clues(description = guide)) as Double, 0.001)
        // Only 2 shared words: 60 * 0.5, no bonus.
        assertEquals(30.0, score.invoke(resolver, sharedTwo, LiveTvPosterResolver.Clues(description = guide)) as Double, 0.001)
    }

    private fun movie(
        id: String, name: String, poster: String, description: String, year: String,
        type: ContentType = ContentType.MOVIE
    ): MetaPreview =
        MetaPreview(
            id, type, name = name, poster = poster, posterShape = PosterShape.POSTER,
            background = null, logo = null, description = description, releaseInfo = year,
            imdbRating = null, genres = emptyList()
        )

    private class Catalogs(private val type: ContentType, private val items: List<MetaPreview>) : CatalogRepository {
        var requests = 0
        override fun getCatalog(addonBaseUrl: String, addonId: String, addonName: String, catalogId: String,
            catalogName: String, type: String, skip: Int, skipStep: Int, extraArgs: Map<String, String>,
            supportsSkip: Boolean, posterScreen: CustomPosterScreen, forceRefresh: Boolean): Flow<NetworkResult<CatalogRow>> = flow {
            requests++
            kotlinx.coroutines.yield()
            val meta = items.getOrNull(requests - 1) ?: items.lastOrNull()
            emit(NetworkResult.Success(CatalogRow(addonBaseUrl, addonName, addonBaseUrl, "search", "Search",
                this@Catalogs.type, items = listOfNotNull(meta))))
        }
    }

    private fun resolver(
        catalogs: Catalogs, type: ContentType, store: LiveTvPosterStore = emptyStore(),
        provider: String = "fixture"
    ): LiveTvPosterResolver {
        val installed = listOf(addon(provider, type))
        val addons = object : AddonRepository {
            override fun getInstalledAddons() = flowOf(installed)
            override suspend fun fetchAddon(baseUrl: String): NetworkResult<Addon> = error("Not used")
            override suspend fun addAddon(url: String) = Unit
            override suspend fun removeAddon(url: String) = Unit
            override suspend fun setAddonOrder(urls: List<String>) = Unit
            override suspend fun setAddonEnabled(url: String, enabled: Boolean) = Unit
        }
        return LiveTvPosterResolver(addons, catalogs, store)
    }

    private fun addon(id: String, type: ContentType) = Addon(id, id, version = "1", description = null, logo = null,
        baseUrl = "https://fixture.invalid/$id", catalogs = listOf(CatalogDescriptor(type,
            id = "search", name = "Search", extra = listOf(CatalogExtra("search")))),
        types = listOf(type), resources = emptyList())
}
