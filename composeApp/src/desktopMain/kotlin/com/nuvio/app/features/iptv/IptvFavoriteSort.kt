package com.nuvio.app.features.iptv

/**
 * Puts favorites in order by itself: every channel once, in its best picture, the big ones first. The other copies
 * follow at the end, in rounds, so that the same channel never stands next to itself.
 */
internal object IptvFavoriteSort {
    private val prefix = Regex("""^\s*(?:[|\[(]\s*[A-Z]{2,3}\s*[|\])]|(?:DE|GER|GERMANY|AT|AUT|CH|UK|US|EN|TR|FR|IT|ES)\s*[:|\-•])\s*[:|\-]?\s*""")
    private val quality = Regex("""\b(?:4K|8K|UHD|FHD|QHD|HD|SD|HEVC|H\.?26[45]|RAW|HDR|HQ|LQ|VIP|BACKUP|\d{2}\s?FPS|(?:2160|1440|1080|720|576|480)[PI]?)\b|[ᴴᴰᵁᶠᴿᴬᵂˢᴷ⁴⁸ᶜᵛ]+""")
    private val other = Regex("""[^\p{L}\p{N}+]""")
    private val known = listOf(
        "DASERSTE|ARD|ARDDASERSTE", "ZDF", "RTL", "SAT1", "PROSIEBEN|PRO7", "VOX", "KABELEINS|KABEL1", "RTLZWEI|RTL2", "ORF1|ORFEINS", "ORF2", "ORF3|ORFIII",
        "SERVUSTV", "ATV", "PULS4", "3SAT", "ARTE", "ZDFNEO", "ZDFINFO", "SUPERRTL|SUPERRTLTOGGO", "SIXX", "NITRO|RTLNITRO", "TELE5", "DMAX", "COMEDYCENTRAL",
        "ORFSPORT+|ORFSPORTPLUS", "SKYSPORTNEWS", "SKYSPORTTOPEVENT", "SKYSPORTBUNDESLIGA", "SKYSPORTBUNDESLIGA1", "DAZN1", "DAZN2", "SPORT1", "EUROSPORT1", "EUROSPORT2",
        "SKYCINEMAPREMIERE|SKYCINEMAPREMIEREN", "SKYONE|SKY1", "SKYATLANTIC", "WARNERTVFILM", "WARNERTVSERIE", "WARNERTVCOMEDY", "WELT", "NTV", "TAGESSCHAU24", "KIKA",
    ).flatMapIndexed { place, names -> names.split('|').map { it to place } }.toMap()

    /** The channel behind the name, without country and picture quality. */
    fun channel(name: String): String {
        val upper = name.uppercase().replace("SAT.1", "SAT1")
        return other.replace(quality.replace(prefix.replace(upper, ""), " "), "").ifEmpty { upper }
    }

    fun picture(name: String): Int = name.uppercase().let { n ->
        when {
            Regex("""\b(4K|UHD|2160P?)\b|ᵁᴴᴰ|⁴ᴷ""").containsMatchIn(n) -> 4
            Regex("""\b(FHD|1080[PI]?)\b|ᶠᴴᴰ""").containsMatchIn(n) -> 3
            Regex("""\b(HD|720P?)\b|ᴴᴰ""").containsMatchIn(n) -> 2
            Regex("""\b(SD|LQ|576[PI]?|480P?)\b|ˢᴰ""").containsMatchIn(n) -> 0
            else -> 1
        }
    }

    fun <T> sorted(items: List<T>, name: (T) -> String): List<T> {
        val same = LinkedHashMap<String, MutableList<T>>()
        items.forEach { same.getOrPut(channel(name(it))) { mutableListOf() } += it }
        val lines = same.entries.sortedBy { known[it.key] ?: Int.MAX_VALUE }.map { (_, copies) -> copies.sortedByDescending { picture(name(it)) } }
        return (0 until (lines.maxOfOrNull { it.size } ?: 0)).flatMap { round -> lines.mapNotNull { it.getOrNull(round) } }
    }
}
