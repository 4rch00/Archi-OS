package com.nuvio.app.features.iptv.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The TV app's Live TV setup merge (LiveTvDriveSync.merge), ported as-is so a desktop and a TV
 * combine a shared copy the same way.
 *
 * A setup is a JSON object of settings, each `{"t": type, "v": value}`. Two settings are lists of
 * sources ("playlists", "epg_sources", whose "v" is a JSON array string of objects with an "id"),
 * and those are combined source by source; every other setting is taken whole.
 */
internal object LiveTvMerge {
    val SOURCE_LISTS = setOf("playlists", "epg_sources", "music_liked", "music_playlists")
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Combines two setups setting by setting: whatever this device changed since the last sync
     * ([base]) is kept, everything else comes from the other device. Without a base,
     * [localWinsWithoutBase] decides, but playlists and guides from both are kept. Afterwards the
     * add-on list on/off rule is applied (see [applyTvAddonMap]); duplicate add-on lists taken
     * out are noted in [report].
     */
    fun merge(
        base: JsonObject?,
        local: JsonObject,
        remote: JsonObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: AddonMergeReport? = null,
    ): JsonObject {
        val here = com.nuvio.app.core.sync.SharedSources.of(local)
        val there = com.nuvio.app.core.sync.SharedSources.of(remote)
        val out = LinkedHashMap<String, JsonElement>(
            mergeParts(base?.let(com.nuvio.app.core.sync.SharedSources::of), here, there, localWinsWithoutBase, removedHere, report),
        )
        com.nuvio.app.core.sync.SharedAccounts.combine(out, here, there)
        // A device without a list of favourites never had one; that takes nobody else's away.
        (here.keys + there.keys).filter { it.replace(PROFILE_SUFFIX, "") == "favorites" && it !in out }
            .forEach { k -> (here[k] ?: there[k])?.let { out[k] = it } }
        com.nuvio.app.core.sync.SetupLeader.settle(out, here, there, known = base != null)
        return JsonObject(out)
    }

    /** The other device's list without what was taken out here since the last sync, plus what was added here. */
    private fun mergeItems(base: List<String>, local: List<String>, remote: List<String>): List<String> {
        val before = base.toHashSet()
        val now = local.toHashSet()
        val kept = LinkedHashSet<String>()
        remote.forEach { if (it in now || it !in before) kept += it }
        local.forEach { if (it !in before) kept += it }
        if (base.filter { it in now } == local.filter { it in before }) return kept.toList()
        return (local.filter { it in kept } + kept).distinct()
    }

    private fun items(entry: JsonElement?): List<String> = (entry as? JsonObject)?.str("v")
        ?.let { raw -> runCatching { json.parseToJsonElement(raw).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull() }.orEmpty()

    private fun mergeParts(
        base: JsonObject?,
        local: JsonObject,
        remote: JsonObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: AddonMergeReport?,
    ): JsonObject {
        if (base == null) {
            val (first, second) = if (localWinsWithoutBase) local to remote else remote to local
            val out = LinkedHashMap(first)
            // A first sync never drops settings only one side has.
            second.forEach { (k, v) -> if (!out.containsKey(k)) out[k] = v }
            // Favourites and hidden channels/groups are personal: keep both sides' entries.
            unionPersonal(out, first, second)
            // The person's own arrangements: this device's group order wins a first sync.
            local.forEach { (k, v) -> if (k.replace(PROFILE_SUFFIX, "") in LOCAL_ORDER_KEYS) out[k] = v }
            for (k in SOURCE_LISTS) {
                val a = first[k] as? JsonObject
                val b = second[k] as? JsonObject ?: continue
                if (a == null) { out[k] = b; continue }
                runCatching { unionSources(a.str("v"), b.str("v"), removedHere) }.getOrNull()
                    ?.let { out[k] = JsonObject(a + ("v" to JsonPrimitive(it))) }
            }
            applyTvAddonMap(out, local, remote, report)
            return JsonObject(out)
        }
        val out = LinkedHashMap(remote)
        val keys = LinkedHashSet<String>().apply { addAll(local.keys); addAll(base.keys) }
        for (k in keys) {
            val l = local[k]?.toString()
            val b = base[k]?.toString()
            if (l == b) continue
            val listMerged = if (k in SOURCE_LISTS && (local.containsKey(k) || remote.containsKey(k))) {
                runCatching {
                    mergeSources(
                        (base[k] as? JsonObject)?.str("v"),
                        (local[k] as? JsonObject)?.str("v") ?: "[]",
                        (remote[k] as? JsonObject)?.str("v") ?: "[]",
                        removedHere,
                    )
                }.getOrNull()
            } else null
            val shell = (local[k] as? JsonObject) ?: (remote[k] as? JsonObject)
            when {
                // Starred on the phone and on this computer: both stay, entry by entry, as the TV does it.
                k.replace(PROFILE_SUFFIX, "") == "favorites" && local.containsKey(k) && remote.containsKey(k) ->
                    out[k] = JsonObject((local.getValue(k) as JsonObject) + ("v" to JsonPrimitive(JsonArray(mergeItems(items(base[k]), items(local[k]), items(remote[k])).map(::JsonPrimitive)).toString())))
                listMerged != null && shell != null -> out[k] = JsonObject(shell + ("v" to JsonPrimitive(listMerged)))
                local.containsKey(k) -> out[k] = local.getValue(k)
                else -> out.remove(k)
            }
        }
        applyTvAddonMap(out, local, remote, report)
        return JsonObject(out)
    }

    /**
     * Add-on lists' on/off, in every profile's playlists in [out]: the most recent change wins,
     * whichever device made it. Duplicate add-on lists are taken out (see AddonListDuplicates), each
     * add-on list takes the newest entry of the on/off maps ("addon_enabled_by_tv", per profile, from
     * [local], [remote] and [out]) unless its own "enabledAt" is strictly newer (see TvAddonEnabled.mapWins), and the map is written
     * back from the result. Like every device, this desktop writes the map after its merge whenever
     * there are add-on lists (or a map came in). Lists already gone from [out] (removed on a device)
     * are never added back.
     */
    private fun applyTvAddonMap(
        out: MutableMap<String, JsonElement>,
        local: JsonObject,
        remote: JsonObject,
        report: AddonMergeReport?,
    ) {
        out.keys.toList().filter { it.replace(PROFILE_SUFFIX, "") == "playlists" }.forEach { k ->
            val entry = out[k] as? JsonObject ?: return@forEach
            val mapKey = TvAddonEnabled.keyFor(k)
            val hadMap = remote.containsKey(mapKey) || local.containsKey(mapKey) || out.containsKey(mapKey)
            val raw = entry.str("v")
            val localRaw = (local[k] as? JsonObject)?.str("v")
            // This desktop's own lists, the other device's own lists (its saved copy can hold a newer change than
            // its map), and every map seen in this merge: the newest entry per list.
            val remoteRaw = (remote[k] as? JsonObject)?.str("v")
            val marks = TvAddonEnabled.newest(
                TvAddonEnabled.fromPlaylists(localRaw),
                TvAddonEnabled.fromPlaylists(remoteRaw),
                TvAddonEnabled.read(local, mapKey),
                TvAddonEnabled.read(remote, mapKey),
                TvAddonEnabled.read(out, mapKey),
            )
            val fixed = runCatching {
                val collapsed = AddonListDuplicates.collapseMerged(raw, localRaw, marks, report) ?: raw
                val (lists, map) = TvAddonEnabled.reconcile(collapsed, marks)
                (lists ?: collapsed) to map
            }.getOrNull() ?: return@forEach
            if (fixed.first != raw) fixed.first?.let { out[k] = JsonObject(entry + ("v" to JsonPrimitive(it))) }
            val hasAddonLists = TvAddonEnabled.fromPlaylists(fixed.first).isNotEmpty()
            if (hadMap || hasAddonLists) out[mapKey] = TvAddonEnabled.entry(fixed.second)
        }
    }

    /**
     * Three-way merge of two source lists: sources added or removed on either device are added or
     * removed, and within a source each field changed here since the last sync is kept.
     */
    private fun mergeSources(
        baseRaw: String?,
        localRaw: String,
        remoteRaw: String,
        removedHere: Set<String>,
    ): String {
        val base = readSources(baseRaw)
        val local = readSources(localRaw)
        val remote = readSources(remoteRaw)
        val merged = LinkedHashMap<String, JsonObject>()
        for ((id, r) in remote) {
            val l = local[id]
            val b = base[id]
            when {
                l == null && id in removedHere -> continue
                l == null -> merged[id] = r
                b == null -> merged[id] = r
                else -> {
                    val m = LinkedHashMap(r)
                    for ((f, value) in l) {
                        if (value.toString() != b[f]?.toString()) m[f] = value
                    }
                    merged[id] = JsonObject(m)
                }
            }
        }
        for ((id, l) in local) if (id !in remote && id !in base) merged[id] = l
        // Playlist order is part of the setup: this device's order when it was changed since the
        // last sync, otherwise the other device's, with anything only this one has appended.
        val common = base.keys.filter { it in local && it in remote }
        val localOrder = local.keys.filter { it in common }
        val baseOrder = base.keys.filter { it in common }
        val localReordered = localOrder.size >= 2 && localOrder != baseOrder
        val order = if (localReordered) {
            local.keys + remote.keys.filter { it !in local }
        } else {
            remote.keys + local.keys.filter { it !in remote }
        }
        return JsonArray(order.mapNotNull { merged[it] }).toString()
    }

    /** First sync: keep both sides' favourites and hidden channels/groups. */
    private fun unionPersonal(out: MutableMap<String, JsonElement>, first: JsonObject, second: JsonObject) {
        for (k in first.keys + second.keys) {
            if (k.replace(PROFILE_SUFFIX, "") !in PERSONAL_UNION_KEYS) continue
            val a = first[k] as? JsonObject ?: continue
            val b = second[k] as? JsonObject ?: continue
            val ta = a.str("t")
            val tb = b.str("t")
            if (ta == "s" && tb == "s") {
                val values = LinkedHashSet<String>()
                (a["v"] as? JsonArray)?.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(values::add) }
                (b["v"] as? JsonArray)?.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(values::add) }
                out[k] = JsonObject(a + ("v" to JsonArray(values.map(::JsonPrimitive))))
            } else if (ta == "str" && tb == "str") {
                val la = runCatching { json.parseToJsonElement(a.str("v").orEmpty()).jsonArray }.getOrNull() ?: continue
                val lb = runCatching { json.parseToJsonElement(b.str("v").orEmpty()).jsonArray }.getOrNull() ?: continue
                val values = LinkedHashSet<String>()
                la.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(values::add) }
                lb.forEach { (it as? JsonPrimitive)?.contentOrNull?.let(values::add) }
                out[k] = JsonObject(a + ("v" to JsonPrimitive(JsonArray(values.map(::JsonPrimitive)).toString())))
            }
        }
    }

    private val PROFILE_SUFFIX = Regex("""_p\d+$""")
    private val LOCAL_ORDER_KEYS = setOf("group_order", "vod_group_order", "side_menu_order")
    private val PERSONAL_UNION_KEYS = setOf("favorites", "hidden_channels", "hidden_groups", "vod_hidden_categories")

    private fun unionSources(firstRaw: String?, secondRaw: String?, removedHere: Set<String>): String {
        val first = readSources(firstRaw)
        val result = ArrayList<JsonElement>(first.values)
        for ((id, o) in readSources(secondRaw)) {
            if (id !in first && id !in removedHere) result += o
        }
        return JsonArray(result).toString()
    }

    fun readSources(raw: String?): LinkedHashMap<String, JsonObject> {
        val out = LinkedHashMap<String, JsonObject>()
        if (raw.isNullOrBlank()) return out
        val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return out
        for (e in arr) {
            val o = e as? JsonObject ?: continue
            val id = o.str("id")
            if (!id.isNullOrBlank()) out[id] = o
        }
        return out
    }

    fun parse(text: String): JsonObject? = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
