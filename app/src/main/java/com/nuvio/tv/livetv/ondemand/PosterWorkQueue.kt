package com.nuvio.tv.livetv.ondemand

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

/** Share the limit across Home, category and See All. Focused lookups bypass this queue. */
internal class PosterWorkQueue(private val workers: Int) {
    private val slots = Semaphore(workers)

    suspend fun <T> process(items: List<T>, work: suspend (T) -> Unit) = coroutineScope {
        val next = AtomicInteger()
        repeat(minOf(workers, items.size)) {
            launch {
                while (true) {
                    ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= items.size) break
                    slots.withPermit { work(items[index]) }
                }
            }
        }
    }
}
