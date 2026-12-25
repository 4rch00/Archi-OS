package com.nuvio.tv.livetv.sports

/** Index half-open windows by the same half hour as the fixture matcher.
 * Values are original ordinals so ties and the order of results are unchanged.
 * Unusual timestamps fall back to exhaustive checking rather than growing the index.
 */
internal class SportsTimeWindows(size: Int, from: (Int) -> Long, to: (Int) -> Long) {
    private val all = IntArray(size) { it }
    private val buckets: Map<Long, IntArray>? = build(size, from, to)

    private fun build(size: Int, from: (Int) -> Long, to: (Int) -> Long): Map<Long, IntArray>? {
        if (size < 4) return null
        val grouped = HashMap<Long, MutableList<Int>>()
        var entries = 0
        for (i in 0 until size) {
            val end = to(i)
            val start = from(i)
            if (end <= start) continue
            val first = start / HALF_HOUR
            val last = (end - 1) / HALF_HOUR
            if (last - first > 48) return null
            for (bucket in first..last) {
                if (++entries > 16384) return null
                grouped.getOrPut(bucket) { ArrayList() }.add(i)
            }
        }
        return grouped.mapValues { it.value.toIntArray() }
    }

    fun candidates(start: Long): IntArray {
        val index = buckets ?: return all
        return index[start / HALF_HOUR] ?: EMPTY
    }

    private companion object {
        const val HALF_HOUR = 1_800_000L
        val EMPTY = IntArray(0)
    }
}
