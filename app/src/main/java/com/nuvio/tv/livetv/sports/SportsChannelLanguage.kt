package com.nuvio.tv.livetv.sports

import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.livetv.model.LiveChannel

/** The language of a channel, read from how playlists mark it: "DE| Name", "(GER) Name", group "Germany". */
internal enum class SportsLanguage(val label: String, val marks: Set<String>, val words: Set<String>, val names: List<String> = emptyList()) {
    GERMAN(
        "German",
        setOf("de", "ger", "deu", "at", "aut", "ch", "dach"),
        setOf("german", "germany", "deutsch", "deutschland", "austria", "österreich", "oesterreich", "schweiz", "switzerland", "deutsche", "allemagne", "germania", "alemania"),
        listOf("sky sport austria", "sky sport bundesliga", "orf ", "servustv", "sport1", "sportdigital", "magenta sport", "magentasport", "zdf", "ard ", "prosieben", "bundesliga"),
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
        private val OnlyGerman = Regex("""\bsky (sport )?(bundesliga|austria)\b|\bmagenta ?sport|\bservus ?tv\b|\borf ?(1|2|3|iii|sport)""", RegexOption.IGNORE_CASE)
        private val Parts = Regex("""[|:\[\]()•·/–-]""")
        private val AlsoWords = setOf("AT", "IT", "US", "ES", "CA", "LAT", "POR", "EN", "CH", "AR", "BR", "TR")
        private val Words = Regex("""[^\p{L}]+""")

        // Asked again for every game on every update, always about the same few hundred channels.
        private val known = java.util.concurrent.ConcurrentHashMap<String, SportsLanguage>()

        fun of(channel: LiveChannel): SportsLanguage {
            val key = channel.name + "\n" + channel.group + "\n" + channel.sourceName
            known[key]?.let { return it }
            if (known.size > 4_000) known.clear()
            return read(channel).also { known[key] = it }
        }

        private fun read(channel: LiveChannel): SportsLanguage {
            val name = channel.name.replace(Quality, "")
            // "DE: Name" is certain. Otherwise the group and the source say where a channel comes from; its bare
            // name comes last, as "Sky Sport" and the like exist in several countries.
            val said = front(name) ?: country(channel.group) ?: country(channel.sourceName)
            // These exist in German only, whatever group a playlist puts them into; only Italy has a Sky of its own.
            if (said != ITALIAN && OnlyGerman.containsMatchIn(name)) return GERMAN
            return said
                ?: marked(name) ?: named(name) ?: worded(name) ?: OTHER
        }

        private fun mark(text: String): SportsLanguage? = text.lowercase().let { mark -> entries.firstOrNull { mark in it.marks } }

        private fun front(name: String): SportsLanguage? = flag(name) ?: Front.find(name)?.groupValues?.get(1)?.let(::mark)

        /** A country in a group or source: "Germany", "DE | Sport", "Sport [DE]", "DE Sport" or a flag. */
        private fun country(text: String): SportsLanguage? =
            worded(text) ?: flag(text)
                ?: text.split(Parts).firstNotNullOfOrNull { part -> part.trim().takeIf { it.length in 2..5 }?.let(::mark) }
                ?: text.split(Words).filter { it.isNotEmpty() }.let { all ->
                    // "DE SPORT" at the start; further on ("SPORT DE", "VIP DE HD") only what isn't also an ordinary word.
                    all.firstOrNull()?.takeIf { it.length in 2..3 && it == it.uppercase() }?.let(::mark)
                        ?: all.firstNotNullOfOrNull { part -> part.takeIf { it.length in 2..3 && it == it.uppercase() && it !in AlsoWords }?.let(::mark) }
                }

        /** A flag is two special letters: the country's code. */
        private fun flag(text: String): SportsLanguage? {
            val at = text.indexOf('\uD83C')
            if (at < 0 || at + 3 >= text.length || text[at + 2] != '\uD83C') return null
            val letters = listOf(text[at + 1], text[at + 3]).map { it.code - 0xDDE6 }
            return if (letters.all { it in 0..25 }) mark(letters.joinToString("") { ('a' + it).toString() }) else null
        }

        private fun marked(text: String): SportsLanguage? =
            listOf(Front, Back).firstNotNullOfOrNull { pattern ->
                val mark = pattern.find(text)?.groupValues?.get(1)?.lowercase()
                entries.firstOrNull { mark in it.marks }
            }

        private fun worded(text: String): SportsLanguage? {
            val words = text.lowercase().split(Words).toSet()
            return entries.firstOrNull { language -> language.words.any { it in words } }
        }

        private fun named(text: String): SportsLanguage? {
            val plain = " " + text.lowercase() + " "
            return entries.firstOrNull { language -> language.names.any { " $it" in plain } }
        }

        /** Channels picked by hand stay on top, then the German ones; otherwise the order is kept. */
        fun germanFirst(list: List<ChannelMatch>): List<ChannelMatch> =
            if (list.size < 2) list else list.sortedBy { if (it.score >= PICKED) 0 else if (it.score <= GUESS) 3 else if (of(it.channel) == GERMAN) 1 else 2 }

        /** A game's rows by language: picked by hand, German, the others by their best row, unmarked ones last. */
        fun rows(rows: List<List<ChannelMatch>>): List<List<ChannelMatch>> =
            rows.groupBy { heading(it.first()) }.toList()
                .sortedBy { (heading, _) -> listOf(PICKED_LABEL, GERMAN.label).indexOf(heading).let { if (it >= 0) it else if (heading == GUESS_LABEL) 4 else if (heading == OTHER.label) 3 else 2 } }
                .flatMap { it.second }

        fun heading(match: ChannelMatch): String = when {
            match.score >= PICKED -> PICKED_LABEL
            match.score <= GUESS -> GUESS_LABEL
            else -> of(match.channel).label
        }

        /** The heading as people read it. */
        fun title(heading: String): String = when (heading) {
            "German" -> tr("German")
            "English" -> tr("English")
            "Spanish" -> tr("Spanish")
            "French" -> tr("French")
            "Italian" -> tr("Italian")
            "Portuguese" -> tr("Portuguese")
            "Turkish" -> tr("Turkish")
            "Arabic" -> tr("Arabic")
            "Dutch" -> tr("Dutch")
            "Polish" -> tr("Polish")
            "Other languages" -> tr("Other languages")
            "Your pick" -> tr("Your pick")
            "Maybe" -> tr("Maybe")
            else -> heading
        }

        private const val PICKED = 150
        private const val PICKED_LABEL = "Your pick"
        /** Only named after the competition: below everything that really names the game. */
        private const val GUESS = 40
        private const val GUESS_LABEL = "Maybe"
    }
}
