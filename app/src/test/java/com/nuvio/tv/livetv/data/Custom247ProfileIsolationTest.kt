package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.livetv.model.PlaylistSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
class Custom247ProfileIsolationTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences
    private lateinit var repository: LiveTvRepository
    private val profileFlow = MutableStateFlow(1)

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("custom_247_profile_test").toFile()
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
                listOf(
                    UserProfile(id = 1, name = "One", avatarColorHex = "#1E88E5"),
                    UserProfile(id = 2, name = "Two", avatarColorHex = "#1E88E5")
                )
            )
        }
        preferences = LiveTvPreferences(context, profileManager)
        val guideDb = mockk<EpgDatabase>(relaxed = true)
        val stalker = mockk<com.nuvio.tv.livetv.stalker.StalkerGateway>(relaxed = true)
        val metaRepository = mockk<MetaRepository>(relaxed = true)
        repository = LiveTvRepository(context, preferences, guideDb, stalker, metaRepository)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun entry(parentId: String, title: String) = CustomChannelEntry(
        parentType = "series",
        parentId = parentId,
        parentTitle = title,
        videoId = "$parentId:1:1",
        season = 1,
        episode = 1,
        title = "Pilot",
        durationMs = 45 * 60_000L
    )

    @Test
    fun `switching profiles hides the other profile's 24-7 channels`() = runBlocking {
        repository.ensureLoaded(updateCheckDelayMs = 300_000L)
        withTimeout(30_000L) { repository.status.first { it.loadedOnce } }
        assertTrue(repository.channels.first { it.isEmpty() } == emptyList<Any>())

        val one = repository.createCustomChannel("Profile One Show", null, false, listOf(entry("tt1", "Profile One Show")))
        assertNotNull(one)
        val channelsOne = withTimeout(30_000L) { repository.channels.first { list -> list.any { it.name == "Profile One Show" } } }
        assertTrue(channelsOne.any { it.name == "Profile One Show" })

        profileFlow.value = 2
        withTimeout(30_000L) { repository.channels.first { it.isEmpty() } }
        assertTrue(repository.customChannels().isEmpty())

        val two = repository.createCustomChannel("Profile Two Show", null, false, listOf(entry("tt2", "Profile Two Show")))
        assertNotNull(two)
        val channelsTwo = withTimeout(30_000L) { repository.channels.first { list -> list.any { it.name == "Profile Two Show" } } }
        assertEquals(setOf("Profile Two Show"), channelsTwo.map { it.name }.toSet())
        assertTrue(File(tempDir, "livetv/custom_channels_p1.json").exists())
        assertTrue(File(tempDir, "livetv/custom_channels_p2.json").exists())

        profileFlow.value = 1
        val backOne = withTimeout(30_000L) {
            repository.channels.first { list -> list.any { it.name == "Profile One Show" } }
        }
        assertEquals(setOf("Profile One Show"), backOne.map { it.name }.toSet())
    }

    @Test
    fun `a changed 24-7 definition from sync rebuilds the aggregate channel list`() = runBlocking {
        repository.ensureLoaded(updateCheckDelayMs = 300_000L)
        withTimeout(30_000L) { repository.status.first { it.loadedOnce } }
        val def = repository.createCustomChannel("Sync Old", null, false, listOf(entry("tt5", "Sync Old")))
        assertNotNull(def)
        withTimeout(30_000L) { repository.channels.first { list -> list.any { it.name == "Sync Old" } } }

        CustomChannels.save(tempDir, 1, listOf(def!!.copy(name = "Sync New", entries = listOf(entry("tt6", "Sync New")))))
        repository.reloadAfterSync()

        val after = withTimeout(30_000L) { repository.channels.first { list -> list.any { it.name == "Sync New" } } }
        assertEquals(setOf("Sync New"), after.map { it.name }.toSet())
    }

    @Test
    fun `removing a 24-7 channel notes its removal for sync and wakes sync watchers`() = runBlocking {
        val def = repository.createCustomChannel("Removed Show", null, false, listOf(entry("tt3", "Removed Show")))
        assertNotNull(def)
        val id = def!!.id
        val wakeBefore = preferences.exportForSync().optString("custom_channels")
        assertTrue(wakeBefore.contains(id))

        assertTrue(repository.removeCustomChannel(id))

        assertFalse(preferences.exportForSync().optString("custom_channels").contains(id))
        assertTrue("1|$id" in preferences.removedSourceIds())
    }

    @Test
    fun `deleting a profile deletes its 24-7 file and notes the removals`() = runBlocking {
        CustomChannels.save(
            tempDir, 2,
            listOf(CustomChannelDef("custom_p2", "Gone", "", 1_000L, false, "", listOf(entry("tt4", "Gone"))))
        )
        // Profile 2 exists in the mocked profile list and has its own keys.
        profileFlow.value = 2
        preferences.updatePlaylists { list ->
            list + PlaylistSource(
                id = SeriesChannels.AGGREGATE_ID, name = SeriesChannels.AGGREGATE_NAME, url = "",
                sourceType = PlaylistSource.SERIES_TYPE, importVod = false, vodSwitchSet = true, useEmbeddedEpg = false
            )
        }

        preferences.removeProfileData(2)

        assertFalse(CustomChannels.definitionsFile(tempDir, 2).exists())
        assertTrue(CustomChannels.load(tempDir, 2).isEmpty())
        assertEquals(setOf("2|custom_p2", "2|${SeriesChannels.AGGREGATE_ID}"), preferences.removedSourceIds(profileId = 2))
        assertTrue(preferences.allProfilePlaylists().isEmpty())
    }
}

