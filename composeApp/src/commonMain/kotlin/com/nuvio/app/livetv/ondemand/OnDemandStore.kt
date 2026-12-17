package com.nuvio.app.livetv.ondemand

import com.nuvio.app.livetv.data.boundedCache
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

enum class VodKind(val key: String) { MOVIE("movie"), SERIES("series") }

/** How On Demand lists are sorted (the bar above the posters). */
enum class VodSort(val label: String) {
    DEFAULT("Provider's Order"),
    NAME_AZ("A–Z"),
    NAME_ZA("Z–A"),
    NEWEST("Newest Release"),
    OLDEST("Oldest Release"),
    RECENTLY_ADDED("Recently Added"),
    RATING("Highest Rated"),
    SHUFFLE("Shuffle");

    companion object {
        /** A saved choice: "NAME_AZ", or "SHUFFLE:<seed>" (each pick of Shuffle is a new order). */
        fun parse(saved: String?): Pair<VodSort, Long>? {
            if (saved.isNullOrBlank()) return null
            val name = saved.substringBefore(':')
            val sort = entries.firstOrNull { it.name == name } ?: return null
            return sort to (saved.substringAfter(':', "").toLongOrNull() ?: 1L)
        }

        fun encode(sort: VodSort): String =
            if (sort == SHUFFLE) "SHUFFLE:" + (1L + kotlin.random.Random.nextLong(1_999_999_999L)) else sort.name
    }
}

/** One movie or series from a provider's On Demand catalog. */
data class VodItem(
    val playlistId: String,
    val kind: VodKind,
    /** stream_id for movies, series_id for series. */
    val id: String,
    val name: String,
    val icon: String?,
    val categoryId: String,
    /** Movies: the file type the provider serves (mp4, mkv…). */
    val ext: String?,
    val tmdbId: String?,
    val year: Int?,
    val rating: String?,
    val addedSec: Long,
    /** The provider's genres, as sent ("Action, Comedy"). Not every provider includes them. */
    val genre: String? = null,
    /** With duplicates merged: how many copies of this title there are (qualities, providers). */
    val copies: Int = 1,
    /** M3U playlists: the entry's own link. Null for Xtream titles, which build their link. */
    val url: String? = null
) {
    val uid: String get() = "${kind.key}:$playlistId:$id"
}

data class VodCategory(
    val playlistId: String,
    val kind: VodKind,
    val id: String,
    val name: String,
    val count: Int
) {
    /** Also the key used for hiding and locking ("movie:<playlist>:<category>"). */
    val uid: String get() = "${kind.key}:$playlistId:$id"
}

/** Stops a catalog search that is no longer wanted (the next letter was typed). */
class VodSearchSignal {
    private val lock = SynchronizedObject()
    private var canceled = false
    private val listeners = ArrayList<() -> Unit>()

    val isCanceled: Boolean get() = synchronized(lock) { canceled }

    fun cancel() {
        val toRun = synchronized(lock) {
            if (canceled) return@synchronized emptyList<() -> Unit>()
            canceled = true
            val copy = listeners.toList()
            listeners.clear()
            copy
        }
        toRun.forEach { runCatching { it() } }
    }

    fun onCancel(listener: () -> Unit) {
        val runNow = synchronized(lock) {
            if (canceled) true else {
                listeners += listener
                false
            }
        }
        if (runNow) runCatching { listener() }
    }
}

/**
 * The on-device index of every provider's movies and series. Android keeps the titles in SQLite
 * (OnDemandDatabase); iOS keeps them in memory with JSON cache snapshots. Both implement the same
 * API.
 */
interface OnDemandStore {
    // ------------------------------------------------------------------ provider title tags

    /** Works out one provider's own title tags from its catalog. */
    fun learnPrefixes(playlistId: String)

    fun hasLearnedPrefixes(playlistId: String): Boolean

    /** Loads every provider's learned tags into memory (used by [VodTitles.displayTitle]). */
    fun loadPrefixes()

    // ------------------------------------------------------------------ poster cache / fixes

    /** The name (and year) typed for a title with "Fix poster", if any. */
    fun posterFix(uid: String): Pair<String, Int?>?

    /** Sets (or with a blank [title], clears) a title's "Fix poster" name, and forgets its old poster. */
    fun setPosterFix(uid: String, title: String, year: Int?)

    /** A cached poster: the poster address ("" when none was found) and when it was looked up. */
    fun cachedPoster(uid: String): Pair<String, Long>?

    fun cachePoster(uid: String, poster: String?, title: String? = null)

    /** The proper name from the addons' match ("A View to a Kill"), if one was found. */
    fun cachedTitle(uid: String): String?

    /** Category names, for parental locks on "Watch On Demand" results. */
    fun categoryName(playlistId: String, kind: VodKind, id: String): String?

    // ------------------------------------------------------------------ writing

    /** What the last [replace] actually changed: titles written, and titles removed. */
    val lastChanges: Pair<Int, Int>

    /**
     * Brings one provider's catalog of [kind] up to date in one transaction. Only titles that are
     * new or changed are written, and titles the provider no longer lists are removed. Returns
     * the number of titles read.
     */
    fun replace(
        playlistId: String,
        kind: VodKind,
        categories: List<Pair<String, String>>,
        items: Sequence<VodItem>
    ): Int

    /** Drops every provider not in [keepPlaylistIds]; returns the ones it dropped. */
    fun removeExcept(keepPlaylistIds: Set<String>): Set<String>

    // ------------------------------------------------------------------ genres

    /** Titles still waiting for genres that have a TMDB id, newest first. */
    fun needingGenres(limit: Int): List<VodItem>

    fun countNeedingGenres(): Int

    /** Marks a title as looked up even when no genres were found (so it isn't retried). */
    fun setGenre(item: VodItem, genres: String)

    /** Fills in genres from the addons' match, when the provider didn't send any. */
    fun fillGenre(item: VodItem, genres: String)

    /** Genres across a kind's catalog, most common first ("Action" 1,204…). */
    fun genres(kind: VodKind): List<Pair<String, Int>>

    // ------------------------------------------------------------------ reading

    fun hasAny(): Boolean

    fun count(kind: VodKind): Int

    fun categories(kind: VodKind): List<VodCategory>

    /** A page of items: in one category, or across all (optionally newest first). */
    fun items(
        kind: VodKind,
        category: VodCategory?,
        excludeCategories: Set<String>,
        newestFirst: Boolean,
        limit: Int,
        offset: Int,
        sort: VodSort = VodSort.DEFAULT,
        genre: String? = null,
        merge: Boolean = true,
        seed: Long = 0
    ): List<VodItem>

    /** Titles matching [text]. [signal] stops a search that's no longer wanted. */
    fun search(
        kind: VodKind,
        text: String,
        excludeCategories: Set<String>,
        limit: Int = 300,
        sort: VodSort = VodSort.DEFAULT,
        merge: Boolean = true,
        signal: VodSearchSignal? = null
    ): List<VodItem>

    /** Every copy of a title: same TMDB id, or same name and year (other quality, other provider). */
    fun versions(item: VodItem): List<VodItem>

    /** Category names by id, for describing versions. */
    fun categoryNames(playlistId: String, kind: VodKind): Map<String, String>

    fun byTmdb(kind: VodKind, tmdbId: String): List<VodItem>

    fun byTitle(kind: VodKind, title: String): List<VodItem>

    fun item(playlistId: String, kind: VodKind, id: String): VodItem?

    // ------------------------------------------------------------------ maintenance

    /** Gives back space left empty by removed titles (see SqliteCompact on Android). */
    fun compact(): Long

    /**
     * Release years for titles imported before years were read from their names. A one-time fix:
     * done once, then remembered. Returns how many years were filled in.
     */
    fun fillMissingYears(): Int
}

/** Creates the platform's On Demand store: SQLite on Android, in-memory with cache snapshots on iOS. */
expect fun createOnDemandStore(): OnDemandStore

/**
 * Title cleaning and matching shared by both stores and the repository: provider decorations
 * (language / country / service tags, years in brackets, quality tags) are stripped for display,
 * and titles are reduced to lowercase letters and digits for searching and duplicate matching.
 */
object VodTitles {
    /** Lower case, letters and digits only, with years and quality tags taken out. */
    fun normalize(s: String): String = normalizeWords(s).joinToString("")

    private val PREFIX = Regex("""^(\[[^\]]*\]|\|[^|]*\||[A-Z]{2,4}\s*[-|:]\s+)+""")
    // Built once: building a pattern is slow, and these run for every title on screen.
    private val YEAR_IN_BRACKETS_TRAIL = Regex("""\s*\((19|20)\d{2}\)""")
    private val YEAR_AT_END = Regex("""\s*[-|]\s*(19|20)\d{2}\s*$""")
    private val QUALITY_AT_END = Regex("""(?i)\s*[\[(]?\b(4k|uhd|fhd|hd|sd|1080p|720p|2160p|hdr|multi|multi-?sub|vostfr|dub|sub)\b[\])]?\s*$""")
    private val YEAR_WORD = Regex("""(19|20)\d{2}""")
    private val YEAR_ANYWHERE = Regex("""\b(19|20)\d{2}\b""")
    private val YEAR_IN_BRACKETS = Regex("""\((19|20)\d{2}\)""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

    /** Cleaned titles already worked out, by provider title (the same names come up again and again). */
    private val displayTitles = boundedCache<String, String>(5_000)
    private val NOISE = Regex("""\b(4k|uhd|fhd|hd|sd|1080p|720p|2160p|multi|sub|dub|vostfr)\b""")

    @Volatile
    private var knownPrefixesValue: Set<String> = emptySet()

    /** Every provider's learned title tags, lower case. Clearing the display-title cache on change. */
    var knownPrefixes: Set<String>
        get() = knownPrefixesValue
        set(value) {
            knownPrefixesValue = value
            displayTitles.clear()
        }

    private val SEGMENT = Regex("""^\s*(.{1,30}?)\s*(?:\s[-–—|]\s|\s?\|\s?|:\s)""")

    /** The bit before the first separator, lower case, or null. */
    internal fun leadingSegment(name: String): String? =
        SEGMENT.find(name)?.groupValues?.get(1)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /**
     * Looks like a provider tag even without learning it: one short "word" (no spaces),
     * mostly capitals, digits or symbols, like "4K-D+", "4k-NF", "EN", "NF", "UHD-DV".
     * Real titles ("Spider-Man", "Mission: Impossible") don't fit.
     */
    private fun looksLikeTag(segment: String): Boolean {
        val t = segment.trim()
        if (t.length !in 2..12 || t.any { it.isWhitespace() }) return false
        if (t.all { it.isDigit() }) return false // "2001 - A Space Odyssey"
        val upper = t.count { it.isUpperCase() }
        val lower = t.count { it.isLowerCase() }
        return upper >= lower && t.any { it.isLetterOrDigit() }
    }

    private fun stripTags(s: String): String {
        var out = s.trim()
        repeat(3) {
            val m = SEGMENT.find(out) ?: return out
            val seg = m.groupValues[1].trim()
            if (seg.lowercase() in knownPrefixesValue || looksLikeTag(seg)) {
                val rest = out.substring(m.range.last + 1).trim()
                if (rest.isBlank()) return out
                out = rest
            } else return out
        }
        return out
    }

    fun displayTitle(s: String): String {
        displayTitles[s]?.let { return it }
        return cleanTitle(s).also { displayTitles[s] = it }
    }

    /**
     * Names written with dots instead of spaces, the way file names often are
     * ("EN-TOP -181.Mad.Max.Fury.Road.2015"): spaces back, a "TOP -181" list number in
     * front and the year at the end taken off, so it reads "Mad Max Fury Road" (the year is
     * still used for sorting). Other names are left as they are.
     */
    private fun undotted(s: String): String {
        if (DOTTED_WORDS.findAll(s).count() < 2 || s.count { it == ' ' } > s.count { it == '.' }) return s
        var t = s.replace(DOT_BETWEEN, " ").trim()
        t = t.replace(TOP_LIST_NUMBER, "").trim()
        val y = TRAILING_BARE_YEAR.find(t)
        if (y != null && t.substring(0, y.range.first).any { it.isLetter() }) t = t.substring(0, y.range.first).trim()
        return t.ifBlank { s }
    }
    private val DOTTED_WORDS = Regex("""[\p{L}\p{N}]\.[\p{L}]""")
    private val DOT_BETWEEN = Regex("""(?<=[\p{L}\p{N}])\.(?=[\p{L}\p{N}])""")
    private val TOP_LIST_NUMBER = Regex("""(?i)^\s*(?:[a-z]{2,4}\s*-\s*)?top\s*[-#]?\s*\d{0,4}\s*[-.:)]?\s*""")
    private val TRAILING_BARE_YEAR = Regex("""\s(?:19|20)\d{2}\s*$""")

    private fun cleanTitle(raw: String): String {
        val s = undotted(raw)
        var t = stripTags(s).replace(PREFIX, "")
            .replace(YEAR_IN_BRACKETS_TRAIL, "")
            .replace(YEAR_AT_END, "")
            .replace(QUALITY_AT_END, "")
            .trim()
        // More of the decorations other IPTV apps take off (OwnTV's title cleaner): flags,
        // tags in brackets ("[MULTI-SUB]", "(VOSTFR)"), release words anywhere ("WEB-DL",
        // "x265", "5.1"), and a capital language tag at the very end ("Movie FR").
        // Never down to nothing.
        val before = t
        t = t.replace(EMOJI_FLAG, " ")
            .replace(BRACKET_TAG) { m -> if (RELEASE_WORDS.containsMatchIn(m.value) || SHORT_CAPS.matches(m.value)) " " else m.value }
            .replace(RELEASE_WORDS, " ")
            .replace(TRAILING_LANG_TAG, "")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim('-', '–', '—', '|', ':', '.', '_', ' ')
        if (t.isBlank() || t.none { it.isLetterOrDigit() }) t = before
        return t.ifBlank { s.trim() }
    }

    // Regional indicator pairs (U+1F1E6..U+1F1FF), written as UTF-16 surrogates.
    private val EMOJI_FLAG = Regex("\uD83C[\uDDE6-\uDDFF]")
    private val BRACKET_TAG = Regex("""[\[{(][^\[\]{}()]*[\]})]""")
    private val SHORT_CAPS = Regex("""[\[{(]\s*[A-Z]{2,4}\s*[\]})]""")
    private val RELEASE_WORDS = Regex(
        "(?i)\\b(uhd|fhd|hevc|h\\.?265|h\\.?264|x265|x264|hdr10\\+?|hdr|dolby\\s+vision|atmos|" +
            "multi[- ]?subs?|multisub|dual[- ]?audio|remux|web[- ]?dl|webrip|bluray|blu-ray|bdrip|dvdrip|hdrip|" +
            "vostfr|vost|subbed|dubbed|dublado|legendado|truefrench|hdlight|" +
            "10bit|8bit|60fps|50fps|aac|e?ac3|dts|ddp|[257]\\.1|hdtc|hdcam|camrip|1080p|720p|2160p|480p)\\b"
    )
    private val TRAILING_LANG_TAG = Regex("""\s+(?:FR|EN|DE|ES|PT|NL|PL|TR|AR|RU|LAT|SUB|DUB|MULTI)$""")
    private val MULTI_SPACE = Regex("""\s{2,}""")

    private val TRAILING_EXTRA = setOf("uk", "us", "usa", "au", "aus", "ca", "nz", "ie", "gb", "de", "fr", "es", "it", "nl")

    /**
     * The core of a title for loose matching: cleaned of provider tags, with a trailing year
     * or country tag dropped. "EN - Big Brother UK 2023" and "Big Brother (2023)" both
     * become "bigbrother" (the year is then compared separately).
     */
    fun coreKey(name: String): String {
        val words = normalizeWords(displayTitle(name)).toMutableList()
        while (words.size > 1) {
            val last = words.last()
            if (last in TRAILING_EXTRA || YEAR_WORD.matches(last)) words.removeAt(words.lastIndex) else break
        }
        return words.joinToString("")
    }

    /** A year in a provider title ("Big Brother UK 2023"), if any. */
    fun yearInTitle(name: String): Int? = YEAR_ANYWHERE.findAll(name).lastOrNull()?.value?.toIntOrNull()

    /** The latest believable release year (next year, for titles listed early). */
    fun latestYear(): Int =
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year + 1

    /**
     * A title's release year from its name, for sorting: only a year the provider added to
     * the name, in brackets ("Movie (2018)") or at the end ("Movie - 2018", "Movie 2018").
     * A number that's part of the title ("2038 Origin Unknown", "1917", "2001: A Space
     * Odyssey") isn't one, and neither is a year still to come.
     */
    fun releaseYearInName(name: String): Int? {
        val latest = latestYear()
        YEAR_IN_BRACKETS.findAll(name).lastOrNull()?.value?.trim('(', ')')?.toIntOrNull()
            ?.takeIf { it <= latest }?.let { return it }
        // At the end, after the title (quality tags like "4K" or "1080p" set aside).
        var rest = name.trim()
        repeat(3) { rest = rest.replace(QUALITY_AT_END, "").trim() }
        val m = TRAILING_YEAR.find(rest) ?: return null
        val before = rest.substring(0, m.range.first).trim()
        // Something has to come before it (a title that's only a year is a title).
        if (before.none { it.isLetter() }) return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it <= latest }
    }

    private val TRAILING_YEAR = Regex("""(?:^|[\s\-|:,.])((?:19|20)\d{2})\s*$""")

    fun normalizeWords(s: String): List<String> =
        s.replace(PREFIX, "")
            .replace(YEAR_IN_BRACKETS, " ")
            .lowercase()
            .replace(NOISE, " ")
            .split(NON_WORD)
            .filter { it.isNotBlank() }
}
