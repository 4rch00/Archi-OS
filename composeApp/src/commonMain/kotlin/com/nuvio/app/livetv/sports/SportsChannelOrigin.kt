package com.nuvio.app.livetv.sports

import com.nuvio.app.livetv.model.LiveChannel

/**
 * Where a channel comes from when its name does not start with "DE:": playlists say it in the group
 * ("DE | SPORT", "DE SPORT", "SPORT DE", "Germany Sports", a flag) or only by the station's own name.
 */
internal object SportsChannelOrigin {
    /** Another country that has its own list of words; such a channel is not looked at any further. */
    const val ENGLISH = "en"

    private val marks = mapOf(
        "de" to setOf("DE", "GER", "DEU", "AT", "AUT", "CH", "DACH"),
        ENGLISH to setOf("UK", "GB", "EN", "ENG", "US", "USA", "CA", "AU", "AUS", "IE", "IRL", "NZ"),
        "es" to setOf("ES", "ESP", "MX", "LAT", "LATAM"),
        "fr" to setOf("FR", "FRA"),
        "it" to setOf("IT", "ITA"),
        "pt" to setOf("PT", "POR", "BR"),
        "nl" to setOf("NL", "NED"),
        "pl" to setOf("PL", "POL"),
        "tr" to setOf("TR", "TUR"),
        "ar" to setOf("AR", "ARA"),
        "ru" to setOf("RU", "RUS"),
    )
    private val byMark = marks.entries.flatMap { (code, all) -> all.map { it to code } }.toMap()

    /** Also ordinary words or parts of names: they only count at the very beginning. */
    private val onlyFirst = setOf("AT", "IT", "US", "ES", "CA", "LAT", "POR", "EN", "CH", "AR", "BR", "TR")

    private val words = mapOf(
        "germany" to "de", "german" to "de", "deutsch" to "de", "deutsche" to "de", "deutschland" to "de", "austria" to "de",
        "österreich" to "de", "oesterreich" to "de", "schweiz" to "de", "switzerland" to "de", "allemagne" to "de", "germania" to "de", "alemania" to "de",
    )

    /** Stations that only exist in German. */
    private val german = listOf(
        "sky sport bundesliga", "sky sport austria", "sky sport top event", "sky sport mix", "sky sport news de", "orf ", "orf1", "orf2", "servustv", "servus tv", "puls 4", "puls4",
        "sport1", "sportdigital", "magenta sport", "magentasport", "das erste", "ard ", "zdf", "prosieben", "pro7", "sat.1", "sat 1", "rtl nitro", "kabel eins", "ran fighting", "krone tv", "oe24",
    )
    private val split = Regex("[^\\p{L}]+")
    private val quality = Regex("""^\s*[(\[]?(4K|UHD|FHD|HD|SD|RAW)[)\]]?\s*[:|\-]?\s*""", RegexOption.IGNORE_CASE)

    private var known: Map<String, String> = emptyMap()

    /** "de", "es" and the like, [ENGLISH], or null when nothing says it. */
    fun of(ch: LiveChannel): String? {
        val key = ch.name + "\n" + ch.group + "\n" + ch.sourceName
        known[key]?.let { return it.ifEmpty { null } }
        val found = read(ch)
        // Asked again for every game, always about the same few hundred channels.
        known = (if (known.size > 2_000) emptyMap() else known) + (key to found.orEmpty())
        return found
    }

    private fun read(ch: LiveChannel): String? {
        val name = ch.name.replace(quality, "")
        return flag(name) ?: first(name) ?: country(ch.group) ?: country(ch.sourceName) ?: tail(name)
            ?: (" " + name.lowercase() + " ").let { plain -> "de".takeIf { german.any { " $it" in plain } } }
    }

    private fun tokens(text: String) = text.split(split).filter { it.isNotEmpty() }

    /** Written in capitals at the start: "DE Sky Sport 1", "[DE] Sky Sport 1", "|AT| ORF 1". */
    private fun first(text: String): String? = tokens(text).firstOrNull()?.let { byMark[it] }

    private fun tail(text: String): String? = tokens(text).lastOrNull()?.takeIf { it !in onlyFirst }?.let { byMark[it] }

    private fun country(text: String): String? {
        val all = tokens(text)
        return flag(text) ?: all.firstOrNull()?.let { byMark[it] ?: byMark[it.uppercase()].takeIf { _ -> text.any { c -> c in "|:-[(" } } }
            ?: all.firstNotNullOfOrNull { words[it.lowercase()] }
            ?: all.firstNotNullOfOrNull { token -> byMark[token].takeIf { token !in onlyFirst } }
    }

    /** A flag is two special letters: the country's code. */
    private fun flag(text: String): String? {
        val at = text.indexOf('\uD83C')
        if (at < 0 || at + 3 >= text.length || text[at + 2] != '\uD83C') return null
        val letters = listOf(text[at + 1], text[at + 3]).map { it.code - 0xDDE6 }
        return if (letters.all { it in 0..25 }) byMark[letters.joinToString("") { ('A' + it).toString() }] else null
    }

    private val sporty = listOf(
        "sport", "deportes", "espn", "dazn", "bein", "golf", "nba", "nfl", "mlb", "nhl", "tsn", "ufc", "wwe", "fight", "soccer", "football", "fussball", "fußball",
        "bundesliga", "premier league", "laliga", "la liga", "serie a", "ligue 1", "champions", "formula", "f1", "motogp", "racing", "tennis", "cricket", "rugby", "arena", "live event", "ppv",
    )

    /** Its name or group says that it shows sports. Without a guide nothing else tells a film channel apart. */
    fun showsSports(ch: LiveChannel): Boolean = (ch.name + " " + ch.group).lowercase().let { text -> sporty.any { it in text } }
}
