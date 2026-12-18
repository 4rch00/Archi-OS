package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The Google Drive syncs of the secondary profiles. Profile 1 keeps using [LiveTvDriveSync];
 * every other profile gets its own [ProfileDriveSync] with its own Google sign-in, backup file and
 * merge state. A profile that is connected is left out of the main sync (see
 * [LiveTvPreferences.profilesWithOwnDriveSync]), so the two never write the same data.
 */
@Singleton
class ProfileDriveSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository,
    private val main: LiveTvDriveSync,
    private val profiles: ProfileManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engines = ConcurrentHashMap<Int, ProfileDriveSync>()
    private val tokens = ProtectedProfilePreferences(context, "livetv_drive_tokens", "com.nuvio.tv.livetv.drive.tokens.v1")
    private val registry = context.applicationContext.getSharedPreferences("livetv_drive_profiles", Context.MODE_PRIVATE)
    private var started = false

    init {
        publishOwned()
        prefs.onProfileDataRemoved = { profileId -> forget(profileId) }
        prefs.addAccountDataClearedListener { clearAll() }
    }

    /** The sync that belongs to [profileId]: the main one for profile 1, that profile's own otherwise. */
    fun controllerFor(profileId: Int): DriveSyncController =
        if (profileId <= 1) main else forProfile(profileId)

    fun forProfile(profileId: Int): ProfileDriveSync = engines.getOrPut(profileId) {
        ProfileDriveSync(profileId, context, prefs, repository, main, tokens) { onConnectionChanged(profileId) }
    }

    /** Starts syncing the active profile's own Drive (if it has one) now and whenever the profile changes. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            profiles.activeProfileId.collect { profileId ->
                if (profileId > 1 && profileId in ownedProfiles()) forProfile(profileId).activate()
            }
        }
    }

    private fun ownedProfiles(): Set<Int> =
        registry.getStringSet(KEY_PROFILES, emptySet()).orEmpty().mapNotNullTo(HashSet()) { it.toIntOrNull() }

    private fun publishOwned() {
        prefs.profilesWithOwnDriveSync = ownedProfiles()
    }

    private fun onConnectionChanged(profileId: Int) {
        val connected = forProfile(profileId).isConnected
        val next = ownedProfiles().let { if (connected) it + profileId else it - profileId }
        registry.edit().putStringSet(KEY_PROFILES, next.mapTo(HashSet()) { it.toString() }).apply()
        publishOwned()
    }

    private fun forget(profileId: Int) {
        forProfile(profileId).forget()
        engines.remove(profileId)
        val next = ownedProfiles() - profileId
        registry.edit().putStringSet(KEY_PROFILES, next.mapTo(HashSet()) { it.toString() }).apply()
        publishOwned()
    }

    /** Signing out of the Nuvio account drops every Google Drive connection too. */
    @Synchronized
    fun clearAll() {
        runCatching { main.disconnectForAccountClear() }
        val ids = (ownedProfiles() + engines.keys).toSet()
        ids.forEach { profileId -> runCatching { forget(profileId) } }
        engines.clear()
        runCatching { registry.edit().clear().apply() }
        publishOwned()
    }

    private companion object {
        const val KEY_PROFILES = "profiles_with_drive"
    }
}
