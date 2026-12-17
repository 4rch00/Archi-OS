package com.nuvio.app.livetv.ondemand

import com.nuvio.app.livetv.platform.LiveTvCacheFiles
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Catalog snapshot (titles, categories, learned prefixes) and poster cache snapshots. */
private const val CATALOG_FILE = "on_demand_catalog.json"
private const val POSTERS_FILE = "on_demand_posters.json"
private const val SNAPSHOT_VERSION = 1

private val onDemandJson = Json { isLenient = true; ignoreUnknownKeys = true }

actual fun createOnDemandStore(): OnDemandStore = IosOnDemandStore()

internal actual fun readLegacyVodResumeEntries(): Map<String, String> = emptyMap()

internal actual fun clearLegacyVodResumeEntries() = Unit

private data class ItemKey(val playlistId: String, val kindKey: String, val id: String)

private data class CategoryKey(val playlistId: String, val kindKey: String, val id: String)

private data class StoredItem(
    val playlistId: String,
    val kind: VodKind,
    val id: String,
    val name: String,
    val norm: String,
    val icon: String?,
    val categoryId: String,
    val ext: String?,
    val tmdbId: String?,
    val year: Int?,
    val rating: String?,
    val addedSec: Long,
    val genre: String?,
    val url: String?,
    val rowId: Long,
    /** Fingerprint of the item as last imported (same idea as Android's `h` column). */
    val h: Long
) {
    fun toVod(copies: Int = 1): VodItem = VodItem(
        playlistId = playlistId,
        kind = kind,
        id = id,
        name = name,
        icon = icon,
        categoryId = categoryId,
        ext = ext,
        tmdbId = tmdbId,
        year = year,
        rating = rating,
        addedSec = addedSec,
        genre = genre,
        copies = copies,
        url = url
    )
}

private data class StoredCategory(
    val playlistId: String,
    val kind: VodKind,
    val id: String,
    val name: String,
    val position: Int
)

private data class PosterEntry(val poster: String, val checked: Long, val title: String?)

private data class PosterFixEntry(val title: String, val year: Int?)

private data class Row(val rep: StoredItem, val copies: Int, val minRowId: Long)

private enum class Fallback { ROWID, NEWEST, LENGTH }

/**
 * In-memory multi-platform On Demand store for iOS (no SQLite).
 *
 * Titles, categories and learned provider tags are held in maps and mirrored to
 * `on_demand_catalog.json` in the Live TV cache folder after every catalog change; the poster
 * cache and "Fix poster" names are written to `on_demand_posters.json`. Both snapshots are
 * loaded lazily on first use. All access goes through one [SynchronizedObject] lock.
 *
 * Reading/sorting follows the Android SQLite store's rules (merge duplicates, sort orders,
 * search ranking, category counts, version lookup, genre tally) closely enough for the app's
 * screens and "Watch On Demand" lookups.
 */
private class IosOnDemandStore : OnDemandStore {
    private val lock = SynchronizedObject()

    private var loaded = false
    private var nextRowId = 1L
    private var yearsFilled = false
    private var lastChangesValue: Pair<Int, Int> = 0 to 0

    private val itemMap = HashMap<ItemKey, StoredItem>()
    private val categoryMap = HashMap<CategoryKey, StoredCategory>()
    private val prefixMap = HashMap<String, Set<String>>()
    private val posterMap = HashMap<String, PosterEntry>()
    private val posterFixMap = HashMap<String, PosterFixEntry>()

    override val lastChanges: Pair<Int, Int>
        get() = synchronized(lock) {
            ensureLoadedLocked()
            lastChangesValue
        }

    // ------------------------------------------------------------------ persistence

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        loadCatalogLocked()
        loadPostersLocked()
        applyKnownPrefixesLocked()
    }

    private fun loadCatalogLocked() {
        val text = runCatching { LiveTvCacheFiles.read(CATALOG_FILE) }.getOrNull()
        if (text.isNullOrBlank()) return
        runCatching { parseCatalogLocked(text) }.onFailure {
            // A damaged cache snapshot is ignored rather than crashing On Demand.
            itemMap.clear()
            categoryMap.clear()
            prefixMap.clear()
            nextRowId = 1L
            yearsFilled = false
        }
    }

    private fun parseCatalogLocked(text: String) {
        val root = onDemandJson.parseToJsonElement(text) as? JsonObject ?: return
        yearsFilled = root.stringValue("yearsFilled") == "true"
        (root["prefixes"] as? JsonObject)?.forEach { (pl, element) ->
            val arr = element as? JsonArray ?: return@forEach
            val set = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { p -> p.isNotEmpty() } }.toSet()
            if (set.isNotEmpty()) prefixMap[pl] = set
        }
        categoryMap.clear()
        (root["categories"] as? JsonArray)?.forEach { element ->
            val o = element as? JsonObject ?: return@forEach
            val pl = o.stringValue("pl") ?: return@forEach
            val kind = kindOf(o.stringValue("k") ?: return@forEach)
            val id = o.stringValue("id") ?: return@forEach
            val name = o.stringValue("name") ?: return@forEach
            val position = o.stringValue("pos")?.toIntOrNull() ?: 0
            categoryMap[CategoryKey(pl, kind.key, id)] = StoredCategory(pl, kind, id, name, position)
        }
        itemMap.clear()
        var maxRow = 0L
        (root["items"] as? JsonArray)?.forEach { element ->
            val o = element as? JsonObject ?: return@forEach
            val pl = o.stringValue("pl") ?: return@forEach
            val kind = kindOf(o.stringValue("k") ?: return@forEach)
            val id = o.stringValue("id") ?: return@forEach
            val name = o.stringValue("n") ?: return@forEach
            val row = o.stringValue("row")?.toLongOrNull() ?: (maxRow + 1)
            if (row > maxRow) maxRow = row
            val item = VodItem(
                playlistId = pl,
                kind = kind,
                id = id,
                name = name,
                icon = o.stringValue("ic"),
                categoryId = o.stringValue("cat").orEmpty(),
                ext = o.stringValue("ext"),
                tmdbId = o.stringValue("tmdb"),
                year = o.stringValue("y")?.toIntOrNull(),
                rating = o.stringValue("r"),
                addedSec = o.stringValue("a")?.toLongOrNull() ?: 0L,
                genre = o.stringValue("g"),
                url = o.stringValue("u")
            )
            itemMap[ItemKey(pl, kind.key, id)] = StoredItem(
                playlistId = pl,
                kind = kind,
                id = id,
                name = name,
                norm = VodTitles.normalize(name),
                icon = item.icon,
                categoryId = item.categoryId,
                ext = item.ext,
                tmdbId = item.tmdbId,
                year = item.year,
                rating = item.rating,
                addedSec = item.addedSec,
                genre = item.genre,
                url = item.url,
                rowId = row,
                h = o.stringValue("h")?.toLongOrNull() ?: fingerprint(item)
            )
        }
        nextRowId = maxOf(root.stringValue("nextRowId")?.toLongOrNull() ?: 1L, maxRow + 1)
    }

    private fun persistCatalogLocked() {
        val json = buildJsonObject {
            put("version", SNAPSHOT_VERSION)
            put("nextRowId", nextRowId)
            put("yearsFilled", yearsFilled)
            put("prefixes", buildJsonObject {
                prefixMap.forEach { (pl, set) ->
                    put(pl, buildJsonArray { set.forEach { add(JsonPrimitive(it)) } })
                }
            })
            put("categories", buildJsonArray {
                categoryMap.values.forEach { c ->
                    add(buildJsonObject {
                        put("pl", c.playlistId)
                        put("k", c.kind.key)
                        put("id", c.id)
                        put("name", c.name)
                        put("pos", c.position)
                    })
                }
            })
            put("items", buildJsonArray {
                itemMap.values.forEach { item ->
                    add(buildJsonObject {
                        put("pl", item.playlistId)
                        put("k", item.kind.key)
                        put("id", item.id)
                        put("n", item.name)
                        putNullable("ic", item.icon)
                        put("cat", item.categoryId)
                        putNullable("ext", item.ext)
                        putNullable("tmdb", item.tmdbId)
                        putNullableInt("y", item.year)
                        putNullable("r", item.rating)
                        put("a", item.addedSec)
                        putNullable("g", item.genre)
                        putNullable("u", item.url)
                        put("row", item.rowId)
                        put("h", item.h)
                    })
                }
            })
        }.toString()
        runCatching { LiveTvCacheFiles.write(CATALOG_FILE, json) }
    }

    private fun loadPostersLocked() {
        val text = runCatching { LiveTvCacheFiles.read(POSTERS_FILE) }.getOrNull()
        if (text.isNullOrBlank()) return
        runCatching { parsePostersLocked(text) }.onFailure {
            posterMap.clear()
            posterFixMap.clear()
        }
    }

    private fun parsePostersLocked(text: String) {
        val root = onDemandJson.parseToJsonElement(text) as? JsonObject ?: return
        posterMap.clear()
        (root["posters"] as? JsonObject)?.forEach { (uid, element) ->
            val o = element as? JsonObject ?: return@forEach
            posterMap[uid] = PosterEntry(
                poster = o.stringValue("p").orEmpty(),
                checked = o.stringValue("c")?.toLongOrNull() ?: 0L,
                title = o.stringValue("t")
            )
        }
        posterFixMap.clear()
        (root["fixes"] as? JsonObject)?.forEach { (uid, element) ->
            val o = element as? JsonObject ?: return@forEach
            val title = o.stringValue("t") ?: return@forEach
            posterFixMap[uid] = PosterFixEntry(title, o.stringValue("y")?.toIntOrNull())
        }
    }

    private fun persistPostersLocked() {
        val json = buildJsonObject {
            put("version", SNAPSHOT_VERSION)
            put("posters", buildJsonObject {
                posterMap.forEach { (uid, entry) ->
                    put(uid, buildJsonObject {
                        put("p", entry.poster)
                        put("c", entry.checked)
                        putNullable("t", entry.title)
                    })
                }
            })
            put("fixes", buildJsonObject {
                posterFixMap.forEach { (uid, entry) ->
                    put(uid, buildJsonObject {
                        put("t", entry.title)
                        putNullableInt("y", entry.year)
                    })
                }
            })
        }.toString()
        runCatching { LiveTvCacheFiles.write(POSTERS_FILE, json) }
    }

    private fun applyKnownPrefixesLocked() {
        val set = HashSet<String>()
        prefixMap.values.forEach { set.addAll(it) }
        VodTitles.knownPrefixes = set
    }

    // ------------------------------------------------------------------ provider title tags

    override fun learnPrefixes(playlistId: String) {
        synchronized(lock) {
            ensureLoadedLocked()
            val counts = HashMap<String, Int>()
            var total = 0
            for (item in itemMap.values) {
                if (item.playlistId != playlistId) continue
                total++
                VodTitles.leadingSegment(item.name)?.let { counts[it] = (counts[it] ?: 0) + 1 }
            }
            val threshold = maxOf(15, total / 500)
            val learned = counts.filter { (seg, n) -> n >= threshold && seg.split(' ').size <= 4 }.keys
            if (learned.isEmpty()) prefixMap.remove(playlistId) else prefixMap[playlistId] = learned.toSet()
            applyKnownPrefixesLocked()
            persistCatalogLocked()
        }
    }

    override fun hasLearnedPrefixes(playlistId: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        prefixMap[playlistId]?.isNotEmpty() == true
    }

    override fun loadPrefixes() {
        synchronized(lock) {
            ensureLoadedLocked()
            applyKnownPrefixesLocked()
        }
    }

    // ------------------------------------------------------------------ poster cache / fixes

    override fun posterFix(uid: String): Pair<String, Int?>? = synchronized(lock) {
        ensureLoadedLocked()
        posterFixMap[uid]?.let { it.title to it.year }
    }

    override fun setPosterFix(uid: String, title: String, year: Int?) {
        synchronized(lock) {
            ensureLoadedLocked()
            if (title.isBlank()) posterFixMap.remove(uid) else posterFixMap[uid] = PosterFixEntry(title.trim(), year)
            posterMap.remove(uid)
            persistPostersLocked()
        }
    }

    override fun cachedPoster(uid: String): Pair<String, Long>? = synchronized(lock) {
        ensureLoadedLocked()
        posterMap[uid]?.let { it.poster to it.checked }
    }

    override fun cachePoster(uid: String, poster: String?, title: String?) {
        synchronized(lock) {
            ensureLoadedLocked()
            posterMap[uid] = PosterEntry(
                poster = poster ?: "",
                checked = Clock.System.now().toEpochMilliseconds(),
                title = title
            )
            persistPostersLocked()
        }
    }

    override fun cachedTitle(uid: String): String? = synchronized(lock) {
        ensureLoadedLocked()
        posterMap[uid]?.title
    }

    override fun categoryName(playlistId: String, kind: VodKind, id: String): String? = synchronized(lock) {
        ensureLoadedLocked()
        categoryMap[CategoryKey(playlistId, kind.key, id)]?.name
    }

    // ------------------------------------------------------------------ writing

    override fun replace(
        playlistId: String,
        kind: VodKind,
        categories: List<Pair<String, String>>,
        items: Sequence<VodItem>
    ): Int = synchronized(lock) {
        ensureLoadedLocked()
        val existing = HashMap<String, StoredItem>()
        for (item in itemMap.values) {
            if (item.playlistId == playlistId && item.kind == kind) existing[item.id] = item
        }
        var count = 0
        var written = 0
        var removed = 0
        categoryMap.keys.filter { it.playlistId == playlistId && it.kindKey == kind.key }.forEach { categoryMap.remove(it) }
        categories.forEachIndexed { i, (id, name) ->
            categoryMap[CategoryKey(playlistId, kind.key, id)] = StoredCategory(playlistId, kind, id, name, i)
        }
        val seen = HashSet<String>()
        for (item in items) {
            count++
            seen.add(item.id)
            val h = fingerprint(item)
            val old = existing[item.id]
            if (old != null && old.h == h) continue // unchanged
            val rowId = nextRowId++
            val stored = StoredItem(
                playlistId = playlistId,
                kind = kind,
                id = item.id,
                name = item.name,
                norm = VodTitles.normalize(item.name),
                icon = item.icon,
                categoryId = item.categoryId,
                ext = item.ext,
                tmdbId = item.tmdbId,
                year = item.year,
                rating = item.rating,
                addedSec = item.addedSec,
                genre = item.genre,
                url = item.url,
                rowId = rowId,
                h = h
            )
            itemMap[ItemKey(playlistId, kind.key, item.id)] = stored
            existing[item.id] = stored // a title listed twice is written once
            written++
        }
        // Titles the provider no longer lists.
        if (existing.size > seen.size) {
            for (id in existing.keys) {
                if (id !in seen) {
                    if (itemMap.remove(ItemKey(playlistId, kind.key, id)) != null) removed++
                }
            }
        }
        lastChangesValue = written to removed
        persistCatalogLocked()
        count
    }

    override fun removeExcept(keepPlaylistIds: Set<String>): Set<String> = synchronized(lock) {
        ensureLoadedLocked()
        val existing = HashSet<String>()
        for (item in itemMap.values) existing += item.playlistId
        for (category in categoryMap.values) existing += category.playlistId
        val dropped = existing - keepPlaylistIds
        if (dropped.isNotEmpty()) {
            itemMap.keys.filter { it.playlistId in dropped }.forEach { itemMap.remove(it) }
            categoryMap.keys.filter { it.playlistId in dropped }.forEach { categoryMap.remove(it) }
            persistCatalogLocked()
        }
        dropped
    }

    // ------------------------------------------------------------------ genres

    override fun needingGenres(limit: Int): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        val candidates = itemMap.values
            .filter { it.genre == null && it.tmdbId != null }
            .sortedWith(compareByDescending<StoredItem> { it.addedSec }.thenBy { it.rowId })
        val picked = if (limit < 0) candidates else candidates.take(limit)
        picked.map { it.toVod() }
    }

    override fun countNeedingGenres(): Int = synchronized(lock) {
        ensureLoadedLocked()
        itemMap.values.count { it.genre == null && it.tmdbId != null }
    }

    override fun setGenre(item: VodItem, genres: String) {
        synchronized(lock) {
            ensureLoadedLocked()
            val key = ItemKey(item.playlistId, item.kind.key, item.id)
            val old = itemMap[key] ?: return@synchronized
            if (old.genre != null) return@synchronized
            // Like Android's UPDATE, this doesn't change the import fingerprint (h).
            itemMap[key] = old.copy(genre = genres)
            persistCatalogLocked()
        }
    }

    override fun fillGenre(item: VodItem, genres: String) {
        synchronized(lock) {
            ensureLoadedLocked()
            val key = ItemKey(item.playlistId, item.kind.key, item.id)
            val old = itemMap[key] ?: return@synchronized
            if (!old.genre.isNullOrEmpty()) return@synchronized
            itemMap[key] = old.copy(genre = genres)
            persistCatalogLocked()
        }
    }

    override fun genres(kind: VodKind): List<Pair<String, Int>> = synchronized(lock) {
        ensureLoadedLocked()
        val counts = HashMap<String, Int>()
        val display = HashMap<String, String>()
        val ordered = itemMap.values
            .filter { it.kind == kind && !it.genre.isNullOrEmpty() }
            .sortedBy { it.rowId }
        for (item in ordered) {
            val genre = item.genre ?: continue
            val tokens = genre.split(',', '/', '|', '&', ';')
                .map { it.trim() }
                .filter { it.length in 2..30 }
                .distinct()
            for (g in tokens) {
                val k = g.lowercase()
                counts[k] = (counts[k] ?: 0) + 1
                if (k !in display) display[k] = g.replaceFirstChar { ch -> ch.uppercase() }
            }
        }
        counts.entries.filter { it.value >= 3 }.sortedByDescending { it.value }.map { display[it.key]!! to it.value }
    }

    // ------------------------------------------------------------------ reading

    override fun hasAny(): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        itemMap.isNotEmpty()
    }

    override fun count(kind: VodKind): Int = synchronized(lock) {
        ensureLoadedLocked()
        itemMap.values.count { it.kind == kind }
    }

    override fun categories(kind: VodKind): List<VodCategory> = synchronized(lock) {
        ensureLoadedLocked()
        val counts = HashMap<Pair<String, String>, Int>()
        for (item in itemMap.values) {
            if (item.kind != kind) continue
            val key = item.playlistId to item.categoryId
            counts[key] = (counts[key] ?: 0) + 1
        }
        categoryMap.values
            .filter { it.kind == kind }
            .sortedWith(compareBy<StoredCategory> { it.playlistId }.thenBy { it.position })
            .mapNotNull { c ->
                val n = counts[c.playlistId to c.id] ?: 0
                if (n > 0) VodCategory(c.playlistId, kind, c.id, c.name, n) else null
            }
    }

    override fun items(
        kind: VodKind,
        category: VodCategory?,
        excludeCategories: Set<String>,
        newestFirst: Boolean,
        limit: Int,
        offset: Int,
        sort: VodSort,
        genre: String?,
        merge: Boolean,
        seed: Long
    ): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        val excluded = ArrayList<Pair<String, String>>()
        for (uid in excludeCategories) {
            val parts = uid.split(':', limit = 3)
            if (parts.size == 3 && parts[0] == kind.key) excluded += parts[1] to parts[2]
        }
        val filtered = itemMap.values.filter { item ->
            if (item.kind != kind) return@filter false
            if (genre != null && item.genre?.contains(genre, ignoreCase = true) != true) return@filter false
            if (category != null && (item.playlistId != category.playlistId || item.categoryId != category.id)) return@filter false
            if (excluded.any { it.first == item.playlistId && it.second == item.categoryId }) return@filter false
            true
        }
        val rows = groupRows(filtered, merge)
        val fallback = if (newestFirst) Fallback.NEWEST else Fallback.ROWID
        val sorted = rows.sortedWith(Comparator { a, b -> compareRows(a, b, sort, seed, fallback, starts = null) })
        val start = offset.coerceAtLeast(0)
        if (start >= sorted.size) return@synchronized emptyList()
        val page = if (limit < 0) sorted.subList(start, sorted.size) else sorted.subList(start, minOf(sorted.size, start + limit))
        page.map { it.rep.toVod(it.copies) }
    }

    override fun search(
        kind: VodKind,
        text: String,
        excludeCategories: Set<String>,
        limit: Int,
        sort: VodSort,
        merge: Boolean,
        signal: VodSearchSignal?
    ): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        if (signal?.isCanceled == true) return@synchronized emptyList()
        val words = VodTitles.normalizeWords(text)
        if (words.isEmpty()) return@synchronized emptyList()
        val all = itemMap.values.filter { it.kind == kind }
        val joined = words.joinToString("")
        val upper = joined + "\uFFFF"
        val starts = all
            .filter { it.norm >= joined && it.norm < upper }
            .sortedWith(compareBy<StoredItem> { it.norm }.thenBy { it.rowId })
            .take(1500)
            .map { it.rowId }
        val startsSet = starts.toHashSet()
        val anywhere = all
            .filter { item -> words.all { item.norm.contains(it) } }
            .sortedBy { it.rowId }
            .take(4000)
            .map { it.rowId }
        if (starts.isEmpty() && anywhere.isEmpty()) return@synchronized emptyList()
        val ids = LinkedHashSet<Long>()
        ids.addAll(starts)
        ids.addAll(anywhere)
        val byRow = HashMap<Long, StoredItem>()
        for (item in all) if (item.rowId in ids) byRow[item.rowId] = item
        val candidates = ids.mapNotNull { byRow[it] }
        if (signal?.isCanceled == true) return@synchronized emptyList()
        val rows = groupRows(candidates, merge)
        val firstStarts = if (sort == VodSort.DEFAULT && starts.isNotEmpty()) startsSet else null
        val sorted = rows.sortedWith(Comparator { a, b -> compareRows(a, b, sort, 1L, Fallback.LENGTH, firstStarts) })
        val limited = if (limit < 0) sorted else sorted.take(limit)
        limited.map { it.rep.toVod(it.copies) }
            .filter { "${it.kind.key}:${it.playlistId}:${it.categoryId}" !in excludeCategories }
    }

    override fun versions(item: VodItem): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        val result = if (!item.tmdbId.isNullOrBlank()) {
            itemMap.values.filter { it.kind == item.kind && it.tmdbId == item.tmdbId }
        } else {
            val norm = VodTitles.normalize(item.name)
            val year = item.year ?: 0
            itemMap.values.filter {
                it.kind == item.kind && it.tmdbId.isNullOrEmpty() && it.norm == norm && (it.year ?: 0) == year
            }
        }
        result.sortedBy { it.rowId }.map { it.toVod() }
    }

    override fun categoryNames(playlistId: String, kind: VodKind): Map<String, String> = synchronized(lock) {
        ensureLoadedLocked()
        val out = HashMap<String, String>()
        for (c in categoryMap.values) {
            if (c.playlistId == playlistId && c.kind == kind) out[c.id] = c.name
        }
        out
    }

    override fun byTmdb(kind: VodKind, tmdbId: String): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        itemMap.values.filter { it.kind == kind && it.tmdbId == tmdbId }.sortedBy { it.rowId }.map { it.toVod() }
    }

    override fun byTitle(kind: VodKind, title: String): List<VodItem> = synchronized(lock) {
        ensureLoadedLocked()
        val norm = VodTitles.normalize(title)
        itemMap.values.filter { it.kind == kind && it.norm == norm }.sortedBy { it.rowId }.map { it.toVod() }
    }

    override fun item(playlistId: String, kind: VodKind, id: String): VodItem? = synchronized(lock) {
        ensureLoadedLocked()
        itemMap[ItemKey(playlistId, kind.key, id)]?.toVod()
    }

    // ------------------------------------------------------------------ maintenance

    override fun compact(): Long = 0L

    override fun fillMissingYears(): Int = synchronized(lock) {
        ensureLoadedLocked()
        if (yearsFilled) return@synchronized 0
        var changed = 0
        for (key in itemMap.keys.toList()) {
            val item = itemMap[key] ?: continue
            if (item.year != null) continue
            val year = VodTitles.releaseYearInName(item.name) ?: continue
            // Like Android's UPDATE, don't touch the stored fingerprint (h).
            itemMap[key] = item.copy(year = year)
            changed++
        }
        yearsFilled = true
        persistCatalogLocked()
        changed
    }

    // ------------------------------------------------------------------ helpers

    private fun groupRows(list: List<StoredItem>, merge: Boolean): List<Row> {
        if (!merge) return list.map { Row(it, 1, it.rowId) }
        val groups = LinkedHashMap<String, MutableList<StoredItem>>()
        for (item in list.sortedBy { it.rowId }) {
            val key = if (!item.tmdbId.isNullOrEmpty()) "t${item.tmdbId}" else "n${item.norm}|${item.year ?: ""}"
            val group = groups[key]
            if (group != null) group.add(item) else groups[key] = arrayListOf(item)
        }
        return groups.values.map { group ->
            val rep = group.minByOrNull { it.rowId }!!
            Row(rep, group.size, rep.rowId)
        }
    }

    private fun compareRows(a: Row, b: Row, sort: VodSort, seed: Long, fallback: Fallback, starts: Set<Long>?): Int {
        if (starts != null) {
            val sa = if (a.rep.rowId in starts) 1 else 0
            val sb = if (b.rep.rowId in starts) 1 else 0
            if (sa != sb) return sb.compareTo(sa)
        }
        var c = 0
        when (sort) {
            VodSort.DEFAULT -> when (fallback) {
                Fallback.ROWID -> c = a.minRowId.compareTo(b.minRowId)
                Fallback.NEWEST -> c = b.rep.addedSec.compareTo(a.rep.addedSec)
                Fallback.LENGTH -> c = a.rep.name.length.compareTo(b.rep.name.length)
            }
            VodSort.NAME_AZ -> c = a.rep.norm.compareTo(b.rep.norm)
            VodSort.NAME_ZA -> c = b.rep.norm.compareTo(a.rep.norm)
            VodSort.NEWEST -> {
                c = (if (a.rep.year == null) 1 else 0).compareTo(if (b.rep.year == null) 1 else 0)
                if (c == 0) c = (b.rep.year ?: 0).compareTo(a.rep.year ?: 0)
                if (c == 0) c = b.rep.addedSec.compareTo(a.rep.addedSec)
            }
            VodSort.OLDEST -> {
                c = (if (a.rep.year == null) 1 else 0).compareTo(if (b.rep.year == null) 1 else 0)
                if (c == 0) c = (a.rep.year ?: 0).compareTo(b.rep.year ?: 0)
                if (c == 0) c = a.rep.addedSec.compareTo(b.rep.addedSec)
            }
            VodSort.RECENTLY_ADDED -> c = b.rep.addedSec.compareTo(a.rep.addedSec)
            VodSort.RATING -> {
                val ra = ratingValue(a.rep.rating)
                val rb = ratingValue(b.rep.rating)
                c = (if (ra == null) 1 else 0).compareTo(if (rb == null) 1 else 0)
                if (c == 0 && ra != null && rb != null) c = rb.compareTo(ra)
                if (c == 0) c = a.rep.norm.compareTo(b.rep.norm)
            }
            VodSort.SHUFFLE -> {
                val clamped = seed.coerceIn(1, 2_000_000_000L)
                val ha = (a.rep.rowId * 1103515245L + clamped) % 2147483647L
                val hb = (b.rep.rowId * 1103515245L + clamped) % 2147483647L
                c = ha.compareTo(hb)
            }
        }
        if (c == 0) c = a.minRowId.compareTo(b.minRowId)
        return c
    }

    private fun ratingValue(r: String?): Double? {
        if (r.isNullOrEmpty()) return null
        val v = r.trim().toDoubleOrNull() ?: 0.0
        return if (v <= 0.0) null else v
    }
}

private fun kindOf(key: String): VodKind = if (key == VodKind.SERIES.key) VodKind.SERIES else VodKind.MOVIE

private fun fingerprint(it: VodItem): Long {
    var h = 1125899906842597L
    for (s in arrayOf(it.name, it.icon, it.categoryId, it.ext, it.tmdbId, it.year?.toString(), it.rating, it.addedSec.toString(), it.genre, it.url)) {
        h = 31 * h + (s?.hashCode() ?: 7)
    }
    return if (h == 0L) 1L else h
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObjectBuilder.putNullable(key: String, value: String?) {
    put(key, value?.let { JsonPrimitive(it) } ?: JsonNull)
}

private fun JsonObjectBuilder.putNullableInt(key: String, value: Int?) {
    put(key, value?.let { JsonPrimitive(it) } ?: JsonNull)
}
