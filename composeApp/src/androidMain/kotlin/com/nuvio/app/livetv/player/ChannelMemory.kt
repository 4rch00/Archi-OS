package com.nuvio.app.livetv.player

import java.io.File

/**
 * Which copy of a channel ran well lately and which one didn't, so that a change to another copy
 * goes to one that works. Only for this device: what runs well here may not elsewhere.
 */
internal class ChannelMemory(private val file: File) {
    private class Mark(val good: Long, val bad: Long)

    private var marks: LinkedHashMap<String, Mark>? = null

    @Synchronized
    fun worked(key: String, now: Long = System.currentTimeMillis()) {
        val before = known()[key]
        // Once an hour is enough to know.
        if (before != null && before.good > before.bad && now - before.good < HOUR) return
        keep(key, Mark(now, before?.bad ?: 0L))
    }

    @Synchronized
    fun failed(key: String, now: Long = System.currentTimeMillis()) = keep(key, Mark(known()[key]?.good ?: 0L, now))

    /** 0: ran well lately, 1: nothing known, 2: failed a short while ago. */
    @Synchronized
    fun rank(key: String, now: Long = System.currentTimeMillis()): Int {
        val mark = known()[key] ?: return 1
        return when {
            mark.bad > mark.good -> if (now - mark.bad < 6 * HOUR) 2 else 1
            now - mark.good < 14 * 24 * HOUR -> 0
            else -> 1
        }
    }

    /** The best chances first; within them the order stays. [ownOrder]: the person sorted them, so only the broken ones step back. */
    fun <T> order(list: List<T>, ownOrder: Boolean = false, now: Long = System.currentTimeMillis(), key: (T) -> String): List<T> =
        list.map { it to rank(key(it), now) }.sortedBy { (_, rank) -> if (ownOrder && rank < 2) 0 else rank }.map { it.first }

    private fun keep(key: String, mark: Mark) {
        val all = known()
        all.remove(key)
        all[key] = mark
        while (all.size > MAX) all.remove(all.keys.first())
        runCatching {
            file.parentFile?.mkdirs()
            val fresh = File(file.path + ".new")
            fresh.writeText(all.entries.joinToString("\n") { (k, m) -> "${m.good}\t${m.bad}\t$k" })
            if (!fresh.renameTo(file)) {
                fresh.copyTo(file, overwrite = true)
                fresh.delete()
            }
        }
    }

    private fun known(): LinkedHashMap<String, Mark> = marks ?: LinkedHashMap<String, Mark>().also { all ->
        runCatching {
            if (file.isFile) file.forEachLine { line ->
                val parts = line.split('\t', limit = 3)
                if (parts.size == 3) all[parts[2]] = Mark(parts[0].toLongOrNull() ?: 0L, parts[1].toLongOrNull() ?: 0L)
            }
        }
        marks = all
    }

    companion object {
        private const val HOUR = 3_600_000L
        private const val MAX = 400

        /** A channel that ran this long without a drop works. */
        const val RUNS_WELL_MS = 30_000L
    }
}
