package com.nuvio.app.music

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks the modules at the same time but keeps the listener's order: the first module in the list that has a
 * usable answer wins. A usable answer from a module lower in the list is only held for [graceMs] while the ones
 * above it still have a chance to answer; if none of them does in that time, the held answer plays. Nothing waits
 * longer than [deadlineMs] in all. The caller owns the jobs and cancels the ones left over.
 *
 * [answers] is in the listener's order. [validate] turns an answer into something usable, or null to pass over it.
 * [now] is a clock in milliseconds that tests can drive.
 */
internal suspend fun <T, R : Any> firstUsableInOrder(
    answers: List<Pair<String, Deferred<T>>>,
    deadlineMs: Long,
    graceMs: Long,
    now: () -> Long,
    validate: (String, T) -> R?,
): R? {
    val pending = answers.toMutableList()
    var best: R? = null
    val started = now()
    var until = deadlineMs
    while (pending.isNotEmpty()) {
        val left = until - (now() - started)
        if (left <= 0L) break
        val picked: Pair<Int, T> = withTimeoutOrNull(left) {
            select<Pair<Int, T>> {
                pending.forEachIndexed { index, entry ->
                    entry.second.onAwait { value -> index to value }
                }
            }
        } ?: break
        val (index, result) = picked
        val id = pending.removeAt(index).first
        val usable = validate(id, result) ?: continue
        best = usable
        until = minOf(until, (now() - started) + graceMs)
        // the ones below the winner no longer matter; the ones above it get the grace period to beat it
        pending.subList(index, pending.size).clear()
    }
    return best
}
