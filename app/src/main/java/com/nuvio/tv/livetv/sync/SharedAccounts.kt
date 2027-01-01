package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What is entered once and then there on every device and in every profile of the account, beside the
 * playlists: the Seerr sign-in (never the password, only the session Seerr gave) and the TMDB key. It travels in the
 * same setup as the playlists' own logins. An empty value means "signed out on purpose"; a device that
 * simply has nothing never says anything about it.
 */
internal object SharedAccounts {
    const val SEERR = "archi_seerr"
    const val TMDB = "archi_tmdb"
    const val PLUGINS = "archi_plugins"
    const val LOOK = "archi_look"
    /** In which order the sources are asked and what they are called, by their own names. */
    const val ORDER = "archi_order"
    val KEYS = setOf(SEERR, TMDB, PLUGINS, LOOK, ORDER)

    /** The colours each profile chose, on whichever device: profile number to theme name. */
    @Volatile var app: Context? = null
    val looks = MutableStateFlow<Map<Int, String>>(emptyMap())

    private fun lookStore(context: Context) = context.applicationContext.getSharedPreferences("shared_look", Context.MODE_PRIVATE)
    private fun readLooks(raw: String?): Map<Int, String> = runCatching { JSONObject(raw.orEmpty()).let { o -> o.keys().asSequence().associate { it.toInt() to o.getString(it) } } }.getOrDefault(emptyMap())

    /** Null for colours mixed by hand: they stay where they were mixed. */
    fun chooseTheme(profileId: Int, name: String?) {
        val context = app ?: return
        val now = readLooks(lookStore(context).getString("all", null))
        val next = if (name == null) now - profileId else now + (profileId to name)
        if (next == now) return
        val out = JSONObject()
        next.toSortedMap().forEach { (k, v) -> out.put(k.toString(), v) }
        lookStore(context).edit().putString("all", out.toString()).apply()
        changes.value++
    }

    /** Changes whenever something is entered here, so it goes out soon. */
    val changes = MutableStateFlow(0)
    /** Changes whenever something came in from another device. */
    val arrived = MutableStateFlow(0)

    private fun seerr(context: Context) = ProtectedProfilePreferences(context.applicationContext, "seerr", "com.nuvio.tv.seerr.v1")

    fun export(context: Context, out: JSONObject) {
        SetupLeader.raw()?.let { out.put(SetupLeader.KEY, JSONObject().put("t", "str").put("v", it)) }
        lookStore(context).getString("all", null)?.let { out.put(LOOK, JSONObject().put("t", "str").put("v", it)) }
        com.nuvio.tv.core.streams.SourceOrder.shared()?.let { out.put(ORDER, JSONObject().put("t", "str").put("v", it)) }
        SharedPlugins.raw(context)?.let { out.put(PLUGINS, JSONObject().put("t", "str").put("v", it)) }
        runCatching { seerr(context).read(1) }.getOrNull()?.let { out.put(SEERR, JSONObject().put("t", "str").put("v", it)) }
        com.nuvio.tv.core.tmdb.TmdbKey.entered(context)?.let { out.put(TMDB, JSONObject().put("t", "str").put("v", it)) }
    }

    fun import(context: Context, data: JSONObject) {
        data.optJSONObject(SetupLeader.KEY)?.optString("v")?.let(SetupLeader::take)
        data.optJSONObject(LOOK)?.optString("v")?.let { if (it != lookStore(context).getString("all", null)) { lookStore(context).edit().putString("all", it).apply(); looks.value = readLooks(it) } }
        data.optJSONObject(ORDER)?.optString("v")?.let(com.nuvio.tv.core.streams.SourceOrder::take)
        data.optJSONObject(PLUGINS)?.optString("v")?.let { SharedPlugins.take(context, it) }
        data.optJSONObject(TMDB)?.optString("v")?.let { if (it != com.nuvio.tv.core.tmdb.TmdbKey.entered(context)) com.nuvio.tv.core.tmdb.TmdbKey.take(context, it) }
        val value = data.optJSONObject(SEERR)?.optString("v") ?: return
        val storage = seerr(context)
        if (runCatching { storage.read(1) }.getOrNull() == value) return
        runCatching { storage.write(1, value) }.onSuccess { arrived.value++ }
    }

    /** Another account's sign-ins are never carried over. */
    fun clear(context: Context) {
        SetupLeader.forget()
        runCatching { seerr(context).clear() }
        SharedPlugins.clear(context)
        com.nuvio.tv.core.streams.SourceOrder.forget()
        lookStore(context).edit().clear().apply()
        com.nuvio.tv.core.tmdb.TmdbKey.take(context, null)
        arrived.value++
    }

    /** Missing on one side is never a removal: the side that has it hands it on. */
    fun combine(out: JSONObject, local: JSONObject, remote: JSONObject) = (KEYS + SetupLeader.KEY).forEach { key ->
        if (!local.has(key) && remote.has(key)) out.put(key, remote.get(key))
        else if (local.has(key) && !remote.has(key)) out.put(key, local.get(key))
    }

    fun any(data: JSONObject): Boolean = listOf(SEERR, TMDB).any { !data.optJSONObject(it)?.optString("v").isNullOrBlank() }
}

/**
 * How the plugins of the main profile are switched, the same on every device. A plugin is named by its
 * repository's address and its own id there, because every app numbers its repositories itself. Kept is what
 * somebody chose, also for plugins this device has not fetched yet. The same as SharedPlugins on phone and PC.
 */
internal object SharedPlugins {
    private const val ALL = "*"
    private const val GROUPED = "#"

    /** Changes whenever another device switched something. */
    val arrived = MutableStateFlow(0)

    private fun store(context: Context) = context.applicationContext.getSharedPreferences("shared_plugins", Context.MODE_PRIVATE)

    fun nameOf(repository: String, id: String): String =
        repository.trim().substringBefore('?').trimEnd('/').removeSuffix("/manifest.json").lowercase() + "|" + id

    fun raw(context: Context): String? = store(context).getString("all", null)

    fun take(context: Context, raw: String) {
        if (raw == raw(context) || runCatching { JSONObject(raw) }.isFailure) return
        store(context).edit().putString("all", raw).apply()
        arrived.value++
    }

    fun clear(context: Context) = store(context).edit().clear().apply()

    fun wants(context: Context, name: String): Boolean? =
        raw(context)?.let { runCatching { JSONObject(it) }.getOrNull() }?.takeIf { it.has(name) }?.optBoolean(name)
    fun on(context: Context) = wants(context, ALL)
    fun grouped(context: Context) = wants(context, GROUPED)

    fun choose(context: Context, chosen: Map<String, Boolean>) {
        val now = runCatching { JSONObject(raw(context).orEmpty()) }.getOrDefault(JSONObject())
        val all = now.keys().asSequence().associateWith { now.optBoolean(it) } + chosen
        val out = JSONObject()
        all.toSortedMap().forEach { (k, v) -> out.put(k, v) }
        store(context).edit().putString("all", out.toString()).apply()
        SharedAccounts.changes.value++
    }
    fun chooseAll(context: Context, on: Boolean) = choose(context, mapOf(ALL to on))
    fun chooseGrouped(context: Context, on: Boolean) = choose(context, mapOf(GROUPED to on))
}

/**
 * Playlists and guides belong to the account, not to a profile. Older versions kept a list per profile
 * ("playlists_p2"): what only such a list has moves to the shared one, and the channels a profile starred
 * from it stay starred.
 */
internal object SharedSources {
    private val PER_PROFILE = Regex("""^(playlists|epg_sources|addon_enabled_by_tv)_p(\d+)$""")
    private val ADDON_CHANNEL = Regex("""^(addon_[0-9a-f]+)\|[^|]+\|(.+)$""")

    fun isOld(name: String): Boolean = PER_PROFILE.matches(name)

    /** Add-on channels have no guide id in their name; the PC wrote one, and no TV found them. */
    fun favorites(raw: String): String = runCatching {
        val list = JSONArray(raw)
        val fixed = LinkedHashSet<String>()
        for (i in 0 until list.length()) fixed += favorite(list.getString(i))
        if (fixed.size == list.length() && (0 until list.length()).all { list.getString(it) in fixed }) raw else JSONArray(fixed.toList()).toString()
    }.getOrDefault(raw)

    private fun favorite(key: String): String = ADDON_CHANNEL.replace(key, "$1||$2")

    private fun identity(o: JSONObject): String {
        val portal = o.optJSONObject("stalkerConfig")
        return listOf(
            o.optString("url").trim().trimEnd('/'), o.optString("xtreamServer").trim().trimEnd('/'), o.optString("xtreamUsername"),
            o.optString("addonCatalog"), o.optString("addonType"), portal?.toString().orEmpty(), o.optString("seriesId"), o.optString("seriesEntries"),
        ).joinToString("\u0000").lowercase()
    }

    /**
     * Folds the old lists in [values] (name to raw text) into the shared ones. [set] and [remove] write the
     * result; [renames] gets a source's old id and the id it has now.
     */
    fun fold(values: Map<String, String>, set: (String, String) -> Unit, remove: (String) -> Unit): Map<Int, Map<String, String>> {
        val old = values.keys.mapNotNull { PER_PROFILE.matchEntire(it) }.sortedBy { it.groupValues[2].toInt() }
        if (old.isEmpty()) return emptyMap()
        val renames = HashMap<Int, HashMap<String, String>>()
        for (base in listOf("playlists", "epg_sources")) {
            val lists = old.filter { it.groupValues[1] == base }
            if (lists.isEmpty()) continue
            val shared = runCatching { JSONArray(values[base]?.ifBlank { "[]" } ?: "[]") }.getOrNull() ?: continue
            val ids = HashSet<String>()
            val same = HashMap<String, String>()
            for (i in 0 until shared.length()) shared.optJSONObject(i)?.let { ids += it.optString("id"); same.putIfAbsent(identity(it), it.optString("id")) }
            var added = false
            for (list in lists) {
                val own = runCatching { JSONArray(values.getValue(list.value).ifBlank { "[]" }) }.getOrNull() ?: continue
                for (i in 0 until own.length()) {
                    val o = own.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank() || id in ids) continue
                    val twin = same[identity(o)]
                    if (twin != null) { renames.getOrPut(list.groupValues[2].toInt()) { HashMap() }[id] = twin; continue }
                    ids += id
                    same[identity(o)] = id
                    shared.put(o)
                    added = true
                }
            }
            if (added) set(base, shared.toString())
        }
        old.forEach { remove(it.value) }
        return renames
    }

    /** A whole setup with its sources in the shared lists. */
    fun of(data: JSONObject): JSONObject {
        val names = data.keys().asSequence().toList()
        val favorites = names.filter { it == "favorites" || it.startsWith("favorites_p") }
            .mapNotNull { k -> data.optJSONObject(k)?.optString("v")?.let { v -> favorites(v).takeIf { it != v }?.let { k to it } } }
        if (favorites.isEmpty() && names.none(::isOld)) return data
        val out = JSONObject(data.toString())
        favorites.forEach { (k, v) -> out.getJSONObject(k).put("v", v) }
        val values = names.filter { isOld(it) || it == "playlists" || it == "epg_sources" }.associateWith { data.optJSONObject(it)?.optString("v").orEmpty() }
        val renames = fold(values, { k, v -> out.put(k, JSONObject().put("t", "str").put("v", v)) }, { out.remove(it) })
        renames.forEach { (profile, ids) ->
            names.filter { it.endsWith("_p$profile") && out.has(it) }.forEach { k ->
                var text = out.get(k).toString()
                ids.forEach { (from, to) -> text = text.replace(from, to) }
                out.put(k, JSONObject(text))
            }
        }
        return out
    }
}
