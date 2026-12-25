package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.vpn.android.VpnPlaybackProtection
import com.nuvio.tv.R
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.youtube.YouTubeAccountScopes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileManager @Inject constructor(
    private val profileDataStore: ProfileDataStore,
    private val factory: ProfileDataStoreFactory,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    @ApplicationContext private val context: Context
) {
    companion object {
        const val MAX_PROFILES = 6
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val activeProfileId: StateFlow<Int> = profileDataStore.activeProfileId
        .onEach {
            VpnPlaybackProtection.setActiveUserProfile(it)
            // The app language belongs to the profile, so it follows the active one.
            ProfileLocale.switchTo(context, it)
            YouTubeAccountScopes.setProfile(it)
            ParentalControls.setProfile(it)
        }
        .stateIn(scope, SharingStarted.Eagerly, 1)

    /** True once [activeProfileId] holds the saved profile, not the placeholder it starts with. */
    val activeProfileReady: StateFlow<Boolean> = combine(profileDataStore.activeProfileId, activeProfileId) { saved, active ->
        saved == active
    }.filter { it }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val hasEverSelectedProfile: StateFlow<Boolean> = profileDataStore.hasEverSelectedProfile
        .stateIn(scope, SharingStarted.Eagerly, false)

    val rememberLastProfileEnabled: StateFlow<Boolean> = profileDataStore.rememberLastProfileEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val confirmExitEnabled: StateFlow<Boolean> = profileDataStore.confirmExitEnabled
        .stateIn(scope, SharingStarted.Eagerly, false)

    val startupSplashEnabled: StateFlow<Boolean> = profileDataStore.startupSplashEnabled
        .stateIn(scope, SharingStarted.Eagerly, true)

    val profiles: StateFlow<List<UserProfile>> = profileDataStore.profilesList
        .stateIn(scope, SharingStarted.Eagerly, listOf(
            UserProfile(id = 1, name = context.getString(R.string.profile_default_name, 1), avatarColorHex = "#1E88E5")
        ))

    val activeProfile: UserProfile?
        get() = profiles.value.find { it.id == activeProfileId.value }

    val isPrimaryProfileActive: Boolean
        get() = activeProfileId.value == 1

    val canCreateProfile: Boolean
        get() = profiles.value.size < MAX_PROFILES

    /** The ids of the profiles stored on this TV (empty until the list has loaded). */
    suspend fun knownProfileIds(): List<Int> = profileDataStore.profilesList.first().map { it.id }

    suspend fun setActiveProfile(id: Int) {
        val exists = profiles.value.any { it.id == id }
        if (exists) {
            profileDataStore.setActiveProfile(id)
        }
    }

    suspend fun setRememberLastProfileEnabled(enabled: Boolean) {
        profileDataStore.setRememberLastProfileEnabled(enabled)
    }

    suspend fun setConfirmExitEnabled(enabled: Boolean) {
        profileDataStore.setConfirmExitEnabled(enabled)
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        profileDataStore.setStartupSplashEnabled(enabled)
    }

    suspend fun createProfile(
        name: String,
        avatarColorHex: String,
        usesPrimaryAddons: Boolean = false,
        usesPrimaryPlugins: Boolean = false,
        avatarId: String? = null
    ): UserProfile? {
        val current = profiles.value
        if (current.size >= MAX_PROFILES) return null

        val usedIds = current.map { it.id }.toSet()
        val nextId = (2..MAX_PROFILES).firstOrNull { it !in usedIds } ?: return null

        val profile = UserProfile(
            id = nextId,
            name = name.trim().ifEmpty { context.getString(R.string.profile_default_name, nextId) },
            avatarColorHex = avatarColorHex,
            usesPrimaryAddons = usesPrimaryAddons,
            usesPrimaryPlugins = usesPrimaryPlugins,
            avatarId = avatarId
        )
        factory.markProfileCreated(nextId)
        profileDataStore.upsertProfile(profile)
        profiles.first { entries -> entries.any { it.id == nextId } }
        return profile
    }

    suspend fun deleteProfile(id: Int): Boolean {
        if (id == 1) return false
        if (profiles.value.none { it.id == id }) return false
        removeLocalProfileData(id)
        profileDataStore.deleteProfile(id)
        return true
    }

    /**
     * Replaces the profile list with the account's list from the server. Profiles missing from it
     * were deleted on another device, so their local data goes too: profile ids are reused, and
     * the next profile created with the same id would otherwise inherit it.
     */
    suspend fun replaceAllProfiles(remoteProfiles: List<UserProfile>) {
        val previousIds = profileDataStore.profilesList.first().map { it.id }.toSet()
        profileDataStore.replaceAllProfiles(remoteProfiles)
        val remoteIds = remoteProfiles.map { it.id }.toSet()
        (previousIds - remoteIds).forEach { id -> removeLocalProfileData(id) }
        (remoteIds - previousIds).forEach { id -> factory.markProfileCreated(id) }
    }

    private suspend fun removeLocalProfileData(id: Int) {
        if (id == 1) return
        credentialStores.forEach { store -> store.removeProfile(id) }
        YouTubeAccountScopes.removeProfile(context, id)
        ParentalControls.removeProfile(id)
        ProfileLocale.remove(context, id)
        deleteProfileDataAsync(id)
    }

    suspend fun updateProfile(profile: UserProfile): Boolean {
        if (profiles.value.none { it.id == profile.id }) return false
        profileDataStore.upsertProfile(profile)
        return true
    }

    private suspend fun deleteProfileDataAsync(profileId: Int) = withContext(Dispatchers.IO) {
        if (profileId == 1) return@withContext

        VpnPlaybackProtection.removeUserProfile(profileId)
        factory.clearProfile(profileId)
        com.nuvio.tv.data.local.HomeSnapshotFiles.clear(context.cacheDir, profileId)

        val suffixWithExtension = "_p${profileId}.preferences_pb"
        val dataStoreDir = File(context.filesDir, "datastore")
        if (dataStoreDir.exists()) {
            dataStoreDir.listFiles()?.forEach { file ->
                // Shadow copies too: a store that fails to parse is restored from its .bak.
                if (file.name.endsWith(suffixWithExtension) ||
                    file.name.endsWith("$suffixWithExtension.bak") ||
                    file.name.endsWith("$suffixWithExtension.bak.tmp") ||
                    file.name.endsWith("$suffixWithExtension.bak.previous")) {
                    file.delete()
                }
            }
        }

        val pluginCodeDir = File(context.filesDir, "plugin_code_p${profileId}")
        if (pluginCodeDir.exists()) {
            pluginCodeDir.deleteRecursively()
        }

        // Continue Watching cache that Home shows before its pipeline has run.
        File(context.filesDir, "cw_enrichment").listFiles()?.forEach { file ->
            if (file.name == "inprogress_$profileId.json" || file.name == "nextup_$profileId.json") {
                file.delete()
            }
        }
    }
}
