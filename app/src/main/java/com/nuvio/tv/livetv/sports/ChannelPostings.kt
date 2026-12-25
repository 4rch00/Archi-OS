package com.nuvio.tv.livetv.sports

import java.util.BitSet

/** Channel positions arrive in order. Store a single hit inline and repeated hits as primitive ints. */
internal class ChannelPostings {
    private var last = -1
    private var earlier: IntArray? = null
    private var count = 0

    fun add(position: Int) {
        if (position == last) return
        if (last >= 0) {
            val old = earlier
            val buffer = when {
                old == null -> IntArray(2)
                count == old.size -> old.copyOf(count * 2)
                else -> old
            }
            buffer[count++] = last
            earlier = buffer
        }
        last = position
    }

    fun mark(hits: BitSet) {
        earlier?.let { for (i in 0 until count) hits.set(it[i]) }
        if (last >= 0) hits.set(last)
    }
}

internal fun indexChannelWords(index: MutableMap<String, ChannelPostings>, name: String, position: Int) {
    var start = 0
    while (start < name.length) {
        val end = name.indexOf(' ', start).let { if (it < 0) name.length else it }
        if (end > start) index.getOrPut(name.substring(start, end)) { ChannelPostings() }.add(position)
        start = end + 1
    }
}
