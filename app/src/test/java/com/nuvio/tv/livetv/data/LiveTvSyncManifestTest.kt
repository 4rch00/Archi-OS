package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class LiveTvSyncManifestTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("live_tv_sync_manifest_test").toFile()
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
    fun `export carries a manifest of known keys and playlist fields`() = runTest {
        val backup = preferences.exportForSync()

        val manifest = SyncManifest.parse(backup)
        assertTrue(manifest != null)
        assertTrue("show_import_progress" in manifest!!.keys)
        assertTrue("favorite_stubs" in manifest.keys)
        assertTrue("seriesEntries" in manifest.playlistFields)
        // Per-TV keys are never claimed as sender-known.
        assertFalse("last_channel" in manifest.keys)
        assertFalse("recording_storage" in manifest.keys)
        assertFalse("recent" in manifest.keys)
    }

    @Test
    fun `a profile backup claims only that profile's copies`() = runTest {
        val backup = preferences.exportForSync(profileId = 2)

        val manifest = SyncManifest.parse(backup)
        assertTrue(manifest != null)
        assertTrue("show_import_progress_p2" in manifest!!.keys)
        assertFalse("show_import_progress" in manifest.keys)
    }

    @Test
    fun `an old snapshot without a manifest deletes nothing`() = runTest {
        preferences.updateSettings { it.copy(showImportProgress = false) }
        val backup = JSONObject(preferences.exportForSync().toString())
        backup.remove(SyncManifest.KEY)
        backup.remove("show_import_progress")

        preferences.importFromSync(backup)

        assertFalse(preferences.currentSettings().showImportProgress)
    }

    @Test
    fun `a snapshot whose manifest knows a key deletes it when absent`() = runTest {
        preferences.updateSettings { it.copy(showImportProgress = false) }
        val backup = JSONObject(preferences.exportForSync().toString())
        backup.remove("show_import_progress")

        preferences.importFromSync(backup)

        assertTrue(preferences.currentSettings().showImportProgress)
    }

    @Test
    fun `a garbled manifest deletes nothing`() = runTest {
        preferences.updateSettings { it.copy(showImportProgress = false) }
        val backup = JSONObject(preferences.exportForSync().toString())
        backup.put(SyncManifest.KEY, JSONObject().put("t", "str").put("v", "not a manifest"))
        backup.remove("show_import_progress")

        preferences.importFromSync(backup)

        assertFalse(preferences.currentSettings().showImportProgress)
    }

    @Test
    fun `24-7 channel definitions travel as their own key and never with the local wake marker`() = runTest {
        val entry = CustomChannelEntry(
            parentType = "series", parentId = "tt1", parentTitle = "Show",
            videoId = "tt1:1:1", season = 1, episode = 1, title = "Pilot", durationMs = 120_000L
        )
        CustomChannels.save(tempDir, 1, listOf(CustomChannelDef("custom_a", "Show 24/7", "", 1000L, false, "en", listOf(entry))))
        preferences.noteCustomChannelsChanged()

        val backup = preferences.exportForSync()

        assertTrue(backup.optJSONObject("custom_channels")?.optString("v")?.contains("custom_a") == true)
        assertFalse(backup.has("custom_channels_wake"))
        val manifest = SyncManifest.parse(backup)
        assertTrue(manifest != null && "custom_channels" in manifest.keys)

        CustomChannels.delete(tempDir, 1)
        preferences.importFromSync(backup)
        assertEquals(listOf("custom_a"), CustomChannels.load(tempDir, 1).map { it.id })

        val withoutChannels = JSONObject(backup.toString()).apply { remove("custom_channels") }
        preferences.importFromSync(withoutChannels)
        assertTrue(CustomChannels.load(tempDir, 1).isEmpty())
    }
}
