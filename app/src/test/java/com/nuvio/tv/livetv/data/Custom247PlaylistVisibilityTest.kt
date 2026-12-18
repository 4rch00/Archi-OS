package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.model.PlaylistSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class Custom247PlaylistVisibilityTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("custom_247_visibility_test").toFile()
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns tempDir
            every { noBackupFilesDir } returns File(tempDir, "no_backup").apply { mkdirs() }
        }
        val profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns MutableStateFlow(1)
            every { profiles } returns MutableStateFlow(emptyList<com.nuvio.tv.domain.model.UserProfile>())
        }
        preferences = LiveTvPreferences(context, profileManager)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun customOnlyAggregate() = PlaylistSource(
        id = SeriesChannels.AGGREGATE_ID,
        name = SeriesChannels.AGGREGATE_NAME,
        url = "",
        sourceType = PlaylistSource.SERIES_TYPE,
        importVod = false,
        vodSwitchSet = true,
        useEmbeddedEpg = false
    )

    @Test
    fun `fresh profile with no playlists shows the 24-7 playlist after it is saved`() = runTest {
        assertTrue(preferences.playlists.first().isEmpty())

        preferences.updatePlaylists { it + customOnlyAggregate() }

        val list = preferences.playlists.first()
        assertEquals(1, list.size)
        assertEquals(SeriesChannels.AGGREGATE_ID, list.single().id)
        assertEquals(PlaylistSource.SERIES_TYPE, list.single().sourceType)
        assertFalse(list.single().isSeries)
        assertTrue(list.single().liveEnabled)
    }

    @Test
    fun `sign-out clear resets live tv so the next account can save its 24-7 playlist`() = runTest {
        preferences.updatePlaylists { it + PlaylistSource(id = "old", name = "Old", url = "http://old") }
        val channelFile = File(tempDir, "livetv/custom_channels_p1.json")
        channelFile.parentFile?.mkdirs()
        channelFile.writeText("[]")

        preferences.clearAccountData()

        assertTrue(preferences.playlists.first().isEmpty())
        assertFalse(channelFile.exists())

        preferences.updatePlaylists { it + customOnlyAggregate() }

        val list = preferences.playlists.first()
        assertEquals(1, list.size)
        assertEquals(SeriesChannels.AGGREGATE_ID, list.single().id)
        assertEquals(PlaylistSource.SERIES_TYPE, list.single().sourceType)
        assertTrue(File(tempDir, "datastore/live_tv.preferences_pb").exists())
    }

    @Test
    fun `24-7 playlist survives export and import when it is the only playlist`() = runTest {
        preferences.updatePlaylists { it + customOnlyAggregate() }

        val exported = preferences.exportForSync()
        preferences.importFromSync(exported)

        val list = preferences.playlists.first()
        assertEquals(1, list.size)
        assertEquals(SeriesChannels.AGGREGATE_ID, list.single().id)
        assertEquals(PlaylistSource.SERIES_TYPE, list.single().sourceType)
        assertTrue(list.single().liveEnabled)
    }
}
