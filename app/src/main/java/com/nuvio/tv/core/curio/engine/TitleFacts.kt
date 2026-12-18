package com.nuvio.tv.core.curio.engine

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class FactPerson(val id: Int, val name: String, val photo: String? = null)

/**
 * What Curio knows about one title, kept on the device so ranking never waits on a network call.
 *
 * A record is [partial] when it came from a discover or recommendations page: genres, votes, language
 * and artwork only. The full record (keywords, credits, certification) is fetched only for titles that
 * reach the top of a build.
 */
data class TitleFacts(
    val key: String,
    val kind: TitleKind,
    val tmdbId: Int,
    val imdbId: String? = null,
    val name: String,
    val year: Int? = null,
    val genres: List<Int> = emptyList(),
    val keywordIds: List<Int> = emptyList(),
    val keywordNames: List<String> = emptyList(),
    val directors: List<FactPerson> = emptyList(),
    val writers: List<FactPerson> = emptyList(),
    val cast: List<FactPerson> = emptyList(),
    val originalLanguage: String? = null,
    val countries: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val voteAverage: Float = 0f,
    val voteCount: Int = 0,
    val popularity: Float = 0f,
    val certification: String? = null,
    val collectionId: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val overview: String? = null,
    val adult: Boolean = false,
    val partial: Boolean = true,
    val fetchedAtMs: Long = 0L,
    val version: Int = FACTS_VERSION,
) {
    val ref: TitleRef get() = TitleRef(kind, imdb = imdbId, tmdb = tmdbId)

    /** The key a pick for this title is stored under: IMDb when known. */
    val canonicalKey: String get() = ref.key

    val isDocumentary: Boolean get() = Genres.DOCUMENTARY in genres

    /** Anime is Japanese animation, the way TMDB tags it, or a Kitsu-only title. */
    val isAnime: Boolean
        get() = (originalLanguage == "ja" && Genres.ANIMATION in genres) || key.contains(":kitsu:")

    val decade: Int? get() = year?.let { (it / 10) * 10 }
}

const val FACTS_VERSION = 1

/** TMDB's genre ids, which are stable, with the TV ones folded onto the film ones. */
object Genres {
    const val ACTION = 28
    const val ADVENTURE = 12
    const val ANIMATION = 16
    const val COMEDY = 35
    const val CRIME = 80
    const val DOCUMENTARY = 99
    const val DRAMA = 18
    const val FAMILY = 10751
    const val FANTASY = 14
    const val HISTORY = 36
    const val HORROR = 27
    const val MUSIC = 10402
    const val MYSTERY = 9648
    const val ROMANCE = 10749
    const val SCIFI = 878
    const val THRILLER = 53
    const val WAR = 10752
    const val WESTERN = 37

    private val names = mapOf(
        ACTION to "Action", ADVENTURE to "Adventure", ANIMATION to "Animation", COMEDY to "Comedy",
        CRIME to "Crime", DOCUMENTARY to "Documentary", DRAMA to "Drama", FAMILY to "Family",
        FANTASY to "Fantasy", HISTORY to "History", HORROR to "Horror", MUSIC to "Music",
        MYSTERY to "Mystery", ROMANCE to "Romance", SCIFI to "Sci-Fi", THRILLER to "Thriller",
        WAR to "War", WESTERN to "Western", 10770 to "TV Movie",
        10762 to "Kids", 10763 to "News", 10764 to "Reality", 10766 to "Soap", 10767 to "Talk",
    )

    /** TV genres that are two film genres in one. */
    private val folded = mapOf(
        10759 to listOf(ACTION, ADVENTURE),
        10765 to listOf(SCIFI, FANTASY),
        10768 to listOf(WAR),
    )

    /** Genre ids as one list in film terms, without repeats and without ids that carry no taste. */
    fun normalize(ids: Collection<Int>): List<Int> =
        ids.flatMap { folded[it] ?: listOf(it) }.filter { it in names }.distinct()

    fun name(id: Int): String? = names[id]

    fun idOf(name: String): Int? = names.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.key

    /** Genres that say little about taste on their own. */
    val bland: Set<Int> = setOf(10770)
}

/**
 * The on-device table of [TitleFacts], in [dir] (`filesDir/curio/facts/`). Records are spread over 16 files
 * by TMDB id so a save rewrites a sixteenth of the data, not all of it.
 */
class TitleFactsStore(
    private val dir: File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val gson = Gson()
    private val byKey = ConcurrentHashMap<String, TitleFacts>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val dirtyShards = java.util.Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
    @Volatile private var loaded = false

    /** Every id the same title can be stored by points at one record. */
    fun get(key: String): TitleFacts? {
        ensureLoaded()
        return byKey[key]
    }

    fun get(ref: TitleRef): TitleFacts? {
        ensureLoaded()
        for (alias in ref.aliases) byKey[alias]?.let { return it }
        return null
    }

    fun size(): Int {
        ensureLoaded()
        return byKey.values.distinctBy { it.key }.size
    }

    /** Stores [facts] under its own key and under every alias, never replacing a full record with a partial. */
    fun put(facts: TitleFacts) {
        ensureLoaded()
        val existing = get(facts.ref)
        if (existing != null && !existing.partial && facts.partial) return
        val stamped = if (facts.fetchedAtMs == 0L) facts.copy(fetchedAtMs = clock()) else facts
        for (alias in stamped.ref.aliases + stamped.key) byKey[alias] = stamped
        failedAt.remove(stamped.key)
        dirtyShards += shardOf(stamped.tmdbId)
    }

    fun markFailed(key: String) {
        failedAt[key] = clock()
    }

    /** Whether a full record should be fetched: none yet, a partial one, a stale one, or a retry that is due. */
    fun needsFull(ref: TitleRef): Boolean {
        val existing = get(ref)
        if (existing == null || existing.partial) {
            val failed = failedAt[ref.key] ?: return true
            return clock() - failed >= RETRY_AFTER_MS
        }
        return clock() - existing.fetchedAtMs >= REFRESH_AFTER_MS
    }

    /** Writes the shards that changed. */
    @Synchronized
    fun flush() {
        val folder = dir ?: return
        val shards = dirtyShards.toList()
        if (shards.isEmpty()) return
        runCatching {
            folder.mkdirs()
            shards.forEach { shard ->
                val rows = byKey.values.distinctBy { it.key }.filter { shardOf(it.tmdbId) == shard }
                File(folder, "facts_$shard.json").writeText(gson.toJson(rows))
                dirtyShards.remove(shard)
            }
        }
    }

    /** Forgets everything in memory and on disk. Used when a profile is removed. */
    @Synchronized
    fun clear() {
        byKey.clear()
        failedAt.clear()
        dir?.listFiles()?.forEach { it.delete() }
    }

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val folder = dir ?: return
        val type = object : TypeToken<List<TitleFacts>>() {}.type
        runCatching {
            folder.listFiles { f -> f.name.startsWith("facts_") }?.forEach { file ->
                val rows: List<TitleFacts>? = runCatching { gson.fromJson<List<TitleFacts>>(file.readText(), type) }.getOrNull()
                rows?.filter { it.version == FACTS_VERSION }?.forEach { facts ->
                    for (alias in facts.ref.aliases + facts.key) byKey[alias] = facts
                }
            }
        }
    }

    private fun shardOf(tmdbId: Int): Int = (tmdbId and 0x7fffffff) % SHARDS

    companion object {
        const val SHARDS = 16
        const val REFRESH_AFTER_MS = 90L * 24 * 3600 * 1000
        const val RETRY_AFTER_MS = 12L * 3600 * 1000
    }
}
