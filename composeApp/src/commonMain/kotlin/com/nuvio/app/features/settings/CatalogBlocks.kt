package com.nuvio.app.features.settings

/**
 * A long list of catalogs, seen add-on by add-on. Everything that stands together and belongs to the same
 * add-on is one block; a single catalog pulled out of its block is a block of its own. The order saved is
 * still the plain list of keys, so nothing else has to know about blocks.
 */
internal object CatalogBlocks {
    data class Block(val owner: String, val keys: List<String>) { val id: String get() = keys.first() }

    /** [owner] is null for rows that stand alone: collections, rows of your own. */
    fun of(keys: List<String>, owner: (String) -> String?): List<Block> {
        val out = ArrayList<Block>()
        for (key in keys) {
            val who = owner(key)
            val last = out.lastOrNull()
            if (who != null && last?.owner == who) out[out.lastIndex] = last.copy(keys = last.keys + key) else out += Block(who ?: key, listOf(key))
        }
        return out
    }

    /** The block holding [key] changes places with its neighbour; the first [fixed] keys stay where they are. */
    fun moveBlock(keys: List<String>, key: String, by: Int, fixed: Int, owner: (String) -> String?): List<String>? {
        val head = keys.take(fixed)
        val blocks = of(keys.drop(fixed), owner).toMutableList()
        val at = blocks.indexOfFirst { key in it.keys }
        val to = at + by
        if (at < 0 || to !in blocks.indices) return null
        blocks.add(to, blocks.removeAt(at))
        return head + blocks.flatMap { it.keys }
    }

    /** One catalog: a step inside its block, or out of it and past the whole next one. */
    fun moveOne(keys: List<String>, key: String, by: Int, fixed: Int, owner: (String) -> String?): List<String>? {
        val free = keys.drop(fixed)
        val at = free.indexOf(key)
        val next = at + by
        if (at < 0 || next !in free.indices) return null
        val list = free.toMutableList().apply { removeAt(at) }
        val mine = owner(key)
        if (mine != null && owner(free[next]) == mine) return keys.take(fixed) + list.apply { add(next, key) }
        val neighbour = of(free, owner).first { free[next] in it.keys }
        val to = if (by < 0) list.indexOf(neighbour.keys.first()) else list.indexOf(neighbour.keys.last()) + 1
        return keys.take(fixed) + list.apply { add(to, key) }
    }
}
