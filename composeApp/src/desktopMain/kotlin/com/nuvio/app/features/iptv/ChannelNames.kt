package com.nuvio.app.features.iptv

/**
 * The text size at which a channel's whole name fits into [width] on two lines (three at the smallest
 * size), so a name is never cut off. Worked out from its length: a list measures hundreds of names.
 */
internal fun wholeNameSize(name: String, width: Float, base: Float, smallest: Float = 9.5f): Float {
    val longestWord = name.split(' ').maxOf { it.length }
    var size = base
    while (size > smallest) {
        val perLine = width / (size * 0.58f)
        if (longestWord <= perLine && name.length <= perLine * 1.75f) return size
        size -= 0.5f
    }
    return smallest
}
