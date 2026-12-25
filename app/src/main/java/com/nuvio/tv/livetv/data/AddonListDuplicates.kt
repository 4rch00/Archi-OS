package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.PlaylistSource
import org.json.JSONArray
import org.json.JSONObject

/** What one merge found: the duplicate add-on lists it took out. */
class AddonMergeReport {
    /** Profile id to the ids of the duplicate lists taken out. */
    val removed = HashMap<Int, MutableSet<String>>()
}

/**
 * Add-on lists' on/off across devices: the most recent change wins, whichever device made it. Each
 * add-on list carries "enabledAt" (when its on/off last changed, epoch ms; 0 = unknown). Every save
 * carries [KEY] (per profile: "addon_enabled_by_tv_p2"), a normal string entry whose value is a JSON
 * object of list id to { "enabled": on/off, "at": epoch ms }, for add-on lists only. The older format
 * (list id to true/false) is still read, as at = 0, and never wins. Every device (TV, phone, desktop)
 * stamps the current time when the user turns a list on or off; no device stamps a list on its own.
 * When setups are combined ([reconcile]) each add-on list takes the map's value when the map's time is
 * newer, keeps its own when its own time is newer, and on a tie is off if either side is off. Every
 * device writes the map back from the result after its merge. A list removed on any device stays
 * removed: only lists still in the combined setup are touched, nothing is added back.
 */
internal object TvAddonEnabled {
    const val KEY = "addon_enabled_by_tv"
    private val PROFILE_SUFFIX = Regex("""_p\d+$""")

    /** One list's on/off and when it was set (epoch ms; 0 = unknown). */
    data class Mark(val enabled: Boolean, val at: Long)

    /** Whether the stored or synced key [name] is the add-on on/off map (any profile). */
    fun isKey(name: String): Boolean = name.replace(PROFILE_SUFFIX, "") == KEY

    /** The map's key for a playlists key ("playlists_p2" is "addon_enabled_by_tv_p2"). */
    fun keyFor(playlistsKey: String): String = KEY + (PROFILE_SUFFIX.find(playlistsKey)?.value ?: "")

    /** List id to on/off and its time for the add-on lists in [playlistsRaw] (a JSON array of playlists). */
    fun fromPlaylists(playlistsRaw: String?): Map<String, Mark> {
        if (playlistsRaw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = JSONArray(playlistsRaw)
            val out = LinkedHashMap<String, Mark>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotBlank() && AddonListDuplicates.key(o) != null) out[id] = markOf(o)
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** A playlist object's own on/off and time. */
    fun markOf(o: JSONObject): Mark = Mark(o.optBoolean("enabled", true), o.optLong("enabledAt", 0L))

    /**
     * The map in a sync entry's value [raw]: { id: { "enabled", "at" } }, or the older { id: true|false }
     * (read as at = 0). Anything unreadable is skipped.
     */
    fun decode(raw: String?): Map<String, Mark> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            val out = LinkedHashMap<String, Mark>()
            o.keys().forEach { id ->
                if (id.isBlank()) return@forEach
                when (val v = o.opt(id)) {
                    is Boolean -> out[id] = Mark(v, 0L)
                    is JSONObject -> if (v.has("enabled")) out[id] = Mark(v.optBoolean("enabled", true), v.optLong("at", 0L))
                    else -> Unit
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** The map stored under [mapKey] in the sync data [data] (empty when there is none). */
    fun read(data: JSONObject?, mapKey: String): Map<String, Mark> = decode(data?.optJSONObject(mapKey)?.optString("v"))

    fun encode(map: Map<String, Mark>): String = JSONObject().apply {
        map.forEach { (id, m) -> put(id, JSONObject().put("enabled", m.enabled).put("at", m.at)) }
    }.toString()

    /** The sync entry holding [map]. */
    fun entry(map: Map<String, Mark>): JSONObject = JSONObject().put("t", "str").put("v", encode(map))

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
     * Whether the map entry [m] beats a list's own mark [own]: a timed map wins when its time is
     * newer, and on equal timed marks off wins on every device. When both sides have no timestamp
     * (the older map format or never-toggled legacy rows), off also wins deterministically so the
     * merged result does not depend on which side was local. A timed list never loses to an
     * untimed map entry.
     */
    fun mapWins(m: Mark?, own: Mark): Boolean = when {
        m == null -> false
        m.at > 0L -> m.at > own.at || (m.at == own.at && (!m.enabled || own.enabled))
        own.at > 0L -> false
        else -> !m.enabled && own.enabled
    }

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
        val arr = JSONArray(playlistsRaw)
        var changed = false
        val out = JSONArray()
        val written = LinkedHashMap<String, Mark>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            val id = o?.optString("id").orEmpty()
            if (o == null || id.isBlank() || AddonListDuplicates.key(o) == null) {
                out.put(arr.opt(i))
                continue
            }
            val own = markOf(o)
            val m = map[id]
            val pick = if (mapWins(m, own)) m!! else own
            if (pick != own) {
                out.put(JSONObject(o.toString()).put("enabled", pick.enabled).put("enabledAt", pick.at))
                changed = true
            } else {
                out.put(o)
            }
            if (pick.at > 0L || m != null) written[id] = pick
        }
        return (if (changed) out.toString() else playlistsRaw) to written
    }
}

/**
 * Add-on lists saved twice for the same catalog. Lists saved before the shared id existed have a
 * random id; newer ones have "addon_<hash>" (the same on every device), so after a sync the same
 * catalog could be there twice, both loading channels. Two add-on lists are the same when they have
 * the same add-on address (see [addonListBase]), type (blank is "tv") and catalog id. One is kept:
 * the one with the shared id, else the one already on this device.
 */
internal object AddonListDuplicates {

    private fun key(sourceType: String, url: String, addonType: String, addonCatalog: String): String? {
        if (sourceType != PlaylistSource.ADDON_TYPE || url.isBlank()) return null
        return "${addonListBase(url)}|${liveCatalogType(addonType)}|$addonCatalog"
    }

    fun key(s: PlaylistSource): String? = if (!s.isAddon) null else key(s.sourceType, s.url, s.addonType, s.addonCatalog)

    fun key(o: JSONObject): String? =
        if (o.has("stalkerConfig")) null
        else key(o.optString("sourceType"), o.optString("url"), o.optString("addonType"), o.optString("addonCatalog"))

    private fun hasSharedId(s: PlaylistSource) = s.id == addonListId(s.url, s.addonCatalog, s.addonType)

    private fun hasSharedId(o: JSONObject) =
        o.optString("id") == addonListId(o.optString("url"), o.optString("addonCatalog"), o.optString("addonType"))

    /**
     * [list] with its duplicate add-on lists taken out (on this device, when lists are read). Every
     * copy is this device's own, so the kept list keeps its own on/off value.
     */
    fun collapse(list: List<PlaylistSource>): List<PlaylistSource> {
        val drop = HashSet<String>()
        val replace = HashMap<String, PlaylistSource>()
        list.filter { key(it) != null }.groupBy { key(it) }.values.forEach { members ->
            if (members.size < 2) return@forEach
            val keep = members.firstOrNull { hasSharedId(it) } ?: members.first()
            val ordered = listOf(keep) + members.filter { it.id != keep.id }
            val latest = ordered.maxByOrNull { it.enabledAt } ?: keep
            val pick = if (latest.enabledAt > 0L) latest
            else keep.copy(enabled = members.all { it.enabled }, enabledAt = 0L)
            if (keep.enabled != pick.enabled || keep.enabledAt != pick.enabledAt) {
                replace[keep.id] = keep.copy(enabled = pick.enabled, enabledAt = pick.enabledAt)
            }
            members.forEach { if (it.id != keep.id) drop += it.id }
        }
        if (drop.isEmpty() && replace.isEmpty()) return list
        return list.mapNotNull { source ->
            when {
                source.id in drop -> null
                replace[source.id] != null -> replace[source.id]
                else -> source
            }
        }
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
        profileId: Int,
        report: AddonMergeReport?
    ): String {
        val merged = JSONArray(mergedRaw)
        val items = (0 until merged.length()).mapNotNull { merged.optJSONObject(it) }
        val groups = LinkedHashMap<String, MutableList<JSONObject>>()
        items.forEach { o -> key(o)?.let { groups.getOrPut(it) { ArrayList() } += o } }
        if (groups.values.none { it.size > 1 }) return mergedRaw
        val localIds = ids(localRaw)
        val drop = HashSet<String>()
        val replace = HashMap<String, JSONObject>()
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
                replace[keepId] = JSONObject(keep.toString()).put("enabled", pick.enabled).put("enabledAt", pick.at)
            }
        }
        if (drop.isEmpty()) return mergedRaw
        report?.removed?.getOrPut(profileId) { HashSet() }?.addAll(drop)
        val out = JSONArray()
        items.forEach { o ->
            val id = o.optString("id")
            if (id !in drop) out.put(replace[id] ?: o)
        }
        return out.toString()
    }

    private fun ids(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNullTo(HashSet()) { arr.optJSONObject(it)?.optString("id")?.ifBlank { null } }
        }.getOrDefault(emptySet())
    }
}
