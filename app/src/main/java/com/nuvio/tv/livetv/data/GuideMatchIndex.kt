package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel

/**
 * Finds playlist channels by a guide id or a cleaned-up name.
 *
 * Kept as plain number arrays: a 64-bit fingerprint of each text and the channel's place in
 * [channels]. A map from every text to its own list of channels took over 100 MB with 200,000
 * channels, which left no room to read the guide itself; this takes about a tenth of that.
 *
 * [add] everything, then [seal], then look up.
 */
internal class GuideMatchIndex(private val channels: List<LiveChannel>, expected: Int = channels.size) {
    private var prints = LongArray(expected.coerceAtLeast(16))
    private var places = IntArray(prints.size)
    private var size = 0
    private var sealed = false

    /** The channel at [place] in the list goes by [text]. */
    fun add(text: String, place: Int) {
        check(!sealed) { "The index is already in use" }
        if (size == prints.size) {
            val room = size + (size shr 1)
            prints = prints.copyOf(room)
            places = places.copyOf(room)
        }
        prints[size] = fingerprint(text)
        places[size++] = place
    }

    fun seal() {
        if (sealed) return
        sealed = true
        sort()
    }

    operator fun contains(text: String): Boolean = first(fingerprint(text)) < size

    /** The channels going by [text], in playlist order; null when there are none. */
    operator fun get(text: String): Hits? {
        val print = fingerprint(text)
        val from = first(print)
        var until = from
        while (until < size && prints[until] == print) until++
        return if (until == from) null else Hits(channels, places, from, until)
    }

    /** Where [print] starts, or [size] when it isn't there. */
    private fun first(print: Long): Int {
        check(sealed) { "The index isn't ready" }
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (prints[mid] < print) low = mid + 1 else high = mid
        }
        return if (low < size && prints[low] == print) low else size
    }

    /** By fingerprint, then playlist order. A heap sort: it needs no memory of its own. */
    private fun sort() {
        for (root in size / 2 - 1 downTo 0) sift(root, size)
        for (end in size - 1 downTo 1) {
            swap(0, end)
            sift(0, end)
        }
    }

    private fun sift(from: Int, end: Int) {
        var root = from
        while (true) {
            var child = root * 2 + 1
            if (child >= end) return
            if (child + 1 < end && before(child, child + 1)) child++
            if (!before(root, child)) return
            swap(root, child)
            root = child
        }
    }

    private fun before(a: Int, b: Int): Boolean =
        if (prints[a] != prints[b]) prints[a] < prints[b] else places[a] < places[b]

    private fun swap(a: Int, b: Int) {
        val print = prints[a]; prints[a] = prints[b]; prints[b] = print
        val place = places[a]; places[a] = places[b]; places[b] = place
    }

    /**
     * Some of the playlist's channels. Shares the index's own numbers where it can: with a name
     * used by thousands of channels, a copy for every guide channel would fill the memory again.
     */
    class Hits internal constructor(
        private val channels: List<LiveChannel>,
        private val places: IntArray,
        private val from: Int,
        private val until: Int
    ) {
        val size: Int get() = until - from

        inline fun forEach(action: (LiveChannel) -> Unit) = forEachPlace { action(channelAt(it)) }

        inline fun forEachPlace(action: (Int) -> Unit) {
            for (i in 0 until size) action(placeAt(i))
        }

        @PublishedApi internal fun placeAt(index: Int): Int = places[from + index]
        @PublishedApi internal fun channelAt(place: Int): LiveChannel = channels[place]

        /** The channels [keep] accepts (null: none). Itself when it accepts them all. */
        inline fun filter(keep: (LiveChannel) -> Boolean): Hits? {
            var out: IntArray? = null
            var kept = 0
            for (i in 0 until size) {
                val place = placeAt(i)
                if (keep(channelAt(place))) {
                    out?.set(kept, place)
                    kept++
                } else if (out == null) {
                    out = IntArray(size)
                    for (j in 0 until i) out[j] = placeAt(j)
                }
            }
            return when {
                out == null -> this
                kept == 0 -> null
                else -> of(out, kept)
            }
        }

        @PublishedApi internal fun of(own: IntArray, count: Int): Hits = Hits(channels, own.copyOf(count), 0, count)

        /** These and [other]'s, each channel once. Neither is changed. */
        fun plus(other: Hits): Hits {
            if (places === other.places && from == other.from && until == other.until) return this
            val both = IntArray(size + other.size)
            places.copyInto(both, 0, from, until)
            other.places.copyInto(both, size, other.from, other.until)
            both.sort()
            var kept = 0
            for (i in both.indices) if (i == 0 || both[i] != both[i - 1]) both[kept++] = both[i]
            return if (kept == size) this else Hits(channels, both.copyOf(kept), 0, kept)
        }
    }

    companion object {
        /** 64 bits, so two of a playlist's texts practically never share one. */
        internal fun fingerprint(text: String): Long {
            var h = -3750763034362895579L
            for (c in text) h = (h xor c.code.toLong()) * 1099511628211L
            h = (h xor (h ushr 33)) * -49064778989728563L
            h = (h xor (h ushr 33)) * -4265267296055464877L
            return h xor (h ushr 33)
        }
    }
}
