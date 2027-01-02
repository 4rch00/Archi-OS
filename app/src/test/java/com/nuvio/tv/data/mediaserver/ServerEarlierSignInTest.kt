package com.nuvio.tv.data.mediaserver

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun aDeadSignInOfTheAccountDoesNotCostTheOneThatWorksEvenAfterARestart() = runTest {
        repository().apply {
            store(connection, "good")
            val dead = syncSnapshot(1)!!.servers.map { it.copy(token = "dead") }
            assertTrue(adoptSignIns(1, dead))
            assertEquals("dead", session("c1")?.token)
        }
        val restarted = repository()
        assertEquals("good", restarted.ask(works = "good"))
        assertEquals("good", restarted.session("c1")?.token)
        assertTrue(restarted.syncSnapshot(1)!!.pendingPush)
    }

    @Test
    fun aDeviceThatIsSignedInKeepsItsOwnUntilTheServerRefusesIt() = runTest {
        val repository = repository().apply { store(connection, "mine") }
        val snapshot = repository.syncSnapshot(1)!!
        val theirs = snapshot.servers.map { it.copy(token = "theirs") }
        assertTrue(repository.applySync(snapshot, theirs, theirs.map { it.key }.toSet()))
        assertEquals("mine", repository.ask(works = "mine"))
        assertEquals("theirs", repository.ask(works = "theirs"))
        assertEquals("theirs", repository.session("c1")?.token)
    }

    @Test
    fun aClosedLibraryDoesNotCostTheSignIn() = runTest {
        val repository = repository("good").apply { store(connection, "good") }
        val error = runCatching { repository.ask(works = "none") }.exceptionOrNull() as ServerException
        assertEquals(ServerFailure.FORBIDDEN, error.failure)
        assertEquals("good", repository.session("c1")?.token)
        assertEquals(null, repository.uiState.value.failures["c1"])
    }

    @Test
    fun onePressHandsTheSignInToTheAccount() = runTest {
        val repository = repository("good").apply { store(connection, "good") }
        var given = 0
        repository.giveToAccount = { given = it; true }
        assertTrue(repository.shareSignIn("c1"))
        assertEquals(1, given)
        assertEquals(listOf("good"), repository.signInsForAll(decides = false).values.toList())
        // An old one in the account does not take its place before it is sent.
        val old = repository.syncSnapshot(1)!!.servers.map { it.copy(token = "old") }
        assertEquals(false, repository.adoptSignIns(1, old))
        assertEquals("good", repository.session("c1")?.token)
    }
}
