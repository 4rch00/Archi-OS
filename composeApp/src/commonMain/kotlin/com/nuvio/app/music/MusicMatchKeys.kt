package com.nuvio.app.music

/**
 * Stable keys for "is this the same recording?" checks inside the local Music library.
 *
 * Spotify and YouTube disagree about packaging - "(Official Audio)", "Remastered 2011",
 * "feat. ..." - so a raw title/artist comparison reports duplicates and misses at the same time.
 * The key below strips that packaging, keeps punctuation out, and credits the lead artist only.
 */
internal object MusicMatchKeys {
    private val BRACKETS = Regex("\\(([^)]*)\\)|\\[([^]]*)\\]")
    /** Packaging that never changes which recording it is. */
    private val PACKAGING_SUFFIX = Regex(
        "\\s+-\\s+((\\d{4}\\s+)?remaster(ed)?|official[^-]*|audio|video|lyrics)" +
            "(\\s+\\d{4})?\\s*$"
    )
    /** Packaging that does change the take. */
    private val VERSION_SUFFIX = Regex(
        "\\s+-\\s+(.*\\b(live|remix|acoustic|instrumental|demo|edit|version|sped|slowed|" +
            "nightcore|orchestral|piano|cover|extended|radio)\\b.*)$"
    )
    private val FEATURING = Regex("\\b(feat\\.?|ft\\.?|featuring)\\b.*$")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val VERSION_WORDS = setOf(
        "live", "remix", "acoustic", "instrumental", "demo", "edit", "version",
        "sped", "slowed", "nightcore", "orchestral", "piano", "cover", "extended", "radio"
    )

    fun song(title: String, artist: String): String =
        "${titleKey(title)}|${artistKey(artist)}"

    /**
     * Accent-insensitive folding ("Beyoncé" == "Beyonce") without java.text.Normalizer, so it
     * works on every target including iOS. Combining marks are dropped and common accented
     * Latin letters are mapped to their plain base letter(s).
     */
    internal fun foldAccents(value: String): String {
        if (value.isEmpty()) return value
        val out = StringBuilder(value.length)
        for (ch in value) {
            if (ch.code in 0x0300..0x036F) continue
            val folded = ACCENT_FOLDS[ch]
            if (folded != null) out.append(folded) else out.append(ch)
        }
        return out.toString()
    }

    private val ACCENT_FOLDS: Map<Char, String> = HashMap<Char, String>().also { folds ->
        fun both(upperPlain: String, lowerPlain: String, upperChars: String, lowerChars: String) {
            upperChars.forEach { folds[it] = upperPlain }
            lowerChars.forEach { folds[it] = lowerPlain }
        }
        // Latin-1 Supplement and Latin Extended-A, grouped by folded letter.
        both("A", "a", "ÀÁÂÃÄÅĀĂĄ", "àáâãäåāăą")
        both("AE", "ae", "Æ", "æ")
        both("C", "c", "ÇĆĈĊČ", "çćĉċč")
        both("D", "d", "ÐĎĐ", "ðďđ")
        both("E", "e", "ÈÉÊËĒĔĖĘĚ", "èéêëēĕėęě")
        both("G", "g", "ĜĞĠĢ", "ĝğġģ")
        both("H", "h", "ĤĦ", "ĥħ")
        both("I", "i", "ÌÍÎÏĨĪĬĮİ", "ìíîïĩīĭįı")
        both("J", "j", "Ĵ", "ĵ")
        both("K", "k", "Ķ", "ķ")
        both("L", "l", "ĹĻĽĿŁ", "ĺļľŀł")
        both("N", "n", "ÑŃŅŇŉ", "ñńņň")
        both("O", "o", "ÒÓÔÕÖØŌŎŐ", "òóôõöøōŏő")
        both("OE", "oe", "Œ", "œ")
        both("R", "r", "ŔŖŘ", "ŕŗř")
        both("S", "s", "ŚŜŞŠ", "śŝşš")
        both("SS", "ss", "ẞ", "ß")
        both("TH", "th", "Þ", "þ")
        both("T", "t", "ŢŤŦ", "ţťŧ")
        both("U", "u", "ÙÚÛÜŨŪŬŮŰŲ", "ùúûüũūŭůűų")
        both("W", "w", "Ŵ", "ŵ")
        both("Y", "y", "ÝŶŸ", "ýŷÿ")
        both("Z", "z", "ŹŻŽ", "źżž")
    }

    fun titleKey(value: String): String {
        var text = foldAccents(value).lowercase().trim()
        text = text.replace("'", "").replace("\u2019", "")
        val versions = mutableListOf<String>()
        text = BRACKETS.replace(text) { match ->
            val inner = match.groupValues[1].ifBlank { match.groupValues[2] }
            versionWords(inner).takeIf { it.isNotEmpty() }?.let { versions += it }
            " "
        }
        text = text.replace(VERSION_SUFFIX) { match ->
            versionWords(match.groupValues[1]).takeIf { it.isNotEmpty() }?.let { versions += it }
            " "
        }
        text = text.replace(PACKAGING_SUFFIX, " ")
        text = text.replace(FEATURING, " ")
        val core = NON_WORD.replace(text, " ").trim()
        val version = versions.distinct().joinToString(" ")
        return listOf(core, version).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun versionWords(value: String): String {
        val words = NON_WORD.replace(foldAccents(value).lowercase(), " ")
            .split(' ')
            .filter { it in VERSION_WORDS }
        return words.distinct().joinToString(" ")
    }

    fun artistKey(value: String): String {
        var text = foldAccents(value).lowercase().trim()
        text = text.replace("'", "").replace("\u2019", "")
        text = text.substringBefore(",").substringBefore(" & ")
        text = text.substringBefore(" feat").substringBefore(" ft.")
        return NON_WORD.replace(text, " ").trim()
    }
}
