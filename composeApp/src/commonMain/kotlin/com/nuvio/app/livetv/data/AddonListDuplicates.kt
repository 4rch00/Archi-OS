package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.PlaylistSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What one merge found: the duplicate add-on lists it took out. */
class AddonMergeReport {
    val removed = HashSet<String>()
}

/**
 * Add-on lists' on/off across devices: the most recent change wins, whichever device made it. Each
 * add-on list carries "enabledAt" (when its on/off last changed, epoch ms; 0 = unknown). Saves carry
 * [KEY], a normal string entry whose value is a JSON object of list id to { "enabled": on/off,
 * "at": epoch ms }, for add-on lists only. The older format (list id to true/false) is still read, as
 * at = 0, and never wins. Every device (TV, phone, desktop) stamps the current time when the user
 * turns a list on or off; no device stamps a list on its own. When setups are combined ([reconcile])
 * each add-on list takes the map's value when the map's time is newer, keeps its own when its own time
 * is newer, and on a tie is off if either side is off. Every device writes the map back from the
 * result after its merge. A list removed on any device stays removed: only lists still in the
 * combined setup are touched, nothing is added back. Same rule as the TV and desktop.
 */
internal object TvAddonEnabled {
    const val KEY = "addon_enabled_by_tv"

    /** One list's on/off and when it was set (epoch ms; 0 = unknown). */
    data class Mark(val enabled: Boolean, val at: Long)

    /** List id to on/off and its time for the add-on lists in [playlistsRaw] (a JSON array of playlists). */
    fun fromPlaylists(playlistsRaw: String?): Map<String, Mark> {
        if (playlistsRaw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = parseJsonArray(playlistsRaw)
            val out = LinkedHashMap<String, Mark>()
            for (i in 0 until arr.size) {
                val o = arr.getOrNull(i) as? JsonObject ?: continue
                val id = o.optString("id")
                if (id.isNotBlank() && AddonListDuplicates.key(o) != null) out[id] = markOf(o)
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** A playlist object's own on/off and time. */
    fun markOf(o: JsonObject): Mark = Mark(o.optBoolean("enabled", true), o.optLong("enabledAt", 0L))

    /**
     * The map in a sync entry's value [raw]: { id: { "enabled", "at" } }, or the older { id: true|false }
     * (read as at = 0). Anything unreadable is skipped.
     */
    fun decode(raw: String?): Map<String, Mark> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = parseJsonObject(raw)
            val out = LinkedHashMap<String, Mark>()
            o.keys.forEach { id ->
                if (id.isBlank()) return@forEach
                when (val v = o[id]) {
                    is JsonPrimitive -> {
                        if (!v.isString && (v.content == "true" || v.content == "false")) {
                            out[id] = Mark(v.content == "true", 0L)
                        }
                    }
                    is JsonObject -> if (v.containsKey("enabled")) out[id] = Mark(v.optBoolean("enabled", true), v.optLong("at", 0L))
                    else -> Unit
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** The map stored under [KEY] in the sync data [data] (empty when there is none). */
    fun read(data: JsonObject?): Map<String, Mark> = decode((data?.get(KEY) as? JsonObject)?.optString("v"))

    fun encode(map: Map<String, Mark>): String = buildJsonObject {
        map.forEach { (id, m) ->
            put(id, buildJsonObject {
                put("enabled", m.enabled)
                put("at", m.at)
            })
        }
    }.toString()

    /** The sync entry holding [map]. */
    fun entry(map: Map<String, Mark>): JsonObject = buildJsonObject {
        put("t", "str")
        put("v", encode(map))
    }

    /**
     * The newer of two marks. On equal times off wins (the mark with enabled = false), so every device
     * picks the same value; when both have the same value too, [a] is kept.
     */
    fun newer(a: Mark?, b: Mark?): Mark? = when {
        a == null -> b
        b == null -> a
        b.at > a.at -> b
        b.at == a.at && !b.enabled && a.enabled -> b
        else -> a
    }

    /**
     * Whether the map entry [m] beats a list's own mark [own]: the map wins when its time is strictly
     * newer. On equal times off wins on every device, whichever side is local: the map wins when its
     * value is off, or when both are on (same result); the list keeps its own when it is off and the
     * map is on. An entry with no time (at = 0: the older format, or a list never toggled) never
     * beats a list, so a list with no timed entry keeps its own.
     */
    fun mapWins(m: Mark?, own: Mark): Boolean =
        m != null && m.at > 0L && (m.at > own.at || (m.at == own.at && (!m.enabled || own.enabled)))

    /** Per list id, the newest mark among [maps]. */
    fun newest(vararg maps: Map<String, Mark>): Map<String, Mark> {
        val out = LinkedHashMap<String, Mark>()
        maps.forEach { m -> m.forEach { (id, mark) -> newer(out[id], mark)?.let { out[id] = it } } }
        return out
    }

    /**
     * The most recent change wins: every add-on list in [playlistsRaw] with an entry in [map] takes the
     * entry's on/off and time unless its own "enabledAt" is strictly newer (see [mapWins]). Returns
     * the playlists and the map to write back: every add-on list in the result that has a time or an
     * entry in [map], with its final on/off and time. No list is added or removed.
     */
    fun reconcile(playlistsRaw: String, map: Map<String, Mark>): Pair<String, Map<String, Mark>> {
        val arr = parseJsonArray(playlistsRaw)
        var changed = false
        val out = ArrayList<JsonElement>(arr.size)
        val written = LinkedHashMap<String, Mark>()
        for (i in 0 until arr.size) {
            val el = arr[i]
            val o = el as? JsonObject
            val id = o?.optString("id").orEmpty()
            if (o == null || id.isBlank() || AddonListDuplicates.key(o) == null) {
                out.add(el)
                continue
            }
            val own = markOf(o)
            val m = map[id]
            val pick = if (mapWins(m, own)) m!! else own
            if (pick != own) {
                out.add(buildJsonObject {
                    o.forEach { (k, v) -> put(k, v) }
                    put("enabled", pick.enabled)
                    put("enabledAt", pick.at)
                })
                changed = true
            } else {
                out.add(o)
            }
            if (pick.at > 0L || m != null) written[id] = pick
        }
        return (if (changed) JsonArray(out).toString() else playlistsRaw) to written
    }
}

/**
 * Add-on lists saved twice for the same catalog. Lists saved before the shared id existed have a
 * random id; newer ones have "addon_<hash>" (the same on every device), so after a sync the same
 * catalog could be there twice, both loading channels. Two add-on lists are the same when they have
 * the same add-on address (see [addonBaseOf]), type (blank is "tv") and catalog id. One is kept: the
 * one with the shared id, else the one already on this device. Same rule as the TV and desktop.
 */
internal object AddonListDuplicates {

    private fun key(sourceType: String, url: String, addonType: String, addonCatalog: String): String? {
        if (sourceType != PlaylistSource.ADDON_TYPE || url.isBlank()) return null
        return "${addonBaseOf(url)}|${liveCatalogType(addonType)}|$addonCatalog"
    }

    fun key(s: PlaylistSource): String? = if (!s.isAddon) null else key(s.sourceType, s.url, s.addonType, s.addonCatalog)

    fun key(o: JsonObject): String? =
        if (o.optString("stalkerPortal").isNotBlank() || o.containsKey("stalkerConfig")) null
        else key(o.optString("sourceType"), o.optString("url"), o.optString("addonType"), o.optString("addonCatalog"))

    private fun hasSharedId(s: PlaylistSource) = s.id == addonListId(s.url, s.addonCatalog, s.addonType)

    private fun hasSharedId(o: JsonObject) =
        o.optString("id") == addonListId(o.optString("url"), o.optString("addonCatalog"), o.optString("addonType"))

    /**
     * [list] with its duplicate add-on lists taken out (on this device, when lists are read). Every
     * copy is this device's own, so the kept list keeps its own on/off value.
     */
    fun collapse(list: List<PlaylistSource>): List<PlaylistSource> {
        val drop = HashSet<String>()
        list.filter { key(it) != null }.groupBy { key(it) }.values.forEach { members ->
            if (members.size < 2) return@forEach
            val keep = members.firstOrNull { hasSharedId(it) } ?: members.first()
            members.forEach { if (it.id != keep.id) drop += it.id }
        }
        return if (drop.isEmpty()) list else list.filterNot { it.id in drop }
    }

    /**
     * The merged playlists [mergedRaw] (a JSON array) with duplicate add-on lists taken out. The kept
     * list takes the on/off and time of the copy changed most recently (the largest "enabledAt"), or
     * of the newest entry for any copy in [marks] unless the copy is strictly newer (see [TvAddonEnabled]).
     * When no copy has a time, it is off if any copy was off. Nothing is asked.
     */
    fun collapseMerged(
        mergedRaw: String,
        localRaw: String?,
        marks: Map<String, TvAddonEnabled.Mark>,
        report: AddonMergeReport?
    ): String {
        val merged = parseJsonArray(mergedRaw)
        val items = merged.mapNotNull { it as? JsonObject }
        val groups = LinkedHashMap<String, MutableList<JsonObject>>()
        items.forEach { o -> key(o)?.let { groups.getOrPut(it) { ArrayList() } += o } }
        if (groups.values.none { it.size > 1 }) return mergedRaw
        val localIds = ids(localRaw)
        val drop = HashSet<String>()
        val replace = HashMap<String, JsonObject>()
        for (members in groups.values) {
            if (members.size < 2) continue
            val keep = members.firstOrNull { hasSharedId(it) }
                ?: members.firstOrNull { it.optString("id") in localIds }
                ?: members.first()
            val keepId = keep.optString("id")
            members.forEach { val id = it.optString("id"); if (id != keepId) drop += id }
            // The copy changed most recently (a tie keeps the kept list's own), then the rule: the
            // newest map entry for any copy wins unless the copy is strictly newer (on a tie off wins).
            val ordered = listOf(keep) + members.filter { it.optString("id") != keepId }
            val latest = ordered.maxByOrNull { it.optLong("enabledAt", 0L) } ?: keep
            val own = if (latest.optLong("enabledAt", 0L) > 0L) TvAddonEnabled.markOf(latest)
            else TvAddonEnabled.Mark(members.all { it.optBoolean("enabled", true) }, 0L)
            val entry = members.fold(null as TvAddonEnabled.Mark?) { acc, m -> TvAddonEnabled.newer(acc, marks[m.optString("id")]) }
            val pick = if (TvAddonEnabled.mapWins(entry, own)) entry!! else own
            if (TvAddonEnabled.markOf(keep) != pick) {
                replace[keepId] = buildJsonObject {
                    keep.forEach { (k, v) -> put(k, v) }
                    put("enabled", pick.enabled)
                    put("enabledAt", pick.at)
                }
            }
        }
        if (drop.isEmpty()) return mergedRaw
        report?.removed?.addAll(drop)
        return buildJsonArray {
            items.forEach { o ->
                val id = o.optString("id")
                if (id !in drop) add(replace[id] ?: o)
            }
        }.toString()
    }

    private fun ids(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val arr = parseJsonArray(raw)
            arr.mapNotNullTo(HashSet()) { (it as? JsonObject)?.optString("id")?.ifBlank { null } }
        }.getOrDefault(emptySet())
    }
}

private fun parseJsonObject(raw: String): JsonObject =
    Json.parseToJsonElement(raw) as? JsonObject ?: error("Expected a JSON object")

private fun parseJsonArray(raw: String): JsonArray =
    Json.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")

private fun JsonObject.optString(name: String, fallback: String = ""): String {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content
}

private fun JsonObject.optBoolean(name: String, fallback: Boolean = false): Boolean {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return when (p.content.lowercase()) {
        "true" -> true
        "false" -> false
        else -> fallback
    }
}

private fun JsonObject.optLong(name: String, fallback: Long = 0L): Long {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content.toLongOrNull() ?: p.content.toDoubleOrNull()?.toLong() ?: fallback
}
