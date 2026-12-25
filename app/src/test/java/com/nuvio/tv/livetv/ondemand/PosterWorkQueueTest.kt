package com.nuvio.tv.livetv.ondemand

import kotlinx.coroutines.*
import org.junit.Test
import org.junit.Assert.assertEquals

class PosterWorkQueueTest {
    @Test fun overlappingListsShareWorkersAndFinishEveryItem() = runBlocking {
        val queue = PosterWorkQueue(2)
        val seen = mutableListOf<Int>()
        var busy = 0
        var peak = 0
        coroutineScope {
            repeat(3) { list ->
                launch {
                    queue.process(List(500) { list * 500 + it }) {
                        peak = maxOf(peak, ++busy)
                        yield()
                        seen.add(it)
                        busy--
                    }
                }
            }
        }
        assertEquals(2, peak)
        assertEquals((0 until 1500).toList(), seen.sorted())
    }

    @Test fun cancelledRowReleasesSlots() = runBlocking {
        val queue = PosterWorkQueue(1)
        val entered = CompletableDeferred<Unit>()
        val first = launch {
            queue.process(listOf(1, 2)) {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(3000) {
            entered.await()
            first.cancelAndJoin()
            var finished = 0
            queue.process(listOf(3)) { finished = it }
            assertEquals(3, finished)
        }
        Unit
    }
}
