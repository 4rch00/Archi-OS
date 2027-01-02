package com.nuvio.tv.data.mediaserver

import com.nuvio.tv.data.mediaserver.mediabrowser.SignInNames
import android.util.Log
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.random.Random

data class ServersUiState(
    val connections: List<ServerConnection> = emptyList(),
    val failures: Map<String, ServerFailure> = emptyMap(),
    val revision: Int = 0
) {
    val enabledConnections: List<ServerConnection>
        get() = connections.filter { it.enabled }
}

class ServerRepository(
    private val persistence: ServerPersistence,
    val providers: List<ServerProvider>,
    private val scope: CoroutineScope,
    initialProfileId: Int = 1
) : ProfileScopedCredentialStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val mutableState = MutableStateFlow(ServersUiState())
    val uiState: StateFlow<ServersUiState> = mutableState.asStateFlow()

    @Volatile
    private var activeProfileId = initialProfileId

    @Volatile
    private var loadedProfileId: Int? = null

    @Volatile
    private var generation = 0L
    private var tokens = emptyMap<String, String>()
    private var pendingPush = false
    private var syncedKeys: Set<String>? = null
    private var taken = emptySet<String>()

    /** Sign-ins a server refused since the start. */
    private val refused = mutableSetOf<String>()

    /** Before 0.6.13: which credentials the account had put another device's sign-in over. */
    private var replaced = emptyMap<String, List<String>>()

    /**
     * The sign-in of this device at a server, one for all its profiles. It never leaves the device and none of another one is
     * ever used: a server may end a sign-in that turns up under a second device, and then everybody is out.
     */
    private val ownSignIns by lazy {
        runCatching { persistence.read(DEVICE)?.let { json.decodeFromString<Map<String, String>>(it) } }.getOrNull().orEmpty().toMutableMap()
    }

    private fun keyOf(connection: ServerConnection) = serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)

    private fun ownSignIn(connection: ServerConnection): String? = synchronized(lock) {
        val saved = tokens[connection.credentialRef]
        if (!sharesSignIn(connection.providerId)) return saved
        ownSignIns[keyOf(connection)]
            // Before 0.6.13 sign-ins also came from other devices: only one that was surely made here goes on.
            ?: saved?.takeIf { it.isNotBlank() && replaced[connection.credentialRef].isNullOrEmpty() && SignInNames.of(SignInNames.hostOf(connection.address)) != null }
    }

    private fun keepOwn(connection: ServerConnection, token: String) {
        val all = synchronized(lock) { ownSignIns[keyOf(connection)] = token; ownSignIns.toMap() }
        runCatching { persistence.write(DEVICE, json.encodeToString(all)) }.onFailure { Log.w(TAG, "Unable to save the sign-in", it) }
    }

    /** The same sign-in counts for every profile of this device. */
    private fun worked(session: ServerSession) {
        synchronized(lock) { refused -= session.token }
        if (!sharesSignIn(session.connection.providerId) || synchronized(lock) { ownSignIns[keyOf(session.connection)] } == session.token) return
        keepOwn(session.connection, session.token)
    }

    private var localVersion = 0L
    private val mutableLocalChanges = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    private val renewals = ConcurrentHashMap<String, Mutex>()
    val localChanges: SharedFlow<Int> = mutableLocalChanges.asSharedFlow()

    fun ensureLoaded() {
        val profileId = activeProfileId
        if (loadedProfileId != profileId) load(profileId)
    }

    fun selectProfile(profileId: Int) {
        activeProfileId = profileId
        ensureLoaded()
    }

    fun profileDeviceId(clientId: String): String {
        val profileId = loadedProfileId ?: activeProfileId
        return if (profileId == 1) clientId else "$clientId-p$profileId"
    }

    /** The same server and user always get the same number: what is in the library still opens after signing in anew. */
    private fun steadyId(of: String): String = "c" + of.fold(-3750763034362895579L) { hash, c -> (hash xor c.code.toLong()) * 1099511628211L }.toULong().toString(36)

    /** Servers that were removed and added again, old number to new one. */
    private val moved = mutableMapOf<String, String>()

    /** An entry of the library knows its server under an old number: whoever has the title is the one. */
    suspend fun <T> callAnywhere(connectionId: String, ask: suspend (ServerProvider, ServerSession) -> T): T {
        if (connection(connectionId) != null) return call(connectionId, ask)
        for (other in enabledConnections()) {
            try {
                return call(other.id, ask).also { synchronized(lock) { moved[connectionId] = other.id } }
            } catch (error: ServerException) {
                // Not this one.
            }
        }
        throw ServerException(ServerFailure.NOT_FOUND)
    }

    fun connection(connectionId: String): ServerConnection? {
        ensureLoaded()
        return mutableState.value.connections.let { all -> all.firstOrNull { it.id == connectionId } ?: synchronized(lock) { moved[connectionId] }?.let { now -> all.firstOrNull { it.id == now } } }
    }

    fun enabledConnections(): List<ServerConnection> {
        ensureLoaded()
        return mutableState.value.enabledConnections
    }

    fun provider(connection: ServerConnection): ServerProvider? = providers.firstOrNull { it.id == connection.providerId }

    fun sourceLabel(connection: ServerConnection): String =
        "${provider(connection)?.displayName ?: connection.providerId} · ${connection.name}"

    fun session(connectionId: String): ServerSession? {
        val connection = connection(connectionId)?.takeIf { it.enabled } ?: return null
        val token = ownSignIn(connection) ?: return null
        return ServerSession(connection, token)
    }

    /** The list of servers was saved anew in the meantime (the account's sync does that): an answer still counts while its server is there. */
    private fun stillThere(asked: ServerConnection, profile: Int?): Boolean = loadedProfileId == profile &&
        connection(asked.id)?.let { it.enabled && it.address == asked.address && it.remoteUserId == asked.remoteUserId } == true

    suspend fun <T> call(
        connectionId: String,
        block: suspend (ServerProvider, ServerSession) -> T
    ): T {
        val startedGeneration = generation
        val connection = connection(connectionId) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val startedProfile = loadedProfileId
        if (!connection.enabled) throw ServerException(ServerFailure.UNREACHABLE)
        val session = session(connectionId) ?: run {
            setFailure(connectionId, ServerFailure.AUTH_REQUIRED)
            throw ServerException(ServerFailure.AUTH_REQUIRED)
        }
        val provider = provider(session.connection) ?: throw ServerException(ServerFailure.UNSUPPORTED)
        return try {
            val current = if (provider.renewalDue(session)) renewedAhead(provider, session) else session
            try {
                block(provider, current)
            } catch (error: ServerException) {
                if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
                // A server also answers like this for a library that is not open to this user: the sign-in itself is fine.
                if (provider.knows(current)) throw ServerException(ServerFailure.FORBIDDEN)
                block(provider, renewed(provider, current, error) ?: signedInMeanwhile(current) ?: throw error)
            }.also {
                // The answer still counts when the list was only read again meanwhile; before, the source vanished without a word.
                if (startedGeneration != generation && loadedProfileId != startedProfile && !stillThere(connection, startedProfile)) throw CancellationException("Server scope changed")
                setFailure(connectionId, null)
                session(connectionId)?.let(::worked)
            }
        } catch (error: ServerException) {
            if (startedGeneration == generation &&
                (error.failure == ServerFailure.AUTH_REQUIRED || error.failure == ServerFailure.UNREACHABLE)
            ) {
                setFailure(connectionId, error.failure)
            }
            throw error
        }
    }

    /**
     * For a play already running: renews like [call], but carries on when the server list changes, uses [started]
     * when its connection is gone, and leaves the connection's failure state alone.
     */
    suspend fun <T> callForPlayback(
        started: ServerSession,
        block: suspend (ServerProvider, ServerSession) -> T
    ): T {
        val session = session(started.connection.id) ?: started
        val provider = provider(session.connection) ?: throw ServerException(ServerFailure.UNSUPPORTED)
        val current = if (provider.renewalDue(session)) renewedAhead(provider, session) else session
        return try {
            block(provider, current)
        } catch (error: ServerException) {
            if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
            val renewed = renewed(provider, current, error) ?: throw error
            block(provider, renewed)
        }
    }

    /** Renews ahead of time; the current token is kept when the server can't be asked right now. */
    private suspend fun renewedAhead(provider: ServerProvider, session: ServerSession): ServerSession = try {
        renewed(provider, session, failure = null) ?: session
    } catch (error: ServerException) {
        if (error.failure == ServerFailure.AUTH_REQUIRED) throw error
        session
    }

    /** One renewal at a time per connection: a call that waited gets the token the first one saved. */
    private suspend fun renewed(provider: ServerProvider, session: ServerSession, failure: ServerException?): ServerSession? {
        val connectionId = session.connection.id
        return renewals.getOrPut(connectionId) { Mutex() }.withLock {
            val latest = session(connectionId) ?: return@withLock null
            if (latest.token != session.token) return@withLock latest
            val profileId = loadedProfileId ?: return@withLock null
            val token = provider.renewToken(latest, failure) ?: return@withLock null
            if (!replaceToken(profileId, latest.connection, latest.token, token)) return@withLock null
            ServerSession(latest.connection, token)
        }
    }

    /** The server refused this sign-in; another call may have got a new one while this one was under way. */
    private fun signedInMeanwhile(old: ServerSession): ServerSession? {
        synchronized(lock) { refused += old.token }
        return session(old.connection.id)?.takeIf { now -> now.token != old.token && synchronized(lock) { now.token !in refused } }
    }

    /** Saves [token] only while [profileId] is loaded and the connection still holds [previous]. */
    private fun replaceToken(profileId: Int, connection: ServerConnection, previous: String, token: String): Boolean {
        val updated = synchronized(lock) {
            if (loadedProfileId != profileId || tokens[connection.credentialRef] != previous) return false
            (tokens + (connection.credentialRef to token)).also { tokens = it }
        }
        val changesAccount = syncsSignIn(connection) && provider(connection)?.renewalChangesAccount(previous, token) != false
        if (changesAccount) {
            pendingPush = true
            localVersion++
        }
        persist(mutableState.value.connections, updated)
        if (changesAccount) mutableLocalChanges.tryEmit(profileId)
        return true
    }

    suspend fun connect(provider: ServerProvider, address: String, username: String, password: String): ServerConnection =
        connect(provider) { provider.signIn(address, username, password) }

    /** Saves the connection [signIn] returns, for servers that sign in some other way than with a password. */
    suspend fun connect(provider: ServerProvider, signIn: suspend () -> ServerSignIn): ServerConnection {
        ensureLoaded()
        val startedGeneration = generation
        val profileId = loadedProfileId ?: activeProfileId
        val signIn = signIn()
        val existing = mutableState.value.connections.firstOrNull {
            it.providerId == provider.id &&
                it.remoteServerId == signIn.serverId &&
                it.remoteUserId == signIn.userId
        }
        val draft = ServerConnection(
            id = existing?.id ?: steadyId("${provider.id}|${signIn.serverId}|${signIn.userId}"),
            providerId = provider.id,
            name = signIn.serverName,
            address = signIn.address,
            remoteServerId = signIn.serverId,
            remoteUserId = signIn.userId,
            userName = signIn.userName,
            credentialRef = newId("k"),
            libraries = existing?.libraries.orEmpty(),
            enabled = true,
            useCatalogMetadata = existing?.useCatalogMetadata ?: false,
            importWatchState = existing?.importWatchState ?: false
        )
        val libraries = provider.libraries(ServerSession(draft, signIn.token))
        if (startedGeneration != generation || profileId != loadedProfileId) {
            throw CancellationException("Server scope changed")
        }
        val connection = draft.copy(libraries = mergeLibraries(existing?.libraries.orEmpty(), libraries))
        store(connection, signIn.token, replacedCredential = existing?.credentialRef)
        return connection
    }

    internal fun store(connection: ServerConnection, token: String, replacedCredential: String? = null) {
        ensureLoaded()
        val updatedTokens = synchronized(lock) {
            (tokens - listOfNotNull(replacedCredential)).let { if (sharesSignIn(connection.providerId)) it else it + (connection.credentialRef to token) }
        }
        if (sharesSignIn(connection.providerId) && token.isNotBlank()) keepOwn(connection, token)
        save(
            mutableState.value.connections.filterNot { it.id == connection.id } + connection,
            updatedTokens
        )
        setFailure(connection.id, null)
    }

    suspend fun refreshLibraries(connectionId: String) {
        val libraries = call(connectionId) { provider, session -> provider.libraries(session) }
        updateConnection(connectionId) { it.copy(libraries = mergeLibraries(it.libraries, libraries)) }
    }

    fun setLibrarySelected(connectionId: String, libraryId: String, selected: Boolean) {
        updateConnection(connectionId) { connection ->
            connection.copy(
                libraries = connection.libraries.map {
                    if (it.id == libraryId) it.copy(selected = selected) else it
                }
            )
        }
    }

    fun setCatalogMetadata(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(useCatalogMetadata = enabled) }
    }

    fun setImportWatchState(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(importWatchState = enabled) }
    }

    fun setEnabled(connectionId: String, enabled: Boolean) {
        updateConnection(connectionId) { it.copy(enabled = enabled) }
    }

    fun remove(connectionId: String) {
        val connection = connection(connectionId) ?: return
        val session = session(connectionId)
        save(
            mutableState.value.connections.filterNot { it.id == connectionId },
            synchronized(lock) { tokens - connection.credentialRef }
        )
        setFailure(connectionId, null)
        // Other devices and profiles use the same sign-in: signing out on the server would throw them out too.
        if (session != null && !sharesSignIn(connection.providerId)) {
            scope.launch {
                withContext(NonCancellable) {
                    withTimeoutOrNull(5_000L) {
                        runCatching { provider(connection)?.signOut(session) }
                    }
                }
            }
        }
    }

    /**
     * The main profile's servers join [profileId] by themselves, so nobody signs in twice. What was watched stays
     * apart. Returns true when something new arrived.
     */
    fun takeFromMain(profileId: Int, main: List<SyncedServer>): Boolean {
        ensureLoaded()
        if (profileId == 1 || loadedProfileId != profileId) return false
        val own = mutableState.value.connections.associateBy { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        val fresh = serversToTake(main, own.keys, taken)
        fresh.forEach { server ->
            store(server.copy(importWatchState = false).toConnection(newId("c"), newId("k")), token = "")
        }
        taken = taken + main.filter { sharesSignIn(it.providerId) }.map { it.key }
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        return fresh.isNotEmpty()
    }

    fun syncSnapshot(profileId: Int): ServerSyncSnapshot? {
        ensureLoaded()
        if (loadedProfileId != profileId) return null
        val currentTokens = synchronized(lock) { tokens }
        return ServerSyncSnapshot(
            profileId = profileId,
            version = localVersion,
            servers = mutableState.value.connections.filter(::syncsSignIn).mapNotNull { connection ->
                if (sharesSignIn(connection.providerId)) return@mapNotNull connection.toSynced("")
                currentTokens[connection.credentialRef]
                    ?.let { token -> provider(connection)?.tokenForAccount(token) ?: token }
                    ?.takeIf { it.length <= MAX_ACCOUNT_TOKEN_LENGTH }
                    ?.let(connection::toSynced)
            },
            pendingPush = pendingPush,
            syncedKeys = syncedKeys
        )
    }

    fun applySync(snapshot: ServerSyncSnapshot, servers: List<SyncedServer>, keys: Set<String>): Boolean {
        if (loadedProfileId != snapshot.profileId || localVersion != snapshot.version) return false
        val current = mutableState.value.connections
        val currentByKey = current.associateBy { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        val currentTokens = synchronized(lock) { tokens }
        val usedIds = mutableSetOf<String>()
        val updatedTokens = mutableMapOf<String, String>()
        val connections = servers.map { server ->
            val local = currentByKey[server.key]
            val credentialRef = local?.credentialRef ?: newId("k")
            val id = local?.id ?: server.id.takeUnless { id -> current.any { it.id == id } || id in usedIds } ?: newId("c")
            usedIds += id
            val localToken = currentTokens[credentialRef]
            // One from before 0.6.13 stays until the server was asked with it.
            val token = if (sharesSignIn(server.providerId)) localToken
            else localToken?.takeIf { local != null && provider(local)?.keepsLocalToken(it, server.token) == true } ?: server.token
            if (token != null) updatedTokens[credentialRef] = token
            if (local != null && localToken != token) setFailure(local.id, null)
            server.toConnection(id, credentialRef)
        }
        val offered = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        val deviceOnly = current.filter {
            it.id !in usedIds &&
                (!syncsSignIn(it) || serverKey(it.providerId, it.remoteServerId, it.remoteUserId) !in offered)
        }
        deviceOnly.forEach { connection ->
            currentTokens[connection.credentialRef]?.let { updatedTokens[connection.credentialRef] = it }
        }
        val kept = connections.toMutableList()
        deviceOnly.forEach { connection -> kept.add(current.indexOf(connection).coerceAtMost(kept.size), connection) }
        (current.map { it.id } - usedIds - deviceOnly.map { it.id }.toSet()).forEach { setFailure(it, null) }
        pendingPush = false
        syncedKeys = keys
        if (kept == current && updatedTokens == currentTokens) {
            persist(current, currentTokens)
        } else {
            save(kept, updatedTokens, local = false)
        }
        return true
    }

    private fun syncsSignIn(connection: ServerConnection): Boolean = provider(connection)?.syncsSignIn != false

    fun markPushed(snapshot: ServerSyncSnapshot) {
        if (loadedProfileId != snapshot.profileId) return
        syncedKeys = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        if (localVersion == snapshot.version) pendingPush = false
        persist(mutableState.value.connections, synchronized(lock) { tokens })
    }

    override fun removeProfile(profileId: Int) {
        runCatching { persistence.write(profileId, null) }
            .onFailure { Log.w(TAG, "Unable to remove server connections", it) }
        if (loadedProfileId == profileId) load(profileId)
    }

    override fun clearAllProfiles() {
        generation++
        // Nothing of one account ever reaches the next.
        synchronized(lock) { refused.clear(); ownSignIns.clear(); replaced = emptyMap(); tokens = emptyMap() }
        loadedProfileId = null
        pendingPush = false
        syncedKeys = null
        taken = emptySet()
        runCatching { persistence.clear() }.onFailure { Log.w(TAG, "Unable to clear server storage", it) }
        mutableState.value = ServersUiState(revision = mutableState.value.revision + 1)
    }

    private fun load(profileId: Int) {
        generation++
        val stored = readStored(profileId)
        synchronized(lock) { tokens = stored.tokens; replaced = stored.earlier }
        pendingPush = stored.pendingPush
        syncedKeys = stored.syncedKeys?.toSet()
        taken = stored.taken.toSet()
        loadedProfileId = profileId
        mutableState.value = ServersUiState(
            connections = stored.connections,
            revision = mutableState.value.revision + 1
        )
    }

    private fun updateConnection(connectionId: String, transform: (ServerConnection) -> ServerConnection) {
        ensureLoaded()
        val connections = mutableState.value.connections.map { if (it.id == connectionId) transform(it) else it }
        save(connections, synchronized(lock) { tokens })
    }

    private fun save(connections: List<ServerConnection>, updatedTokens: Map<String, String>, local: Boolean = true) {
        val profileId = loadedProfileId ?: return
        val retained = updatedTokens.filterKeys { ref -> connections.any { it.credentialRef == ref } }
        if (local) {
            pendingPush = true
            localVersion++
        }
        persist(connections, retained)
        synchronized(lock) { tokens = retained }
        generation++
        mutableState.update { it.copy(connections = connections, revision = it.revision + 1) }
        if (local) mutableLocalChanges.tryEmit(profileId)
    }

    private fun persist(connections: List<ServerConnection>, currentTokens: Map<String, String>) {
        val profileId = loadedProfileId ?: return
        val stored = StoredServers(connections, currentTokens, pendingPush, syncedKeys?.toList(), taken.toList(),
            earlier = synchronized(lock) { replaced.filterKeys { it in currentTokens } })
        runCatching {
            persistence.write(profileId, json.encodeToString(StoredServers.serializer(), stored))
        }.onFailure { Log.w(TAG, "Unable to save server connections", it) }
    }

    private fun setFailure(connectionId: String, failure: ServerFailure?) {
        mutableState.update { state ->
            if (state.failures[connectionId] == failure) return@update state
            val failures = if (failure == null) state.failures - connectionId else state.failures + (connectionId to failure)
            state.copy(failures = failures)
        }
    }

    private fun readStored(profileId: Int): StoredServers =
        runCatching {
            persistence.read(profileId)?.let { json.decodeFromString(StoredServers.serializer(), it) }
        }.getOrNull() ?: StoredServers()

    private fun mergeLibraries(previous: List<ServerLibrary>, current: List<ServerLibrary>): List<ServerLibrary> {
        val selection = previous.associate { it.id to it.selected }
        return current.map { library -> library.copy(selected = selection[library.id] ?: true) }
    }

    private fun newId(prefix: String): String =
        prefix + (0 until 15).joinToString("") { Random.nextInt(16).toString(16) }

    private companion object {
        const val TAG = "ServerRepository"
        const val MAX_ACCOUNT_TOKEN_LENGTH = 1024

        /** Where the sign-ins of the device are kept: no profile has this number. */
        const val DEVICE = 0
    }
}
