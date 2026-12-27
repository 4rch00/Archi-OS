package com.nuvio.app.features.iptv

/**
 * The text size at which a channel's whole name fits into [width] on two lines (three at the smallest
 * size), so a name is never cut off. Worked out from its length: a list measures hundreds of names.
 */
internal fun wholeNameSize(name: String, width: Float, base: Float, smallest: Float = 9.5f): Float {
    val longestWord = name.split(' ').maxOf { it.length }
    var size = base
    while (size > smallest) {
        val perLine = width / (size * 0.54f)
        if (longestWord <= perLine && name.length <= perLine * 1.8f) return size
        size -= 0.5f
    }
    return smallest
}

/** Some sources fill their guide with the channel's own name. That says nothing, so it counts as no programme. */
internal fun withoutEmptyListings(programs: Map<String, List<EpgProgram>>, channels: List<LiveChannel>): Map<String, List<EpgProgram>> {
    val silent = channels.filter { c -> programs[c.key]?.let { list -> list.isNotEmpty() && list.all { it.isOnlyName(c) } } == true }
    return if (silent.isEmpty()) programs else programs - silent.mapTo(HashSet()) { it.key }
}

private fun EpgProgram.isOnlyName(channel: LiveChannel): Boolean {
    val text = title.trim()
    return text.isEmpty() || text.equals(channel.name.trim(), ignoreCase = true) || text.equals(channel.tvgName?.trim(), ignoreCase = true)
}
