package com.nuvio.app.features.sports

import com.nuvio.app.features.iptv.LiveChannel
import java.util.Locale

/** The language of a channel, read from how playlists mark it: "DE| Name", "(GER) Name", group "Germany". */
internal enum class SportsLanguage(val label: String, val marks: Set<String>, val words: Set<String>, val names: List<String> = emptyList()) {
    GERMAN(
        "German",
        setOf("de", "ger", "deu", "at", "aut", "ch", "dach"),
        setOf("german", "germany", "deutsch", "deutschland", "austria", "österreich", "schweiz", "bundesliga"),
        listOf("sky sport austria", "sky sport bundesliga", "orf ", "servustv", "sport1", "sportdigital", "magenta sport", "magentasport", "zdf", "ard ", "prosieben"),
    ),
    ENGLISH(
        "English",
        setOf("uk", "gb", "en", "eng", "us", "usa", "ca", "au", "aus", "ie", "irl", "nz"),
        setOf("english", "england", "ireland", "canada", "australia", "usa"),
        listOf("sky sports", "tnt sport", "espn", "fox sports", "nbc sports", "premier sports"),
    ),
    SPANISH("Spanish", setOf("es", "esp", "mx", "latam", "lat"), setOf("spanish", "spain", "espana", "españa", "latino", "mexico"), listOf("movistar", "gol tv")),
    FRENCH("French", setOf("fr", "fra"), setOf("french", "france"), listOf("canal+", "rmc sport", "bein sports france")),
    ITALIAN("Italian", setOf("it", "ita"), setOf("italian", "italy", "italia"), listOf("sky sport calcio", "sky sport uno")),
    PORTUGUESE("Portuguese", setOf("pt", "por", "br"), setOf("portuguese", "portugal", "brazil", "brasil"), listOf("sport tv", "eleven sports pt")),
    TURKISH("Turkish", setOf("tr", "tur"), setOf("turkish", "turkey", "türkiye"), listOf("s sport", "bein sports tr")),
    ARABIC("Arabic", setOf("ar", "ara"), setOf("arabic", "arab"), listOf("ssc ", "alkass")),
    DUTCH("Dutch", setOf("nl", "ned"), setOf("dutch", "netherlands", "nederland"), listOf("ziggo sport")),
    POLISH("Polish", setOf("pl", "pol"), setOf("polish", "poland", "polska"), listOf("polsat")),
    OTHER("Other languages", emptySet(), emptySet());

    companion object {
        private val Front = Regex("""^\W*([A-Za-z]{2,5})\s*[|:\]\)\-•▎┃]""")
        private val Back = Regex("""[\s|(\[]([A-Z]{2,3})[)\]]?\s*$""")
        private val Quality = Regex("""^\s*[(\[]?(4K|UHD|FHD|HD|SD)[)\]]?\s*[:|\-]\s*""", RegexOption.IGNORE_CASE)
        private val Words = Regex("""[^\p{L}]+""")

        // Asked again on every update, always about the same few hundred channels.
        private val known = java.util.concurrent.ConcurrentHashMap<String, SportsLanguage>()

        fun of(channel: LiveChannel): SportsLanguage {
            val key = channel.name + "\n" + channel.group + "\n" + channel.sourceName
            known[key]?.let { return it }
            if (known.size > 4_000) known.clear()
            return read(channel).also { known[key] = it }
        }

        private fun read(channel: LiveChannel): SportsLanguage {
            val name = channel.name.replace(Quality, "")
            // The channel's own mark says more than its group, and that more than the source.
            return marked(name) ?: named(name) ?: worded(name) ?: marked(channel.group) ?: worded(channel.group)
                ?: worded(channel.sourceName) ?: OTHER
        }

        private fun marked(text: String): SportsLanguage? =
            listOf(Front, Back).firstNotNullOfOrNull { pattern ->
                val mark = pattern.find(text)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                entries.firstOrNull { mark in it.marks }
            }

        private fun worded(text: String): SportsLanguage? {
            val words = text.lowercase(Locale.ROOT).split(Words).toSet()
            return entries.firstOrNull { language -> language.words.any { it in words } }
        }

        private fun named(text: String): SportsLanguage? {
            val plain = " " + text.lowercase(Locale.ROOT) + " "
            return entries.firstOrNull { language -> language.names.any { " $it" in plain } }
        }

        /** German first, then the others by their best match; unmarked channels last. */
        fun sections(channels: List<LiveChannel>): List<Pair<SportsLanguage, List<LiveChannel>>> =
            channels.groupBy(::of).toList()
                .sortedBy { (language, _) -> if (language == GERMAN) 0 else if (language == OTHER) 2 else 1 }
    }
}
