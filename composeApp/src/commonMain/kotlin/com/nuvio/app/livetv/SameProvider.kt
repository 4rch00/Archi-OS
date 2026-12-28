package com.nuvio.app.livetv

import com.nuvio.app.livetv.model.LiveChannel

/**
 * Several logins of the same provider bring the same channels. They count as one list: the first login
 * shows them, the others stand ready behind it for when it is blocked or drops out. Only channels that
 * really are the same are left out; what only the other login has stays in the list.
 */
internal class SameProvider private constructor(private val twins: Map<String, IntArray>, private val leaders: Map<String, String>) {
    /** The same channel is already there from the first login. */
    fun hides(channel: LiveChannel): Boolean = twins[channel.sourceId]?.let { it.binarySearch(mark(channel)) >= 0 } == true

    /** Both lists come from the same provider. */
    fun together(a: String, b: String): Boolean = a != b && (leaders[a] ?: a) == (leaders[b] ?: b)

    companion object {
        private val NONE = SameProvider(emptyMap(), emptyMap())
        /** So much of the smaller list has to be in the other one too. */
        private const val ALIKE = 0.85
        private const val ENOUGH = 20

        private class Marks {
            var all = IntArray(256)
            var size = 0
            fun add(mark: Int) {
                if (size == all.size) all = all.copyOf(size * 2)
                all[size++] = mark
            }
        }

        private class Known(val size: Int, val first: LiveChannel, val last: LiveChannel, val found: SameProvider)
        @kotlin.concurrent.Volatile private var known: Known? = null

        /** [channels] in the order of the lists; the first one of a provider leads. */
        fun of(channels: List<LiveChannel>): SameProvider {
            if (channels.isEmpty()) return NONE
            known?.let { if (it.size == channels.size && it.first === channels.first() && it.last === channels.last()) return it.found }
            return work(channels).also { known = Known(channels.size, channels.first(), channels.last(), it) }
        }

        private fun work(channels: List<LiveChannel>): SameProvider {
            val first = channels[0].sourceId
            if (channels.none { it.sourceId != first }) return NONE
            val lists = LinkedHashMap<String, Marks>()
            for (channel in channels) lists.getOrPut(channel.sourceId) { Marks() }.add(mark(channel))
            val sorted = lists.mapValues { (_, marks) -> marks.all.copyOf(marks.size).apply { sort() } }
            val leading = ArrayList<String>()
            val twins = HashMap<String, IntArray>()
            val leaders = HashMap<String, String>()
            for ((id, marks) in sorted) {
                val leader = leading.firstOrNull { alike(sorted.getValue(it), marks) }
                if (leader == null) leading += id else {
                    twins[id] = sorted.getValue(leader)
                    leaders[id] = leader
                }
            }
            return if (twins.isEmpty()) NONE else SameProvider(twins, leaders)
        }

        private fun alike(a: IntArray, b: IntArray): Boolean {
            val smaller = minOf(a.size, b.size)
            if (smaller < ENOUGH) return false
            var i = 0
            var j = 0
            var same = 0
            while (i < a.size && j < b.size) when {
                a[i] == b[j] -> { same++; i++; j++ }
                a[i] < b[j] -> i++
                else -> j++
            }
            return same >= smaller * ALIKE
        }

        /** What the provider itself calls the channel; the key begins with the list it is in. */
        private fun mark(channel: LiveChannel): Int {
            val key = channel.key
            var hash = 7
            if (key.length > channel.sourceId.length + 1 && key.startsWith(channel.sourceId)) {
                for (i in channel.sourceId.length until key.length) hash = hash * 31 + key[i].code
            } else {
                val name = channel.name
                for (i in name.indices) hash = hash * 31 + name[i].code
                val group = channel.group
                for (i in group.indices) hash = hash * 31 + group[i].code
            }
            return hash
        }
    }
}

/**
 * One row per channel, also with several logins of the same provider. [hidden]: lists this profile does not
 * show; they cannot stand for others. [keep]: favorites and what was watched lately always stay.
 */
internal fun List<LiveChannel>.onePerProvider(on: Boolean, hidden: Set<String>, keep: Collection<String>): List<LiveChannel> {
    if (!on) return this
    val open = if (hidden.isEmpty()) this else filter { it.sourceId !in hidden }
    val same = SameProvider.of(open)
    if (open.none(same::hides)) return open
    val kept = keep.toHashSet()
    return open.filter { !same.hides(it) || it.key in kept }
}
