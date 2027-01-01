package com.nuvio.app.livetv.sync

import com.nuvio.app.core.drive.driveJson
import com.nuvio.app.core.drive.driveString
import com.nuvio.app.core.drive.parseDriveJsonObject
import com.nuvio.app.livetv.data.AddonListDuplicates
import com.nuvio.app.livetv.data.AddonMergeReport
import com.nuvio.app.livetv.data.SyncManifest
import com.nuvio.app.livetv.data.TvAddonEnabled
import com.nuvio.app.livetv.record.RecordingResumeCodec
import com.nuvio.app.music.MusicSyncBridge
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The setup-merging rules of [LiveTvDriveSync], shared by Android and iOS and the same "newest
 * wins, never overwrite the other device's changes" rules the TV app uses. All values are the
 * `{ "t": type, "v": value }` entries written by `LiveTvPreferences.exportForSyncJson`.
 */
internal fun mergeLiveTvSetups(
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
        mergeParts(base?.let(com.nuvio.app.core.sync.SharedSources::of), here, there, localWinsWithoutBase, removedHere, report)
    )
    com.nuvio.app.core.sync.SharedAccounts.combine(out, here, there)
    // A device without a list of favourites never had one; that takes nobody else's away.
    (here.keys + there.keys).filter { it.replace(PROFILE_SUFFIX_RE, "") == "favorites" && it !in out }
        .forEach { k -> (here[k] ?: there[k])?.let { out[k] = it } }
    com.nuvio.app.core.sync.SetupLeader.settle(out, here, there, known = base != null)
    return JsonObject(out)
}

private fun mergeParts(
    base: JsonObject?,
    local: JsonObject,
    remote: JsonObject,
    localWinsWithoutBase: Boolean,
    removedHere: Set<String>,
    report: AddonMergeReport?,
): JsonObject {
    val localManifest = SyncManifest.parse(local)
    val remoteManifest = SyncManifest.parse(remote)
    val manifestFields = localManifest?.playlistFields.orEmpty() + remoteManifest?.playlistFields.orEmpty()
    fun baseNameOf(key: String) = key.replace(PROFILE_SUFFIX_RE, "")
    if (base == null) {
        // Nothing synced on this TV yet (or since an older version): one side's settings win,
        // but playlists and guides from both are kept. Taking one TV's whole list lost the
        // playlists only the other TVs had.
        val (first, second) = if (localWinsWithoutBase) local to remote else remote to local
        val out = LinkedHashMap<String, JsonElement>(first)
        for (k in (first.keys.asSequence() + second.keys.asSequence())
            .filter { baseNameOf(it) in SOURCE_LISTS }
            .distinct()
        ) {
            val a = first[k] as? JsonObject
            val b = second[k] as? JsonObject
            if (b == null) continue
            if (a == null) {
                val merged = runCatching {
                    unionSources(
                        "[]",
                        b.driveString("v"),
                        removedForKey(k, removedHere),
                        (if (localWinsWithoutBase) remoteManifest else localManifest)?.playlistFields ?: emptySet(),
                    )
                }.getOrNull()
                out[k] = JsonObject(
                    LinkedHashMap<String, JsonElement>(b).apply {
                        put("v", JsonPrimitive(merged ?: b.driveString("v")))
                    }
                )
                continue
            }
            runCatching {
                unionSources(
                    a.driveString("v"),
                    b.driveString("v"),
                    removedForKey(k, removedHere),
                    (if (localWinsWithoutBase) localManifest else remoteManifest)?.playlistFields ?: emptySet(),
                )
            }.getOrNull()?.let { merged ->
                out[k] = JsonObject(LinkedHashMap<String, JsonElement>(a).apply { put("v", JsonPrimitive(merged)) })
            }
        }
        // Personal choices made on either device are kept; taking one side's whole list
        // lost the other device's favourites and hidden channels.
        for (k in first.keys.filter { baseNameOf(it) in PERSONAL_UNION_KEYS }) {
            val a = first[k] as? JsonObject ?: continue
            val b = second[k] as? JsonObject ?: continue
            runCatching { unionEntry(a, b) }.getOrNull()?.let { out[k] = it }
        }
        (first[CUSTOM_GROUPS_KEY] as? JsonObject)?.let { a ->
            (second[CUSTOM_GROUPS_KEY] as? JsonObject)?.let { b ->
                runCatching { unionCustomGroups(a, b) }.getOrNull()?.let { out[CUSTOM_GROUPS_KEY] = it }
            }
        }
        combineMusic(out, local, remote)
        applyTvAddonMap(out, local, remote, report)
        out.remove(SyncManifest.KEY)
        // This copy is the winning side's settings plus both sides' source lists: a key only
        // the losing side had is not a deletion. Claim only the keys it actually carries, or
        // a device that pushes before its first pull would have every other device delete them.
        if (localManifest != null || remoteManifest != null) {
            // Exact key names: a shared "custom_channels" / "playlists" claim only ever claims
            // itself and can never claim or delete profile 2's suffixed key.
            val present = out.keys
            SyncManifest.entry(present, manifestFields)?.let {
                out[SyncManifest.KEY] = it
            }
        }
        return JsonObject(out)
    }
    val out = LinkedHashMap<String, JsonElement>(remote)
    val keys = HashSet<String>().apply {
        local.keys.forEach { add(it) }
        base.keys.forEach { add(it) }
    }
    keys.remove(SyncManifest.KEY)
    for (k in keys) {
        val l = local[k]?.toString()
        val b = base[k]?.toString()
        // A value only this device has, on a build that cannot claim the key (an older app,
        // a phone) is not a deletion: without this the merged copy dropped it and the
        // manifest then made every device delete it.
        val remoteClaimsKey = remoteManifest?.keys?.contains(k) == true
        val keyBlind = local.containsKey(k) && !remote.containsKey(k) && !remoteClaimsKey
        if (keyBlind) {
            local[k]?.let { out[k] = it }
            continue
        }
        // A source list missing on the other side (empty copy, older build, cleared TV) is
        // not a deletion of everything this TV has: keep ours; removals travel as tombstones.
        if (baseNameOf(k) in SOURCE_LISTS && local.containsKey(k) && !remote.containsKey(k)) {
            local[k]?.let { out[k] = it }
            continue
        }
        // Unchanged here since the last sync, but the other device's encoder can't write the
        // series fields: its copy looks like they were cleared. Merge anyway so they survive.
        val needsSeriesGuard = l == b && baseNameOf(k) in SOURCE_LISTS && local.containsKey(k) && remote.containsKey(k) &&
            SyncManifest.SERIES_FIELDS.any { it !in (remoteManifest?.playlistFields ?: emptySet()) }
        if (l != b || needsSeriesGuard) {
            // Playlists and guides are lists: combine them source by source, setting by
            // setting. Taking this TV's whole list whenever anything in it had changed (a
            // playlist switched off, the server's time zone learned) threw away the other
            // TV's edits, like a provider's new server address, and then sent the old one back.
            // A list missing on one side counts as empty (never "remove everything").
            val listMerged = if (baseNameOf(k) in SOURCE_LISTS && (local.containsKey(k) || remote.containsKey(k))) {
                runCatching {
                    mergeSources(
                        (base[k] as? JsonObject)?.driveString("v"),
                        (local[k] as? JsonObject)?.driveString("v") ?: "[]",
                        (remote[k] as? JsonObject)?.driveString("v") ?: "[]",
                        removedForKey(k, removedHere),
                        remoteManifest?.playlistFields ?: emptySet(),
                    )
                }.getOrNull()
            } else null
            // TV's rule: favourites, hidden channels and groups, channel copies and your own groups are merged
            // item by item against the last synced copy, so a removal on one device goes everywhere.
            val personalMerged = mergeItemsLikeTv(k, base[k] as? JsonObject, local[k] as? JsonObject, remote[k] as? JsonObject) ?: when {
                k in PERSONAL_UNION_KEYS -> {
                    val lo = local[k] as? JsonObject
                    val ro = remote[k] as? JsonObject
                    if (lo != null && ro != null) runCatching { unionEntry(lo, ro) }.getOrNull() else null
                }
                k == CUSTOM_GROUPS_KEY -> {
                    val lo = local[k] as? JsonObject
                    val ro = remote[k] as? JsonObject
                    if (lo != null && ro != null) runCatching { unionCustomGroups(lo, ro) }.getOrNull() else null
                }
                baseNameOf(k) == RecordingResumeCodec.SYNC_KEY -> {
                    // TV's recording_watched rule: per recording, whichever side changed it last
                    // wins (watched and cleared tombstones included; see RecordingResumeCodec).
                    val lo = local[k] as? JsonObject
                    val ro = remote[k] as? JsonObject
                    if (ro == null) null else runCatching { mergeRecordingWatchedEntry(lo, ro) }.getOrNull()
                }
                else -> null
            }
            val shell = (local[k] as? JsonObject) ?: (remote[k] as? JsonObject)
            when {
                personalMerged != null -> out[k] = personalMerged
                listMerged != null && shell != null ->
                    out[k] = JsonObject(LinkedHashMap<String, JsonElement>(shell).apply { put("v", JsonPrimitive(listMerged)) })
                local.containsKey(k) -> local[k]?.let { out[k] = it }
                else -> out.remove(k)
            }
        }
    }
    out.remove(SyncManifest.KEY)
    combineMusic(out, local, remote)
    applyTvAddonMap(out, local, remote, report)
    // The merged copy may claim a key only when it carries it (harmless), when this device
    // deleted it since the last sync, or when the sender's own build claimed it and its copy
    // lacks it (a real deletion). Anything else would turn "never had it here" into "delete
    // it everywhere".
    if (localManifest != null || remoteManifest != null) {
        val claims = HashSet<String>()
        out.keys.forEach { claims += it }
        base.keys.forEach { if (it !in local.keys) claims += it }
        remoteManifest?.keys.orEmpty().forEach { if (it !in remote.keys) claims += it }
        SyncManifest.entry(claims, manifestFields)?.let {
            out[SyncManifest.KEY] = it
        }
    }
    return JsonObject(out)
}

/**
 * Add-on lists' on/off: the most recent change wins, whichever device made it. Duplicate add-on
 * lists are taken out (see AddonListDuplicates), each add-on list still in the playlists in [out]
 * takes the newest entry of the on/off maps ("addon_enabled_by_tv", from [local], [remote] and
 * [out]) unless its own "enabledAt" is strictly newer (see TvAddonEnabled.mapWins), and the map is written back from the result.
 * Like every device, this phone writes the map after its merge whenever there are add-on lists
 * (or a map came in). Lists already gone from [out] (removed on a device) are never added back.
 */
private fun applyTvAddonMap(
    out: MutableMap<String, JsonElement>,
    local: JsonObject,
    remote: JsonObject,
    report: AddonMergeReport?,
) {
    val rules = TvAddonEnabled
    val mapKey = TvAddonEnabled.KEY
    val hadMap = remote.containsKey(mapKey) || local.containsKey(mapKey) || out.containsKey(mapKey)
    val k = "playlists"
    val entry = out[k] as? JsonObject ?: return
    val raw = entry.driveString("v")
    val localRaw = (local[k] as? JsonObject)?.driveString("v")
    // This phone's own lists, the other device's own lists (its saved copy can hold a newer change than its
    // map), and every map seen in this merge: the newest entry per list.
    val remoteRaw = (remote[k] as? JsonObject)?.driveString("v")
    fun readMap(o: JsonObject): Map<String, TvAddonEnabled.Mark> =
        if (!o.containsKey(mapKey)) emptyMap() else rules.read(o)
    val marks = rules.newest(
        rules.fromPlaylists(localRaw),
        rules.fromPlaylists(remoteRaw),
        readMap(local),
        readMap(remote),
        readMap(JsonObject(out)),
    )
    val fixed = runCatching {
        val collapsed = AddonListDuplicates.collapseMerged(raw, localRaw, marks, report)
        rules.reconcile(collapsed, marks)
    }.getOrNull() ?: return
    if (fixed.first != raw) {
        out[k] = JsonObject(LinkedHashMap<String, JsonElement>(entry).apply { put("v", JsonPrimitive(fixed.first)) })
    }
    val hasAddonLists = rules.fromPlaylists(fixed.first).isNotEmpty()
    if (hadMap || hasAddonLists) out[mapKey] = rules.entry(fixed.second)
}

/**
 * Three-way merge of one of TV's item lists, as TV's LiveTvDriveSync.mergeItems does: items added or removed on
 * this device since the last sync are added or removed, everything else comes from the other device. Null (the
 * other rules apply) for any other key, or when the other device has no value for it.
 */
private fun mergeItemsLikeTv(k: String, b: JsonObject?, l: JsonObject?, r: JsonObject?): JsonObject? {
    val name = k.replace(PROFILE_SUFFIX_RE, "")
    if (name !in TV_ITEM_KEYS || r == null) return null
    val shell = LinkedHashMap<String, JsonElement>(l ?: r)
    return when (name) {
        in TV_SET_ITEM_KEYS -> {
            fun set(e: JsonObject?) = readStringValues(e?.get("v"))
            shell["t"] = JsonPrimitive("s")
            shell["v"] = JsonArray(mergeItemList(set(b), set(l), set(r)).map { JsonPrimitive(it) })
            JsonObject(shell)
        }
        "favorites" -> {
            fun list(e: JsonObject?) = readStringValues(e?.get("v"))
            shell["v"] = JsonPrimitive(JsonArray(mergeItemList(list(b), list(l), list(r)).map { JsonPrimitive(it) }).toString())
            JsonObject(shell)
        }
        "channel_copies" -> {
            fun copies(e: JsonObject?): Map<String, List<String>> {
                val raw = e?.driveString("v")
                if (raw.isNullOrBlank()) return emptyMap()
                val o = parseDriveJsonObject(raw) ?: error("Expected a JSON object")
                return o.keys.associateWith { g -> readStringValues(o[g]) }
            }
            val bm = copies(b)
            val lm = copies(l)
            val rm = copies(r)
            val out = LinkedHashMap<String, JsonElement>()
            mergeItemList(bm.keys.toList(), lm.keys.toList(), rm.keys.toList()).forEach { g ->
                val v = mergeItemList(bm[g].orEmpty(), lm[g].orEmpty(), rm[g].orEmpty())
                if (v.isNotEmpty()) out[g] = JsonArray(v.map { JsonPrimitive(it) })
            }
            shell["v"] = JsonPrimitive(JsonObject(out).toString())
            JsonObject(shell)
        }
        "custom_groups" -> {
            fun groups(e: JsonObject?): LinkedHashMap<String, JsonObject> {
                val out = LinkedHashMap<String, JsonObject>()
                val raw = e?.driveString("v")
                if (raw.isNullOrBlank()) return out
                val arr = driveJson.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")
                for (i in 0 until arr.size) {
                    val o = arr[i] as? JsonObject ?: continue
                    val id = o.driveString("id")
                    if (id.isNotBlank()) out[id] = o
                }
                return out
            }
            fun keys(o: JsonObject?) = readStringValues(o?.get("keys"))
            val bg = groups(b)
            val lg = groups(l)
            val rg = groups(r)
            val out = ArrayList<JsonElement>()
            mergeItemList(bg.keys.toList(), lg.keys.toList(), rg.keys.toList()).forEach { id ->
                val lo = lg[id]
                val bo = bg[id]
                val ro = rg[id]
                val baseGroup = ro ?: lo
                if (baseGroup != null) {
                    val g = LinkedHashMap<String, JsonElement>(baseGroup)
                    if (lo != null && bo != null && ro != null) {
                        if (lo.driveString("name") != bo.driveString("name")) {
                            g["name"] = JsonPrimitive(lo.driveString("name"))
                        }
                        g["keys"] = JsonArray(
                            mergeItemList(keys(bo), keys(lo), keys(ro)).map { JsonPrimitive(it) }
                        )
                    }
                    out += JsonObject(g)
                }
            }
            shell["v"] = JsonPrimitive(JsonArray(out).toString())
            JsonObject(shell)
        }
        else -> null
    }
}

/** TV's list merge: the other device's list without what this device removed since the last sync, plus what it added. */
private fun mergeItemList(base: List<String>, local: List<String>, remote: List<String>): List<String> {
    val baseSet = base.toHashSet()
    val localSet = local.toHashSet()
    val removedHere = base.filterTo(HashSet()) { it !in localSet }
    val kept = LinkedHashSet<String>()
    remote.forEach { if (it !in removedHere) kept += it }
    local.forEach { if (it !in baseSet) kept += it }
    val movedHere = base.filter { it in localSet } != local.filter { it in baseSet }
    if (!movedHere) return kept.toList()
    val out = LinkedHashSet<String>()
    local.forEach { if (it in kept) out += it }
    out += kept
    return out.toList()
}

/**
 * TV's `recording_watched` item merge: per recording the newest change wins (each value ends
 * with the time it changed; see [RecordingResumeCodec]). [remote] has the value (the caller
 * only merges when the other device has one); [local] may be missing.
 */
private fun mergeRecordingWatchedEntry(local: JsonObject?, remote: JsonObject): JsonObject {
    val shell = LinkedHashMap<String, JsonElement>(local ?: remote)
    val merged = RecordingResumeCodec.mergeSyncedBlob(
        localRaw = local?.driveString("v"),
        remoteRaw = remote.driveString("v"),
    )
    shell["v"] = JsonPrimitive(merged)
    return JsonObject(shell)
}

private fun unionEntry(first: JsonObject, second: JsonObject): JsonObject {
    val out = LinkedHashMap<String, JsonElement>(first)
    val type = driveElementString(first, "t").ifBlank { second.driveString("t") }
    val values = LinkedHashSet<String>()
    values.addAll(readStringValues(first["v"]))
    values.addAll(readStringValues(second["v"]))
    if (type == "s") out["v"] = JsonArray(values.map { JsonPrimitive(it) })
    else out["v"] = JsonPrimitive(JsonArray(values.map { JsonPrimitive(it) }).toString())
    return JsonObject(out)
}

private fun driveElementString(obj: JsonObject, key: String): String =
    when (val value = obj[key]) {
        null -> ""
        is JsonNull -> ""
        is JsonPrimitive -> value.content
        else -> value.toString()
    }

private fun readStringValues(value: JsonElement?): List<String> = when (value) {
    is JsonArray -> value.mapNotNull { el -> jsonValueText(el)?.takeIf { it.isNotBlank() } }
    is JsonPrimitive -> runCatching {
        val arr = driveJson.parseToJsonElement(value.content) as? JsonArray ?: error("Expected a JSON array")
        arr.mapNotNull { el -> jsonValueText(el)?.takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList())
    else -> emptyList()
}

private fun jsonValueText(el: JsonElement?): String? = when (el) {
    null -> null
    is JsonNull -> null
    is JsonPrimitive -> el.content
    else -> el.toString()
}

/** Custom groups from both devices: same id keeps one group, with both channel lists combined. */
private fun unionCustomGroups(first: JsonObject, second: JsonObject): JsonObject {
    val out = LinkedHashMap<String, JsonElement>(first)
    val merged = LinkedHashMap<String, JsonObject>()
    fun add(entry: JsonObject?) {
        val raw = entry?.driveString("v") ?: return
        runCatching {
            val arr = driveJson.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")
            for (i in 0 until arr.size) {
                val group = arr[i] as? JsonObject ?: continue
                val id = group.driveString("id").ifBlank { "group-$i" }
                val existing = merged[id]
                if (existing == null) {
                    merged[id] = JsonObject(group)
                } else {
                    val keys = LinkedHashSet<String>()
                    (existing["keys"] as? JsonArray)?.forEach { el ->
                        jsonValueText(el)?.takeIf { it.isNotBlank() }?.let { keys += it }
                    }
                    (group["keys"] as? JsonArray)?.forEach { el ->
                        jsonValueText(el)?.takeIf { it.isNotBlank() }?.let { keys += it }
                    }
                    val next = LinkedHashMap<String, JsonElement>(existing)
                    next["keys"] = JsonArray(keys.map { JsonPrimitive(it) })
                    if (existing.driveString("name").isBlank()) {
                        next["name"] = JsonPrimitive(group.driveString("name"))
                    }
                    merged[id] = JsonObject(next)
                }
            }
        }
    }
    add(first)
    add(second)
    out["v"] = JsonPrimitive(JsonArray(merged.values.toList()).toString())
    return JsonObject(out)
}

/**
 * Three-way merge of two source lists (JSON arrays of objects with an "id"): sources added
 * or removed on either TV are added or removed, and within a source each setting changed on
 * this TV since the last sync is kept, everything else comes from the other TV.
 */
private fun mergeSources(
    baseRaw: String?,
    localRaw: String,
    remoteRaw: String,
    removedHere: Set<String>,
    remotePlaylistFields: Set<String> = emptySet(),
): String {
    val base = readSources(baseRaw)
    val local = readSources(localRaw)
    val remote = readSources(remoteRaw)
    val result = ArrayList<JsonObject>()
    // The other TV's order, with its additions and edits.
    for ((id, r) in remote) {
        val l = local[id]
        val b = base[id]
        when {
            // Removed on this TV (by you) since the last sync: stays removed.
            l == null && id in removedHere -> continue
            // Missing here but never removed here (this TV didn't get it yet, or lost it):
            // kept. Only a removal someone actually made takes a source off the other TVs.
            l == null -> result += r
            b == null -> { // On both TVs but new to the last sync: the other TV's.
                val merged = LinkedHashMap<String, JsonElement>(r)
                for (f in SyncManifest.SERIES_FIELDS) {
                    if (!merged.containsKey(f) && f !in remotePlaylistFields && l.containsKey(f)) {
                        l[f]?.let { merged[f] = it }
                    }
                }
                result += JsonObject(merged)
            }
            else -> {
                val merged = LinkedHashMap<String, JsonElement>(r)
                l.keys.forEach { f ->
                    if (l[f]?.toString() != b[f]?.toString()) {
                        l[f]?.let { merged[f] = it }
                    }
                }
                result += JsonObject(merged)
            }
        }
    }
    // Added on this TV since the last sync.
    for ((id, l) in local) {
        if (id !in remote && id !in base) result += l
    }
    return JsonArray(result).toString()
}

private fun readSources(raw: String?): LinkedHashMap<String, JsonObject> {
    val out = LinkedHashMap<String, JsonObject>()
    if (raw.isNullOrBlank()) return out
    val arr = driveJson.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")
    for (element in arr) {
        val o = element as? JsonObject ?: continue
        val id = o.driveString("id")
        if (id.isNotBlank()) out[id] = o
    }
    return out
}

/**
 * Two source lists combined with nothing synced to compare against: every source in [firstRaw]
 * (its versions win), then those only in [secondRaw], except ones removed on this TV.
 */
private fun unionSources(
    firstRaw: String,
    secondRaw: String,
    removedHere: Set<String>,
    winnerPlaylistFields: Set<String> = emptySet(),
): String {
    val first = readSources(firstRaw)
    val second = readSources(secondRaw)
    val result = ArrayList<JsonObject>()
    // Tombstoned ids are left out of both sides: a removal on this device wins without a base.
    first.values.forEach { row -> if (row.driveString("id") !in removedHere) result += row }
    for ((id, o) in second) {
        if (id !in first && id !in removedHere) result += o
    }
    // Series fields the winning side can't write aren't lost: take them from the other row.
    for (i in result.indices) {
        val row = result[i]
        val id = row.driveString("id")
        val loser = if (first.containsKey(id)) second[id] else first[id]
        var updated: LinkedHashMap<String, JsonElement>? = null
        for (f in SyncManifest.SERIES_FIELDS) {
            if (!row.containsKey(f) && f !in winnerPlaylistFields) {
                val value = loser?.get(f) ?: continue
                val map = updated ?: LinkedHashMap<String, JsonElement>(row).also { updated = it }
                map[f] = value
            }
        }
        updated?.let { result[i] = JsonObject(it) }
    }
    return JsonArray(result).toString()
}

/** The music library has its own rules for combining two copies (see MusicLibrarySync on Android). */
private fun combineMusic(out: MutableMap<String, JsonElement>, local: JsonObject, remote: JsonObject) {
    MusicSyncBridge.combined(JsonObject(out), local, remote).forEach { (key, value) ->
        if (value == null) out.remove(key) else out[key] = value
    }
}

/** Settings that are lists of sources, merged source by source. */
private val SOURCE_LISTS = setOf("playlists", "epg_sources", "custom_channels", "music_liked", "music_playlists", "music_addons")

/** Personal choices that combine between devices instead of one side overwriting the other. */
private val PERSONAL_UNION_KEYS = setOf("favorites", "hidden_channels", "hidden_groups", "hidden_playlists")

private const val CUSTOM_GROUPS_KEY = "custom_groups"
private const val CUSTOM_CHANNELS_BASE = "custom_channels"

/** The item keys TV merges three ways (the same names TV uses in its sync file). */
private val TV_ITEM_KEYS = setOf("hidden_channels", "hidden_groups", "vod_hidden_categories", "favorites", "custom_groups", "channel_copies")

private val TV_SET_ITEM_KEYS = setOf("hidden_channels", "hidden_groups", "vod_hidden_categories")

private val PROFILE_SUFFIX_RE = Regex("""_p\d+$""")

private fun profileOfKey(key: String): Int =
    PROFILE_SUFFIX_RE.find(key)?.value?.removePrefix("_p")?.toIntOrNull() ?: 1

/**
 * Tombstones a source list may use: shared mobile playlist/guide tombstones are plain ids and
 * stay global as before; custom 24/7 removals are scoped "profileId|id" (old unscoped ones
 * apply to profile 1). Scoped tombstones for other profiles never remove another profile's list.
 */
private fun removedForKey(key: String, removed: Set<String>): Set<String> {
    val base = key.replace(PROFILE_SUFFIX_RE, "")
    val profileId = profileOfKey(key)
    return removed.mapNotNullTo(HashSet()) { value ->
        val delimiter = value.indexOf('|')
        if (delimiter < 0) {
            if (base == CUSTOM_CHANNELS_BASE) value.takeIf { profileId == 1 } else value
        } else {
            val owner = value.substring(0, delimiter).toIntOrNull()
            value.substring(delimiter + 1).takeIf { owner == profileId }
        }
    }
}
