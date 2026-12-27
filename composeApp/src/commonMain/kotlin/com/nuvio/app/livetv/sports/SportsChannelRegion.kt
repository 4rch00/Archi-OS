package com.nuvio.app.livetv.sports

import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.sports.SportsCatalog.hasWord
import com.nuvio.app.livetv.sports.SportsCatalog.norm

/**
 * "Channels from": which region's (or language's) channels a game's list shows.
 *
 * Worked out from what's already matched to a game (a dozen channels at most), never by
 * searching the guide again, so changing it is instant and costs no loading time. Saved in
 * [SportsSettings.channelRegion]: "" = all, "UK"/"US"/"IE"/"CA"/"AU", "EN" = any of those, or
 * "lang:es" and the like for a language.
 */
internal object ChannelRegions {
    const val ENGLISH = "EN"
    private val ENGLISH_REGIONS = setOf("UK", "US", "IE", "CA", "AU")

    private val LANGUAGES = listOf(
        "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish", "ar" to "Arabic", "ru" to "Russian"
    )

    /** Every choice, for Sports settings (the game page offers only the ones its channels have). */
    val all: List<Pair<String, String>> = listOf(
        "" to "All regions",
        ENGLISH to "English (UK, US, Ireland, Canada, Australia)",
        "UK" to "United Kingdom",
        "US" to "United States",
        "IE" to "Ireland",
        "CA" to "Canada",
        "AU" to "Australia & New Zealand"
    ) + LANGUAGES.map { (code, name) -> "lang:$code" to name }

    fun name(code: String): String = all.firstOrNull { it.first == code }?.second ?: code

    /** The short form, for the button on the game page. */
    fun shortName(code: String): String = when (code) {
        "" -> "All regions"
        ENGLISH -> "English"
        "UK" -> "UK"
        "US" -> "USA"
        "AU" -> "Australia"
        else -> name(code)
    }

    /** Does a channel from [channelCode] (see [ChannelRegionCodes.of]) belong to [choice]? */
    fun includes(channelCode: String?, choice: String): Boolean = when {
        choice.isBlank() -> true
        channelCode == null -> false
        choice == ENGLISH -> channelCode in ENGLISH_REGIONS
        else -> channelCode == choice
    }

    fun includes(ch: LiveChannel, choice: String): Boolean =
        choice.isBlank() || includes(ChannelRegionCodes.of(ch), choice)

    /**
     * [list] with the chosen region's channels moved up (your own picks stay on top; the order
     * is otherwise kept). Used for every game, so reminders, Watch now and the home rows pick a
     * channel from your region too.
     */
    fun regionFirst(list: List<ChannelMatch>, choice: String): List<ChannelMatch> {
        if (choice.isBlank() || list.size < 2) return list
        return list.sortedWith(
            compareByDescending<ChannelMatch> { if (it.score >= 150) 1 else 0 }
                .thenByDescending { if (includes(it.channel, choice)) 1 else 0 }
        )
    }

    /** The choices a game's channels offer, with how many of its channels each one has. */
    fun choicesFor(codes: Collection<String?>, current: String): List<Pair<String, Int>> {
        val counts = codes.filterNotNull().groupingBy { it }.eachCount()
        val out = ArrayList<Pair<String, Int>>()
        val english = codes.count { it != null && it in ENGLISH_REGIONS }
        // "English" is worth offering when it groups more than one region, or sets them apart from other languages.
        val englishRegions = counts.keys.count { it in ENGLISH_REGIONS }
        if (english > 0 && (englishRegions > 1 || counts.keys.any { it !in ENGLISH_REGIONS })) out += ENGLISH to english
        counts.entries.sortedByDescending { it.value }.forEach { (code, n) -> out += code to n }
        if (current.isNotBlank() && out.none { it.first == current }) out += current to 0
        return out
    }
}

/**
 * Where a channel says it's from, worked out from its name and group ("ES: ESPN", "USA | Latino",
 * "Sky Sports [UK]"). Self-contained so the game page can use it on both platforms; the Android
 * matcher's channel ranking uses the same words and language test.
 */
internal object ChannelRegionCodes {
    /** Your own region's words, as channel names and groups use them ("UK: TNT Sports 1", group "UK | Sports"). */
    private val REGION_WORDS = mapOf(
        "UK" to listOf("uk", "gb", "united kingdom", "britain", "england", "scotland"),
        "IE" to listOf("ie", "ireland", "irish", "irl", "eir"),
        "US" to listOf("us", "usa", "united states"),
        "CA" to listOf("ca", "canada", "can"),
        "AU" to listOf("au", "aus", "australia", "nz", "new zealand")
    )

    /** Words that mark a channel's language, at the start of its name or in its group ("ES: ESPN", "Deportes | Spanish"). */
    private val LANGUAGE_WORDS = mapOf(
        "es" to listOf("es", "esp", "spain", "spanish", "espanol", "latino", "latin", "latam", "mx", "mexico", "argentina", "deportes"),
        "fr" to listOf("fr", "fra", "france", "french", "francais"),
        "de" to listOf("de", "ger", "germany", "german", "deutsch", "deutschland"),
        "it" to listOf("it", "ita", "italy", "italia", "italian", "italiano"),
        "pt" to listOf("pt", "por", "portugal", "portuguese", "br", "brasil", "brazil"),
        "nl" to listOf("nl", "netherlands", "dutch", "nederland"),
        "pl" to listOf("pl", "poland", "polish", "polska"),
        "tr" to listOf("tr", "turkey", "turkish", "turkiye"),
        "ar" to listOf("arabic", "arab", "mena"),
        "ru" to listOf("ru", "russia", "russian")
    )
    private val LANGUAGE_TAG = Regex("[\\[(]([A-Za-z]{2,3})[\\])]")

    /** Region words for [region] (see [SportsCatalog.regionOf]), or empty. */
    fun words(region: String): List<String> = REGION_WORDS[region].orEmpty()

    /** The language a channel's name or group says it's in, if any. */
    fun languageOf(ch: LiveChannel): String? {
        val prefix = if (ch.name.contains(':') || ch.name.contains('|'))
            norm(ch.name.substringBefore(':').substringBefore('|').take(16)) else " "
        val tags = norm(LANGUAGE_TAG.findAll(ch.name).joinToString(" ") { it.groupValues[1] })
        val group = norm(ch.group.substringBefore('|').substringBefore(':'))
        return LANGUAGE_WORDS.entries.firstOrNull { (_, w) ->
            w.any { hasWord(prefix, it) || hasWord(tags, it) || (it.length > 3 && hasWord(group, it)) }
        }?.key ?: SportsChannelOrigin.of(ch)?.takeIf { it != SportsChannelOrigin.ENGLISH }
    }

    /**
     * Where a channel says it's from: a language other than English ("lang:es", from its
     * name or group: "ES: ESPN", "USA | Latino"), else a region ("UK", "US", "IE", "CA", "AU",
     * from its group, the start of its name, or a tag like "[UK]"). Null when it doesn't say.
     */
    fun of(ch: LiveChannel): String? {
        languageOf(ch)?.let { return "lang:$it" }
        val prefix = if (ch.name.contains(':') || ch.name.contains('|'))
            norm(ch.name.substringBefore(':').substringBefore('|').take(16)) else " "
        val tags = norm(LANGUAGE_TAG.findAll(ch.name).joinToString(" ") { it.groupValues[1] })
        val group = norm(ch.group)
        return REGION_WORDS.entries.firstOrNull { (_, w) ->
            w.any { hasWord(prefix, it) || hasWord(tags, it) || hasWord(group, it) }
        }?.key
    }
}
