package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.supabase.SupabaseAddon
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "AddonSyncService"

/**
 * A profile that gets the main profile's add-ons can have single ones off (or on) for itself. Such a
 * choice is a row in that profile's own list on the account, under this name, so every device knows it.
 */
private const val SHARED_CHOICE = "Archi OS: from the main profile"

@Singleton
class AddonSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity
) {
    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /**
     * Push local addon URLs to Supabase via RPC.
     * Uses a SECURITY DEFINER function to handle RLS for linked devices.
     */
    suspend fun pushToRemote(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val activeProfile = profileManager.activeProfile
            val profileId = profileManager.activeProfileId.value
            Log.d(TAG, "pushToRemote: activeProfile=${activeProfile?.id} isPrimary=${activeProfile?.isPrimary} usesPrimaryAddons=${activeProfile?.usesPrimaryAddons} profileId=$profileId")

            if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) {
                Log.d(TAG, "Profile ${activeProfile.id} uses primary addons, skipping push")
                return@withContext Result.success(Unit)
            }

            val localUrls = addonPreferences.installedAddonUrls.first()
            val userSetNames = addonPreferences.userSetNames.first()
            val enabledStates = addonPreferences.addonEnabledStates.first()
            Log.d(TAG, "pushToRemote: localUrls count=${localUrls.size} for profile $profileId")

            val params = buildJsonObject {
                put("p_addons", buildJsonArray {
                    localUrls.forEachIndexed { index, url ->
                        val canonicalUrl = canonicalizeUrl(url)
                        addJsonObject {
                            put("url", url)
                            put("sort_order", index)
                            put("enabled", enabledStates[canonicalUrl] ?: true)
                            val name = userSetNames[canonicalUrl] ?: userSetNames[url]
                            if (!name.isNullOrBlank()) {
                                put("name", name)
                            }
                        }
                    }
                })
                put("p_profile_id", profileId)
                putSyncOriginClientId(syncClientIdentity)
            }
            Log.d(TAG, "pushToRemote: calling RPC sync_push_addons with profile_id=$profileId")
            withJwtRefreshRetry {
                if (!com.nuvio.tv.livetv.sync.SetupLeader.blocks()) postgrest.rpc("sync_push_addons", params)
            }

            Log.d(TAG, "Pushed ${localUrls.size} addons to remote for profile $profileId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push addons to remote: ${sanitizeSyncError(e)}")
            Result.failure(e)
        }
    }

    suspend fun getRemoteAddonUrls(): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val effectiveUserId = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to resolve sync owner for addon sync")
                )

            val activeProfile = profileManager.activeProfile
            val profileId = if (activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons) 1
                            else profileManager.activeProfileId.value

            // A choice about the main profile's list is none of this profile's own add-ons.
            val remoteAddons = fetchRows(effectiveUserId, profileId).filter { it.name != SHARED_CHOICE }
            val own = profileManager.activeProfileId.value
            if (own != profileId) {
                addonPreferences.setSharedStates(own, fetchRows(effectiveUserId, own).associate { canonicalizeUrl(it.url) to it.enabled })
            }

            val nameMap = mutableMapOf<String, String>()
            val enabledMap = mutableMapOf<String, Boolean>()
            remoteAddons.forEach { addon ->
                val canonicalUrl = canonicalizeUrl(addon.url)
                if (!addon.name.isNullOrBlank()) {
                    nameMap[canonicalUrl] = addon.name
                }
                enabledMap[canonicalUrl] = addon.enabled
            }
            if (remoteAddons.isNotEmpty()) {
                addonPreferences.setUserSetNames(nameMap)
                addonPreferences.setAddonEnabledStates(enabledMap)
            }

            Result.success(
                remoteAddons
                .sortedBy { it.sortOrder }
                .map { it.url }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get remote addon URLs: ${sanitizeSyncError(e)}")
            Result.failure(e)
        }
    }

    private suspend fun fetchRows(userId: String, profileId: Int): List<SupabaseAddon> = withJwtRefreshRetry {
        postgrest.from("addons")
            .select { filter {
                eq("user_id", userId)
                eq("profile_id", profileId)
            } }
            .decodeList<SupabaseAddon>()
    }.sortedBy { it.sortOrder }

    private val sharingLock = Mutex()

    private suspend fun accountId(): String? = if (!authManager.isAuthenticated) null else
        authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false) ?: error("Unable to resolve sync owner for addon sync")

    /** What each of these profiles has on or off of the main profile's add-ons, where it was decided. Asks the account, so it can fail. */
    suspend fun sharedStates(profileIds: List<Int>): Map<Int, Map<String, Boolean>> = withContext(Dispatchers.IO) {
        val account = accountId()
        profileIds.associateWith { id ->
            if (account == null) addonPreferences.sharedStates(id)
            else fetchRows(account, id).associate { canonicalizeUrl(it.url) to it.enabled }
        }
    }

    /** Switches one of the main profile's add-ons on or off for another profile only. */
    suspend fun setSharedEnabled(profileId: Int, addonUrl: String, enabled: Boolean, onlyIfOpen: Boolean = false): Unit = withContext(Dispatchers.IO) {
        val url = canonicalizeUrl(addonUrl)
        sharingLock.withLock {
            accountId()?.let { account ->
                // Read first: the whole list is written back, and that profile's own add-ons are in it too.
                val rows = fetchRows(account, profileId)
                val known = rows.any { canonicalizeUrl(it.url) == url }
                if (known && onlyIfOpen) return@withLock
                val all = if (known) rows.map { if (canonicalizeUrl(it.url) == url) it.copy(enabled = enabled) else it }
                else rows + SupabaseAddon(userId = account, url = url, name = SHARED_CHOICE, enabled = enabled)
                pushRows(profileId, all)
            }
            val states = addonPreferences.sharedStates(profileId)
            if (!onlyIfOpen || url !in states) addonPreferences.setSharedStates(profileId, states + (url to enabled))
        }
    }

    private suspend fun pushRows(profileId: Int, rows: List<SupabaseAddon>) {
        val params = buildJsonObject {
            put("p_addons", buildJsonArray {
                rows.forEachIndexed { index, row ->
                    addJsonObject {
                        put("url", row.url)
                        put("sort_order", index)
                        put("enabled", row.enabled)
                        row.name?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                    }
                }
            })
            put("p_profile_id", profileId)
            putSyncOriginClientId(syncClientIdentity)
        }
        withJwtRefreshRetry { if (!com.nuvio.tv.livetv.sync.SetupLeader.blocks()) postgrest.rpc("sync_push_addons", params) }
    }

    /** The profile keeps everything it has from the main one, as a list of its own from now on. */
    suspend fun giveOwnList(profileId: Int): Unit = withContext(Dispatchers.IO) {
        sharingLock.withLock {
            val account = accountId()
            val rows = if (account != null) fetchRows(account, profileId) else addonPreferences.ownUrls(profileId).map { SupabaseAddon(userId = "", url = it) }
            val states = if (account != null) rows.associate { canonicalizeUrl(it.url) to it.enabled } else addonPreferences.sharedStates(profileId)
            val names = addonPreferences.userSetNames.first()
            val main = addonPreferences.addonEnabledStates.first()
            val shared = addonPreferences.installedAddonUrls.first().map(::canonicalizeUrl).distinct().map { url ->
                SupabaseAddon(userId = account.orEmpty(), url = url, name = names[url], enabled = states[url] ?: main[url] ?: true)
            }
            val known = shared.mapTo(HashSet()) { it.url }
            val all = shared + rows.filter { it.name != SHARED_CHOICE && canonicalizeUrl(it.url) !in known }
            if (account != null) pushRows(profileId, all)
            addonPreferences.setOwnList(profileId, all.associate { it.url to it.enabled })
        }
    }

    /** Switching an add-on in the main profile is about the main profile: the others keep what they had. */
    suspend fun keepForOthers(addonUrl: String, had: Boolean) {
        if (profileManager.activeProfileId.value != 1) return
        profileManager.profiles.value.filter { !it.isPrimary && it.usesPrimaryAddons }.forEach { profile ->
            try {
                setSharedEnabled(profile.id, addonUrl, had, onlyIfOpen = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "keepForOthers: failed for profile ${profile.id}: ${sanitizeSyncError(e)}")
            }
        }
    }

    private fun canonicalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val queryStart = trimmed.indexOf('?')
        val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
        val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
        val cleanPath = if (path.endsWith("/manifest.json", ignoreCase = true)) {
            path.dropLast("/manifest.json".length).trimEnd('/')
        } else {
            path.trimEnd('/')
        }
        return cleanPath + query
    }
}
