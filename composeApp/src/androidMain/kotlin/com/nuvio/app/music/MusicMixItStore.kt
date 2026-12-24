package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Where the saved list is kept. The app uses SharedPreferences; the tests use a plain holder. */
internal interface MusicMixItStorage {
    fun read(): String?
    fun write(raw: String)
}

/**
 * The saved Mix It transitions, oldest first, with the rules for adding, replacing, removing and
 * trimming them and the text form they are kept in. It knows nothing about Android, so the tests run
 * it on the JVM; [MusicMixItStore] wraps one instance around SharedPreferences.
 */
internal object MusicMixItBook {
    /** Saved transitions kept. When a new one would make it more, the oldest is dropped. */
    const val MaxEntries = 200

    /** The identity of a pair: both song ids, so a mix stays with its two songs wherever they sit in a queue. */
    fun pairKey(fromSongId: String, toSongId: String): String = "$fromSongId\u0001$toSongId"

    fun keyOf(transition: MusicMixItTransition): String = pairKey(transition.fromSongId, transition.toSongId)

    /**
     * [transition] as the newest entry. A saved mix for the same pair is replaced, so saving again moves
     * the pair to the newest place. Past [capacity] the oldest entries are dropped.
     */
    fun add(
        current: List<MusicMixItTransition>,
        transition: MusicMixItTransition,
        capacity: Int = MaxEntries,
    ): List<MusicMixItTransition> {
        if (transition.fromSongId.isBlank() || transition.toSongId.isBlank()) return current
        val key = keyOf(transition)
        val others = current.filterNot { keyOf(it) == key }
        return (others + transition).takeLast(capacity.coerceAtLeast(1))
    }

    fun remove(current: List<MusicMixItTransition>, fromSongId: String, toSongId: String): List<MusicMixItTransition> {
        val key = pairKey(fromSongId, toSongId)
        return current.filterNot { keyOf(it) == key }
    }

    fun find(current: List<MusicMixItTransition>, fromSongId: String, toSongId: String): MusicMixItTransition? {
        val key = pairKey(fromSongId, toSongId)
        return current.lastOrNull { keyOf(it) == key }
    }

    private const val Version = 1

    fun encode(entries: List<MusicMixItTransition>): String {
        val array = JsonArray(entries.map(::toJson))
        return JsonObject(mapOf("v" to JsonPrimitive(Version), "items" to array)).toString()
    }

    /**
     * The list in [raw]. Anything unreadable gives an empty list, a row that cannot be read is skipped,
     * a field that is missing (data saved by an older build) takes its default and a value out of range
     * is brought back into it. A list longer than the cap keeps its newest entries.
     */
    fun decode(raw: String?, capacity: Int = MaxEntries): List<MusicMixItTransition> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        // the first version of the list was the bare array of rows
        val rows = when (root) {
            is JsonArray -> root
            is JsonObject -> root["items"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        var list = emptyList<MusicMixItTransition>()
        for (row in rows) {
            val transition = fromJson(row) ?: continue
            list = add(list, transition, capacity)
        }
        return list
    }

    private fun toJson(t: MusicMixItTransition): JsonObject = buildJsonObject {
        put("from", t.fromSongId)
        put("to", t.toSongId)
        put("outStartMs", t.outStartMs)
        put("inStartMs", t.inStartMs)
        put("durationMs", t.durationMs)
        put("outEffect", t.outEffect.name)
        put("inEffect", t.inEffect.name)
        put("outFadeStart", t.outFadeStart.finiteOr(0.12f))
        put("outFadeEnd", t.outFadeEnd.finiteOr(0.92f))
        put("inFadeStart", t.inFadeStart.finiteOr(0.08f))
        put("inFadeEnd", t.inFadeEnd.finiteOr(0.85f))
        put("beatMatchMode", t.beatMatchMode.name)
        put("snapToBeat", t.snapToBeat)
        put("bassSwap", t.bassSwap)
        put("swapFrac", t.swapFrac.finiteOr(0.5f))
        put("beatNudgeMs", t.beatNudgeMs)
        put("customSpeedRatio", t.customSpeedRatio.finiteOr(0f))
        put("presetName", t.presetName)
        put("outVoiceLevel", t.outVoiceLevel.finiteOr(1f))
        put("outBassLevel", t.outBassLevel.finiteOr(1f))
        put("outInstrumentLevel", t.outInstrumentLevel.finiteOr(1f))
        put("inVoiceLevel", t.inVoiceLevel.finiteOr(1f))
        put("inBassLevel", t.inBassLevel.finiteOr(1f))
        put("inInstrumentLevel", t.inInstrumentLevel.finiteOr(1f))
    }

    private fun fromJson(element: JsonElement): MusicMixItTransition? {
        val json = (element as? JsonObject) ?: return null
        val from = json.string("from")?.takeIf { it.isNotBlank() } ?: return null
        val to = json.string("to")?.takeIf { it.isNotBlank() } ?: return null
        val base = MusicMixItTransition(fromSongId = from, toSongId = to)
        val level = { name: String -> json.float(name)?.coerceIn(0f, 1f) }
        return base.copy(
            outStartMs = json.long("outStartMs")?.coerceAtLeast(0L) ?: base.outStartMs,
            inStartMs = json.long("inStartMs")?.coerceAtLeast(0L) ?: base.inStartMs,
            durationMs = json.long("durationMs")
                ?.coerceIn(MusicMixItLimits.MinDurationMs, MusicMixItLimits.MaxDurationMs) ?: base.durationMs,
            outEffect = json.string("outEffect")?.let(MusicMixItEffect::fromName) ?: base.outEffect,
            inEffect = json.string("inEffect")?.let(MusicMixItEffect::fromName) ?: base.inEffect,
            outFadeStart = json.float("outFadeStart")?.coerceIn(0f, 1f) ?: base.outFadeStart,
            outFadeEnd = json.float("outFadeEnd")?.coerceIn(0f, 1f) ?: base.outFadeEnd,
            inFadeStart = json.float("inFadeStart")?.coerceIn(0f, 1f) ?: base.inFadeStart,
            inFadeEnd = json.float("inFadeEnd")?.coerceIn(0f, 1f) ?: base.inFadeEnd,
            beatMatchMode = json.string("beatMatchMode")?.let(MusicMixItBeatMatchMode::fromName) ?: base.beatMatchMode,
            snapToBeat = json.bool("snapToBeat") ?: base.snapToBeat,
            bassSwap = json.bool("bassSwap") ?: base.bassSwap,
            swapFrac = json.float("swapFrac")?.coerceIn(0.1f, 0.95f) ?: base.swapFrac,
            beatNudgeMs = (json.long("beatNudgeMs")?.toInt() ?: base.beatNudgeMs)
                .coerceIn(-MusicMixItLimits.MaxNudgeMs, MusicMixItLimits.MaxNudgeMs),
            customSpeedRatio = json.float("customSpeedRatio")?.takeIf { it == 0f || it in 0.5f..2f } ?: base.customSpeedRatio,
            presetName = json.string("presetName")?.takeIf { it.isNotBlank() },
            outVoiceLevel = level("outVoiceLevel") ?: base.outVoiceLevel,
            outBassLevel = level("outBassLevel") ?: base.outBassLevel,
            outInstrumentLevel = level("outInstrumentLevel") ?: base.outInstrumentLevel,
            inVoiceLevel = level("inVoiceLevel") ?: base.inVoiceLevel,
            inBassLevel = level("inBassLevel") ?: base.inBassLevel,
            inInstrumentLevel = level("inInstrumentLevel") ?: base.inInstrumentLevel,
        )
    }

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
        ?: (this[name] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }?.toLong()

    private fun JsonObject.float(name: String): Float? =
        (this[name] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
}

/**
 * One list of saved transitions behind a [MusicMixItStorage]. Reads never block: the list is held as an
 * immutable snapshot that is swapped whole on every change.
 */
internal class MusicMixItLibrary(private val capacity: Int = MusicMixItBook.MaxEntries) {
    private var storage: MusicMixItStorage? = null

    @Volatile
    private var entries: List<MusicMixItTransition> = emptyList()

    @Volatile
    private var pairs: Set<String> = emptySet()

    @Volatile
    private var songs: Set<String> = emptySet()

    private val _revision = MutableStateFlow(0)

    /** Counts up on every change, so a list that shows markers can redraw. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Reads the saved list from [target] and keeps writing to it. */
    @Synchronized
    fun attach(target: MusicMixItStorage) {
        storage = target
        publish(MusicMixItBook.decode(runCatching { target.read() }.getOrNull(), capacity))
    }

    fun hasMix(fromSongId: String, toSongId: String): Boolean =
        pairs.contains(MusicMixItBook.pairKey(fromSongId, toSongId))

    fun get(fromSongId: String, toSongId: String): MusicMixItTransition? =
        if (hasMix(fromSongId, toSongId)) MusicMixItBook.find(entries, fromSongId, toSongId) else null

    /** True when any saved mix starts or ends at this song. */
    fun involves(songId: String): Boolean = songs.contains(songId)

    val count: Int get() = entries.size

    /** Every saved transition, oldest first. */
    fun all(): List<MusicMixItTransition> = entries

    @Synchronized
    fun save(transition: MusicMixItTransition) {
        commit(MusicMixItBook.add(entries, transition, capacity))
    }

    @Synchronized
    fun remove(fromSongId: String, toSongId: String): Boolean {
        if (!hasMix(fromSongId, toSongId)) return false
        commit(MusicMixItBook.remove(entries, fromSongId, toSongId))
        return true
    }

    @Synchronized
    fun clear() {
        if (entries.isEmpty()) return
        commit(emptyList())
    }

    private fun commit(next: List<MusicMixItTransition>) {
        publish(next)
        val target = storage ?: return
        runCatching { target.write(MusicMixItBook.encode(next)) }
    }

    private fun publish(next: List<MusicMixItTransition>) {
        entries = next
        pairs = next.mapTo(HashSet()) { MusicMixItBook.keyOf(it) }
        songs = HashSet<String>().apply {
            next.forEach {
                add(it.fromSongId)
                add(it.toSongId)
            }
        }
        _revision.value = _revision.value + 1
    }
}

/**
 * The transitions the listener saved from the Mix It page, keyed by the pair of song ids (from, to) and
 * kept in SharedPreferences as one JSON string. At most [MusicMixItBook.MaxEntries] are kept; the oldest
 * is dropped when a new one would pass it. Call [init] once before use; until then reads are empty and
 * writes stay in memory.
 */
internal object MusicMixItStore {
    private const val PREFS = "nuvio_music_mixit"
    private const val KEY_TRANSITIONS = "transitions"

    private val library = MusicMixItLibrary()
    private var attached = false

    /** Counts up whenever a saved mix is added, replaced or removed. */
    val revision: StateFlow<Int> get() = library.revision

    @Synchronized
    fun init(context: Context) {
        if (attached) return
        attached = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        library.attach(PrefsStorage(prefs))
    }

    /** Whether a mix is saved for [fromVideoId] followed by [toVideoId]. Cheap enough for a list row or a player tick. */
    fun hasMix(fromVideoId: String, toVideoId: String): Boolean = library.hasMix(fromVideoId, toVideoId)

    fun get(fromVideoId: String, toVideoId: String): MusicMixItTransition? = library.get(fromVideoId, toVideoId)

    /** True when any saved mix starts or ends at [videoId]. */
    fun involves(videoId: String): Boolean = library.involves(videoId)

    val count: Int get() = library.count

    /** Saves [transition] under its own pair, replacing any earlier mix for that pair. */
    fun save(transition: MusicMixItTransition) = library.save(transition)

    fun remove(fromVideoId: String, toVideoId: String): Boolean = library.remove(fromVideoId, toVideoId)

    fun clear() = library.clear()

    private class PrefsStorage(private val prefs: SharedPreferences) : MusicMixItStorage {
        override fun read(): String? = prefs.getString(KEY_TRANSITIONS, null)
        override fun write(raw: String) {
            prefs.edit().putString(KEY_TRANSITIONS, raw).apply()
        }
    }
}
