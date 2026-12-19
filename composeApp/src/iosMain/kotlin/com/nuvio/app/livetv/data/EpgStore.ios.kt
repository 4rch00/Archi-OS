package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.platform.LiveTvCacheFiles
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** Where the main guide is kept between launches, inside the app's Live TV cache folder. */
private const val EPG_SNAPSHOT_FILE = "epg_store.json"

/** Longest single listing assumed when reading a time window (same as Android's EpgDatabase). */
private const val MAX_SHOW_MS = 6L * 60 * 60 * 1000

private const val SNAPSHOT_VERSION = 1

private val epgJson = Json { isLenient = true; ignoreUnknownKeys = true }

actual fun createEpgStore(): EpgStore = IosEpgStore()

/**
 * In-memory multi-platform guide store for iOS.
 *
 * Listings are held per channel, sorted by start time, and read with the same rules as the Android
 * SQLite store (`EpgDatabase`): a window read looks at shows starting from [MAX_SHOW_MS] before
 * the window up to its end that are still on at its start, "light" reads drop descriptions/cast
 * and clean episode labels, and [EpgStore.program] returns one show's full details.
 *
 * Persistence: the main guide (programs, automatic matches, fingerprint and parts) is written to
 * `epg_store.json` in the app's cache folder after every change and loaded lazily on first use.
 * Staged guides (the per-guide working copies used while a guide update is built) are kept in
 * memory only and are dropped when the app exits; the current caller builds the guide and drops
 * them in the same run, so they do not need to survive a restart.
 */
private class IosEpgStore : EpgStore {
    val lock = SynchronizedObject()

    private var loaded = false
    private var fingerprintValue: String? = null
    private var partsValue: String? = null
    private val programs = HashMap<String, MutableList<EpgProgram>>()
    private val auto = HashMap<String, EpgAssignment>()

    // Visible (within this file) to IosStageWriter when it commits or aborts a staged guide.
    val stageProgramsBySrc = HashMap<String, HashMap<String, List<EpgProgram>>>()
    val stageMetaBySrc = HashMap<String, Map<String, EpgStagedMeta>>()
    val stageChannelsBySrc = HashMap<String, List<Triple<String, List<String>, String?>>>()
    val stageInfoBySrc = HashMap<String, Pair<String, Long>>()

    // ------------------------------------------------------------ persistence

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val text = runCatching { LiveTvCacheFiles.read(EPG_SNAPSHOT_FILE) }.getOrNull()
        if (text.isNullOrBlank()) return
        runCatching { parseSnapshot(text) }.onFailure {
            // A damaged cache snapshot is ignored rather than crashing the guide.
            fingerprintValue = null
            partsValue = null
            auto.clear()
            programs.clear()
        }
    }

    private fun parseSnapshot(text: String) {
        val root = epgJson.parseToJsonElement(text) as? JsonObject ?: return
        fingerprintValue = root["fingerprint"].stringOrNull()
        partsValue = root["parts"].stringOrNull()
        auto.clear()
        (root["auto"] as? JsonObject)?.forEach { (ch, element) ->
            val o = element as? JsonObject ?: return@forEach
            val source = o["source"].stringOrNull() ?: return@forEach
            val xmltv = o["xmltv"].stringOrNull() ?: return@forEach
            auto[ch] = EpgAssignment(source, xmltv)
        }
        programs.clear()
        (root["programs"] as? JsonObject)?.forEach { (ch, element) ->
            val arr = element as? JsonArray ?: return@forEach
            val list = arr.mapNotNull { decodeProgram(it) }.sortedBy { it.startMs }
            if (list.isNotEmpty()) programs[ch] = list.toMutableList()
        }
    }

    private fun encodeSnapshotLocked(): String = buildJsonObject {
        put("version", SNAPSHOT_VERSION)
        put("fingerprint", fingerprintValue?.let { JsonPrimitive(it) } ?: JsonNull)
        put("parts", partsValue?.let { JsonPrimitive(it) } ?: JsonNull)
        put("auto", buildJsonObject {
            auto.forEach { (ch, a) ->
                put(ch, buildJsonObject {
                    put("source", a.sourceId)
                    put("xmltv", a.xmltvId)
                })
            }
        })
        put("programs", buildJsonObject {
            programs.forEach { (ch, list) ->
                put(ch, buildJsonArray { list.forEach { add(encodeProgram(it)) } })
            }
        })
    }.toString()

    private fun persistLocked() {
        runCatching { LiveTvCacheFiles.write(EPG_SNAPSHOT_FILE, encodeSnapshotLocked()) }
    }

    // ------------------------------------------------------------ guide updates

    override fun replaceAll(
        fingerprint: String,
        programs: Map<String, List<EpgProgram>>,
        auto: Map<String, EpgAssignment>,
        parts: String?
    ) {
        synchronized(lock) {
            loaded = true
            this.programs.clear()
            programs.forEach { (ch, list) -> setProgramsLocked(ch, list) }
            this.auto.clear()
            this.auto.putAll(auto)
            fingerprintValue = fingerprint
            partsValue = parts
            persistLocked()
        }
    }

    override fun replaceChannels(
        fingerprint: String,
        channels: Set<String>,
        programs: Map<String, List<EpgProgram>>,
        auto: Map<String, EpgAssignment>,
        parts: String?
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            channels.forEach { ch ->
                this.programs.remove(ch)
                this.auto.remove(ch)
            }
            programs.forEach { (ch, list) -> setProgramsLocked(ch, list) }
            auto.forEach { (ch, a) -> this.auto[ch] = a }
            fingerprintValue = fingerprint
            partsValue = parts
            persistLocked()
        }
    }

    override fun parts(): String? = synchronized(lock) {
        ensureLoadedLocked()
        partsValue
    }

    override fun dropPlaylists(
        playlistIds: Collection<String>,
        channels: Collection<String>,
        fingerprint: String,
        parts: String
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            val exact = channels.toSet()
            val prefixes = playlistIds.map { "$it|" }
            fun dropped(ch: String): Boolean = ch in exact || prefixes.any { ch.startsWith(it) }
            this.programs.keys.filter { dropped(it) }.forEach { this.programs.remove(it) }
            this.auto.keys.filter { dropped(it) }.forEach { this.auto.remove(it) }
            fingerprintValue = fingerprint
            partsValue = parts
            persistLocked()
        }
    }

    override fun fingerprint(): String? = synchronized(lock) {
        ensureLoadedLocked()
        fingerprintValue
    }

    override fun adoptFingerprint(
        fingerprint: String,
        parts: String?,
        dropChannels: Collection<String>,
        dropChannelPrefix: String?
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            val exact = dropChannels.toSet()
            val prefix = dropChannelPrefix?.takeIf { it.isNotBlank() }
            fun dropped(ch: String): Boolean = ch in exact || (prefix != null && ch.startsWith(prefix))
            this.programs.keys.filter { dropped(it) }.forEach { this.programs.remove(it) }
            this.auto.keys.filter { dropped(it) }.forEach { this.auto.remove(it) }
            fingerprintValue = fingerprint
            partsValue = parts
            persistLocked()
        }
    }

    // ------------------------------------------------------------ reading

    override fun range(
        fromMs: Long,
        toMs: Long,
        onlyChannel: String?,
        light: Boolean,
        channels: Collection<String>?
    ): Map<String, List<EpgProgram>> = synchronized(lock) {
        ensureLoadedLocked()
        rangeLocked(fromMs, toMs, onlyChannel, light, channels)
    }

    private fun rangeLocked(
        fromMs: Long,
        toMs: Long,
        onlyChannel: String?,
        light: Boolean,
        channels: Collection<String>?
    ): Map<String, List<EpgProgram>> {
        val out = HashMap<String, ArrayList<EpgProgram>>()
        val earliestStart = fromMs - MAX_SHOW_MS
        fun visit(ch: String) {
            val list = programs[ch] ?: return
            var i = lowerBound(list, earliestStart)
            while (i < list.size) {
                val p = list[i]
                if (p.startMs >= toMs) break
                if (p.stopMs > fromMs) {
                    out.getOrPut(ch) { ArrayList() } += if (light) lightCopy(p) else detailedCopy(p)
                }
                i++
            }
        }
        when {
            onlyChannel != null -> visit(onlyChannel)
            channels != null -> channels.distinct().forEach { visit(it) }
            else -> programs.keys.toList().forEach { visit(it) }
        }
        return out
    }

    override fun findByWords(
        fromMs: Long,
        toMs: Long,
        minStopMs: Long,
        words: Collection<String>,
        inDescription: Boolean,
        limit: Int
    ): List<Pair<String, EpgProgram>> {
        val clean = words.map { it.trim() }.filter { it.length >= 3 }.distinct()
        if (clean.isEmpty() || limit <= 0) return emptyList()
        return synchronized(lock) {
            ensureLoadedLocked()
            val out = ArrayList<Pair<String, EpgProgram>>()
            for ((ch, list) in programs) {
                var i = lowerBound(list, fromMs)
                while (i < list.size) {
                    val p = list[i]
                    if (p.startMs >= toMs) break
                    if (p.stopMs > minStopMs) {
                        val hit = clean.any { w ->
                            p.title.contains(w, ignoreCase = true) ||
                                (inDescription && p.description?.contains(w, ignoreCase = true) == true)
                        }
                        if (hit) {
                            out += ch to EpgProgram(
                                startMs = p.startMs,
                                stopMs = p.stopMs,
                                title = p.title,
                                description = p.description,
                                category = p.category
                            )
                            if (out.size >= limit) return@synchronized out
                        }
                    }
                    i++
                }
            }
            out
        }
    }

    override fun program(ch: String, startMs: Long): EpgProgram? = synchronized(lock) {
        ensureLoadedLocked()
        val list = programs[ch] ?: return@synchronized null
        var i = lowerBound(list, startMs)
        while (i < list.size && list[i].startMs == startMs) {
            val p = list[i]
            if (p.stopMs > startMs) return@synchronized detailedCopy(p)
            i++
        }
        null
    }

    override fun channelRange(ch: String, fromMs: Long, toMs: Long): List<EpgProgram> = synchronized(lock) {
        ensureLoadedLocked()
        rangeLocked(fromMs, toMs, onlyChannel = ch, light = false, channels = null)[ch].orEmpty()
    }

    override fun autoMatches(): Map<String, EpgAssignment> = synchronized(lock) {
        ensureLoadedLocked()
        HashMap(auto)
    }

    // ------------------------------------------------------------ changes

    override fun putChannelRange(ch: String, fromMs: Long, toMs: Long, programs: List<EpgProgram>) {
        synchronized(lock) {
            ensureLoadedLocked()
            val kept = this.programs[ch].orEmpty().filter { it.startMs < fromMs || it.startMs >= toMs }
            setProgramsLocked(ch, kept + programs)
            persistLocked()
        }
    }

    override fun deleteChannels(channels: Collection<String>) {
        if (channels.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked()
            var changed = false
            channels.forEach { ch -> if (programs.remove(ch) != null) changed = true }
            if (changed) persistLocked()
        }
    }

    override fun compact(): Long = 0L

    override fun clear() {
        synchronized(lock) {
            loaded = true
            programs.clear()
            auto.clear()
            fingerprintValue = null
            partsValue = null
            stageProgramsBySrc.clear()
            stageMetaBySrc.clear()
            stageChannelsBySrc.clear()
            stageInfoBySrc.clear()
            runCatching { LiveTvCacheFiles.delete(EPG_SNAPSHOT_FILE) }
        }
    }

    // ------------------------------------------------------------ staged guides

    override fun startStage(src: String): EpgStageWriter = IosStageWriter(this, src)

    override fun stageInfo(src: String): Pair<String, Long>? = synchronized(lock) {
        stageInfoBySrc[src]
    }

    override fun stagedMeta(src: String): Map<String, EpgStagedMeta> = synchronized(lock) {
        HashMap(stageMetaBySrc[src].orEmpty())
    }

    override fun stagedChannels(src: String): List<Triple<String, List<String>, String?>> = synchronized(lock) {
        stageChannelsBySrc[src].orEmpty().map { Triple(it.first, it.second.toList(), it.third) }
    }

    override fun stagedProgramsFor(src: String, xids: Collection<String>): Map<String, List<EpgProgram>> = synchronized(lock) {
        val staged = stageProgramsBySrc[src] ?: return@synchronized emptyMap<String, List<EpgProgram>>()
        val out = HashMap<String, List<EpgProgram>>()
        xids.distinct().forEach { xid ->
            val list = staged[xid]
            if (!list.isNullOrEmpty()) out[xid] = list.toList()
        }
        out
    }

    override fun stagedPrograms(src: String, xid: String): List<EpgProgram> = synchronized(lock) {
        stageProgramsBySrc[src]?.get(xid).orEmpty().toList()
    }

    override fun stagedWindow(src: String, fromMs: Long, toMs: Long): Map<String, List<EpgProgram>> = synchronized(lock) {
        val staged = stageProgramsBySrc[src] ?: return@synchronized emptyMap<String, List<EpgProgram>>()
        val out = HashMap<String, List<EpgProgram>>()
        staged.forEach { (xid, list) ->
            val inWindow = list.filter { it.stopMs > fromMs && it.startMs < toMs }.map { windowCopy(it) }
            if (inWindow.isNotEmpty()) out[xid] = inWindow
        }
        out
    }

    override fun dropStagesExcept(keep: Collection<String>) {
        synchronized(lock) {
            val keepSet = keep.toSet()
            val stale = (stageProgramsBySrc.keys + stageMetaBySrc.keys + stageChannelsBySrc.keys + stageInfoBySrc.keys)
                .filter { it !in keepSet }
                .distinct()
            stale.forEach { src ->
                stageProgramsBySrc.remove(src)
                stageMetaBySrc.remove(src)
                stageChannelsBySrc.remove(src)
                stageInfoBySrc.remove(src)
            }
        }
    }

    override fun replaceAllFromStage(
        fingerprint: String,
        choice: Map<String, EpgAssignment>,
        extra: Map<String, List<EpgProgram>>,
        auto: Map<String, EpgAssignment>,
        parts: String?,
        fromMs: Long,
        toMs: Long
    ) {
        synchronized(lock) {
            loaded = true
            val merged = LinkedHashMap<String, MutableList<EpgProgram>>()
            choice.forEach { (ch, a) ->
                val list = stageProgramsBySrc[a.sourceId]?.get(a.xmltvId).orEmpty()
                    .filter { it.stopMs > fromMs && it.startMs < toMs }
                if (list.isNotEmpty()) merged.getOrPut(ch) { ArrayList() }.addAll(list)
            }
            extra.forEach { (ch, list) ->
                if (list.isNotEmpty()) merged.getOrPut(ch) { ArrayList() }.addAll(list)
            }
            this.programs.clear()
            merged.forEach { (ch, list) -> setProgramsLocked(ch, list) }
            this.auto.clear()
            this.auto.putAll(auto)
            fingerprintValue = fingerprint
            partsValue = parts
            persistLocked()
        }
    }

    // ------------------------------------------------------------ helpers

    private fun setProgramsLocked(ch: String, list: List<EpgProgram>) {
        if (list.isEmpty()) programs.remove(ch) else programs[ch] = list.sortedBy { it.startMs }.toMutableList()
    }

    /** First index whose listing starts at or after [startMs]. */
    private fun lowerBound(list: List<EpgProgram>, startMs: Long): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].startMs < startMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** What the guide grid needs: title, times, cleaned episode, image and sub-title (no descriptions/cast). */
    private fun lightCopy(p: EpgProgram): EpgProgram = EpgProgram(
        startMs = p.startMs,
        stopMs = p.stopMs,
        title = p.title,
        episode = XmltvParser.cleanEpisode(p.episode),
        icon = p.icon,
        subTitle = p.subTitle
    )

    /** Full details, with the episode label cleaned the way the SQLite reader does. */
    private fun detailedCopy(p: EpgProgram): EpgProgram = p.copy(episode = XmltvParser.cleanEpisode(p.episode))

    /** Short form read from a staged guide: episode kept as staged, no descriptions/cast. */
    private fun windowCopy(p: EpgProgram): EpgProgram = EpgProgram(
        startMs = p.startMs,
        stopMs = p.stopMs,
        title = p.title,
        episode = p.episode,
        icon = p.icon,
        subTitle = p.subTitle
    )
}

/** One guide file being staged in memory: [add] each channel's shows, then [finish] (or [abort]). */
private class IosStageWriter(
    private val store: IosEpgStore,
    private val src: String
) : EpgStageWriter {
    private val pending = HashMap<String, MutableList<EpgProgram>>()
    private val meta = HashMap<String, LongArray>() // count, lastStop, placeholders
    private var open = true

    override fun add(xid: String, programs: List<EpgProgram>, isPlaceholder: (String) -> Boolean) {
        if (programs.isEmpty()) return
        synchronized(store.lock) {
            if (!open) return
            val m = meta.getOrPut(xid) { LongArray(3) }
            val list = pending.getOrPut(xid) { ArrayList() }
            programs.forEach { p ->
                list += p
                m[0]++
                if (p.stopMs > m[1]) m[1] = p.stopMs
                if (isPlaceholder(p.title)) m[2]++
            }
        }
    }

    override fun finish(stamp: String, channels: List<Triple<String, List<String>, String?>>): Map<String, EpgStagedMeta> {
        synchronized(store.lock) {
            check(open) { "Guide stage already closed" }
            open = false
            val out = HashMap<String, EpgStagedMeta>()
            meta.forEach { (xid, m) -> out[xid] = EpgStagedMeta(m[0].toInt(), m[1], m[2].toInt()) }
            val staged = HashMap<String, List<EpgProgram>>()
            pending.forEach { (xid, list) -> staged[xid] = list.sortedBy { it.startMs } }
            store.stageProgramsBySrc[src] = staged
            store.stageMetaBySrc[src] = out
            store.stageChannelsBySrc[src] = channels.map { Triple(it.first, it.second.toList(), it.third) }
            store.stageInfoBySrc[src] = stamp to Clock.System.now().toEpochMilliseconds()
            return out
        }
    }

    override fun abort() {
        synchronized(store.lock) {
            if (!open) return
            open = false
            pending.clear()
            meta.clear()
            store.stageInfoBySrc.remove(src)
        }
    }
}

// ------------------------------------------------------------ snapshot JSON

private fun encodeProgram(p: EpgProgram): JsonObject = buildJsonObject {
    put("s", p.startMs)
    put("e", p.stopMs)
    put("t", p.title)
    put("d", p.description?.let { JsonPrimitive(it) } ?: JsonNull)
    put("c", p.category?.let { JsonPrimitive(it) } ?: JsonNull)
    put("ep", p.episode?.let { JsonPrimitive(it) } ?: JsonNull)
    put("i", p.icon?.let { JsonPrimitive(it) } ?: JsonNull)
    put("y", p.year?.let { JsonPrimitive(it) } ?: JsonNull)
    put("p", if (p.people.isEmpty()) JsonNull else JsonArray(p.people.map { JsonPrimitive(it) }))
    put("st", p.subTitle?.let { JsonPrimitive(it) } ?: JsonNull)
}

private fun decodeProgram(element: JsonElement): EpgProgram? {
    val o = element as? JsonObject ?: return null
    return EpgProgram(
        startMs = o.longValue("s") ?: return null,
        stopMs = o.longValue("e") ?: return null,
        title = o.stringOrNull("t") ?: return null,
        description = o.stringOrNull("d"),
        category = o.stringOrNull("c"),
        episode = o.stringOrNull("ep"),
        icon = o.stringOrNull("i"),
        year = o.longValue("y")?.toInt(),
        people = (o["p"] as? JsonArray)?.mapNotNull { it.stringOrNull() }.orEmpty(),
        subTitle = o.stringOrNull("st")
    )
}

private fun JsonElement?.stringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

private fun JsonObject.stringOrNull(key: String): String? = this[key].stringOrNull()

private fun JsonObject.longValue(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.content.toLongOrNull()
}
