package com.nuvio.tv.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceGuardTest {
    @Test
    fun aSlowSourceEndsByItselfAndLaterGetsLessTime() = runBlocking {
        repeat(3) {
            assertTrue(runCatching { SourceGuard.run("slow", usual = 60, wary = 20) { delay(5_000) } }.exceptionOrNull() is SourceTooSlowException)
        }
        assertEquals(20L, SourceGuard.limit("slow", 60, 20))
        assertEquals(60L, SourceGuard.limit("other", 60, 20))
        // One good answer and it is trusted again.
        assertEquals("ok", SourceGuard.run("slow", usual = 60, wary = 50) { "ok" })
        assertEquals(60L, SourceGuard.limit("slow", 60, 20))
    }

    @Test
    fun aHiccupIsTriedOnceMoreButARefusalIsNot() = runBlocking {
        var asked = 0
        assertEquals("ok", SourceGuard.run("hiccup") { if (++asked == 1) throw RuntimeException("reset") else "ok" })
        assertEquals(2, asked)
        asked = 0
        assertTrue(runCatching { SourceGuard.run("refusal") { asked++; error("HTTP 403") } }.isFailure)
        assertEquals(1, asked)
    }

    @Test
    fun aHangingSourceDoesNotKeepTheOthersWaiting() = runBlocking {
        val places = Semaphore(1)
        val hanging = async { places.withLease(50) { delay(60_000) } }
        delay(10)
        withTimeout(2_000) { List(3) { async { places.withLease(50) { it } } }.awaitAll() }
        hanging.cancel()
        // Every place is back, and none was given back twice.
        delay(100)
        assertEquals(1, places.availablePermits)
    }
}
