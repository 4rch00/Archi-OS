package com.nuvio.tv.livetv.player

/** How long to wait before a channel that dropped is opened again. */
internal object LiveRetry {
    /** After this many tries it is no short trouble any more; from then on it only looks now and then. */
    const val QUICK_TRIES = 8
    const val SLOW_MS = 60_000L
    /** Half an hour of looking now and then. */
    const val MAX_TRIES = QUICK_TRIES + 30

    /**
     * 1, 2, 4, 8, 15, 15 ... seconds, then once a minute. [spread] (0 to 1) moves it by up to a fifth, so
     * that not every device in the house knocks at the same moment when a provider comes back.
     */
    fun delayMs(attempt: Int, spread: Double = kotlin.random.Random.nextDouble()): Long {
        val base = if (attempt > QUICK_TRIES) SLOW_MS else minOf(15_000L, 1_000L shl (attempt - 1).coerceIn(0, 4))
        return (base * (0.8 + 0.4 * spread.coerceIn(0.0, 1.0))).toLong()
    }
}
