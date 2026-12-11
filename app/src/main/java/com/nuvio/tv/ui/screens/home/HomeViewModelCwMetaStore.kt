package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent store of Continue Watching meta summaries.
 *
 * CW meta used to live only in memory, so every cold start re-asked the add-ons for every
 * CW item (up to 16 attempts of 6s each per item in the worst case) before the row could
 * settle. Summaries are now kept on disk, keyed with the context they were fetched under
 * (profile, locale, external-meta mode): a different profile — or a locale/mode change —
 * simply misses and refetches. Expiry follows the summary itself: a series with an
 * upcoming episode is rechecked by then (at most 6h), a movie lasts 30 days, anything
 * else a week. Saves are debounced; the whole map is one small JSON file.
 *
 * The file is written and read with explicit JSON code, never Gson reflection over the
 * summary classes: release R8 is allowed to strip generic field signatures (it dropped
 * the `List<CwVideoSummary>` signature on `videos`), which silently turns restored
 * episodes into generic maps. Hand-built objects cannot lose their types that way.
 * The wrapper carries a schema version; anything unreadable or from another version
 * is discarded and refetched, never trusted.
 */
internal object CwMetaStore {
    private const val TAG = "CwMetaStore"
    private const val FILE_NAME = "cw_meta_store.json"
    private const val SAVE_DEBOUNCE_MS = 5_000L
    private const val MAX_ENTRIES = 2_000
    private const val SCHEMA_VERSION = 1

    private val gson = Gson()
    private val entries = ConcurrentHashMap<String, Entry>()
    private val loadLock = Any()
    @Volatile private var loaded = false
    @Volatile private var saveJob: Job? = null

    internal class Entry(val context: String, val expiresAtMs: Long, val summary: CwMetaSummary)

    fun loadOnce(context: Context) {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            loaded = true
            val file = File(context.filesDir, FILE_NAME)
            val discarded = runCatching {
                if (!file.exists()) return@runCatching false
                val text = file.readText()
                val parsed = parseEntries(text, System.currentTimeMillis())
                entries.putAll(parsed)
                // An existing file that yields nothing is unreadable or from another
                // schema version: drop it so later launches don't trip over it again.
                text.isNotBlank() && parsed.isEmpty()
            }.getOrElse { exception ->
                runCatching { Log.w(TAG, "CW meta store discarded", exception) }
                true
            }
            if (discarded) {
                runCatching { file.delete() }
                runCatching {
                    com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                        "CW meta store discarded (unreadable or unsupported schema)"
                    )
                }
            }
        }
    }

    fun get(key: String, contextKey: String): CwMetaSummary? {
        val entry = entries[key] ?: return null
        if (entry.context != contextKey) return null
        if (entry.expiresAtMs <= System.currentTimeMillis()) return null
        return entry.summary
    }

    fun put(
        key: String,
        contextKey: String,
        summary: CwMetaSummary,
        expiresAtMs: Long,
        scope: CoroutineScope,
        context: Context
    ) {
        if (entries.size >= MAX_ENTRIES && !entries.containsKey(key)) return
        entries[key] = Entry(contextKey, expiresAtMs, summary)
        scheduleSave(scope, context)
    }

    fun clear(context: Context, scope: CoroutineScope) {
        entries.clear()
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            runCatching { File(context.filesDir, FILE_NAME).delete() }
        }
    }

    private fun scheduleSave(scope: CoroutineScope, context: Context) {
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            delay(SAVE_DEBOUNCE_MS)
            runCatching {
                val file = File(context.filesDir, FILE_NAME)
                val tmp = File(context.filesDir, "$FILE_NAME.tmp")
                tmp.writeText(serializeEntries(entries))
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }

    // ---- explicit JSON (no reflection over the summary classes; see class doc) ----

    internal fun serializeEntries(source: Map<String, Entry>): String {
        val entriesObject = JsonObject()
        for ((key, entry) in source) {
            entriesObject.add(key, JsonObject().apply {
                addProperty("context", entry.context)
                addProperty("expiresAtMs", entry.expiresAtMs)
                add("summary", summaryToJson(entry.summary))
            })
        }
        val root = JsonObject()
        root.addProperty("v", SCHEMA_VERSION)
        root.add("entries", entriesObject)
        return gson.toJson(root)
    }

    /**
     * Parses a store file's text. Returns only unexpired, fully-valid entries: a wrong
     * schema version or unreadable document yields an empty map, and each bad entry is
     * dropped individually without affecting the rest.
     */
    internal fun parseEntries(json: String, nowMs: Long): Map<String, Entry> {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() as? JsonObject
            ?: return emptyMap()
        if (root.intOrNull("v") != SCHEMA_VERSION) return emptyMap()
        val entriesObject = root.get("entries") as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, Entry>()
        for ((key, element) in entriesObject.entrySet()) {
            runCatching {
                val obj = element as? JsonObject ?: return@runCatching
                val context = obj.stringOrNull("context") ?: return@runCatching
                val expiresAtMs = obj.longOrNull("expiresAtMs") ?: return@runCatching
                if (expiresAtMs <= nowMs) return@runCatching
                val summaryObject = obj.get("summary") as? JsonObject ?: return@runCatching
                val summary = summaryFromJson(summaryObject) ?: return@runCatching
                out[key] = Entry(context, expiresAtMs, summary)
            }
        }
        return out
    }

    private fun summaryToJson(summary: CwMetaSummary): JsonObject = JsonObject().apply {
        addProperty("id", summary.id)
        addProperty("name", summary.name)
        summary.poster?.let { addProperty("poster", it) }
        summary.backdropUrl?.let { addProperty("backdropUrl", it) }
        summary.logo?.let { addProperty("logo", it) }
        summary.description?.let { addProperty("description", it) }
        add("genres", JsonArray().apply { summary.genres.forEach { add(it) } })
        summary.releaseInfo?.let { addProperty("releaseInfo", it) }
        // Gson refuses NaN/Infinity on write, which would silently fail every save.
        summary.imdbRating?.takeIf { it.isFinite() }?.let { addProperty("imdbRating", it) }
        summary.language?.let { addProperty("language", it) }
        summary.country?.let { addProperty("country", it) }
        add("videos", JsonArray().apply {
            summary.videos.forEach { video ->
                add(JsonObject().apply {
                    addProperty("id", video.id)
                    video.title?.let { addProperty("title", it) }
                    video.released?.let { addProperty("released", it) }
                    video.thumbnail?.let { addProperty("thumbnail", it) }
                    video.season?.let { addProperty("season", it) }
                    video.episode?.let { addProperty("episode", it) }
                    video.overview?.let { addProperty("overview", it) }
                    video.available?.let { addProperty("available", it) }
                    video.rating?.takeIf { it.isFinite() }?.let { addProperty("rating", it) }
                })
            }
        })
    }

    private fun summaryFromJson(obj: JsonObject): CwMetaSummary? {
        val id = obj.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: return null
        val name = obj.stringOrNull("name")?.takeIf { it.isNotBlank() } ?: return null
        val videosArray = obj.arrayOrNull("videos") ?: return null
        val videos = ArrayList<CwVideoSummary>(videosArray.size())
        for (element in videosArray) {
            // Every element must rebuild as a real CwVideoSummary; one bad element
            // drops the whole entry rather than risking a half-typed list.
            val videoObject = element as? JsonObject ?: return null
            videos += videoFromJson(videoObject) ?: return null
        }
        val genres = obj.arrayOrNull("genres")
            ?.mapNotNull { if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else null }
            .orEmpty()
        return CwMetaSummary(
            id = id,
            name = name,
            poster = obj.stringOrNull("poster"),
            backdropUrl = obj.stringOrNull("backdropUrl"),
            logo = obj.stringOrNull("logo"),
            description = obj.stringOrNull("description"),
            genres = genres,
            releaseInfo = obj.stringOrNull("releaseInfo"),
            imdbRating = obj.floatOrNull("imdbRating"),
            language = obj.stringOrNull("language"),
            country = obj.stringOrNull("country"),
            videos = videos
        )
    }

    private fun videoFromJson(obj: JsonObject): CwVideoSummary? {
        val id = obj.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: return null
        return CwVideoSummary(
            id = id,
            title = obj.stringOrNull("title"),
            released = obj.stringOrNull("released"),
            thumbnail = obj.stringOrNull("thumbnail"),
            season = obj.intOrNull("season"),
            episode = obj.intOrNull("episode"),
            overview = obj.stringOrNull("overview"),
            available = obj.booleanOrNull("available"),
            rating = obj.doubleOrNull("rating")
        )
    }

    private fun JsonObject.stringOrNull(name: String): String? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null
    }

    private fun JsonObject.longOrNull(name: String): Long? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asLong else null
    }

    private fun JsonObject.intOrNull(name: String): Int? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asInt else null
    }

    private fun JsonObject.floatOrNull(name: String): Float? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asFloat else null
    }

    private fun JsonObject.doubleOrNull(name: String): Double? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asDouble else null
    }

    private fun JsonObject.booleanOrNull(name: String): Boolean? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) element.asBoolean else null
    }

    private fun JsonObject.arrayOrNull(name: String): JsonArray? {
        val element = get(name) ?: return null
        return if (element.isJsonArray) element.asJsonArray else null
    }
}

/** When a stored CW summary stops being trusted (see [CwMetaStore]). */
internal fun cwMetaExpiryMs(contentType: String, summary: CwMetaSummary): Long {
    val now = System.currentTimeMillis()
    val hourMs = 60 * 60 * 1000L
    val revalidation = summary.earliestRevalidationMs()
    if (revalidation != null) {
        return minOf(revalidation, now + 6 * hourMs).coerceAtLeast(now + 10 * 60 * 1000L)
    }
    val type = contentType.lowercase()
    return if (type == "movie" || type == "film") now + 30L * 24 * hourMs else now + 7L * 24 * hourMs
}
