package com.nuvio.tv.data.mediaserver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every device has its own sign-in: none comes from the account and none goes there. */
class ServerEarlierSignInTest {
    private class KnowingProvider(val known: Set<String>, base: ServerProvider = FakeServerProvider(id = "jellyfin")) : ServerProvider by base {
        override suspend fun knows(session: ServerSession): Boolean = session.token in known
    }

    private val storage = MemoryServerPersistence()
    private fun repository(vararg known: String) = ServerRepository(storage, listOf(KnowingProvider(known.toSet())), CoroutineScope(Dispatchers.Unconfined))

    private val connection = ServerConnection(
        id = "c1", providerId = "jellyfin", name = "Box", address = "https://box.example",
        remoteServerId = "server-1", remoteUserId = "user-1", userName = "viewer", credentialRef = "k1"
    )

    private suspend fun ServerRepository.ask(works: String) = call("c1") { _, session ->
        if (session.token == works) session.token else throw ServerException(ServerFailure.AUTH_REQUIRED)
    }

    @Test
    fun theAccountNeverGetsTheSignInAndNeverReplacesIt() = runTest {
        val repository = repository().apply { store(connection, "mine") }
        val snapshot = repository.syncSnapshot(1)!!
        assertEquals("", snapshot.servers.single().token)
        val theirs = snapshot.servers.map { it.copy(token = "theirs") }
        assertTrue(repository.applySync(snapshot, theirs, theirs.map { it.key }.toSet()))
        assertEquals("mine", repository.ask(works = "mine"))
        assertEquals("mine", repository().session("c1")?.token)
    }

    @Test
    fun aServerFromTheAccountAsksForASignInOnThisDevice() = runTest {
        val repository = repository()
        val snapshot = repository.syncSnapshot(1)!!
        val theirs = listOf(connection.toSynced("theirs"))
        assertTrue(repository.applySync(snapshot, theirs, theirs.map { it.key }.toSet()))
        assertEquals(null, repository.session("c1"))
        val error = runCatching { repository.ask(works = "theirs") }.exceptionOrNull() as ServerException
        assertEquals(ServerFailure.AUTH_REQUIRED, error.failure)
        assertEquals(ServerFailure.AUTH_REQUIRED, repository.uiState.value.failures["c1"])
    }

    @Test
    fun oneSignInCountsForEveryProfileOfTheDevice() = runTest {
        val repository = repository().apply { store(connection, "mine") }
        val main = repository.syncSnapshot(1)!!.servers
        repository.selectProfile(2)
        assertTrue(repository.takeFromMain(2, main))
        val taken = repository.uiState.value.connections.single()
        assertEquals("mine", repository.session(taken.id)?.token)
        repository.store(taken, "newer")
        repository.selectProfile(1)
        assertEquals("newer", repository.session("c1")?.token)
    }

    @Test
    fun aClosedLibraryDoesNotCostTheSignIn() = runTest {
        val repository = repository("good").apply { store(connection, "good") }
        val error = runCatching { repository.ask(works = "none") }.exceptionOrNull() as ServerException
        assertEquals(ServerFailure.FORBIDDEN, error.failure)
        assertEquals("good", repository.session("c1")?.token)
        assertEquals(null, repository.uiState.value.failures["c1"])
    }
}
