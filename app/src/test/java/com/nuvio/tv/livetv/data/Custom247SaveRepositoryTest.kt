package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.livetv.model.PlaylistSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class Custom247SaveRepositoryTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences
    private lateinit var repository: LiveTvRepository

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("custom_247_save_test").toFile()
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns tempDir
            every { cacheDir } returns File(tempDir, "cache").apply { mkdirs() }
            every { noBackupFilesDir } returns File(tempDir, "no_backup").apply { mkdirs() }
            every { packageName } returns "com.nuvio.test"
        }
        val profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns MutableStateFlow(1)
            every { profiles } returns MutableStateFlow(emptyList<com.nuvio.tv.domain.model.UserProfile>())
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

    @Test
    fun `creating the first custom 24-7 channel adds and keeps the aggregate playlist`() = runBlocking {
        val entry = CustomChannelEntry(
            parentType = "series",
            parentId = "tt123",
            parentTitle = "Test Show",
            videoId = "tt123:1:1",
            season = 1,
            episode = 1,
            title = "Pilot",
            durationMs = 45 * 60_000L
        )
        val def = repository.createCustomChannel("Test Show", null, false, listOf(entry))
        assertNotNull(def)
        val playlists = preferences.playlists.first()
        assertEquals(1, playlists.size)
        assertEquals(SeriesChannels.AGGREGATE_ID, playlists.single().id)
        assertEquals(PlaylistSource.SERIES_TYPE, playlists.single().sourceType)
    }
}
