package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel

/**
 * A channel's key is its playlist, guide id and name, so renaming a channel in the playlist
 * (the provider, or a playlist editor) gives it a new key and its favorites, hidden status,
 * groups you made and so on would stay with the old name. For each saved key with no channel
 * any more, this finds the channel it most likely became, in the same playlist: the same stream
 * link first, then the same guide id, then a guide name (tvg-name) equal to the old name. Only
 * a single clear match counts; anything unclear is left as it was. A channel that still has the
 * same name (only its guide id changed) is always the one, and a playlist that was removed and
 * added again gets its favorites back by name.
 */
internal object RenamedChannels {
    private val DUPLICATE = Regex("""#\d+$""")

    /**
     * [lost]: saved keys that match no channel now. [links]: old key → stream link, from the
     * channel list as it was before the playlists were read again. [onlyNew]: only channels that
     * weren't in that list can be the match (a channel that was already there wasn't renamed).
     * Returns old key → new key.
     */
    fun match(
        lost: Collection<String>,
        now: List<LiveChannel>,
        links: Map<String, String>,
        onlyNew: Boolean,
        previous: List<LiveChannel>? = null,
        /** Of [lost], those whose playlist is gone altogether: looked for in every playlist. */
        homeless: Set<String> = emptySet(),
        /** Keys in use that do have their channel: those channels are not given away again. */
        inUse: Set<String> = emptySet()
    ): Map<String, String> {
        if (lost.isEmpty()) return emptyMap()
        val sameName = bySameName(lost, now, homeless, inUse)
        return sameName + byIdentity(lost.filter { it !in sameName }, now, links, onlyNew, previous, sameName.values.toSet())
    }

    private fun nameOf(key: String) = key.substringAfter('|', "").substringAfter('|', "").replace(DUPLICATE, "").trim().lowercase()

    /** Same name, same playlist (or any, when that is gone). Several alike are handed out in their order. */
    private fun bySameName(
        lost: Collection<String>,
        now: List<LiveChannel>,
        homeless: Set<String>,
        inUse: Set<String>
    ): Map<String, String> {
        val wanted = lost.mapNotNullTo(HashSet()) { nameOf(it).takeIf(String::isNotEmpty) }
        if (wanted.isEmpty()) return emptyMap()
        val free = HashMap<String, MutableList<LiveChannel>>()
        for (c in now) {
            val name = c.name.trim().lowercase()
            if (name !in wanted || c.key in inUse) continue
            free.getOrPut(c.sourceId + "\n" + name) { ArrayList(1) } += c
            if (homeless.isNotEmpty()) free.getOrPut("\n" + name) { ArrayList(1) } += c
        }
        val taken = HashSet<String>()
        val out = LinkedHashMap<String, String>()
        for (old in lost) {
            val name = nameOf(old).takeIf(String::isNotEmpty) ?: continue
            val home = if (old in homeless) "" else old.substringBefore('|')
            val hit = free[home + "\n" + name]?.firstOrNull { it.key != old && it.key !in taken } ?: continue
            taken += hit.key
            out[old] = hit.key
        }
        return out
    }

    private fun byIdentity(
        lost: Collection<String>,
        now: List<LiveChannel>,
        links: Map<String, String>,
        onlyNew: Boolean,
        previous: List<LiveChannel>?,
        given: Set<String>
    ): Map<String, String> {
        if (lost.isEmpty()) return emptyMap()
        val sources = lost.mapTo(HashSet()) { it.substringBefore('|') }
        // Index only values a missing key could match. Keep at most two hits to detect ambiguity.
        val wantedLinks = HashSet<String>()
        val wantedIds = HashSet<String>()
        val wantedNames = HashSet<String>()
        for (old in lost) {
            links[old]?.let { wantedLinks.add(it) }
            val rest = old.substringAfter('|', "")
            wantedIds.add(rest.substringBefore('|').trim().lowercase())
            wantedNames.add(rest.substringAfter('|', "").replace(DUPLICATE, "").trim().lowercase())
        }
        val existing = if (onlyNew && !previous.isNullOrEmpty())
            previous.asSequence().filter { it.sourceId in sources }.mapTo(HashSet()) { it.key }
        else links.keys
        val byLink = HashMap<String, MutableList<LiveChannel>>()
        val byTvgId = HashMap<String, MutableList<LiveChannel>>()
        val byTvgName = HashMap<String, MutableList<LiveChannel>>()
        fun record(index: MutableMap<String, MutableList<LiveChannel>>, value: String?, wanted: Set<String>, c: LiveChannel) {
            if (value.isNullOrEmpty() || value !in wanted) return
            val hits = index.getOrPut(c.sourceId + "\n" + value) { ArrayList(1) }
            if (hits.size < 2) hits.add(c)
        }
        for (c in now) {
            if (c.sourceId !in sources || (onlyNew && c.key in existing)) continue
            if (wantedLinks.isNotEmpty()) record(byLink, c.url, wantedLinks, c)
            record(byTvgId, c.tvgId?.trim()?.lowercase(), wantedIds, c)
            record(byTvgName, c.tvgName?.trim()?.lowercase(), wantedNames, c)
        }
        val taken = HashSet(given)
        val out = LinkedHashMap<String, String>()
        for (old in lost) {
            val source = old.substringBefore('|')
            val rest = old.substringAfter('|', "")
            val tvgId = rest.substringBefore('|').trim().lowercase()
            val name = rest.substringAfter('|', "").replace(DUPLICATE, "").trim().lowercase()
            fun one(index: Map<String, List<LiveChannel>>, value: String?): LiveChannel? =
                if (value.isNullOrEmpty()) null
                else index[source + "\n" + value]?.singleOrNull()?.takeIf { it.key !in taken && it.key != old }
            val hit = one(byLink, links[old]) ?: one(byTvgId, tvgId) ?: one(byTvgName, name) ?: continue
            taken += hit.key
            out[old] = hit.key
        }
        return out
    }
}
