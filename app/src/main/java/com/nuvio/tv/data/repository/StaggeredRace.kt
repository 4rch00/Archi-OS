package com.nuvio.tv.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks one after the other, but nobody waits long for somebody who hangs: after [gapMs] the next one is asked
 * as well, and whoever answers first comes out first. Ends together with [owner].
 */
internal class StaggeredRace<K, V>(owner: Job, keys: Collection<K>, private val gapMs: Long, private val lastMs: Long, private val load: suspend (K) -> V) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val left = ArrayDeque(keys)
    private val open = ArrayList<Pair<K, Deferred<Result<V>>>>()

    init {
        owner.invokeOnCompletion { scope.cancel() }
    }

    /** The next answer or failure; null when there is nobody left. */
    suspend fun next(): Pair<K, Result<V>>? {
        while (true) {
            left.removeFirstOrNull()?.let { key -> open += key to scope.async { runCatching { load(key) } } }
            if (open.isEmpty()) return null
            val done = withTimeoutOrNull(if (left.isEmpty()) lastMs else gapMs) {
                select { open.forEach { one -> one.second.onAwait { one to it } } }
            }
            if (done != null) {
                open.remove(done.first)
                return done.first.first to done.second
            }
            if (left.isEmpty()) {
                val (key, work) = open.removeAt(0)
                work.cancel()
                return key to Result.failure(java.io.IOException("no answer"))
            }
        }
    }
}
