package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
class LiveTvAddonToggleTest {
    private lateinit var tempDir: File
    private lateinit var preferences: LiveTvPreferences
    private lateinit var repository: LiveTvRepository
    private val profileFlow = MutableStateFlow(1)

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("live_tv_addon_toggle_test").toFile()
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
        tempDir.deleteRecursively()
    }

    @Test
    fun `fresh enable stamps enabledAt and repeated enable does not duplicate`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            name = "Addon · Movies",
            addonUrl = "https://addon.example/manifest.json",
            type = "movie",
            catalogId = "cat-1",
            enabled = true
        )
        assertTrue(id != null)
        val row = preferences.currentPlaylists().single { it.id == id }
        assertTrue(row.isAddon)
        assertTrue(row.enabled)
        assertTrue("fresh enable must be stamped", row.enabledAt > 0L)

        val again = repository.setAddonCatalogEnabled(
            name = "Addon · Movies",
            addonUrl = "https://addon.example/manifest.json",
            type = "movie",
            catalogId = "cat-1",
            enabled = true
        )
        assertEquals(id, again)
        assertEquals(1, preferences.currentPlaylists().count { it.isAddon })
        assertEquals(row.enabledAt, preferences.currentPlaylists().single { it.id == id }.enabledAt)
    }

    @Test
    fun `disable and re-enable keep one row with a newer monotonic timestamp`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        val first = preferences.currentPlaylists().single { it.id == id }.enabledAt
        repository.setAddonCatalogEnabled("Addon · Movies", "https://addon.example", "movie", "cat-1", false)
        val disabled = preferences.currentPlaylists().single { it.id == id }
        assertFalse(disabled.enabled)
        assertTrue(disabled.enabledAt > first)

        repository.setAddonCatalogEnabled("Addon · Movies", "https://addon.example", "movie", "cat-1", true)
        val enabled = preferences.currentPlaylists().single { it.id == id }
        assertTrue(enabled.enabled)
        assertTrue(enabled.enabledAt > disabled.enabledAt)
        assertEquals(1, preferences.currentPlaylists().size)
    }

    @Test
    fun `re-adding after removal clears the profile tombstone`() = runBlocking {
        val first = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        repository.removePlaylist(first)
        assertTrue("1|$first" in preferences.removedSourceIds(1))

        val readded = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        assertEquals(first, readded)
        val row = preferences.currentPlaylists().single { it.id == readded }
        assertTrue(row.enabled)
        assertTrue(row.enabledAt > 0L)
        assertFalse("1|$readded" in preferences.removedSourceIds(1))
    }

    @Test
    fun `enabling an already enabled legacy row stamps it`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        preferences.updatePlaylists { list ->
            list.map { if (it.id == id) it.copy(enabledAt = 0L) else it }
        }
        val stamped = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        val row = preferences.currentPlaylists().single { it.id == stamped }
        assertTrue(row.enabled)
        assertTrue("legacy row needs an explicit stamp", row.enabledAt > 0L)
    }

    @Test
    fun `enabling a deleted playlist does not clear its removal tombstone`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        repository.removePlaylist(id)
        assertTrue("1|$id" in preferences.removedSourceIds(1))

        repository.setPlaylistEnabled(id, true)

        assertTrue("1|$id" in preferences.removedSourceIds(1))
        assertTrue(preferences.currentPlaylists().none { it.id == id })
    }

    @Test
    fun `editing a playlist cannot overwrite its stored switch state`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        repository.setAddonCatalogEnabled("Addon · Movies", "https://addon.example", "movie", "cat-1", false)
        val stored = preferences.currentPlaylists().single { it.id == id }
        repository.updatePlaylist(stored.copy(name = "Renamed", enabled = true, enabledAt = 999L))
        val edited = preferences.currentPlaylists().single { it.id == id }
        assertEquals("Renamed", edited.name)
        assertFalse(edited.enabled)
        assertEquals(stored.enabledAt, edited.enabledAt)
    }

    @Test
    fun `full edit preserving setup changes keeps stored switch state`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        repository.setAddonCatalogEnabled("Addon · Movies", "https://addon.example", "movie", "cat-1", false)
        val stored = preferences.currentPlaylists().single { it.id == id }
        repository.updatePlaylist(
            stored.copy(
                name = "Renamed",
                url = "http://127.0.0.1:1",
                enabled = true,
                enabledAt = 999L
            )
        )
        val edited = preferences.currentPlaylists().single { it.id == id }
        assertEquals("Renamed", edited.name)
        assertEquals("http://127.0.0.1:1", edited.url)
        assertFalse(edited.enabled)
        assertEquals(stored.enabledAt, edited.enabledAt)
    }

    @Test
    fun `add-on toggle writes only its captured profile`() = runBlocking {
        val id = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        assertTrue(preferences.currentPlaylists().any { it.id == id })

        profileFlow.value = 2
        assertTrue(preferences.currentPlaylists().isEmpty())
        val id2 = repository.setAddonCatalogEnabled(
            "Addon · Movies", "https://addon.example", "movie", "cat-1", true
        )!!
        assertEquals(id, id2)
        assertTrue(preferences.currentPlaylists().single { it.id == id2 }.enabled)

        profileFlow.value = 1
        val row = preferences.currentPlaylists().single { it.id == id }
        assertTrue(row.enabled)
    }

    @Test
    fun `monotonic timestamp always advances even with equal or backward clocks`() {
        assertEquals(1L, nextPlaylistEnabledAt(0L, now = 0L))
        assertEquals(101L, nextPlaylistEnabledAt(100L, now = 100L))
        assertEquals(101L, nextPlaylistEnabledAt(100L, now = 50L))
        assertEquals(200L, nextPlaylistEnabledAt(100L, now = 200L))
    }
}
