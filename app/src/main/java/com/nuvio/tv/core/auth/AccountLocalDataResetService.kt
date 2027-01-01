package com.nuvio.tv.core.auth

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.sync.androidtv.AndroidTvChannelManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.data.LiveTvPosterStore
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.ondemand.OnDemandRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ACCOUNT_RESET_TAG = "AccountDataReset"

@Singleton
class AccountLocalDataResetService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val profileDataStoreFactory: ProfileDataStoreFactory,
    private val profileDataStore: ProfileDataStore,
    private val liveTvPreferences: LiveTvPreferences,
    private val epgDatabase: EpgDatabase,
    private val liveTvPosterStore: LiveTvPosterStore,
    private val onDemandRepository: OnDemandRepository,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    private val androidTvChannelManager: AndroidTvChannelManager
) {
    /** What is on this TV is for [userId]; what somebody else left behind goes first. */
    suspend fun belongsTo(userId: String) {
        val owner = context.getSharedPreferences("account_owner", Context.MODE_PRIVATE)
        if (owner.getString("id", userId) != userId) clearAfterSignOut()
        owner.edit().putString("id", userId).apply()
    }

    suspend fun clearAfterSignOut() = withContext(Dispatchers.IO) {
        runCatching { androidTvChannelManager.clearAll() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear Android TV channel data", it) }
        runCatching { epgDatabase.clearAll() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear Live TV guide data", it) }
        runCatching { liveTvPosterStore.clear() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear Live TV poster cache", it) }
        runCatching { onDemandRepository.clearForAccountReset() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear On Demand data", it) }
        runCatching { liveTvPreferences.clearAccountData() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear Live TV data", it) }
        runCatching { profileDataStoreFactory.clearProfileScopedData() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile-scoped data", it) }
        runCatching { profileDataStore.clearAll() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile metadata", it) }
        runCatching { profileLockStateDataStore.clearAll() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile lock states", it) }
        runCatching { credentialStores.forEach(ProfileScopedCredentialStore::clearAllProfiles) }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile credentials", it) }
        runCatching { clearAccountFiles() }
            .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear account files", it) }
    }

    private fun clearAccountFiles() {
        val files = context.filesDir.listFiles() ?: return
        files.forEach { file ->
            if (isAccountFile(file)) {
                file.deleteRecursively()
            }
        }
    }

    private fun isAccountFile(file: File): Boolean {
        return file.name == "cw_enrichment" ||
            file.name == "plugin_code" ||
            file.name.startsWith("plugin_code_p")
    }
}
