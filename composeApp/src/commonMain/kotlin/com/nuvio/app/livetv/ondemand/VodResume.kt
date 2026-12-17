package com.nuvio.app.livetv.ondemand

import com.nuvio.app.livetv.platform.LiveTvFiles
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The old Android-only store saved continue-watching in SharedPreferences; read once for migration. */
internal expect fun readLegacyVodResumeEntries(): Map<String, String>

internal expect fun clearLegacyVodResumeEntries()

private const val RESUME_FILE = "vod_resume.json"
private const val RESUME_VERSION = 1
private val resumeJson = Json { isLenient = true; ignoreUnknownKeys = true }

/**
 * Where you got to in On Demand movies and episodes: "continue watching" for them, kept out of
 * Nuvio's own history. One entry per playable link; saved by the player, read by Home and the
 * details page.
 *
 * Stored as a JSON snapshot in the app's Live TV files folder (`vod_resume.json`), loaded on
 * first use and written after every change.
 */
object VodResume {
    private const val MAX = 40
    const val ID_PREFIX = "vod:"

    data class Entry(
        val key: String,
        val title: String,
        val poster: String?,
        val url: String,
        val headers: Map<String, String>,
        val positionMs: Long,
        val durationMs: Long,
        val updatedMs: Long,
    )

    private val lock = SynchronizedObject()
    private var loaded = false
    private val entries = LinkedHashMap<String, Entry>()

    fun keyFor(url: String) = ID_PREFIX + abs(url.hashCode()).toString()

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val text = runCatching { LiveTvFiles.read(RESUME_FILE) }.getOrNull()
        if (!text.isNullOrBlank()) {
            runCatching { parseSnapshot(text) }.onFailure { entries.clear() }
            return
        }
        // One-time migration of the old Android SharedPreferences store.
        val legacy = runCatching { readLegacyVodResumeEntries() }.getOrDefault(emptyMap())
        if (legacy.isEmpty()) return
        var migrated = false
        legacy.forEach { (key, raw) ->
            val o = runCatching { resumeJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return@forEach
            entries[key] = parseEntry(key, o)
            migrated = true
        }
        if (migrated) {
            persistLocked()
            runCatching { clearLegacyVodResumeEntries() }
        }
    }

    private fun parseSnapshot(text: String) {
        entries.clear()
        val root = resumeJson.parseToJsonElement(text) as? JsonObject ?: return
        val arr = root["entries"] as? JsonArray ?: return
        for (element in arr) {
            val o = element as? JsonObject ?: continue
            val key = o.stringValue("key") ?: continue
            entries[key] = parseEntry(key, o)
        }
    }

    private fun parseEntry(key: String, o: JsonObject): Entry = Entry(
        key = key,
        title = o.stringValue("title").orEmpty(),
        poster = o.stringValue("poster")?.takeIf { it.isNotBlank() },
        url = o.stringValue("url").orEmpty(),
        headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
            val value = (v as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            k to value
        }?.toMap() ?: emptyMap(),
        positionMs = o.stringValue("pos")?.toLongOrNull() ?: 0L,
        durationMs = o.stringValue("dur")?.toLongOrNull() ?: 0L,
        updatedMs = o.stringValue("at")?.toLongOrNull() ?: 0L,
    )

    private fun persistLocked() {
        val json = buildJsonObject {
            put("version", RESUME_VERSION)
            put("entries", buildJsonArray {
                entries.values.forEach { e ->
                    add(buildJsonObject {
                        put("key", e.key)
                        put("title", e.title)
                        put("poster", e.poster?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("url", e.url)
                        put("headers", buildJsonObject { e.headers.forEach { (k, v) -> put(k, v) } })
                        put("pos", e.positionMs)
                        put("dur", e.durationMs)
                        put("at", e.updatedMs)
                    })
                }
            })
        }.toString()
        runCatching { LiveTvFiles.write(RESUME_FILE, json) }
    }

    /** Notes what's being played, so it can be listed and reopened later. */
    fun remember(title: String, poster: String?, url: String, headers: Map<String, String>) {
        val key = keyFor(url)
        runCatching {
            synchronized(lock) {
                ensureLoadedLocked()
                val old = entries[key]
                entries[key] = Entry(
                    key = key,
                    title = title,
                    poster = poster?.takeIf { it.isNotBlank() },
                    url = url,
                    headers = headers,
                    positionMs = old?.positionMs ?: 0L,
                    durationMs = old?.durationMs ?: 0L,
                    updatedMs = Clock.System.now().toEpochMilliseconds(),
                )
                trimLocked()
                persistLocked()
            }
        }
    }

    /** From the player: [contentId] is "livetv:vod:..." (or the bare key). */
    fun save(contentId: String?, positionMs: Long, durationMs: Long) {
        val key = contentId?.removePrefix("livetv:")?.takeIf { it.startsWith(ID_PREFIX) } ?: return
        if (positionMs < 1000) return
        runCatching {
            synchronized(lock) {
                ensureLoadedLocked()
                val old = entries[key] ?: return@synchronized
                // The end counts as watched: gone from the list, and starts over next time.
                if (durationMs > 0 && positionMs >= durationMs - 60_000L) {
                    entries.remove(key)
                } else {
                    entries[key] = old.copy(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        updatedMs = Clock.System.now().toEpochMilliseconds(),
                    )
                }
                persistLocked()
            }
        }
    }

    fun positionFor(url: String): Long =
        runCatching {
            synchronized(lock) {
                ensureLoadedLocked()
                entries[keyFor(url)]?.positionMs ?: 0L
            }
        }.getOrDefault(0L)

    /** Things you've started and not finished, newest first. */
    fun unfinished(): List<Entry> = runCatching {
        synchronized(lock) {
            ensureLoadedLocked()
            entries.values.filter { it.positionMs >= 1000 }.sortedByDescending { it.updatedMs }
        }
    }.getOrDefault(emptyList())

    fun remove(key: String) {
        runCatching {
            synchronized(lock) {
                ensureLoadedLocked()
                if (entries.remove(key) != null) persistLocked()
            }
        }
    }

    /** Forgets everything (when the Live TV setup is cleared or the account is signed out). */
    fun clear() {
        runCatching {
            synchronized(lock) {
                loaded = true
                entries.clear()
                runCatching { LiveTvFiles.delete(RESUME_FILE) }
                runCatching { clearLegacyVodResumeEntries() }
            }
        }
    }

    private fun trimLocked() {
        if (entries.size <= MAX) return
        val keep = entries.values.sortedByDescending { it.updatedMs }.take(MAX).map { it.key }.toSet()
        entries.keys.filter { it !in keep }.forEach { entries.remove(it) }
    }
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull
