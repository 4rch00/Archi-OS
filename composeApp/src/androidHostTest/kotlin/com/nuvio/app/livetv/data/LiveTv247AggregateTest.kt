package com.nuvio.app.livetv.data

import android.content.Context
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPrefsData
import com.nuvio.app.livetv.platform.LiveTvPrefsDataStore
import com.nuvio.app.music.MusicPrefs
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

/**
 * 24/7 custom definitions synced from another device must become visible aggregate channels
 * with generated listings, stay out of ordinary guide matching, and stay removed after a sync
 * deletion. Also covers disabled aggregate playlists and two profiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTv247AggregateTest {
    private lateinit var context: Context
    private lateinit var profile: LiveTvProfile
    private lateinit var prefs: LiveTvPreferences
    private lateinit var guideDb: EpgDatabase
    private lateinit var repository: LiveTvRepository

    private val aggregateFile = "playlists/${SeriesChannels.AGGREGATE_ID}.m3u"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        MusicPrefs.initialize(context)
        context.deleteDatabase("livetv_guide.db")
        LiveTvFiles.dirPath()?.let { File(it).deleteRecursively() }
        profile = LiveTvProfile()
        prefs = LiveTvPreferences(profile, InMemoryPrefsStore(), InMemoryPrefsStore())
        guideDb = EpgDatabase(context)
        repository = LiveTvRepository(prefs, guideDb, profile)
    }

    @After
    fun tearDown() {
        guideDb.close()
        context.deleteDatabase("livetv_guide.db")
        LiveTvFiles.dirPath()?.let { File(it).deleteRecursively() }
    }

    private class InMemoryPrefsStore : LiveTvPrefsDataStore {
        private val lock = Any()
        private val state = MutableStateFlow(LiveTvPrefsData(emptyMap()))
        override val data: Flow<LiveTvPrefsData> = state
        override suspend fun edit(transform: (MutableMap<String, Any?>) -> Unit) {
            synchronized(lock) {
                val map = state.value.asMap.toMutableMap()
                transform(map)
                state.value = LiveTvPrefsData(map)
            }
        }
    }

    private fun customDef(id: String, name: String, anchorMs: Long): CustomChannelDef = CustomChannelDef(
        id = id,
        name = name,
        poster = "",
        anchorMs = anchorMs,
        shuffle = false,
        entries = listOf(
            CustomChannelEntry(
                parentType = "series",
                parentId = "tt_$id",
                parentTitle = name,
                videoId = "vid_$id:1:1",
                season = 1,
                episode = 1,
                title = "Pilot",
                durationMs = 3_600_000L,
            ),
        ),
    )

    private fun customChannel(): LiveChannel? =
        repository.channels.value.firstOrNull { it.sourceId == SeriesChannels.AGGREGATE_ID }

    @Test
    fun `synced custom definition becomes aggregate channel with generated guide entries`() = runBlocking {
        val now = System.currentTimeMillis()
        val def = customDef("custom_sync_1", "Synced Show", now - 60_000L)
        CustomChannels.save(1, listOf(def))

        repository.rebuild()

        assertTrue(prefs.currentPlaylists().any { it.id == SeriesChannels.AGGREGATE_ID })
        assertTrue(LiveTvFiles.exists(aggregateFile))
        val scheduleFile = "playlists/${SeriesChannels.playlistIdFor(def.id)}.series"
        assertTrue(LiveTvFiles.exists(scheduleFile))

        val channel = customChannel()
        assertNotNull(channel)
        channel!!
        assertEquals(SeriesChannels.customRef(def.anchorMs, def.id), channel.url)
        assertTrue(SeriesChannels.isCustomRef(channel.url))

        val listings = repository.programs.value[channel.key].orEmpty()
        assertTrue(listings.isNotEmpty())
        assertTrue(listings.any { it.title == "Synced Show" })

        // A missing schedule file is rebuilt from the definition before playback/guide use.
        LiveTvFiles.delete(scheduleFile)
        val rebuilt = repository.seriesScheduleFor(channel)
        assertNotNull(rebuilt)
        assertEquals(1, rebuilt!!.episodes.size)
        assertTrue(LiveTvFiles.exists(scheduleFile))

        // Ordinary guide matching excludes Nuvio-created 24/7 channels.
        val provider = LiveChannel(
            key = "provider|tvg1|News",
            sourceId = "provider",
            sourceName = "Provider",
            name = "News",
            tvgId = "tvg1",
            tvgName = null,
            logo = null,
            groupId = "News",
            group = "News",
            number = 1,
            url = "https://provider.example/live/news.ts",
        )
        val guideChannels = LiveTvRepository.channelsForGuide(repository.channels.value + provider)
        assertEquals(listOf(provider), guideChannels)
        assertFalse(guideChannels.any { it.key == channel.key })
    }

    @Test
    fun `sync deletion removes the aggregate channel after another rebuild`() = runBlocking {
        val now = System.currentTimeMillis()
        val def = customDef("custom_sync_gone", "Gone Show", now - 60_000L)
        CustomChannels.save(1, listOf(def))
        repository.rebuild()
        assertNotNull(customChannel())

        // Another device removed it: the synced payload carries an explicit empty list.
        prefs.importFromSyncJson(
            buildJsonObject {
                put("custom_channels", buildJsonObject {
                    put("t", "str")
                    put("v", "[]")
                })
            },
        )
        repository.rebuild()

        assertTrue(repository.channels.value.none { it.sourceId == SeriesChannels.AGGREGATE_ID })
        assertFalse(prefs.currentPlaylists().any { it.id == SeriesChannels.AGGREGATE_ID })
        assertFalse(LiveTvFiles.exists(aggregateFile))
    }

    @Test
    fun `disabled aggregate playlist stays hidden and shows after it is enabled`() = runBlocking {
        val now = System.currentTimeMillis()
        val def = customDef("custom_disabled", "Disabled Show", now - 60_000L)
        prefs.updatePlaylists {
            listOf(
                PlaylistSource(
                    id = SeriesChannels.AGGREGATE_ID,
                    name = SeriesChannels.AGGREGATE_NAME,
                    url = "",
                    enabled = false,
                    sourceType = PlaylistSource.SERIES_TYPE,
                    seriesEntries = "[]",
                    importVod = false,
                    useEmbeddedEpg = false,
                ),
            )
        }
        CustomChannels.save(1, listOf(def))

        repository.rebuild()

        assertTrue(repository.channels.value.none { it.sourceId == SeriesChannels.AGGREGATE_ID })
        assertFalse(prefs.currentPlaylists().first { it.id == SeriesChannels.AGGREGATE_ID }.enabled)
        // The file is regenerated while disabled so enabling it later is immediate.
        assertTrue(LiveTvFiles.exists(aggregateFile))

        prefs.updatePlaylists { list ->
            list.map { if (it.id == SeriesChannels.AGGREGATE_ID) it.copy(enabled = true) else it }
        }
        repository.rebuild()

        val channel = customChannel()
        assertNotNull(channel)
        assertTrue(repository.programs.value[channel!!.key].orEmpty().isNotEmpty())
    }

    @Test
    fun `two profiles keep their own aggregate playlists and channels`() = runBlocking {
        val now = System.currentTimeMillis()
        val def1 = customDef("custom_p1", "Profile One Show", now - 60_000L)
        val def2 = customDef("custom_p2", "Profile Two Show", now - 60_000L)
        CustomChannels.save(1, listOf(def1))
        CustomChannels.save(2, listOf(def2))

        profile.setActiveProfile(1)
        repository.rebuild()
        assertEquals("Profile One Show", customChannel()?.name)
        assertTrue(LiveTvFiles.exists(aggregateFile))

        profile.setActiveProfile(2)
        repository.rebuild()
        assertEquals("Profile Two Show", customChannel()?.name)
        assertTrue(LiveTvFiles.exists("playlists/${SeriesChannels.AGGREGATE_ID}_p2.m3u"))

        profile.setActiveProfile(1)
        repository.rebuild()
        assertEquals("Profile One Show", customChannel()?.name)
        assertTrue(repository.channels.value.none { it.name == "Profile Two Show" })
    }
}
