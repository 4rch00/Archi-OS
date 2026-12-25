package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import android.util.Base64
import com.nuvio.stalker.StalkerConfig
import com.nuvio.stalker.StalkerContentKind
import com.nuvio.stalker.StalkerStreamRef
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.stalker.StalkerGateway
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
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class LiveTvChannelCacheRoundTripTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences
    private lateinit var repository: LiveTvRepository
    private val profileFlow = MutableStateFlow(1)

    private val alphaId = "alpha"
    private val bravoId = "bravo"
    private val portalId = "portal"
    private val seriesPlaylistId = "series247"

    private val portalConfig = StalkerConfig(
        portalUrl = "https://portal.invalid/c/",
        mac = "00:1A:79:00:00:01",
        serialNumber = "serial-fixture",
        deviceId = "device-fixture"
    )

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("live_tv_cache_roundtrip").toFile()
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns tempDir
            every { cacheDir } returns File(tempDir, "cache").apply { mkdirs() }
            every { noBackupFilesDir } returns File(tempDir, "no_backup").apply { mkdirs() }
            every { packageName } returns "com.nuvio.test"
        }
        val profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns profileFlow
            every { profiles } returns MutableStateFlow(
                listOf(UserProfile(id = 1, name = "One", avatarColorHex = "#1E88E5"))
            )
        }
        preferences = LiveTvPreferences(context, profileManager)
        repository = LiveTvRepository(
            context,
            preferences,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk<MetaRepository>(relaxed = true)
        )
    }

    @After
    fun tearDown() {
        runCatching { repository.cancelScopeForTest() }
        tempDir.deleteRecursively()
    }

    private fun writePlaylist(id: String, text: String) {
        val dir = File(tempDir, "livetv/playlists").apply { mkdirs() }
        File(dir, "${fileNameForId(id)}.m3u").writeText(text, Charsets.UTF_8)
    }

    private fun alphaPlaylist() = """
        #EXTM3U url-tvg="https://guide.example/alpha.xml" catchup="default" catchup-days="3" catchup-source="https://catchup.example/replay?utc={utc}" tvg-shift="+1.5"
        #EXTVLCOPT:http-user-agent=Alpha Agent
        #EXTINF:-1 tvg-id="alpha.news" tvg-name="Café Nouvelles" tvg-logo="https://logo.example/news.png" group-title="Actualités",Café Nouvelles
        https://stream.example/live/alpha/news.ts|Referer=https://ref.example/&Origin=https://origin.example
        #EXTINF:-1 tvg-id="alpha.hidden" group-title="Hidden",Hidden Unfav
        https://stream.example/live/alpha/hidden-unfav.ts
        #EXTINF:-1 tvg-id="alpha.fav" group-title="Hidden",Hidden Fav
        https://stream.example/live/alpha/hidden-fav.ts
        #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
        #KODIPROP:inputstream.adaptive.license_key=https://license.example/key|Authorization=Bearer%20Token
        #EXTINF:-1 tvg-id="alpha.drm" group-title="Visible",DRM Channel
        https://stream.example/live/alpha/drm.mpd
    """.trimIndent()

    private fun bravoPlaylist() = """
        #EXTM3U
        #EXTINF:-1 tvg-id="bravo.sports" group-title="Sports",Bravo Sports
        https://stream.example/live/bravo/sports.ts|User-Agent=Entry%20Agent
    """.trimIndent()

    private fun stalkerPlaylist(): String {
        val identity = StalkerGateway.configIdentity(portalConfig)
        val group = Base64.encodeToString("Portal Group".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val ref = StalkerStreamRef(
            kind = StalkerContentKind.LIVE,
            providerId = "provider-ch7",
            command = "ffmpeg http://portal.invalid/ch/7_",
            useHttpTmpLink = true,
            useLoadBalancing = false,
            sourceIdentity = identity
        )
        val encodedRef = Base64.encodeToString(ref.encode().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return """
            #EXTM3U
            #NUVIO-STALKER-CONFIG:$identity
            #EXTINF:-1 tvg-id="provider-ch7" tvg-name="Portal Sports" tvg-logo="https://logo.example/portal.png" group-title="stalker-group:$group",Portal Sports
            stalker-ref:$encodedRef
        """.trimIndent()
    }

    private fun seriesPlaylist() = """
        #EXTM3U
        #EXTINF:-1 tvg-logo="https://logo.example/series.png" group-title="Séries 24/7",Boucle 24/7
        series-ref:1700000000000/series/tt1234567
    """.trimIndent()

    @Test
    fun `cache round trip keeps unicode metadata headers hidden groups favorites catchup DRM 24-7 and Stalker`() = runBlocking {
        writePlaylist(alphaId, alphaPlaylist())
        writePlaylist(bravoId, bravoPlaylist())
        writePlaylist(portalId, stalkerPlaylist())
        writePlaylist(seriesPlaylistId, seriesPlaylist())

        val alpha = PlaylistSource(
            id = alphaId, name = "Alpha Télé", url = "https://provider.example/alpha.m3u",
            userAgent = "Playlist Agent", channelCount = 60_000
        )
        val bravo = PlaylistSource(
            id = bravoId, name = "Bravo", url = "https://provider.example/bravo.m3u"
        )
        val portal = PlaylistSource(
            id = portalId, name = "Portal", url = "", sourceType = "stalker",
            stalkerConfig = portalConfig, importVod = false, importLive = true
        )
        val series = PlaylistSource(
            id = seriesPlaylistId, name = "Nuvio One 24/7", url = "",
            sourceType = PlaylistSource.SERIES_TYPE, seriesId = "tt1234567",
            seriesAnchorMs = 1_700_000_000_000L,
            seriesEntries = """[{"i":"tt1234567","t":"series","a":1700000000000,"n":"Boucle 24/7"}]""",
            importVod = false, useEmbeddedEpg = false
        )
        preferences.updatePlaylists { listOf(alpha, bravo, portal, series) }
        preferences.updateHiddenGroups(show = emptySet(), hide = setOf("$alphaId::Hidden"))
        preferences.toggleFavorite("$alphaId|alpha.fav|Hidden Fav")
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, 60_000)

        repository.buildChannelsForTest(fixedMessage = "fixture", profileId = 1)
        val built = repository.channels.value
        assertEquals(listOf("Café Nouvelles", "Hidden Unfav", "Hidden Fav", "DRM Channel", "Bravo Sports", "Portal Sports", "Boucle 24/7"),
            built.map { it.name })
        assertEquals(listOf(alphaId, alphaId, alphaId, alphaId, bravoId, portalId, seriesPlaylistId),
            built.map { it.sourceId })
        assertEquals(listOf("alpha::Actualités", "alpha::Hidden", "alpha::Hidden", "alpha::Visible",
            "bravo::Sports", "portal::Portal Group", "series247::Séries 24/7"), built.map { it.groupId })

        val news = built[0]
        assertEquals("https://stream.example/live/alpha/news.ts", news.url)
        assertEquals("Alpha Agent", news.headers["User-Agent"])
        assertEquals("https://ref.example/", news.headers["Referer"])
        assertEquals("https://origin.example", news.headers["Origin"])
        assertEquals("default", news.catchup?.type)
        assertEquals(3, news.catchup?.days)
        assertEquals("https://catchup.example/replay?utc={utc}", news.catchup?.source)
        assertEquals(90, news.tvgShiftMinutes)
        assertEquals(setOf(alphaId, portalId), repository.playlistsWithOwnGuide(listOf(alpha, bravo, portal, series)))
        assertFalse("visible group stays a plain string", news.compactHttpLink)

        val hidden = built[1]
        assertTrue("hidden non-favorite uses compact link on low heap large list", hidden.compactHttpLink)
        assertEquals("https://stream.example/live/alpha/hidden-unfav.ts", hidden.url)
        assertEquals("Playlist Agent", hidden.headers["User-Agent"])

        val favorite = built[2]
        assertFalse("favorite in hidden group is kept as a plain string", favorite.compactHttpLink)
        assertEquals("https://stream.example/live/alpha/hidden-fav.ts", favorite.url)
        val hiddenEverywhere = preferences.currentHiddenEverywhere()
        assertTrue(hiddenEverywhere.hides(hidden.key, hidden.groupId, hidden.group))
        assertFalse(hiddenEverywhere.hides(favorite.key, favorite.groupId, favorite.group))

        val drmChannel = built[3]
        assertEquals("widevine", drmChannel.drm?.scheme)
        assertEquals("https://license.example/key", drmChannel.drm?.license)
        assertEquals("Bearer Token", drmChannel.drm?.licenseHeaders?.get("Authorization"))

        val sports = built[4]
        assertEquals("Bravo Sports", sports.name)
        assertEquals("Entry Agent", sports.headers["User-Agent"])

        val portalChannel = built[5]
        assertEquals("stalker:$portalId:provider-ch7", portalChannel.url)
        assertEquals("provider-ch7", portalChannel.tvgId)
        assertNotNull("Stalker stream ref survives parsing", portalChannel.stalkerRef)
        assertEquals("provider-ch7", portalChannel.stalkerRef?.providerId)
        assertEquals("Portal Group", portalChannel.group)

        val seriesChannel = built[6]
        assertEquals("series-ref:1700000000000/series/tt1234567", seriesChannel.url)
        assertTrue(seriesChannel.url.startsWith("series-ref:"))
        assertEquals("Séries 24/7", seriesChannel.group)

        repository.saveChannelsForTest(profileId = 1)
        assertTrue(File(tempDir, "livetv/channels_cache3.bin").length() > 0L)

        repository.seedStateForTest(emptyList())
        assertTrue("matching fingerprint reloads the cache", repository.loadSavedChannelsForTest(profileId = 1))
        val loaded = repository.channels.value
        assertEquals(built.size, loaded.size)
        // Compare every persisted field; compact links read under a smaller actual count are
        // restored as plain strings, so normalize the original links before equality.
        assertEquals(built.map { it.copy(url = it.url) }, loaded)
        assertEquals(hidden.key, loaded[1].key)
        assertTrue("reloaded metadata keeps the 24/7 series reference", loaded[6].url.startsWith("series-ref:"))
        assertEquals("https://stream.example/live/alpha/hidden-unfav.ts", loaded[1].url)
        assertEquals("https://stream.example/live/alpha/hidden-fav.ts", loaded[2].url)
        assertEquals(portalChannel.stalkerRef, loaded[5].stalkerRef)
        assertEquals("series-ref:1700000000000/series/tt1234567", loaded[6].url)
        assertEquals("User-Agent", loaded[4].headers.keys.single())
        assertEquals("Entry Agent", loaded[4].headers.getValue("User-Agent"))

        // An edited playlist is out of date: the saved list is still usable immediately while
        // the caller is told it must rebuild.
        File(tempDir, "livetv/playlists/${fileNameForId(alphaId)}.m3u")
            .appendText("\n#EXTINF:-1,Added Later\nhttps://stream.example/live/alpha/later.ts\n")
        repository.seedStateForTest(emptyList())
        assertFalse(repository.loadSavedChannelsForTest(profileId = 1))
        assertEquals(7, repository.channels.value.size)
        assertEquals("https://stream.example/live/alpha/news.ts", repository.channels.value[0].url)
    }

    @Test
    fun largeThreeProviderImportAndReopen() = runBlocking {
        org.junit.Assume.assumeTrue("Opt in with NUVIO_LARGE_IPTV=1", System.getenv("NUVIO_LARGE_IPTV") == "1")
        val count = 197_281
        val sources = (1..3).map { PlaylistSource("p$it", "Provider $it", "https://p$it.invalid/data.m3u") }
        val dir = File(tempDir, "livetv/playlists").apply { mkdirs() }
        for ((offset, source) in sources.withIndex()) {
            val id = source.id
            File(dir, "${fileNameForId(id)}.m3u").bufferedWriter().use { writer ->
                writer.appendLine("#EXTM3U")
                for (n in offset until count step 3) {
                    val group = if (n % 10 < 2) "Visible" else "Hidden"
                    writer.appendLine("""#EXTINF:-1 tvg-id="station.$n" tvg-name="Station $n" group-title="$group",Station $n""")
                    writer.appendLine("https://$id.invalid/live/demo/fixture/$n.ts")
                }
            }
        }
        preferences.updatePlaylists { sources }
        preferences.updateHiddenGroups(emptySet(), sources.mapTo(HashSet()) { it.id + "::Hidden" })
        preferences.toggleFavorite("p3|station.2|Station 2")
        repository.testMemoryLimits = LiveTvMemoryPolicy.limits(384, count)
        fun report(stage: String, start: Long) {
            val runtime = Runtime.getRuntime()
            val channels = repository.channels.value
            println("IPTV_STRESS $stage elapsedMs=${(System.nanoTime() - start) / 1_000_000} " +
                "channels=${channels.size} compact=${channels.count { it.compactHttpLink }} " +
                "jvmUsedMiB=${(runtime.totalMemory() - runtime.freeMemory()) / 1048576}")
            assertEquals(count, channels.size)
            assertTrue(channels.count { it.compactHttpLink } > 100_000)
            assertFalse(channels.first { it.key == "p3|station.2|Station 2" }.compactHttpLink)
            assertTrue(channels.none { it.group == "Visible" && it.compactHttpLink })
            for (ch in channels.asSequence().filter { it.compactHttpLink }.take(10)) {
                val n = ch.name.substringAfter("Station ")
                assertEquals("https://${ch.sourceId}.invalid/live/demo/fixture/$n.ts", ch.url)
            }
            ForkDns.addProviderHosts(channels)
        }
        val start = System.nanoTime()
        repository.buildChannelsForTest(fixedMessage = "fixture", profileId = 1)
        report("first-import", start)
        repository.saveChannelsForTest(1)
        repository.seedStateForTest(emptyList())
        val reload = System.nanoTime()
        assertTrue(repository.loadSavedChannelsForTest(1))
        report("cache-reopen", reload)
    }
}
