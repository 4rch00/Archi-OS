package com.nuvio.tv.livetv.data

/**
 * Spreads a long background job out: after [workMs] of it, the thread rests for [restMs]. The job still finishes, only
 * later, and nothing it has done so far is thrown away. Call [step] often; one pacer can serve several threads.
 */
internal class WorkPacer(
    private val workMs: Long = 20L,
    private val restMs: Long = 80L,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val rest: (Long) -> Unit = { Thread.sleep(it) }
) {
    private val workingSince = ThreadLocal<Long>()

    fun step(paced: Boolean) {
        if (!paced) {
            workingSince.remove()
            return
        }
        val now = nowMs()
        val since = workingSince.get()
        if (since == null) {
            workingSince.set(now)
        } else if (now - since >= workMs) {
            try {
                rest(restMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            workingSince.set(nowMs())
        }
    }
}
