package com.nuvio.tv.data.mediaserver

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
    private var signedInHere = emptySet<String>()

    /** Set by the sync: reads what the account has now and hands it to [adoptSignIns]. */
    @Volatile
    var askAccount: suspend (profileId: Int) -> Unit = {}
    private val askedAt = ConcurrentHashMap<String, Long>()

    /** Sign-ins a server refused since the start: none of them is taken from the account again. */
    private val refused = mutableSetOf<String>()

    /** Sign-ins made on this device since the start, and those a server has let in. */
    private val fresh = mutableMapOf<String, String>()
    private val accepted = mutableSetOf<String>()

    /** What every profile of the account should have: new sign-ins, and where this device decides also the ones it uses. */
    fun signInsForAll(decides: Boolean): Map<String, String> {
        val used = if (decides) mutableState.value.connections.filter { sharesSignIn(it.providerId) }.mapNotNull { c ->
            session(c.id)?.token?.takeIf { t -> synchronized(lock) { t in accepted } }?.let { serverKey(c.providerId, c.remoteServerId, c.remoteUserId) to it }
        }.toMap() else emptyMap()
        return synchronized(lock) { used + fresh.filterValues { it !in refused } }
    }

    /** Sign-ins the account's took the place of, kept over a restart: the account's may turn out to be the dead one. */
    private val earlier = mutableMapOf<String, List<String>>()

    private fun keepEarlier(credentialRef: String, token: String, last: Boolean = false) = synchronized(lock) {
        val known = earlier[credentialRef].orEmpty() - token
        earlier[credentialRef] = if (last) known.take(EARLIER_SIGN_INS - 1) + token else (listOf(token) + known).take(EARLIER_SIGN_INS)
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
        val token = synchronized(lock) { tokens[connection.credentialRef] } ?: return null
        return ServerSession(connection, token)
    }

    /** The list of servers was saved anew in the meantime (the account's sync does that): an answer still counts while its server is there. */
    private fun stillThere(asked: ServerConnection, profile: Int?): Boolean = loadedProfileId == profile &&
        connection(asked.id)?.let { it.enabled && it.address == asked.address && it.remoteUserId == asked.remoteUserId } == true

    /** Some other sign-ins are tried where the server refuses one. */
    private suspend fun <T> askUntilAccepted(
        provider: ServerProvider, first: ServerSession, block: suspend (ServerProvider, ServerSession) -> T,
        other: suspend (ServerSession, ServerException) -> ServerSession?
    ): T {
        var session = first
        repeat(EARLIER_SIGN_INS + 1) {
            try {
                return block(provider, session)
            } catch (error: ServerException) {
                if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
                session = other(session, error) ?: throw error
            }
        }
        return block(provider, session)
    }

    suspend fun <T> call(
        connectionId: String,
        block: suspend (ServerProvider, ServerSession) -> T
    ): T {
        val startedGeneration = generation
        val connection = connection(connectionId) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val startedProfile = loadedProfileId
        if (!connection.enabled) throw ServerException(ServerFailure.UNREACHABLE)
        val session = session(connectionId) ?: throw ServerException(ServerFailure.AUTH_REQUIRED)
        val provider = provider(session.connection) ?: throw ServerException(ServerFailure.UNSUPPORTED)
        return try {
            val current = if (provider.renewalDue(session)) renewedAhead(provider, session) else session
            askUntilAccepted(provider, current, block) { now, error ->
                // A server also answers like this for a library that is not open to this user: the sign-in itself is fine.
                if (provider.knows(now)) throw ServerException(ServerFailure.FORBIDDEN)
                renewed(provider, now, error)
            }.also {
                // The answer still counts when the list was only read again meanwhile; before, the source vanished without a word.
                if (startedGeneration != generation && loadedProfileId != startedProfile && !stillThere(connection, startedProfile)) throw CancellationException("Server scope changed")
                setFailure(connectionId, null)
                session(connectionId)?.token?.let { synchronized(lock) { accepted += it; refused -= it } }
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
            val token = provider.renewToken(latest, failure) ?: run {
                // Somebody may have signed in again on another device: then nobody has to do it here.
                val now = System.nanoTime() / 1_000_000_000L
                if (failure == null || !sharesSignIn(latest.connection.providerId)) return@withLock null
                synchronized(lock) { refused += latest.token }
                val asked = connectionId + "|" + latest.token.hashCode()
                if (askedAt.put(asked, now)?.let { now - it < 60 } != true) try { askAccount(profileId) } catch (error: CancellationException) { throw error } catch (_: Exception) { }
                session(connectionId)?.takeIf { it.token != latest.token }?.let { return@withLock it }
                synchronized(lock) { earlier[latest.connection.credentialRef]?.firstOrNull { it !in refused } }?.also { keepEarlier(latest.connection.credentialRef, latest.token, last = true) }
                    ?: return@withLock null
            }
            if (!replaceToken(profileId, latest.connection, latest.token, token)) return@withLock null
            ServerSession(latest.connection, token)
        }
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

    /** Set by the sync: writes this device's sign-ins into every profile of the account. */
    @Volatile
    var giveToAccount: suspend (profileId: Int) -> Boolean = { false }

    /** One press and every device of the account uses this sign-in. First the server is asked whether it still is a good one. */
    suspend fun shareSignIn(connectionId: String): Boolean {
        call(connectionId) { provider, session -> provider.libraries(session) }
        val session = session(connectionId) ?: return false
        val profileId = loadedProfileId ?: return false
        val key = session.connection.let { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        synchronized(lock) { fresh[key] = session.token }
        signedInHere = signedInHere + key
        pendingPush = true
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        localVersion++
        return giveToAccount(profileId)
    }

    /** Looks for a sign-in in the account that the server accepts. */
    suspend fun signInFromAccount(connectionId: String): Boolean {
        askedAt.clear()
        return try {
            call(connectionId) { provider, session -> provider.libraries(session) }
            true
        } catch (error: ServerException) {
            if (error.failure != ServerFailure.AUTH_REQUIRED) throw error
            false
        }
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
        signedInHere = signedInHere + serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)
        synchronized(lock) { if (sharesSignIn(connection.providerId)) fresh[serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)] = signIn.token }
        store(connection, signIn.token, replacedCredential = existing?.credentialRef)
        return connection
    }

    internal fun store(connection: ServerConnection, token: String, replacedCredential: String? = null) {
        ensureLoaded()
        val updatedTokens = synchronized(lock) {
            (tokens - listOfNotNull(replacedCredential)) + (connection.credentialRef to token)
        }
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
            store(server.copy(importWatchState = false).toConnection(newId("c"), newId("k")), server.token)
        }
        // The main profile signed in again: a sign-in that ran out here is replaced by the new one.
        val expired = main.filter { sharesSignIn(it.providerId) && it.token.isNotBlank() }.mapNotNull { server ->
            own[server.key]?.takeIf { mutableState.value.failures[it.id] == ServerFailure.AUTH_REQUIRED && session(it.id)?.token != server.token }?.let { it to server.token }
        }
        expired.forEach { (connection, token) -> store(connection, token) }
        taken = taken + main.filter { sharesSignIn(it.providerId) }.map { it.key }
        persist(mutableState.value.connections, synchronized(lock) { tokens })
        return fresh.isNotEmpty() || expired.isNotEmpty()
    }

    /**
     * The account's sign-ins replace the ones here, unless somebody signed in on this very device since. A device that
     * only changed a library would otherwise hand its old sign-in to everybody else. [alsoOwn]: the one here is refused anyway.
     */
    fun adoptSignIns(profileId: Int, account: List<SyncedServer>, alsoOwn: Boolean = false, fromMain: Boolean = false): Boolean {
        ensureLoaded()
        if (loadedProfileId != profileId) return false
        val theirs = account.filter { sharesSignIn(it.providerId) && it.token.isNotBlank() }.associateBy { it.key }
        val renewed = mutableListOf<String>()
        val updated = synchronized(lock) {
            var next = tokens
            mutableState.value.connections.forEach { c ->
                val key = serverKey(c.providerId, c.remoteServerId, c.remoteUserId)
                val token = theirs[key]?.token ?: return@forEach
                if (token == next[c.credentialRef] || token in refused || (!alsoOwn && (key in signedInHere || next[c.credentialRef] in accepted))) return@forEach
                next[c.credentialRef]?.let { keepEarlier(c.credentialRef, it) }
                next = next + (c.credentialRef to token)
                renewed += c.id
            }
            next.also { tokens = it }
        }
        if (renewed.isEmpty()) return false
        // This profile's own place in the account still holds the old one.
        if (fromMain) { pendingPush = true; localVersion++ }
        persist(mutableState.value.connections, updated)
        renewed.forEach { setFailure(it, null) }
        if (alsoOwn) mutableState.update { it.copy(revision = it.revision + 1) }
        if (fromMain) mutableLocalChanges.tryEmit(profileId)
        return true
    }

    fun syncSnapshot(profileId: Int): ServerSyncSnapshot? {
        ensureLoaded()
        if (loadedProfileId != profileId) return null
        val currentTokens = synchronized(lock) { tokens }
        return ServerSyncSnapshot(
            profileId = profileId,
            version = localVersion,
            servers = mutableState.value.connections.filter(::syncsSignIn).mapNotNull { connection ->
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
        var better = false
        val connections = servers.map { server ->
            val local = currentByKey[server.key]
            val credentialRef = local?.credentialRef ?: newId("k")
            val id = local?.id ?: server.id.takeUnless { id -> current.any { it.id == id } || id in usedIds } ?: newId("c")
            usedIds += id
            val localToken = local?.let { currentTokens[credentialRef] }
            val old = synchronized(lock) { localToken != null && localToken != server.token && server.token in refused && localToken !in refused }
            if (old) better = true
            // Signed in here already: that one stays. The account's is the next to be tried, should the server refuse it one day.
            val stays = localToken != null && localToken != server.token && sharesSignIn(server.providerId) && mutableState.value.failures[id] != ServerFailure.AUTH_REQUIRED &&
                synchronized(lock) { localToken !in refused }
            if (stays && server.token.isNotBlank()) keepEarlier(credentialRef, server.token)
            val token = localToken?.takeIf { old || stays || provider(local)?.keepsLocalToken(it, server.token) == true } ?: server.token
            if (localToken != null && localToken != token) keepEarlier(credentialRef, localToken)
            updatedTokens[credentialRef] = token
            if (local != null && currentTokens[credentialRef] != token) setFailure(local.id, null)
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
        // The account holds a sign-in the server refuses, and the one here works: it goes to the account.
        pendingPush = better
        if (better) localVersion++
        signedInHere = emptySet()
        syncedKeys = keys
        if (kept == current && updatedTokens == currentTokens) {
            persist(current, currentTokens)
        } else {
            save(kept, updatedTokens, local = false)
        }
        if (better) mutableLocalChanges.tryEmit(snapshot.profileId)
        return true
    }

    private fun syncsSignIn(connection: ServerConnection): Boolean = provider(connection)?.syncsSignIn != false

    fun markPushed(snapshot: ServerSyncSnapshot) {
        if (loadedProfileId != snapshot.profileId) return
        syncedKeys = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        if (localVersion == snapshot.version) { pendingPush = false; signedInHere = emptySet() }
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
        synchronized(lock) { fresh.clear(); accepted.clear(); refused.clear(); earlier.clear() }
        synchronized(lock) { tokens = emptyMap() }
        loadedProfileId = null
        pendingPush = false
        syncedKeys = null
        taken = emptySet()
        signedInHere = emptySet()
        runCatching { persistence.clear() }.onFailure { Log.w(TAG, "Unable to clear server storage", it) }
        mutableState.value = ServersUiState(revision = mutableState.value.revision + 1)
    }

    private fun load(profileId: Int) {
        generation++
        val stored = readStored(profileId)
        synchronized(lock) { tokens = stored.tokens; earlier.clear(); earlier += stored.earlier }
        pendingPush = stored.pendingPush
        syncedKeys = stored.syncedKeys?.toSet()
        taken = stored.taken.toSet()
        signedInHere = stored.signedInHere.toSet()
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
        val stored = StoredServers(connections, currentTokens, pendingPush, syncedKeys?.toList(), taken.toList(), signedInHere.toList(),
            synchronized(lock) { earlier.filterKeys { it in currentTokens } })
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
        const val EARLIER_SIGN_INS = 4
    }
}
