package com.nuvio.tv.livetv.model

/**
 * The original channel tag for [key]. This fork has no placement tags of its own (copies
 * share the base key), so this is the identity for normal keys, apart from the "#n"
 * suffix playlist reading adds to a repeated line in the same playlist. A
 * "\ncopy:<group>" suffix (upstream placement tags) still resolves to its original
 * tag if one ever arrives via sync.
 */
object ChannelPlacement {
    fun baseKeyOf(key: String): String {
        val at = key.indexOf('\n')
        if (at > 0 && key.startsWith("copy:", at + 1)) return key.substringBefore('\n')
        val hash = key.lastIndexOf('#')
        if (hash > 0 && key.substring(hash + 1).toIntOrNull() != null) return key.substring(0, hash)
        return key
    }
}
