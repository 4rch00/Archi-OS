package com.nuvio.app.youtube.iosapp

import com.nuvio.app.youtube.YouTubePrefs
import com.nuvio.app.youtube.innertube.YtVideoItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** One locally saved watch-history entry for the iOS OneTube UI. */
data class IosYouTubeHistoryEntry(
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val channelId: String? = null,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val watchedAtMs: Long = 0L,
)

/**
 * Local-only OneTube watch history and recent searches for the iOS UI.
 *
 * Everything is stored as JSON in [YouTubePrefs] under the `nuvio_ios_youtube_history` namespace:
 * the watch history under `entries` (newest first, deduped by video id, capped at [MAX_ENTRIES])
 * and recent search queries under `recent_searches` (newest first, deduped case-insensitively,
 * capped at [MAX_SEARCHES]). Writes happen on the caller's (Compose main) thread and are guarded
 * by a common lock; [changes] ticks after every change so screens can refresh.
 */
object IosYouTubeHistory {
    internal const val PREFS_NAME = "nuvio_ios_youtube_history"
    internal const val KEY_ENTRIES = "entries"
    internal const val KEY_RECENT_SEARCHES = "recent_searches"
    internal const val MAX_ENTRIES = 200
    internal const val MAX_SEARCHES = 12
    private const val MAX_QUERY_LENGTH = 120

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = SynchronizedObject()

    private var loaded = false
    private var entries: List<IosYouTubeHistoryEntry> = emptyList()
    private var searches: List<String> = emptyList()
    private var version = 0L

    private val _changes = MutableStateFlow(0L)
    /** Ticks after every change to the watch history or recent searches. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** Every saved watch-history entry, newest first. */
    fun all(): List<IosYouTubeHistoryEntry> = synchronized(lock) {
        ensureLoadedLocked()
        entries
    }

    /**
     * Adds [entry] to the top of the watch history. An existing entry for the same video is
     * replaced and moved to the top; its richer details are kept when the new entry has none.
     */
    fun record(entry: IosYouTubeHistoryEntry) {
        val videoId = entry.videoId.trim()
        if (videoId.isEmpty()) return
        val now = Clock.System.now().toEpochMilliseconds()
        synchronized(lock) {
            ensureLoadedLocked()
            val existing = entries.firstOrNull { it.videoId == videoId }
            val merged = IosYouTubeHistoryEntry(
                videoId = videoId,
                title = entry.title.trim().ifEmpty { existing?.title.orEmpty() },
                channelName = entry.channelName.trim().ifEmpty { existing?.channelName.orEmpty() },
                channelId = entry.channelId.cleaned() ?: existing?.channelId,
                thumbnailUrl = entry.thumbnailUrl.cleaned() ?: existing?.thumbnailUrl,
                durationText = entry.durationText.cleaned() ?: existing?.durationText,
                watchedAtMs = entry.watchedAtMs.takeIf { it > 0L } ?: now,
            )
            val next = (listOf(merged) + entries.filterNot { it.videoId == videoId }).take(MAX_ENTRIES)
            entries = next
            persistEntriesLocked(next)
        }
        bump()
    }

    /** Removes one video from the watch history. */
    fun remove(videoId: String) {
        val id = videoId.trim()
        if (id.isEmpty()) return
        var changed = false
        synchronized(lock) {
            ensureLoadedLocked()
            val next = entries.filterNot { it.videoId == id }
            if (next.size != entries.size) {
                entries = next
                persistEntriesLocked(next)
                changed = true
            }
        }
        if (changed) bump()
    }

    /** Clears the whole watch history. */
    fun clear() {
        synchronized(lock) {
            ensureLoadedLocked()
            entries = emptyList()
            persistEntriesLocked(emptyList())
        }
        bump()
    }

    /** Recent search queries, newest first. */
    fun recentSearches(): List<String> = synchronized(lock) {
        ensureLoadedLocked()
        searches
    }

    /**
     * Saves a submitted search query: trimmed, capped at [MAX_QUERY_LENGTH] characters, deduped
     * case-insensitively and moved to the top, keeping at most [MAX_SEARCHES] queries.
     */
    fun recordSearch(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.isEmpty() || query.length > MAX_QUERY_LENGTH) return
        synchronized(lock) {
            ensureLoadedLocked()
            val next = (listOf(query) + searches.filterNot { it.equals(query, ignoreCase = true) })
                .take(MAX_SEARCHES)
            searches = next
            persistSearchesLocked(next)
        }
        bump()
    }

    /** Removes one recent search query. */
    fun removeSearch(query: String) {
        val target = query.trim()
        if (target.isEmpty()) return
        var changed = false
        synchronized(lock) {
            ensureLoadedLocked()
            val next = searches.filterNot { it.equals(target, ignoreCase = true) }
            if (next.size != searches.size) {
                searches = next
                persistSearchesLocked(next)
                changed = true
            }
        }
        if (changed) bump()
    }

    /** Clears every recent search query. */
    fun clearSearches() {
        synchronized(lock) {
            ensureLoadedLocked()
            searches = emptyList()
            persistSearchesLocked(emptyList())
        }
        bump()
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        entries = decodeEntries(runCatching { YouTubePrefs.getString(PREFS_NAME, KEY_ENTRIES) }.getOrNull())
        searches = decodeSearches(runCatching { YouTubePrefs.getString(PREFS_NAME, KEY_RECENT_SEARCHES) }.getOrNull())
        loaded = true
    }

    private fun persistEntriesLocked(list: List<IosYouTubeHistoryEntry>) {
        runCatching { YouTubePrefs.putString(PREFS_NAME, KEY_ENTRIES, encodeEntries(list)) }
    }

    private fun persistSearchesLocked(list: List<String>) {
        runCatching { YouTubePrefs.putString(PREFS_NAME, KEY_RECENT_SEARCHES, encodeSearches(list)) }
    }

    private fun bump() {
        val next = synchronized(lock) {
            version += 1L
            version
        }
        _changes.value = next
    }

    private fun encodeEntries(list: List<IosYouTubeHistoryEntry>): String = buildJsonArray {
        for (entry in list) {
            add(
                buildJsonObject {
                    put("videoId", entry.videoId)
                    put("title", entry.title)
                    put("channelName", entry.channelName)
                    entry.channelId?.let { put("channelId", it) }
                    entry.thumbnailUrl?.let { put("thumbnailUrl", it) }
                    entry.durationText?.let { put("durationText", it) }
                    put("watchedAtMs", entry.watchedAtMs)
                },
            )
        }
    }.toString()

    /** Tolerant reader: skips malformed elements, duplicate video ids, and anything past the cap. */
    private fun decodeEntries(raw: String?): List<IosYouTubeHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        val result = ArrayList<IosYouTubeHistoryEntry>()
        val seen = HashSet<String>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val videoId = obj.stringField("videoId").trim()
            if (videoId.isEmpty() || !seen.add(videoId)) continue
            result += IosYouTubeHistoryEntry(
                videoId = videoId,
                title = obj.stringField("title").trim(),
                channelName = obj.stringField("channelName").trim(),
                channelId = obj.stringField("channelId").trim().takeIf { it.isNotEmpty() },
                thumbnailUrl = obj.stringField("thumbnailUrl").trim().takeIf { it.isNotEmpty() },
                durationText = obj.stringField("durationText").trim().takeIf { it.isNotEmpty() },
                watchedAtMs = obj.longField("watchedAtMs"),
            )
            if (result.size >= MAX_ENTRIES) break
        }
        return result.sortedByDescending { it.watchedAtMs }
    }

    private fun encodeSearches(list: List<String>): String = buildJsonArray {
        for (query in list) add(JsonPrimitive(query))
    }.toString()

    private fun decodeSearches(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        val result = ArrayList<String>()
        val seen = HashSet<String>()
        for (element in array) {
            val query = (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (query.length > MAX_QUERY_LENGTH) continue
            if (!seen.add(query.lowercase())) continue
            result += query
            if (result.size >= MAX_SEARCHES) break
        }
        return result
    }
}

private fun JsonObject.stringField(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

private fun JsonObject.longField(key: String): Long {
    val primitive = this[key] as? JsonPrimitive ?: return 0L
    return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull() ?: 0L
}

private fun String?.cleaned(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** Standard YouTube poster for a video id, used when a card didn't carry its own thumbnail. */
internal fun youtubeThumbnailUrl(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

/** Turns a history entry back into a video card item so it can open in the normal watch flow. */
internal fun IosYouTubeHistoryEntry.toVideoItem(): YtVideoItem = YtVideoItem(
    videoId = videoId,
    title = title,
    channelName = channelName,
    channelId = channelId,
    thumbnailUrl = thumbnailUrl ?: youtubeThumbnailUrl(videoId),
    durationText = durationText,
)

private val HISTORY_MONTHS = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

/**
 * Friendly watched-time label for a history row: "Just now", "5 min ago", "Today",
 * "Yesterday", "3 days ago", or a plain date ("Dec 12" / "Dec 12, 2025").
 */
internal fun formatHistoryWatchedTime(
    watchedAtMs: Long,
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
): String {
    if (watchedAtMs <= 0L) return ""
    val diff = nowMs - watchedAtMs
    if (diff in 0L until 60_000L) return "Just now"
    if (diff in 0L until 3_600_000L) {
        val minutes = (diff / 60_000L).toInt().coerceAtLeast(1)
        return "$minutes min ago"
    }
    val zone = TimeZone.currentSystemDefault()
    val watched = Instant.fromEpochMilliseconds(watchedAtMs).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
    val dayDiff = today.toEpochDays() - watched.date.toEpochDays()
    val month = HISTORY_MONTHS.getOrElse(watched.month.ordinal) { "" }
    return when {
        dayDiff == 0L -> "Today"
        dayDiff == 1L -> "Yesterday"
        dayDiff in 2L..6L -> "$dayDiff days ago"
        watched.year == today.year -> "$month ${watched.day}"
        else -> "$month ${watched.day}, ${watched.year}"
    }
}
