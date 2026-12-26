package com.nuvio.app.features.sports

/**
 * Decides when a running channel hangs too much: the picture stands for [LONG_MS] in one go, or it
 * stops [OFTEN] times within a minute. Told what the picture does about once a second.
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
        return now - began >= LONG_MS || starts.size >= OFTEN
    }

    companion object {
        const val LONG_MS = 10_000L
        const val WINDOW_MS = 60_000L
        const val OFTEN = 3
    }
}
