package com.nuvio.app.features.servers

import co.touchlab.kermit.Logger
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.random.Random

data class ServersUiState(
    val connections: List<ServerConnection> = emptyList(),
    val failures: Map<String, ServerFailure> = emptyMap(),
    val revision: Int = 0,
) {
    val enabledConnections: List<ServerConnection>
        get() = connections.filter { it.enabled }
}

object ServerRepository {
    private val log = Logger.withTag("ServerRepository")
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(ServersUiState())
    val uiState: StateFlow<ServersUiState> = _uiState.asStateFlow()

    private val lock = SynchronizedObject()

    @Volatile
    private var loadedProfileId: Int? = null

    @Volatile
    private var generation = 0L
    private val tokens = mutableMapOf<String, String>()
    private var syncState = ServerSyncState()

    /** Sign-ins a server refused since the start: none of them is taken from the account again. */
    private val refused = mutableSetOf<String>()

    /** Sign-ins made on this device since the start, and those a server has let in. */
    private val fresh = mutableMapOf<String, String>()
    private val accepted = mutableSetOf<String>()

    /** What every profile of the account should have: new sign-ins, and where this device decides also the ones it uses. */
    fun signInsForAll(decides: Boolean): Map<String, String> {
        val used = if (decides) _uiState.value.connections.filter { sharesSignIn(it.providerId) }.mapNotNull { c ->
            session(c.id)?.token?.takeIf { t -> synchronized(lock) { t in accepted } }?.let { serverKey(c.providerId, c.remoteServerId, c.remoteUserId) to it }
        }.toMap() else emptyMap()
        return synchronized(lock) { used + fresh.filterValues { it !in refused } }
    }

    /** Sign-ins the account's took the place of, kept over a restart: the account's may turn out to be the dead one. */
    private fun earlier(credentialRef: String): List<String> =
        runCatching { ServerStorage.read(earlierKey(credentialRef)) }.getOrNull()?.lines()?.filter { it.isNotBlank() }.orEmpty()

    private fun keepEarlier(credentialRef: String, token: String, last: Boolean = false) {
        val known = earlier(credentialRef) - token
        val kept = if (last) known.take(EARLIER_SIGN_INS - 1) + token else (listOf(token) + known).take(EARLIER_SIGN_INS)
        runCatching { ServerStorage.write(earlierKey(credentialRef), kept.joinToString("\n")) }
    }

    private fun earlierKey(credentialRef: String) = credentialKey(credentialRef) + "_earlier"
    private const val EARLIER_SIGN_INS = 4

    /** Set by the sync: reads what the account has now and hands it to [adoptSignIns]. */
    @Volatile
    var askAccount: suspend (profileId: Int) -> Unit = {}
    private val asked = mutableMapOf<String, kotlin.time.TimeSource.Monotonic.ValueTimeMark>()
    private var localVersion = 0L
    private val renewals = mutableMapOf<String, Mutex>()
    private val _localChanges = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val localChanges: SharedFlow<Int> = _localChanges.asSharedFlow()

    fun ensureLoaded() {
        val profileId = ProfileRepository.activeProfileId
        if (loadedProfileId != profileId) load(profileId)
    }

    fun onProfileChanged() {
        load(ProfileRepository.activeProfileId)
    }

    fun clearLocalState() {
        generation++
        // Nothing of one account ever reaches the next.
        synchronized(lock) { fresh.clear(); accepted.clear(); refused.clear() }
        synchronized(lock) { tokens.clear() }
        loadedProfileId = null
        syncState = ServerSyncState()
        runCatching { ServerStorage.clear() }.onFailure { log.w(it) { "Unable to clear server storage" } }
        _uiState.value = ServersUiState(revision = _uiState.value.revision + 1)
        ServerMatcher.shared.clear()
    }

    fun removeProfile(profileId: Int) {
        readConnections(profileId).forEach { deleteCredential(it.credentialRef) }
        runCatching { ServerStorage.write(connectionsKey(profileId), null) }
        runCatching { ServerStorage.write(syncKey(profileId), null) }
        runCatching { ServerStorage.write(takenKey(profileId), null) }
        if (loadedProfileId == profileId) load(profileId)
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
        return _uiState.value.connections.let { all -> all.firstOrNull { it.id == connectionId } ?: synchronized(lock) { moved[connectionId] }?.let { now -> all.firstOrNull { it.id == now } } }
    }

    fun enabledConnections(): List<ServerConnection> {
        ensureLoaded()
        return _uiState.value.enabledConnections
    }

    fun provider(connection: ServerConnection): ServerProvider? = ServerProviders.forId(connection.providerId)

    fun sourceLabel(connection: ServerConnection): String =
        "${provider(connection)?.displayName ?: connection.providerId} · ${connection.name}"

    fun session(connectionId: String): ServerSession? {
        val connection = connection(connectionId)?.takeIf { it.enabled } ?: return null
        val token = synchronized(lock) {
            tokens.getOrPut(connection.credentialRef) {
                readCredential(connection.credentialRef) ?: return null
            }
        }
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
        block: suspend (ServerProvider, ServerSession) -> T,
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
                renewed(provider, now, error) ?: fromAccount(now)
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
        block: suspend (ServerProvider, ServerSession) -> T,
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
        val mutex = synchronized(lock) { renewals.getOrPut(connectionId) { Mutex() } }
        return mutex.withLock {
            val latest = session(connectionId) ?: return@withLock null
            if (latest.token != session.token) return@withLock latest
            val profileId = loadedProfileId ?: return@withLock null
            val token = provider.renewToken(latest, failure) ?: return@withLock null
            if (!replaceToken(profileId, latest.connection, latest.token, token)) return@withLock null
            ServerSession(latest.connection, token)
        }
    }

    /** Saves [token] only while [profileId] is loaded and the connection still holds [previous]. */
    private fun replaceToken(profileId: Int, connection: ServerConnection, previous: String, token: String): Boolean {
        val saved = synchronized(lock) {
            val current = tokens[connection.credentialRef] ?: readCredential(connection.credentialRef)
            if (loadedProfileId != profileId || current != previous) return false
            runCatching { ServerStorage.write(credentialKey(connection.credentialRef), token) }.isSuccess
                .also { if (it) tokens[connection.credentialRef] = token }
        }
        if (!saved) return false
        if (provider(connection)?.renewalChangesAccount(previous, token) != false) {
            syncState = syncState.copy(pendingPush = true)
            localVersion++
            persistSyncState()
            _localChanges.tryEmit(profileId)
        }
        return true
    }

    suspend fun connect(provider: ServerProvider, address: String, username: String, password: String): ServerConnection =
        connect(provider) { provider.signIn(address, username, password) }

    suspend fun connect(provider: ServerProvider, signIn: suspend () -> ServerSignIn): ServerConnection {
        ensureLoaded()
        val startedGeneration = generation
        val profileId = loadedProfileId ?: ProfileRepository.activeProfileId
        val signIn = signIn()
        val existing = _uiState.value.connections.firstOrNull {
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
            importWatchState = existing?.importWatchState ?: false,
        )
        val libraries = provider.libraries(ServerSession(draft, signIn.token))
        if (startedGeneration != generation || profileId != loadedProfileId) {
            throw CancellationException("Server scope changed")
        }
        val connection = draft.copy(libraries = mergeLibraries(existing?.libraries.orEmpty(), libraries))
        syncState = syncState.copy(signedInHere = (syncState.signedInHere + serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)).distinct())
        synchronized(lock) { if (sharesSignIn(connection.providerId)) fresh[serverKey(connection.providerId, connection.remoteServerId, connection.remoteUserId)] = signIn.token }
        store(connection, signIn.token)
        existing?.let { deleteCredential(it.credentialRef) }
        return connection
    }

    internal fun store(connection: ServerConnection, token: String) {
        ensureLoaded()
        writeCredential(connection.credentialRef, token)
        saveConnections(
            _uiState.value.connections.filterNot { it.id == connection.id } + connection,
            invalidate = true,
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
                },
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
        saveConnections(_uiState.value.connections.filterNot { it.id == connectionId }, invalidate = true)
        deleteCredential(connection.credentialRef)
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
        val own = _uiState.value.connections.associateBy { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        val fresh = serversToTake(main, own.keys, readTaken(profileId))
        fresh.forEach { server ->
            store(server.copy(importWatchState = false).toConnection(newId("c"), newId("k")), server.token)
        }
        // The main profile signed in again: a sign-in that ran out here is replaced by the new one.
        val expired = main.filter { sharesSignIn(it.providerId) && it.token.isNotBlank() }.mapNotNull { server ->
            own[server.key]?.takeIf { _uiState.value.failures[it.id] == ServerFailure.AUTH_REQUIRED && session(it.id)?.token != server.token }?.let { it to server.token }
        }
        expired.forEach { (connection, token) -> store(connection, token) }
        val known = readTaken(profileId) + main.filter { sharesSignIn(it.providerId) }.map { it.key }
        runCatching { ServerStorage.write(takenKey(profileId), known.joinToString("\n")) }.onFailure { log.w(it) { "Unable to save taken servers" } }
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
        val renewed = _uiState.value.connections.filter { c ->
            val key = serverKey(c.providerId, c.remoteServerId, c.remoteUserId)
            val token = theirs[key]?.token ?: return@filter false
            val mine = token(c.credentialRef)
            if (token == mine || synchronized(lock) { token in refused } || (!alsoOwn && (key in syncState.signedInHere || synchronized(lock) { mine != null && mine in accepted }))) return@filter false
            if (mine != null) keepEarlier(c.credentialRef, mine)
            writeCredential(c.credentialRef, token)
            true
        }
        renewed.forEach { setFailure(it.id, null) }
        if (alsoOwn && renewed.isNotEmpty()) _uiState.update { it.copy(revision = it.revision + 1) }
        // This profile's own place in the account still holds the old one.
        if (fromMain && renewed.isNotEmpty()) sendToAccount(profileId)
        return renewed.isNotEmpty()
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
        syncState = syncState.copy(pendingPush = true, signedInHere = (syncState.signedInHere + key).distinct())
        persistSyncState()
        localVersion++
        return giveToAccount(profileId)
    }

    private fun sendToAccount(profileId: Int) {
        syncState = syncState.copy(pendingPush = true)
        localVersion++
        persistSyncState()
        _localChanges.tryEmit(profileId)
    }

    /** The server refused this sign-in. Somebody may have signed in again on another device: then nobody has to do it here. */
    private suspend fun fromAccount(old: ServerSession): ServerSession? {
        val connection = old.connection
        synchronized(lock) { refused += old.token }
        if (!sharesSignIn(connection.providerId)) return null
        session(connection.id)?.takeIf { it.token != old.token }?.let { return it }
        val profileId = loadedProfileId ?: return null
        val due = synchronized(lock) {
            val key = connection.id + "|" + old.token.hashCode()
            (asked[key]?.let { it.elapsedNow().inWholeSeconds < 60 } != true).also { if (it) asked[key] = kotlin.time.TimeSource.Monotonic.markNow() }
        }
        if (due) try { askAccount(profileId) } catch (error: CancellationException) { throw error } catch (error: Throwable) { log.w { "The account could not be asked for a newer sign-in" } }
        session(connection.id)?.takeIf { it.token != old.token }?.let { return it }
        val earlier = earlier(connection.credentialRef).firstOrNull { synchronized(lock) { it !in refused } } ?: return null
        if (loadedProfileId != profileId) return null
        keepEarlier(connection.credentialRef, old.token, last = true)
        writeCredential(connection.credentialRef, earlier)
        sendToAccount(profileId)
        return session(connection.id)
    }

    fun syncSnapshot(profileId: Int): ServerSyncSnapshot? {
        ensureLoaded()
        if (loadedProfileId != profileId) return null
        return ServerSyncSnapshot(
            profileId = profileId,
            version = localVersion,
            servers = _uiState.value.connections.mapNotNull { connection ->
                token(connection.credentialRef)
                    ?.let { token -> provider(connection)?.tokenForAccount(token) ?: token }
                    ?.takeIf { it.length <= MAX_ACCOUNT_TOKEN_LENGTH }
                    ?.let(connection::toSynced)
            },
            pendingPush = syncState.pendingPush,
            syncedKeys = syncState.syncedKeys?.toSet(),
        )
    }

    fun applySync(snapshot: ServerSyncSnapshot, servers: List<SyncedServer>, keys: Set<String>): Boolean {
        if (loadedProfileId != snapshot.profileId || localVersion != snapshot.version) return false
        val current = _uiState.value.connections
        val currentByKey = current.associateBy { serverKey(it.providerId, it.remoteServerId, it.remoteUserId) }
        val usedIds = mutableSetOf<String>()
        var changed = false
        var better = false
        val merged = servers.map { server ->
            val local = currentByKey[server.key]
            val credentialRef = local?.credentialRef ?: newId("k")
            val id = local?.id ?: server.id.takeUnless { id -> current.any { it.id == id } || id in usedIds } ?: newId("c")
            usedIds += id
            val localToken = local?.let { token(credentialRef) }
            val old = localToken != null && localToken != server.token && synchronized(lock) { server.token in refused && localToken !in refused }
            if (old) better = true
            // Signed in here already: that one stays. The account's is the next to be tried, should the server refuse it one day.
            val stays = localToken != null && localToken != server.token && sharesSignIn(server.providerId) && _uiState.value.failures[id] != ServerFailure.AUTH_REQUIRED &&
                synchronized(lock) { localToken !in refused }
            if (stays && server.token.isNotBlank()) keepEarlier(credentialRef, server.token)
            val chosen = localToken?.takeIf { old || stays || provider(local)?.keepsLocalToken(it, server.token) == true } ?: server.token
            if (token(credentialRef) != chosen) {
                if (localToken != null) keepEarlier(credentialRef, localToken)
                writeCredential(credentialRef, chosen)
                local?.let { setFailure(it.id, null) }
                changed = true
            }
            server.toConnection(id, credentialRef)
        }
        val offered = snapshot.servers.mapTo(mutableSetOf()) { it.key }
        val deviceOnly = current.filter {
            it.id !in usedIds && serverKey(it.providerId, it.remoteServerId, it.remoteUserId) !in offered
        }
        usedIds += deviceOnly.map { it.id }
        val connections = merged + deviceOnly
        current.filter { it.id !in usedIds }.forEach { removed ->
            deleteCredential(removed.credentialRef)
            setFailure(removed.id, null)
        }
        syncState = ServerSyncState(pendingPush = false, syncedKeys = keys.toList())
        if (changed || connections != current) saveConnections(connections, invalidate = true, local = false)
        persistSyncState()
        // The account holds a sign-in the server refuses, and the one here works: it goes to the account.
        if (better) sendToAccount(snapshot.profileId)
        return true
    }

    fun markPushed(snapshot: ServerSyncSnapshot) {
        if (loadedProfileId != snapshot.profileId) return
        syncState = ServerSyncState(
            pendingPush = syncState.pendingPush && localVersion != snapshot.version,
            syncedKeys = snapshot.servers.map { it.key },
            signedInHere = if (localVersion != snapshot.version) syncState.signedInHere else emptyList(),
        )
        persistSyncState()
    }

    private fun load(profileId: Int) {
        generation++
        synchronized(lock) { tokens.clear() }
        loadedProfileId = profileId
        syncState = readSyncState(profileId)
        ServerMatcher.shared.clear()
        _uiState.value = ServersUiState(
            connections = readConnections(profileId),
            revision = _uiState.value.revision + 1,
        )
    }

    private fun updateConnection(connectionId: String, transform: (ServerConnection) -> ServerConnection) {
        ensureLoaded()
        val connections = _uiState.value.connections.map { if (it.id == connectionId) transform(it) else it }
        saveConnections(connections, invalidate = true)
    }

    private fun saveConnections(connections: List<ServerConnection>, invalidate: Boolean, local: Boolean = true) {
        val profileId = loadedProfileId ?: return
        if (local) {
            syncState = syncState.copy(pendingPush = true)
            localVersion++
            persistSyncState()
        }
        runCatching {
            ServerStorage.write(
                connectionsKey(profileId),
                json.encodeToString(ListSerializer(ServerConnection.serializer()), connections),
            )
        }.onFailure { log.w(it) { "Unable to save server connections" } }
        if (invalidate) {
            generation++
            }
        _uiState.update { it.copy(connections = connections, revision = it.revision + 1) }
        if (local) _localChanges.tryEmit(profileId)
    }

    private fun persistSyncState() {
        val profileId = loadedProfileId ?: return
        runCatching {
            ServerStorage.write(syncKey(profileId), json.encodeToString(ServerSyncState.serializer(), syncState))
        }.onFailure { log.w(it) { "Unable to save server sync state" } }
    }

    private fun readSyncState(profileId: Int): ServerSyncState =
        runCatching {
            ServerStorage.read(syncKey(profileId))?.let { json.decodeFromString(ServerSyncState.serializer(), it) }
        }.getOrNull() ?: ServerSyncState()

    private fun token(ref: String): String? = synchronized(lock) {
        tokens[ref] ?: readCredential(ref)?.also { tokens[ref] = it }
    }

    private fun setFailure(connectionId: String, failure: ServerFailure?) {
        _uiState.update { state ->
            if (state.failures[connectionId] == failure) return@update state
            val failures = if (failure == null) state.failures - connectionId else state.failures + (connectionId to failure)
            state.copy(failures = failures)
        }
    }

    private fun readConnections(profileId: Int): List<ServerConnection> =
        runCatching {
            ServerStorage.read(connectionsKey(profileId))
                ?.let { json.decodeFromString(ListSerializer(ServerConnection.serializer()), it) }
        }.getOrNull().orEmpty()

    private fun readCredential(ref: String): String? =
        runCatching { ServerStorage.read(credentialKey(ref)) }.getOrNull()

    private fun writeCredential(ref: String, token: String) {
        ServerStorage.write(credentialKey(ref), token)
        synchronized(lock) { tokens[ref] = token }
    }

    private fun deleteCredential(ref: String) {
        synchronized(lock) { tokens.remove(ref) }
        runCatching { ServerStorage.write(credentialKey(ref), null) }
        runCatching { ServerStorage.write(earlierKey(ref), null) }
    }

    private fun mergeLibraries(previous: List<ServerLibrary>, current: List<ServerLibrary>): List<ServerLibrary> {
        val selection = previous.associate { it.id to it.selected }
        return current.map { library -> library.copy(selected = selection[library.id] ?: true) }
    }

    private const val MAX_ACCOUNT_TOKEN_LENGTH = 1024

    private fun connectionsKey(profileId: Int) = "profile.$profileId.connections"

    private fun takenKey(profileId: Int) = "profile.$profileId.taken"

    private fun readTaken(profileId: Int): Set<String> =
        runCatching { ServerStorage.read(takenKey(profileId)) }.getOrNull()?.lines()?.filter(String::isNotBlank)?.toSet().orEmpty()

    private fun syncKey(profileId: Int) = "profile.$profileId.sync"

    private fun credentialKey(ref: String) = "credential.$ref"

    private fun newId(prefix: String): String =
        prefix + (0 until 15).joinToString("") { Random.nextInt(16).toString(16) }
}
