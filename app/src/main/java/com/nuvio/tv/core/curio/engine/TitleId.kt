package com.nuvio.tv.core.curio.engine

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Films and series. Anime is a series as far as identity goes. */
enum class TitleKind(val key: String) {
    Movie("movie"),
    Series("series");

    companion object {
        fun fromKey(value: String?): TitleKind? = entries.firstOrNull { it.key == value?.trim()?.lowercase() }
    }
}

/**
 * One identity per title. The canonical key is `movie:tt1234567` or `series:tt1234567`. When no IMDb id is
 * known it falls back to `movie:tmdb:123`, and anime TMDB does not have keeps `series:kitsu:123`.
 */
object TitleKeys {
    private val imdbPattern = Regex("""tt\d{5,}""")

    fun key(kind: TitleKind, id: String): String = "${kind.key}:${normalizeId(id)}"

    fun imdbKey(kind: TitleKind, imdb: String): String = "${kind.key}:${imdb.trim().lowercase()}"

    fun tmdbKey(kind: TitleKind, tmdb: Int): String = "${kind.key}:tmdb:$tmdb"

    fun isImdb(id: String): Boolean = imdbPattern.matches(id.trim().lowercase())

    /**
     * Lowercase and trimmed, with an episode suffix ("tt123:1:2") cut off: a show's id is the show, never
     * one of its episodes.
     */
    fun normalizeId(raw: String): String {
        val id = raw.trim().lowercase()
        if (id.isEmpty()) return id
        imdbPattern.find(id)?.let { if (id.startsWith(it.value)) return it.value }
        val parts = id.split(':')
        if (parts.size >= 2 && (parts[0] == "tmdb" || parts[0] == "kitsu")) return "${parts[0]}:${parts[1]}"
        return id
    }

    /** The id part of a key, e.g. `tt1375666` or `tmdb:27205`. */
    fun idOf(key: String): String = key.substringAfter(':', key)

    fun kindOf(key: String): TitleKind? = TitleKind.fromKey(key.substringBefore(':', ""))
}

/** What is known about a title's ids. [key] is canonical: IMDb when there is one. */
data class TitleRef(
    val kind: TitleKind,
    val imdb: String? = null,
    val tmdb: Int? = null,
    val other: String? = null,
) {
    val key: String
        get() = when {
            imdb != null -> TitleKeys.imdbKey(kind, imdb)
            tmdb != null -> TitleKeys.tmdbKey(kind, tmdb)
            other != null -> TitleKeys.key(kind, other)
            else -> "${kind.key}:unknown"
        }

    /** Every key this title can be known by, so a watched set catches it however an addon spelled it. */
    val aliases: Set<String>
        get() = buildSet {
            imdb?.let { add(TitleKeys.imdbKey(kind, it)) }
            tmdb?.let { add(TitleKeys.tmdbKey(kind, it)) }
            other?.let { add(TitleKeys.key(kind, it)) }
        }

    /** The id the details page opens with: IMDb when known, since every addon understands it. */
    val metaId: String
        get() = imdb ?: tmdb?.let { "tmdb:$it" } ?: other ?: ""
}

/** The ids a Kitsu anime maps to on other sites. Either may be missing. */
data class KitsuIds(val tmdb: Int?, val imdb: String?)

/** The lookups the resolver needs. Backed by TMDB (and the anime id list) in the app, by a table in tests. */
interface IdLookup {
    suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int?
    suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String?

    /** The TMDB and IMDb ids of the Kitsu title [kitsuId] (the number after "kitsu:"), or null when none is known. */
    suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? = null
}

/**
 * Maps any id an addon, Trakt or TMDB can hand over (tt, tmdb:, kitsu:) to one [TitleRef], and remembers
 * the answer on the device (`curio/aliases.json`) so a title is looked up once.
 */
class TitleIdResolver(
    private val lookup: IdLookup,
    private val aliasFile: File? = null,
) {
    private val imdbToTmdb = ConcurrentHashMap<String, Int>()
    private val tmdbToImdb = ConcurrentHashMap<String, String>()
    /** Kitsu ids already translated, by kind and id. Saved with the rest, so a title is looked up once. */
    private val kitsuIds = ConcurrentHashMap<String, KitsuIds>()
    /** Kitsu ids that had no answer this run: not asked again until the app restarts, but never saved. */
    private val kitsuMisses: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var loaded = false
    @Volatile private var dirty = false

    suspend fun resolve(kind: TitleKind, rawId: String): TitleRef? {
        val id = TitleKeys.normalizeId(rawId)
        if (id.isEmpty()) return null
        ensureLoaded()
        return when {
            TitleKeys.isImdb(id) -> {
                val tmdb = imdbToTmdb[kindKey(kind, id)] ?: lookup.imdbToTmdb(id, kind)?.also {
                    imdbToTmdb[kindKey(kind, id)] = it
                    tmdbToImdb[kindKey(kind, "tmdb:$it")] = id
                    dirty = true
                }
                TitleRef(kind, imdb = id, tmdb = tmdb)
            }
            id.startsWith("tmdb:") -> {
                val n = id.removePrefix("tmdb:").toIntOrNull() ?: return null
                val imdb = tmdbToImdb[kindKey(kind, id)] ?: lookup.tmdbToImdb(n, kind)?.lowercase()?.also {
                    tmdbToImdb[kindKey(kind, id)] = it
                    imdbToTmdb[kindKey(kind, it)] = n
                    dirty = true
                }
                TitleRef(kind, imdb = imdb, tmdb = n)
            }
            id.startsWith("kitsu:") -> resolveKitsu(kind, id)
            else -> TitleRef(kind, other = id)
        }
    }

    /**
     * A Kitsu anime is turned into its IMDb and TMDB ids when they can be found, so it is the same title as the one an
     * addon or Trakt names with those ids and TMDB can supply its facts. The Kitsu id stays on the ref as an alias, so
     * a watched or rated title spelled either way is found. With no answer it stays a Kitsu-only title.
     */
    private suspend fun resolveKitsu(kind: TitleKind, id: String): TitleRef {
        val ck = kindKey(kind, id)
        val ids = kitsuIds[ck]
            ?: if (ck in kitsuMisses) null else {
                lookup.kitsuToIds(id.removePrefix("kitsu:"), kind)
                    ?.takeIf { it.tmdb != null || it.imdb != null }
                    ?.also { kitsuIds[ck] = it; dirty = true }
                    ?: run { kitsuMisses += ck; null }
            }
        if (ids == null) return TitleRef(kind, other = id)
        val imdb = ids.imdb?.trim()?.lowercase()
            ?: ids.tmdb?.let { n ->
                tmdbToImdb[kindKey(kind, "tmdb:$n")] ?: lookup.tmdbToImdb(n, kind)?.lowercase()?.also {
                    tmdbToImdb[kindKey(kind, "tmdb:$n")] = it
                    imdbToTmdb[kindKey(kind, it)] = n
                    dirty = true
                }
            }
        return TitleRef(kind, imdb = imdb, tmdb = ids.tmdb, other = id)
    }

    /** Teaches the resolver a pair it learned somewhere else, such as a full TMDB record's external ids. */
    fun learn(kind: TitleKind, imdb: String?, tmdb: Int?) {
        if (imdb == null || tmdb == null) return
        val i = imdb.trim().lowercase()
        if (imdbToTmdb.put(kindKey(kind, i), tmdb) != tmdb) {
            tmdbToImdb[kindKey(kind, "tmdb:$tmdb")] = i
            dirty = true
        }
    }

    /** Writes the alias table if it changed. Cheap to call often. */
    @Synchronized
    fun flush() {
        val file = aliasFile ?: return
        if (!dirty) return
        runCatching {
            file.parentFile?.mkdirs()
            val lines = imdbToTmdb.entries.map { "${it.key}=${it.value}" } +
                kitsuIds.entries.map { "$KITSU_LINE${it.key}=${it.value.tmdb ?: "-"},${it.value.imdb ?: "-"}" }
            file.writeText(lines.joinToString("\n"))
            dirty = false
        }
    }

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val file = aliasFile ?: return
        runCatching {
            if (!file.exists()) return
            file.readLines().forEach { line ->
                val at = line.lastIndexOf('=')
                if (at <= 0) return@forEach
                if (line.startsWith(KITSU_LINE)) {
                    val parts = line.substring(at + 1).split(',')
                    if (parts.size == 2) {
                        val ids = KitsuIds(parts[0].toIntOrNull(), parts[1].takeIf { it != "-" })
                        if (ids.tmdb != null || ids.imdb != null) kitsuIds[line.substring(KITSU_LINE.length, at)] = ids
                    }
                    return@forEach
                }
                val k = line.substring(0, at)
                val n = line.substring(at + 1).toIntOrNull() ?: return@forEach
                imdbToTmdb[k] = n
                val kind = k.substringBefore('|')
                val imdb = k.substringAfter('|')
                tmdbToImdb["$kind|tmdb:$n"] = imdb
            }
        }
    }

    private fun kindKey(kind: TitleKind, id: String) = "${kind.key}|$id"

    private companion object {
        /** Starts the lines of the alias file that hold a translated Kitsu id. */
        const val KITSU_LINE = "K|"
    }
}
