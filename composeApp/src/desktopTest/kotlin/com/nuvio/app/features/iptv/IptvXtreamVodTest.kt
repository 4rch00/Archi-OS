package com.nuvio.app.features.iptv

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The Xtream VOD catalogue path. Before this existed the desktop app read movies and series only
 * from the m3u_plus text export, so a provider that keeps series (or most of its list) out of that
 * export showed ~20k movies and no series while a phone showed the full catalogue.
 */
class IptvXtreamVodTest {
    private val folder = Files.createTempDirectory("nuvio-iptv-vod-test-")

    @BeforeTest
    fun wanted() {
        System.setProperty("nuvio.iptv.storageDir", folder.toString())
        IptvSettingsStore.save(IptvSettings(vodShown = true))
    }

    @AfterTest
    fun tidy() {
        System.clearProperty("nuvio.iptv.storageDir")
        folder.toFile().deleteRecursively()
    }

    @Test
    fun `without being wanted no movie is loaded`() = runBlocking {
        IptvSettingsStore.save(IptvSettings())
        withServer(Api(movies = """[{"stream_id":9,"name":"Some Film","category_id":"1"}]""")) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            assertTrue(guide.movies.isEmpty())
            assertTrue(guide.channels.isNotEmpty())
        }
    }

    private class Api(
        val sources: List<IptvSource> = emptyList(),
        val movies: String = "[]",
        val series: String = "[]",
        val movieCategories: String = "[]",
        val seriesCategories: String = "[]",
        val seriesInfo: String = "{}",
        val playlist: String? = null,
        val allowApi: Boolean = true,
    )

    private suspend fun withServer(api: Api, block: suspend (String, HttpServer) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/get.php") { exchange ->
            val body = api.playlist
            if (body == null) {
                exchange.sendResponseHeaders(884, -1)
            } else {
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            exchange.close()
        }
        server.createContext("/player_api.php") { exchange ->
            if (!api.allowApi) {
                val bytes = "<html>login</html>".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
                exchange.close()
                return@createContext
            }
            val query = exchange.requestURI.query.orEmpty()
            val body = when {
                query.contains("action=get_vod_categories") -> api.movieCategories
                query.contains("action=get_series_categories") -> api.seriesCategories
                query.contains("action=get_vod_streams") -> api.movies
                query.contains("action=get_series_info") -> api.seriesInfo
                query.contains("action=get_series") -> api.series
                query.contains("action=get_live_categories") -> """[{"category_id":"1","category_name":"News"}]"""
                query.contains("action=get_live_streams") ->
                    """[{"stream_id":42,"name":"Test Channel","category_id":"1","num":"1"}]"""
                else -> """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["mp4","m3u8"]},"server_info":{}}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.createContext("/xmltv.php") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}", server)
        } finally {
            server.stop(0)
        }
    }

    private fun xtreamSource(base: String) = IptvSource(
        id = "prov",
        name = "Provider",
        url = base,
        kind = "xtream",
        username = "user",
        password = "pass",
    )

    @Test
    fun `series are imported from the Xtream API`() = runBlocking {
        val api = Api(
            seriesCategories = """[{"category_id":"9","category_name":"Drama"}]""",
            series = """[{"series_id":501,"name":"Test Show","cover":"http://cover","category_id":"9"}]""",
        )
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            val series = guide.movies.filter { it.kind == VodKind.SERIES }
            assertEquals(1, series.size)
            val show = series.single()
            assertEquals("Test Show", show.name)
            assertEquals("Drama", show.group)
            assertEquals("http://cover", show.logo)
            assertEquals("501", show.seriesId)
            // A series has no link of its own, so it must not look playable.
            assertEquals("", show.url)
        }
    }

    @Test
    fun `movies come from the API with a playable link`() = runBlocking {
        val api = Api(
            movieCategories = """[{"category_id":"2","category_name":"Action"}]""",
            movies = """[{"stream_id":77,"name":"Test Movie","stream_icon":"http://poster","category_id":"2"}]""",
        )
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            val movies = guide.movies.filter { it.kind == VodKind.MOVIE }
            assertEquals(1, movies.size)
            val movie = movies.single()
            assertEquals("Test Movie", movie.name)
            assertEquals("Action", movie.group)
            // mp4 is in allowed_output_formats, so it must be preferred over ts.
            assertTrue(movie.url.endsWith("/movie/user/pass/77.mp4"), movie.url)
        }
    }

    /**
     * The reported symptom: a provider whose m3u_plus export omits series entirely. The API has
     * them, so they must appear.
     */
    @Test
    fun `series appear even when the playlist omits them`() = runBlocking {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-name="Test Channel" group-title="News",Test Channel
            http://127.0.0.1/live/user/pass/42.ts
            #EXTINF:-1 group-title="Movies",Playlist Movie
            http://127.0.0.1/movie/user/pass/99.mp4
        """.trimIndent()
        val api = Api(
            playlist = playlist,
            movies = """[{"stream_id":99,"name":"Playlist Movie","category_id":"2"}]""",
            series = """[{"series_id":501,"name":"Api Show","category_id":"9"}]""",
        )
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            assertEquals(1, guide.movies.count { it.kind == VodKind.SERIES })
            // The playlist's own movie must not be duplicated by the API's copy of it.
            assertEquals(1, guide.movies.count { it.name == "Playlist Movie" })
        }
    }

    /** The catalogue rows carry the facts the cards and detail page show; they must be kept. */
    @Test
    fun `movie and series metadata from the provider is kept`() = runBlocking {
        val api = Api(
            movieCategories = """[{"category_id":"2","category_name":"Action"}]""",
            movies = """
                [{"stream_id":77,"name":"Rich Movie","stream_icon":"http://poster","category_id":"2",
                  "rating":"8.4","releasedate":"2024-03-01","genre":"Action, Drama","tmdb_id":"12345",
                  "added":"1700000000","duration":"1:52:00","duration_secs":"6720","container_extension":"mkv"}]
            """.trimIndent(),
            seriesCategories = """[{"category_id":"9","category_name":"Drama"}]""",
            series = """
                [{"series_id":501,"name":"Rich Show","cover":"http://cover","category_id":"9",
                  "genre":"Drama","rating":"9.1","releasedate":"2019-09-01","tmdb_id":678,
                  "backdrop_path":["http://wide1","http://wide2"],"plot":"A show about things."}]
            """.trimIndent(),
            seriesInfo = """
                {"info":{"name":"Rich Show","cover":"http://cover2","plot":"A show about things, updated.",
                          "genre":"Drama, Mystery","rating":"9.2","releaseDate":"2019-09-01",
                          "tmdb_id":"678","imdb_id":"tt999","backdrop_path":"http://wide9"},
                 "episodes":{"1":[{"id":11,"episode_num":1,"title":"Pilot","season":1,
                                     "container_extension":"mp4",
                                     "info":{"duration":"00:45:00","movie_image":"http://still","plot":"The start."}}]}}
            """.trimIndent(),
        )
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            val movie = guide.movies.single { it.kind == VodKind.MOVIE }
            assertEquals("2", movie.categoryId)
            assertEquals("movie:prov:2", movie.categoryUid())
            assertEquals(2024, movie.year)
            assertEquals(8.4, movie.rating)
            assertEquals("Action, Drama", movie.genre)
            assertEquals("12345", movie.tmdbId)
            assertEquals(1_700_000_000L, movie.addedEpochSec)
            assertEquals(6720, movie.durationSeconds)

            val show = guide.movies.single { it.kind == VodKind.SERIES }
            assertEquals("678", show.tmdbId)
            assertEquals("http://wide1", show.backdrop)
            assertEquals("A show about things.", show.plot)
            assertEquals(2019, show.year)

            // The series' own info object fills in the rest when it is opened.
            val detailed = IptvLoader.loadSeriesDetails(xtreamSource(base), "501", show)
            assertEquals("http://cover2", detailed.logo)
            assertEquals("Drama, Mystery", detailed.genre)
            assertEquals(9.2, detailed.rating)
            assertEquals("tt999", detailed.imdbId)
            assertEquals("http://wide9", detailed.backdrop)
            assertEquals("A show about things, updated.", detailed.plot)

            val episodes = IptvLoader.loadSeriesEpisodes(xtreamSource(base), "501")
            assertEquals(2700, episodes.single().durationSeconds)
            assertEquals("http://still", episodes.single().image)
            assertEquals("The start.", episodes.single().plot)
        }
    }

    @Test
    fun `episodes are flattened and sorted`() = runBlocking {
        val api = Api(
            seriesInfo = """
                {"episodes":{
                  "2":[{"id":12,"episode_num":1,"title":"Second Season Start","season":2,"container_extension":"mp4"}],
                  "1":[{"id":11,"episode_num":2,"title":"Episode Two","season":1,"container_extension":"mp4"},
                       {"id":10,"episode_num":1,"season":1,"container_extension":"mp4"}]
                }}
            """.trimIndent(),
        )
        withServer(api) { base, _ ->
            val episodes = IptvLoader.loadSeriesEpisodes(xtreamSource(base), "501")
            assertEquals(3, episodes.size)
            assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), episodes.map { it.season to it.number })
            // A missing title falls back to the episode number.
            assertEquals("Episode 1", episodes.first().title)
            assertTrue(
                episodes.first().url.endsWith("/series/user/pass/10.mp4"),
                "episodes are served under /series/, got ${episodes.first().url}",
            )
        }
    }

    /** A provider that answers the API with an HTML login page must not break the M3U path. */
    @Test
    fun `an unusable API response falls back to the playlist`() = runBlocking {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-name="Test Channel" group-title="News",Test Channel
            http://127.0.0.1/live/user/pass/42.ts
            #EXTINF:-1 group-title="Movies",Playlist Only Movie
            http://127.0.0.1/movie/user/pass/99.mp4
        """.trimIndent()
        val api = Api(playlist = playlist, allowApi = false)
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            assertEquals(1, guide.channels.size)
            assertEquals(listOf("Playlist Only Movie"), guide.movies.map { it.name })
        }
    }

    /**
     * The 20k cap was global, so a large catalogue was truncated and series (listed last in an
     * m3u_plus export) were the first to go.
     */
    @Test
    fun `a catalogue larger than the old 20k cap is kept whole`() = runBlocking {
        val count = 25_000
        val movies = buildString {
            append('[')
            for (i in 1..count) {
                if (i > 1) append(',')
                append("""{"stream_id":$i,"name":"Movie $i","category_id":"2"}""")
            }
            append(']')
        }
        val api = Api(movies = movies)
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            assertEquals(count, guide.movies.count { it.kind == VodKind.MOVIE })
        }
    }

    @Test
    fun `an episode cache keeps only the most recent series`() {
        val items = (1..50).map { index ->
            VodItem(
                key = "k$index", sourceId = "s", sourceName = "S", name = "Show $index",
                logo = null, group = "G", number = index, url = "", headers = emptyMap(), drm = null,
                kind = VodKind.SERIES, seriesId = "$index",
                episodes = listOf(VodEpisode(1, 1, "E", "http://x/$index.mp4")),
            )
        }
        val trimmed = IptvXtreamVod.trimEpisodeCache(items)
        assertEquals(40, trimmed.count { it.episodes.isNotEmpty() })
        // The most recent ones are the ones kept.
        assertTrue(trimmed.last().episodes.isNotEmpty())
        assertTrue(trimmed.first().episodes.isEmpty())
    }

    @Test
    fun `no series id means no episode request`() = runBlocking {
        val api = Api()
        withServer(api) { base, _ ->
            assertTrue(IptvLoader.loadSeriesEpisodes(xtreamSource(base), "").isEmpty())
        }
    }

    /** A series is not playable on its own; the player must never be handed a blank link. */
    @Test
    fun `series entry carries no direct url`() = runBlocking {
        val api = Api(series = """[{"series_id":501,"name":"Show","category_id":"9"}]""")
        withServer(api) { base, _ ->
            val series = IptvXtreamVod.load(xtreamSource(base), VodKind.SERIES, listOf("mp4")) {
                java.net.URI(it).toURL().openStream()
            }
            val show = series?.single()
            assertEquals("", show?.url)
            assertEquals("501", show?.seriesId)
        }
    }

    /**
     * Episode links live under /series/, not /movie/. Using /movie/ for an episode id returns an
     * error, which is why an episode opened from the Movies tab would not play.
     */
    @Test
    fun `episode links use the series path`() = runBlocking {
        val api = Api(
            seriesInfo = """{"episodes":{"5":[{"id":903,"episode_num":3,"title":"E3","season":5,"container_extension":"mp4"}]}}""",
        )
        withServer(api) { base, _ ->
            val episode = IptvLoader.loadSeriesEpisodes(xtreamSource(base), "501").single()
            assertTrue(
                episode.url.endsWith("/series/user/pass/903.mp4"),
                "expected a /series/ link, got ${episode.url}",
            )
        }
    }

    /**
     * A provider's m3u_plus export lists every episode as its own entry. Those were counted as
     * movies (267k of them) and never reached the Series tab.
     */
    @Test
    fun `playlist episodes are filed under their show`() = runBlocking {
        val show = "Modern Family"
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("""#EXTINF:-1 tvg-name="Test Channel" group-title="News",Test Channel""")
            appendLine("http://127.0.0.1/live/user/pass/42.ts")
            // A real movie must stay a movie.
            appendLine("""#EXTINF:-1 group-title="Movies",Some Actual Film""")
            appendLine("http://127.0.0.1/movie/user/pass/501.mp4")
            for (episode in 1..3) {
                appendLine("""#EXTINF:-1 group-title="Series",$show S05 E0$episode""")
                appendLine("http://127.0.0.1/series/user/pass/90$episode.mp4")
            }
        }
        val api = Api(playlist = playlist, allowApi = false)
        withServer(api) { base, _ ->
            val guide = IptvLoader.load(listOf(xtreamSource(base)))
            assertEquals(listOf("Some Actual Film"), guide.movies.filter { it.kind == VodKind.MOVIE }.map { it.name })
            val series = guide.movies.filter { it.kind == VodKind.SERIES }
            assertEquals(1, series.size, "the three episodes should be one show")
            val grouped = series.single()
            assertEquals(show, grouped.name)
            assertEquals(listOf(1, 2, 3), grouped.episodes.map { it.number })
            assertEquals(5, grouped.episodes.first().season)
            // Episodes keep their own playable links, so no extra request is needed.
            assertTrue(grouped.episodes.first().url.contains("/series/"))
        }
    }

    /** Every identical episode must not collapse into one. */
    @Test
    fun `unnumbered playlist episodes keep separate entries`() {
        fun episode(name: String, url: String) = VodItem(
            key = url, sourceId = "s", sourceName = "S", name = name, logo = null,
            group = "Shows", number = 1, url = url, headers = emptyMap(), drm = null,
        )
        val split = IptvVodSplit.split(
            listOf(
                episode("Some Show", "http://x/series/user/pass/1.mp4"),
                episode("Some Show", "http://x/series/user/pass/2.mp4"),
            ),
        )
        val show = split.single()
        assertEquals(VodKind.SERIES, show.kind)
        assertEquals(listOf(1, 2), show.episodes.map { it.number })
    }

    /** A film whose name happens to contain an episode-like pattern must stay a movie. */
    @Test
    fun `movie with a pattern-like name is not grouped as a series`() {
        val film = VodItem(
            key = "k", sourceId = "s", sourceName = "S", name = "Se7en", logo = null,
            group = "Movies", number = 1, url = "http://x/movie/user/pass/1.mp4",
            headers = emptyMap(), drm = null,
        )
        val split = IptvVodSplit.split(listOf(film))
        assertEquals(VodKind.MOVIE, split.single().kind)
    }
}
