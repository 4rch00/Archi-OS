package com.nuvio.tv.core.sync

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.mediaserver.RefusedServerTypes
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSyncSnapshot
import com.nuvio.tv.data.mediaserver.SyncedServer
import com.nuvio.tv.data.mediaserver.mergeSyncedServers
import com.nuvio.tv.data.mediaserver.toSyncPayload
import com.nuvio.tv.data.remote.supabase.SupabaseMediaServers
import com.nuvio.tv.domain.model.AuthState
import io.github.jan.supabase.postgrest.Postgrest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import com.nuvio.tv.data.mediaserver.sharesSignIn
import com.nuvio.tv.data.mediaserver.ServerFailure
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Singleton
class MediaServerSyncService @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val profileManager: ProfileManager,
    private val repository: ServerRepository,
    private val syncClientIdentity: SyncClientIdentity
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var foregroundPullJob: Job? = null
    private var lastForegroundPullAtMs = 0L
    private val refusedTypes = RefusedServerTypes(SystemClock::elapsedRealtime)

    init {
        repository.askAccount = { profileId ->
            if (canSync(profileId)) {
                val own = pull(profileId)?.let { repository.adoptSignIns(profileId, it, alsoOwn = true) } == true
                if (!own && profileId != 1) pull(1)?.let { repository.adoptSignIns(profileId, it, alsoOwn = true, fromMain = true) }
            }
        }
        repository.giveToAccount = { profileId ->
            syncMutex.withLock {
                spread.clear()
                runSync(profileId, pushOnly = true).isSuccess && canSync(profileId).also { if (it) spread(profileId) }
            }
        }
        observeLocalChanges()
        observeAccountAndProfile()
        waitForSignIn()
    }

    /** A server refuses this device: as soon as another one signs in and hands it on, this one is in again, without anybody doing anything here. */
    private fun waitForSignIn() {
        scope.launch {
            repository.uiState.map { state -> state.connections.any { sharesSignIn(it.providerId) && it.enabled && state.failures[it.id] == ServerFailure.AUTH_REQUIRED } }
                .distinctUntilChanged()
                .collectLatest { waiting ->
                    var round = 0
                    while (waiting) {
                        delay(if (round++ < 30) 15_000L else 300_000L)
                        try { repository.askAccount(profileManager.activeProfileId.value) } catch (error: CancellationException) { throw error } catch (_: Exception) { }
                    }
                }
        }
    }

    suspend fun syncFromRemote(
        profileId: Int = profileManager.activeProfileId.value
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runSync(profileId, pushOnly = false).map { changed -> (takeFromMain(profileId) || changed).also { spread(profileId) } }
        }
    }

    fun requestForegroundPull(force: Boolean = false) {
        if (!authManager.isAuthenticated) return
        val now = SystemClock.elapsedRealtime()
        if (!force && foregroundPullJob?.isActive == true) return
        if (!force && now - lastForegroundPullAtMs < FOREGROUND_MIN_INTERVAL_MS) return
        foregroundPullJob = scope.launch {
            if (!force) delay(FOREGROUND_DELAY_MS)
            syncFromRemote()
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeAccountAndProfile() {
        scope.launch {
            combine(authManager.authState, profileManager.activeProfileId) { state, profileId ->
                (state as? AuthState.FullAccount)?.let { it.userId to profileId }
            }
                .distinctUntilChanged()
                .debounce(PROFILE_SYNC_DEBOUNCE_MS)
                .filterNotNull()
                .collect { (_, profileId) -> syncFromRemote(profileId) }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeLocalChanges() {
        scope.launch {
            repository.localChanges
                .debounce(PUSH_DEBOUNCE_MS)
                .collect { profileId ->
                    syncMutex.withLock { runSync(profileId, pushOnly = true); spread(profileId) }
                }
        }
    }

    private suspend fun runSync(profileId: Int, pushOnly: Boolean): Result<Boolean> =
        try {
            Result.success(sync(profileId, pushOnly))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Media server sync failed for profile $profileId: ${sanitizeSyncError(error)}")
            Result.failure(error)
        }

    private suspend fun sync(profileId: Int, pushOnly: Boolean): Boolean {
        if (!canSync(profileId)) return false
        repository.selectProfile(profileId)
        val local = repository.syncSnapshot(profileId) ?: return false
        if (local.syncedKeys != null && (pushOnly || local.pendingPush)) {
            if (local.pendingPush) {
                pull(profileId)?.let { repository.adoptSignIns(profileId, it) }
                repository.syncSnapshot(profileId)?.let { push(it) }
            }
            return false
        }
        val remote = pull(profileId)
        if (!canSync(profileId)) return false
        if (remote == null) {
            if (local.servers.isNotEmpty() || local.pendingPush) push(local)
            return false
        }
        val merged = mergeSyncedServers(local.servers, remote, local.syncedKeys)
        val remoteKeys = remote.mapTo(mutableSetOf()) { it.key }
        if (!repository.applySync(local, merged, remoteKeys)) return false
        if (merged.any { it.key !in remoteKeys && !refusedTypes.isRefused(it.providerId) }) {
            repository.syncSnapshot(profileId)?.let { push(it) }
        }
        Log.d(TAG, "Synchronized ${merged.size} media servers for profile $profileId")
        lastForegroundPullAtMs = SystemClock.elapsedRealtime()
        return merged != local.servers
    }

    /** The servers of the main profile are there in every other one, without signing in again. */
    private suspend fun takeFromMain(profileId: Int): Boolean {
        if (profileId == 1 || !canSync(profileId)) return false
        val main = try {
            pull(1)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Unable to read the main profile's media servers: ${sanitizeSyncError(error)}")
            null
        } ?: return false
        return canSync(profileId) && repository.takeFromMain(profileId, main)
    }

    /** A new sign-in belongs to every profile that has this server: nobody signs in twice, and no old one stays behind. */
    private suspend fun spread(profileId: Int) {
        if (!canSync(profileId)) return
        val mine = repository.signInsForAll(com.nuvio.tv.livetv.sync.SetupLeader.isMe)
        for (other in profileManager.profiles.value.map { it.id }) {
            if (other == profileId) continue
            val open = mine.filter { (key, token) -> "$other|$key|${token.hashCode()}" !in spread }
            if (open.isEmpty()) continue
            try {
                val theirs = pull(other).orEmpty()
                val renewed = theirs.map { server -> open[server.key]?.takeIf { it != server.token }?.let { server.copy(token = it) } ?: server }
                if (renewed != theirs) upload(other, renewed)
                open.forEach { (key, token) -> spread += "$other|$key|${token.hashCode()}" }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "The sign-in did not reach profile $other: ${sanitizeSyncError(error)}")
            }
        }
    }

    private val spread = mutableSetOf<String>()

    private suspend fun upload(profileId: Int, servers: List<SyncedServer>) {
        val params = buildJsonObject {
            put("p_profile_id", profileId)
            put("p_servers", servers.toSyncPayload())
            putSyncOriginClientId(syncClientIdentity)
        }
        withJwtRefreshRetry { postgrest.rpc("sync_push_media_servers", params) }
    }

    private suspend fun pull(profileId: Int): List<SyncedServer>? {
        val params = buildJsonObject { put("p_profile_id", profileId) }
        val response = withJwtRefreshRetry {
            postgrest.rpc("sync_pull_media_servers", params)
        }
        return response.decodeList<SupabaseMediaServers>().firstOrNull()?.servers
    }

    private suspend fun push(snapshot: ServerSyncSnapshot) {
        val uploaded = refusedTypes.upload(snapshot) { allowed ->
            val params = buildJsonObject {
                put("p_profile_id", allowed.profileId)
                put("p_servers", allowed.servers.toSyncPayload())
                putSyncOriginClientId(syncClientIdentity)
            }
            withJwtRefreshRetry {
                postgrest.rpc("sync_push_media_servers", params)
            }
        }
        repository.markPushed(uploaded)
        if (uploaded.servers.size < snapshot.servers.size) {
            Log.i(TAG, "Backend refused ${snapshot.servers.size - uploaded.servers.size} media servers; keeping them on this device")
        }
        Log.d(TAG, "Pushed ${uploaded.servers.size} media servers for profile ${uploaded.profileId}")
    }

    private fun canSync(profileId: Int): Boolean =
        authManager.authState.value is AuthState.FullAccount &&
            profileManager.activeProfileId.value == profileId

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T =
        try {
            block()
        } catch (error: Exception) {
            if (!authManager.refreshSessionIfJwtExpired(error)) throw error
            block()
        }

    private companion object {
        const val TAG = "MediaServerSync"
        const val PUSH_DEBOUNCE_MS = 500L
        const val PROFILE_SYNC_DEBOUNCE_MS = 1000L
        const val FOREGROUND_DELAY_MS = 2500L
        const val FOREGROUND_MIN_INTERVAL_MS = 60_000L
    }
}
