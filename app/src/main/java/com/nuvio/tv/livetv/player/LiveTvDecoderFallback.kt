package com.nuvio.tv.livetv.player

/** Keep format failures sticky, with at most one recovery attempt after a natural background stop. */
internal class LiveTvDecoderFallback {
    private var channel: String? = null
    private val failures = LinkedHashMap<String?, Boolean>()
    private var retryUsed = false
    private var hardwareKey: String? = null
    private var quickFailures = 0
    private val restarts = ArrayDeque<Long>()

    @Synchronized fun reset() {
        hardwareKey = null
        quickFailures = 0
        restarts.clear()
        channel = null
        failures.clear()
        retryUsed = false
    }

    @Synchronized fun usesSoftware(key: String?, mime: String?): Boolean =
        channel == key && failures.isNotEmpty() &&
            (failures.containsKey(null) || mime == null || failures.containsKey(mimeKey(mime)))

    @Synchronized fun fallBack(key: String, mime: String?, transientFailure: Boolean): Boolean {
        if (channel != key) reset()
        channel = key
        val format = mimeKey(mime)
        if (failures.containsKey(null) || (format != null && failures.containsKey(format))) {
            if (!transientFailure) {
                if (format == null) failures.clear()
                failures[if (failures.containsKey(null)) null else format] = false
            }
            return false
        }
        if (format == null) {
            val canRecover = transientFailure && !retryUsed && failures.values.all { it }
            failures.clear()
            failures[null] = canRecover
            return true
        }
        if (failures.size >= 16) {
            // An unusual source that keeps changing formats must not create unbounded retry state.
            failures.clear()
            failures[null] = false
        } else {
            failures[format] = transientFailure && !retryUsed
        }
        return true
    }

    /** Called only once playback was already stopped in the background, never during working video. */
    @Synchronized fun retryAfterBackgroundStop(key: String?, stoppedMime: String?): Boolean {
        if (key == null || key != channel || retryUsed) return false
        val format = if (failures.containsKey(null)) null else (mimeKey(stoppedMime) ?: return false)
        if (failures[format] != true) return false
        failures.remove(format)
        retryUsed = true
        return true
    }

    /**
     * The hardware decoder stopped in the middle of a channel after showing it for [playedMs]:
     * true to start it again instead of going to software, which small boxes can't keep up with.
     * Not when it keeps failing right away, or again and again in a short time.
     */
    @Synchronized fun restartHardware(key: String, mime: String?, playedMs: Long, nowMs: Long): Boolean {
        if (usesSoftware(key, mime)) return false
        if (hardwareKey != key) {
            hardwareKey = key
            quickFailures = 0
            restarts.clear()
        }
        quickFailures = if (playedMs >= PLAYED_WELL_MS) 0 else quickFailures + 1
        while (restarts.isNotEmpty() && nowMs - restarts.first() > RESTART_WINDOW_MS) restarts.removeFirst()
        if (quickFailures >= MAX_QUICK_FAILURES || restarts.size >= MAX_RESTARTS) return false
        restarts.addLast(nowMs)
        return true
    }

    private fun mimeKey(mime: String?): String? = mime?.takeIf { it.length <= 128 }

    private companion object {
        /** Shown this long before it failed: the decoder can play this channel. */
        const val PLAYED_WELL_MS = 10_000L
        const val MAX_QUICK_FAILURES = 3
        const val MAX_RESTARTS = 5
        const val RESTART_WINDOW_MS = 3 * 60_000L
    }
}
