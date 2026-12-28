package com.nuvio.app.features.sports

/**
 * Decides when a running channel hangs too much. A short hiccup is let go: leaving costs a few seconds
 * itself. It is time when the picture stands for [LONG_MS] in one go, or stops [OFTEN] times within
 * [WINDOW_MS]. Told what the picture does about once a second.
 */
internal class StallWatch {
    private val starts = ArrayDeque<Long>()
    private var since: Long? = null

    /** True when it is time for another channel. */
    fun note(standing: Boolean, now: Long): Boolean {
        if (!standing) {
            since = null
            return false
        }
        val began = since ?: now.also {
            since = it
            starts += it
        }
        while (starts.isNotEmpty() && now - starts.first() > WINDOW_MS) starts.removeFirst()
        // Several channels in a row hung: then it is the connection at home, and hopping on only makes it worse.
        if (restless(now)) return now - began >= PATIENT_MS
        return now - began >= LONG_MS || starts.size >= OFTEN
    }

    companion object {
        const val LONG_MS = 5_000L
        const val WINDOW_MS = 90_000L
        const val OFTEN = 3
        const val PATIENT_MS = 20_000L
        private const val HOPS = 3
        private const val HOPS_WINDOW_MS = 180_000L

        private val hops = ArrayDeque<Long>()

        /** A channel was left because it hung. */
        fun left(now: Long): Unit = synchronized(hops) {
            hops += now
            while (hops.size > HOPS) hops.removeFirst()
        }

        /** Another channel was picked by hand: the count starts over. */
        fun calm(): Unit = synchronized(hops) { hops.clear() }

        private fun restless(now: Long): Boolean =
            synchronized(hops) { hops.size == HOPS && now - hops.first() in 0..HOPS_WINDOW_MS }
    }
}
