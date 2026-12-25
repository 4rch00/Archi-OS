package com.nuvio.tv.livetv.data

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.sports.SportsSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
class LiveTvSportsDefaultPreferencesTest {
    private lateinit var tempDir: File
    private lateinit var context: Context
    private lateinit var profileManager: ProfileManager

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("live_tv_sports_default_test").toFile()
        context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns tempDir
            every { noBackupFilesDir } returns File(tempDir, "no_backup").apply { mkdirs() }
        }
        profileManager = mockk<ProfileManager> {
            every { activeProfileId } returns MutableStateFlow(1)
            every { profiles } returns MutableStateFlow(emptyList<com.nuvio.tv.domain.model.UserProfile>())
        }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `fresh install defaults Sports off and saves that choice`() = runBlocking {
        val preferences = LiveTvPreferences(context, profileManager)

        assertFalse(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)

        val saved = awaitSavedSports(preferences)
        assertFalse(SportsSettings.fromJson(saved).showInSidebar)
    }

    @Test
    fun `existing install with no saved Sports choice keeps legacy Sports on`() = runBlocking {
        seedExistingStore()

        val preferences = LiveTvPreferences(context, profileManager)

        assertTrue(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)
        assertTrue(SportsSettings.fromJson(awaitSavedSports(preferences)).showInSidebar)
    }

    @Test
    fun `existing install with Sports off stays off`() = runBlocking {
        seedExistingStore(sports = """{"showInSidebar":false}""")

        val preferences = LiveTvPreferences(context, profileManager)

        assertFalse(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)
    }

    @Test
    fun `turning Sports on during first start is not overwritten by the default`() = runBlocking {
        val preferences = LiveTvPreferences(context, profileManager)

        preferences.editSportsSettings { SportsSettings.fromJson(it).copy(showInSidebar = true).toJson() }

        assertTrue(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)
        assertTrue(SportsSettings.fromJson(awaitSavedSports(preferences)).showInSidebar)
    }

    @Test
    fun `clearing account data resets Sports to the new-install default`() = runBlocking {
        val preferences = LiveTvPreferences(context, profileManager)
        preferences.editSportsSettings { SportsSettings.fromJson(it).copy(showInSidebar = true).toJson() }
        assertTrue(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)

        preferences.clearAccountData()

        assertFalse(SportsSettings.fromJson(preferences.sportsSettingsJson.first()).showInSidebar)
    }

    private suspend fun awaitSavedSports(preferences: LiveTvPreferences): String {
        var saved: String? = null
        withTimeout(5_000) {
            while (saved == null) {
                saved = preferences.exportForSync().optJSONObject("sports")?.optString("v")
                if (saved == null) delay(20)
            }
        }
        return saved!!
    }

    private fun seedExistingStore(sports: String? = null) = runBlocking {
        val file = File(tempDir, "datastore/live_tv.preferences_pb")
        file.parentFile?.mkdirs()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("show_in_sidebar")] = true
            if (sports != null) prefs[stringPreferencesKey("sports")] = sports
        }
        val job = scope.coroutineContext.job
        scope.cancel()
        job.join()
    }
}
