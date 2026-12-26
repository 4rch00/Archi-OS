package com.nuvio.app.features.streams

/**
 * Which languages a source says it has, read from its name. Strict on purpose: a wrong language is
 * worse than none, so the short codes ("DE", "IT", "ES") only count where a release name or a list
 * puts them. "It", "La Casa de Papel" or "Es war einmal" say nothing about the language.
 */
internal object LanguageMarks {
    const val MULTI = "multi"

    // Words that are common in titles ("por", "chi", "fra") are left out.
    private val words = mapOf(
        "en" to listOf("eng", "english", "englisch"),
        "hi" to listOf("hin", "hindi"),
        "it" to listOf("ita", "italian", "italiano", "italienisch"),
        "es" to listOf("spa", "esp", "spanish", "espanol", "español", "castellano", "spanisch"),
        "fr" to listOf("fre", "french", "truefrench", "französisch"),
        "de" to listOf("ger", "deu", "german", "deutsch"),
        "pt" to listOf("portuguese", "portugues", "português"),
        "pl" to listOf("pol", "polish"),
        "cs" to listOf("cze", "czech"),
        "la" to listOf("latino"),
        "ja" to listOf("jpn", "japanese", "japanisch"),
        "ko" to listOf("kor", "korean", "koreanisch"),
        "zh" to listOf("chinese", "chinesisch"),
        MULTI to listOf("multi"),
    )

    private val countries = mapOf(
        "de" to listOf("DE", "AT"), "en" to listOf("GB", "US"), "it" to listOf("IT"), "es" to listOf("ES"),
        "fr" to listOf("FR"), "pt" to listOf("PT", "BR"), "pl" to listOf("PL"), "cs" to listOf("CZ"),
        "hi" to listOf("IN"), "la" to listOf("MX"), "ja" to listOf("JP"), "ko" to listOf("KR"), "zh" to listOf("CN"),
    )

    private val wordRegexes = words.mapValues { (_, names) ->
        Regex("(^|[^\\p{L}0-9])(${names.joinToString("|") { Regex.escape(it) }})(?=[^\\p{L}0-9]|$)", RegexOption.IGNORE_CASE)
    }
    private val flags = countries.mapValues { (_, codes) -> codes.map(::flag) }

    // The part of a release name after the title: it starts at the year, the episode or the picture size.
    private val titleEnd = Regex("(s\\d{1,2}[ ._-]?e\\d{1,3}|(^|[^0-9])(19|20)\\d{2}(?=[^0-9]|$)|\\d{3,4}p|(^|[^a-z0-9])4k(?=[^a-z0-9]|$))", RegexOption.IGNORE_CASE)
    private val capitalCode = Regex("(?<![\\p{L}0-9])(?<!DTS[-. ])([A-Z]{2})(?![\\p{L}0-9])")
    private val listedCode = Regex("(?<=[\\[(|/,+])\\s*([A-Za-z]{2})(?=\\s*[\\])|/,+])")
    private val languages = words.keys - MULTI

    // "HI" also stands for "hearing impaired" and "LA" is a city: those two need the whole word.
    private val shortCodes = languages - setOf("hi", "la")

    fun of(texts: List<String>): Set<String> {
        val found = linkedSetOf<String>()
        for (text in texts) {
            for ((language, regex) in wordRegexes) if (regex.containsMatchIn(text)) found += language
            for ((language, signs) in flags) if (signs.any { it in text }) found += language
            val codes = text.lineSequence().flatMap { line ->
                val tail = titleEnd.find(line)?.let { line.substring(it.range.last + 1) }.orEmpty()
                capitalCode.findAll(tail).map { it.groupValues[1] } + listedCode.findAll(line).map { it.groupValues[1] }
            }
            codes.map { it.lowercase() }.filterTo(found) { it in shortCodes }
        }
        return words.keys.filterTo(linkedSetOf()) { it in found }
    }

    /** True when a source marked with [marks] clearly does not have [wanted]. Without marks nobody knows, and that is no reason to drop it. */
    fun contradicts(marks: Set<String>, wanted: String?): Boolean {
        val language = wanted?.lowercase()?.substringBefore('-')?.takeIf { it in languages } ?: return false
        return marks.isNotEmpty() && MULTI !in marks && language !in marks
    }

    private fun flag(country: String): String = buildString {
        for (letter in country) {
            append('\uD83C')
            append((0xDDE6 + (letter - 'A')).toChar())
        }
    }
}
