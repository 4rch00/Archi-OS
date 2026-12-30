package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.isChannelType

/** Where to look. */
enum class SearchArea { All, Movies, Series, Channels }

/** What was chosen beside the text field. */
data class SearchFilter(
    val area: SearchArea = SearchArea.All,
    val years: IntRange? = null,
)

/** What somebody means with "Matrix 1999", "Krimi 2010-2015", "ab 2020" or "Komödie 90er". */
internal data class SearchWish(
    val words: String,
    val years: IntRange? = null,
    val genre: SearchGenre? = null,
)

internal enum class SearchGenre(private vararg val names: String) {
    Action("action"),
    Adventure("abenteuer", "adventure"),
    Animation("animation", "zeichentrick", "trickfilm"),
    Anime("anime"),
    Comedy("komödie", "komoedie", "komödien", "comedy", "lustig"),
    Crime("krimi", "krimis", "crime", "kriminalfilm"),
    Documentary("doku", "dokus", "dokumentation", "dokumentarfilm", "documentary"),
    Drama("drama"),
    Family("familie", "familienfilm", "family", "kinderfilm", "kids"),
    Fantasy("fantasy"),
    History("geschichte", "historie", "historisch", "history"),
    Horror("horror", "horrorfilm", "grusel"),
    Music("musikfilm", "music", "musical"),
    Mystery("mystery"),
    Romance("romantik", "liebesfilm", "romanze", "romance", "liebe"),
    SciFi("sci-fi", "scifi", "science fiction", "science-fiction", "sci-fi & fantasy"),
    Thriller("thriller"),
    War("krieg", "kriegsfilm", "war", "war & politics"),
    Western("western"),
    ;

    fun matches(option: String): Boolean = option.trim().lowercase() in names

    /** Its name as it is shown and typed, always one that [matches] understands. */
    val title: String
        get() = com.nuvio.tv.core.i18n.tr(if (this == SciFi) "Sci-Fi" else if (this == Music) "Musical" else name).takeIf(::matches)
            ?: names.first().replaceFirstChar(Char::uppercase)

    companion object {
        fun of(words: String): SearchGenre? = entries.firstOrNull { it.matches(words) }
    }
}

private const val YEAR = "((?:18|19|20)\\d\\d)"
private val yearSpan = Regex("(?:\\bvon\\s+)?\\b$YEAR\\s*(?:-|–|bis|to)\\s*$YEAR\\b", RegexOption.IGNORE_CASE)
private val yearFrom = Regex("\\b(?:ab|seit|nach|since|from)\\s+$YEAR\\b", RegexOption.IGNORE_CASE)
private val yearUntil = Regex("\\b(?:bis|vor|until|before)\\s+$YEAR\\b", RegexOption.IGNORE_CASE)
private val decade = Regex("\\b(?:(?:der|den|die|aus|the)\\s+)*((?:19|20)?\\d0)(?:er|ern|s)\\b(?:\\s+jahren?)?", RegexOption.IGNORE_CASE)
private val lastYear = Regex("\\(?\\b$YEAR\\)?\\s*$")

internal fun readSearchWish(text: String, thisYear: Int): SearchWish {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    fun wish(match: MatchResult, years: IntRange): SearchWish {
        val words = clean.removeRange(match.range).trim(' ', ',', '-', '(', ')').replace(Regex("\\s+"), " ")
        return SearchWish(words, years, SearchGenre.of(words))
    }
    yearSpan.find(clean)?.let { match ->
        val (a, b) = match.destructured
        return wish(match, minOf(a.toInt(), b.toInt())..maxOf(a.toInt(), b.toInt()))
    }
    yearFrom.find(clean)?.let { return wish(it, it.groupValues[1].toInt()..FAR_YEAR) }
    yearUntil.find(clean)?.let { return wish(it, EARLY_YEAR..it.groupValues[1].toInt()) }
    decade.find(clean)?.let { match ->
        val number = match.groupValues[1].toInt()
        val start = when {
            number >= 100 -> number
            number <= thisYear % 100 -> 2000 + number
            else -> 1900 + number
        }
        return wish(match, start..start + 9)
    }
    lastYear.find(clean)?.let { match ->
        val year = match.groupValues[1].toInt()
        // "2012" alone is a title, and so is the number in "Blade Runner 2049".
        if (match.range.first > 0 && year <= thisYear + 2) return wish(match, year..year)
    }
    return SearchWish(clean, genre = SearchGenre.of(clean))
}

private const val EARLY_YEAR = 1800
private const val FAR_YEAR = 9999

/** The text of the field after a year or a genre was chosen; the field stays the only place that decides. */
internal fun searchText(words: String, years: IntRange?): String {
    val name = words.trim()
    val time = when {
        years == null -> ""
        years.last >= FAR_YEAR -> "ab ${years.first}"
        years.first == years.last && name.isNotEmpty() -> "${years.first}"
        else -> "${years.first}-${years.last}"
    }
    return "$name $time".trim()
}

/** "1990 – 1999", "1999" or "2020 –". */
internal fun yearsLabel(years: IntRange): String = when {
    years.first == years.last -> "${years.first}"
    years.last >= FAR_YEAR -> "${years.first} –"
    years.first <= EARLY_YEAR -> "– ${years.last}"
    else -> "${years.first} – ${years.last}"
}

private val fourDigits = Regex("\\d{4}")

internal fun MetaPreview.startYear(): Int? =
    listOf(releaseInfo, rawReleaseDate).firstNotNullOfOrNull { text ->
        text?.let { fourDigits.find(it)?.value?.toInt() }
    }

internal fun searchAreaOf(type: String): SearchArea = when {
    type.equals("movie", ignoreCase = true) -> SearchArea.Movies
    isChannelType(type) -> SearchArea.Channels
    else -> SearchArea.Series
}

/** Whether a catalogue of this type can hold what is looked for. */
internal fun String.mayHold(area: SearchArea): Boolean = when (area) {
    SearchArea.All -> !isChannelType(this)
    SearchArea.Movies -> !equals("series", ignoreCase = true) && !isChannelType(this)
    SearchArea.Series -> !equals("movie", ignoreCase = true) && !isChannelType(this)
    SearchArea.Channels -> isChannelType(this)
}

internal fun MetaPreview.fits(filter: SearchFilter): Boolean {
    if (filter.area != SearchArea.All && filter.area != searchAreaOf(apiType)) return false
    val years = filter.years ?: return true
    val year = startYear()
    // "Wonder Woman 1984" is from 2020, but the year is part of its name.
    return year != null && year in years || years.first == years.last && name.contains(years.first.toString())
}

private val notLetters = Regex("[^\\p{L}\\p{N}]+")

private fun String.plain(): String =
    lowercase()
        .replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss")
        .replace("ae", "a").replace("oe", "o").replace("ue", "u")
        .replace(notLetters, " ")
        .trim()

/** 0 is the very title that was typed, higher numbers fit less. */
internal fun titleDistance(title: String, words: String): Int {
    val name = title.plain()
    val wanted = words.plain()
    if (wanted.isEmpty()) return 0
    val parts = wanted.split(' ')
    return when {
        name == wanted -> 0
        name.startsWith("$wanted ") -> 1
        name.startsWith(wanted) -> 2
        " $name ".contains(" $wanted ") -> 3
        parts.all { name.contains(it) } -> 4
        parts.any { it.length > 2 && name.contains(it) } -> 5
        else -> 6
    }
}

/** The lists of a catalogue that hold what was meant. */
internal fun SearchWish.listsAmong(options: List<String>): List<String> = when {
    genre != null -> listOfNotNull(options.firstOrNull(genre::matches))
    words.isBlank() && years != null -> options.filter { it.toIntOrNull()?.let { year -> year in years } == true }.take(MAX_YEAR_LISTS)
    else -> emptyList()
}

private const val MAX_YEAR_LISTS = 10

/** The same title from several add-ons only once, the best match first. */
internal fun List<MetaPreview>.bestFirst(words: String): List<MetaPreview> =
    distinctBy { "${it.apiType.lowercase()}:${it.id}" }
        .distinctBy { item -> item.startYear()?.let { "${item.apiType.lowercase()}:${item.name.plain()}:$it" } ?: item.id }
        .map { it to titleDistance(it.name, words) }
        .sortedBy { it.second }
        .map { it.first }
        .withoutNoise(words)

/**
 * What the add-ons found, put together into films, series and channels instead of one row for every
 * catalogue. Placeholders are left out, the page shows its own.
 */
internal fun searchSections(rows: List<CatalogRow>, words: String, filter: SearchFilter): List<CatalogRow> {
    val found = rows.flatMap { row ->
        row.items
            .filterNot { it.id.startsWith("__placeholder_") }
            .map { if (it.sourceAddonBaseUrl == null) it.copy(sourceAddonBaseUrl = row.addonBaseUrl) else it }
    }
    return listOf(
        SearchArea.Movies to ContentType.MOVIE,
        SearchArea.Series to ContentType.SERIES,
        SearchArea.Channels to ContentType.TV,
    ).filter { (area, _) -> if (filter.area == SearchArea.All) area != SearchArea.Channels else filter.area == area }
        .mapNotNull { (area, type) ->
            // Channels have no year.
            val wanted = filter.copy(area = area, years = filter.years.takeIf { area != SearchArea.Channels })
            val items = found.filter { it.fits(wanted) }.bestFirst(words)
            if (items.isEmpty()) return@mapNotNull null
            CatalogRow(
                addonId = "search",
                addonName = "",
                addonBaseUrl = "",
                catalogId = area.name,
                catalogName = "",
                type = type,
                items = items,
                hasMore = false,
            )
        }
}

/** Add-ons answer with much that only sounds alike. When enough titles really hold the words, the rest stays out; and nobody scrolls through hundreds. */
private fun List<MetaPreview>.withoutNoise(words: String): List<MetaPreview> {
    val wanted = words.plain().split(' ').filter { it.length > 1 }
    if (wanted.isEmpty()) return this
    val exact = filter { item -> item.name.plain().let { name -> wanted.all { it in name } } }
    // They are sorted already: behind the ones that fit there is only room for a few others.
    return if (exact.isEmpty()) take(20) else if (exact.size >= 4) exact.take(30) else (exact + (this - exact.toSet()).take(6))
}
