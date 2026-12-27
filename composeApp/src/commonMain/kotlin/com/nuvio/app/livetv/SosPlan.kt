package com.nuvio.app.livetv

import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.LiveChannel

/**
 * The SOS plan, for when a channel hangs: the same station from another source, then the channels
 * with the same programme on. Only what plays changes; favorites and every order stay as they are.
 */
internal object SosPlan {
    private val tag = Regex("""^\s*(?:\[[^\]]*]|\([^)]*\)|\|?[a-z]{2,4}\s*[|:])\s*|^\s*[a-z]{2,3}\s+-\s+""")
    private val notes = Regex("""\[[^\]]*]|\([^)]*\)""")
    private val quality = Regex("""\b(uhd|fhd|hd|sd|4k|8k|hevc|h\.?26[45]|\d{3,4}p|\d{2}\s?fps|raw|vip|backup|bkp|alt)\b""")
    private val rest = Regex("[^\\p{L}\\p{N}+]")

    /** "DE| SKY SPORT NEWS FHD" and "Sky Sport News (Backup)" are the same station. */
    fun station(name: String): String =
        name.lowercase().replace(tag, "").replace(notes, " ").replace(quality, " ").replace(rest, "")

    fun of(channel: LiveChannel, all: List<LiveChannel>, programs: Map<String, List<EpgProgram>>, now: Long): List<LiveChannel> {
        val name = station(channel.name)
        fun title(key: String) = programs[key]?.firstOrNull { now in it.startMs until it.stopMs }?.title?.trim()?.lowercase()
        val on = title(channel.key)?.takeIf { it.length >= 6 && !it.startsWith("aktuell keine") && !it.startsWith("no ") && !it.startsWith("keine ") }
        val others = all.filter { it.key != channel.key && (it.url.isBlank() || it.url != channel.url) }
        // Another provider first: when one is down, its other copies usually are too.
        val same = if (name.length < 2) emptyList() else others.filter { station(it.name) == name }.sortedBy { it.sourceId == channel.sourceId }
        val known = same.mapTo(HashSet()) { it.key }
        val alike = if (on == null) emptyList() else others.filter { it.key !in known && title(it.key) == on }
        return (same + alike).distinctBy { it.key }.take(30)
    }
}
