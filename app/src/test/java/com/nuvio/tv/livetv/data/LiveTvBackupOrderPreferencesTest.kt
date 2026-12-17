package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class LiveTvBackupOrderPreferencesTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("live_tv_backup_order_prefs_test").toFile()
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

    @Test
    fun `group duplicate channels setting survives later settings updates`() = runTest {
        preferences.updateSettings { it.copy(groupDuplicateChannels = true) }
        assertEquals(true, preferences.currentSettings().groupDuplicateChannels)

        preferences.updateSettings { it.copy(showImportProgress = false) }
        assertEquals(true, preferences.currentSettings().groupDuplicateChannels)
    }

    @Test
    fun `channel order settings survive later settings updates`() = runTest {
        preferences.updateSettings {
            it.copy(
                backupGroupBy = "QUALITY",
                backupSourceOrder = "second\nfirst",
                backupQualityOrder = "HD,FHD",
                backupGroupOrder = "1\tNews"
            )
        }

        var saved = preferences.currentSettings()
        assertEquals("QUALITY", saved.backupGroupBy)
        assertEquals("second\nfirst", saved.backupSourceOrder)
        assertEquals("HD,FHD", saved.backupQualityOrder)
        assertEquals("1\tNews", saved.backupGroupOrder)

        // An unrelated setting write must not drop the order keys.
        preferences.updateSettings { it.copy(showImportProgress = false) }

        saved = preferences.currentSettings()
        assertEquals("QUALITY", saved.backupGroupBy)
        assertEquals("second\nfirst", saved.backupSourceOrder)
        assertEquals("HD,FHD", saved.backupQualityOrder)
        assertEquals("1\tNews", saved.backupGroupOrder)
    }
}
