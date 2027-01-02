package com.nuvio.app.core.sync

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.RefusedServerTypes
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.servers.ServerSyncSnapshot
import com.nuvio.app.features.servers.SyncedServer
import com.nuvio.app.features.servers.mergeSyncedServers
import com.nuvio.app.features.servers.toSyncPayload
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import com.nuvio.app.features.servers.sharesSignIn
import com.nuvio.app.features.servers.ServerFailure
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

private const val MEDIA_SERVER_PUSH_DEBOUNCE_MS = 500L

@Serializable
private data class SupabaseMediaServers(
    @SerialName("servers_json") val servers: List<SyncedServer> = emptyList(),
)

object MediaServerSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("MediaServerSync")
    private val syncMutex = Mutex()
    private var observeJob: Job? = null
    private var waitJob: Job? = null
    private val clockStart = TimeSource.Monotonic.markNow()
    private val refusedTypes = RefusedServerTypes { clockStart.elapsedNow().inWholeMilliseconds }

    @OptIn(FlowPreview::class)
    fun startObserving() {
        if (observeJob?.isActive == true) return
        ServerRepository.askAccount = { profileId ->
            if (canSync(profileId)) {
                val own = pull(profileId)?.let { ServerRepository.adoptSignIns(profileId, it, alsoOwn = true) } == true
                if (!own && profileId != 1) pull(1)?.let { ServerRepository.adoptSignIns(profileId, it, alsoOwn = true, fromMain = true) }
            }
        }
        ServerRepository.giveToAccount = { profileId ->
            syncMutex.withLock {
                spread.clear()
                canSync(profileId).also { if (it) { sync(profileId, pushOnly = true); spread(profileId) } }
            }
        }
        waitForSignIn()
        observeJob = scope.launch {
            ServerRepository.localChanges
                .debounce(MEDIA_SERVER_PUSH_DEBOUNCE_MS)
                .collect { profileId ->
                    try {
                        syncMutex.withLock { sync(profileId, pushOnly = true); spread(profileId) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        AuthRepository.signOutIfSessionInvalid(error, "Media server push")
                        log.e(error) { "Failed to push media servers for profile $profileId" }
                    }
                }
        }
    }

    /** A server refuses this device: as soon as another one signs in and hands it on, this one is in again, without anybody doing anything here. */
    private fun waitForSignIn() {
        waitJob = scope.launch {
            ServerRepository.uiState.map { state -> state.connections.any { sharesSignIn(it.providerId) && it.enabled && state.failures[it.id] == ServerFailure.AUTH_REQUIRED } }
                .distinctUntilChanged()
                .collectLatest { waiting ->
                    var round = 0
                    while (waiting) {
                        delay(if (round++ < 30) 15_000L else 300_000L)
                        try { ServerRepository.askAccount(ProfileRepository.activeProfileId) } catch (error: CancellationException) { throw error } catch (_: Throwable) { }
                    }
                }
        }
    }

    fun clearAccountState() {
        observeJob?.cancel()
        observeJob = null
        waitJob?.cancel()
    }

    suspend fun syncFromRemote(profileId: Int): Boolean = syncMutex.withLock {
        try {
            val changed = sync(profileId, pushOnly = false)
            (takeFromMain(profileId) || changed).also { spread(profileId) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            AuthRepository.signOutIfSessionInvalid(error, "Media server sync")
            log.e(error) { "Media server sync failed for profile $profileId" }
            throw error
        }
    }

    private suspend fun sync(profileId: Int, pushOnly: Boolean): Boolean {
        if (!canSync(profileId)) return false
        val local = ServerRepository.syncSnapshot(profileId) ?: return false
        if (local.syncedKeys != null && (pushOnly || local.pendingPush)) {
            if (local.pendingPush) {
                pull(profileId)?.let { ServerRepository.adoptSignIns(profileId, it) }
                ServerRepository.syncSnapshot(profileId)?.let { push(it) }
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
        if (!ServerRepository.applySync(local, merged, remoteKeys)) return false
        if (merged.any { it.key !in remoteKeys && !refusedTypes.isRefused(it.providerId) }) {
            ServerRepository.syncSnapshot(profileId)?.let { push(it) }
        }
        log.d { "Synchronized ${merged.size} media servers for profile $profileId" }
        return merged != local.servers
    }

    /** The servers of the main profile are there in every other one, without signing in again. */
    private suspend fun takeFromMain(profileId: Int): Boolean {
        if (profileId == 1 || !canSync(profileId)) return false
        val main = try {
            pull(1)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log.w(error) { "Unable to read the main profile's media servers" }
            null
        } ?: return false
        return canSync(profileId) && ServerRepository.takeFromMain(profileId, main)
    }

    /** A new sign-in belongs to every profile that has this server: nobody signs in twice, and no old one stays behind. */
    private suspend fun spread(profileId: Int) {
        if (!canSync(profileId)) return
        val mine = ServerRepository.signInsForAll(SetupLeader.isMe)
        for (other in ProfileRepository.state.value.profiles.map { it.profileIndex }) {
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
            } catch (error: Throwable) {
                log.w(error) { "The sign-in did not reach profile $other" }
            }
        }
    }

    private val spread = mutableSetOf<String>()

    private suspend fun upload(profileId: Int, servers: List<SyncedServer>) {
        SupabaseProvider.client.postgrest.rpc(
            function = "sync_push_media_servers",
            parameters = buildJsonObject {
                put("p_profile_id", profileId)
                put("p_servers", servers.toSyncPayload())
                putSyncOriginClientId()
            },
        )
    }

    private suspend fun pull(profileId: Int): List<SyncedServer>? {
        val params = buildJsonObject { put("p_profile_id", profileId) }
        return SupabaseProvider.client.postgrest
            .rpc("sync_pull_media_servers", params)
            .decodeList<SupabaseMediaServers>()
            .firstOrNull()
            ?.servers
    }

    private suspend fun push(snapshot: ServerSyncSnapshot) {
        val uploaded = refusedTypes.upload(snapshot) { allowed ->
            SupabaseProvider.client.postgrest.rpc(
                function = "sync_push_media_servers",
                parameters = buildJsonObject {
                    put("p_profile_id", allowed.profileId)
                    put("p_servers", allowed.servers.toSyncPayload())
                    putSyncOriginClientId()
                },
            )
        }
        ServerRepository.markPushed(uploaded)
        if (uploaded.servers.size < snapshot.servers.size) {
            log.i { "Backend refused ${snapshot.servers.size - uploaded.servers.size} media servers; keeping them on this device" }
        }
        log.d { "Pushed ${uploaded.servers.size} media servers for profile ${uploaded.profileId}" }
    }

    private fun canSync(profileId: Int): Boolean {
        val state = AuthRepository.state.value as? AuthState.Authenticated ?: return false
        return !state.isAnonymous && ProfileRepository.activeProfileId == profileId
    }
}
