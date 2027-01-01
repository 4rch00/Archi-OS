package com.nuvio.app.core.sync

import com.nuvio.app.features.seerr.SeerrStorage
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private fun JsonElement?.text(): String? = ((this as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull
private fun entry(value: String) = JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(value)))

/**
 * What is entered once and then there on every device and in every profile of the account, beside the
 * playlists: the Seerr sign-in (never the password, only the session Seerr gave) and the own TMDB key. It
 * travels in the same setup as the playlists' own logins. An empty value means "taken away on purpose"; a
 * device that simply has nothing never says anything about it. The same as SharedAccounts in the TV app.
 */
internal object SharedAccounts {
    const val SEERR = "archi_seerr"
    const val TMDB = "archi_tmdb"
    const val PLUGINS = "archi_plugins"
    const val LOOK = "archi_look"
    /** The buttons of the phone's bar: the same in every profile. */
    const val BAR = "archi_bar"
    /** In which order the sources are asked and what they are called, by their own names. */
    const val ORDER = "archi_order"
    val KEYS = setOf(SEERR, TMDB, PLUGINS, LOOK, BAR, ORDER)

    /** Changes whenever something is entered here, so it goes out soon. */
    val changes = MutableStateFlow(0)
    /** Changes whenever something came in from another device. */
    val arrived = MutableStateFlow(0)

    /** Null until a key was entered anywhere. */
    val tmdbKey: String? get() = SeerrStorage.loadShared(TMDB)

    fun setTmdbKey(key: String) {
        if (tmdbKey == key) return
        SeerrStorage.saveShared(TMDB, key)
        changes.value++
    }

    fun export(): Map<String, JsonObject> = buildMap {
        SeerrStorage.loadPayload(1)?.let { put(SEERR, entry(it)) }
        SetupLeader.raw()?.let { put(SetupLeader.KEY, entry(it)) }
        tmdbKey?.let { put(TMDB, entry(it)) }
        SharedPlugins.raw()?.let { put(PLUGINS, entry(it)) }
        SeerrStorage.loadShared(LOOK)?.let { put(LOOK, entry(it)) }
        bar?.let { put(BAR, entry(it)) }
        com.nuvio.app.features.streams.SourceOrder.shared()?.let { put(ORDER, entry(it)) }
    }

    fun import(data: JsonObject): Boolean {
        data[SetupLeader.KEY].text()?.let(SetupLeader::take)
        val seerr = data[SEERR].text()?.takeIf { it != SeerrStorage.loadPayload(1) }
        val key = data[TMDB].text()?.takeIf { it != tmdbKey }
        val plugins = data[PLUGINS].text()?.takeIf { it != SeerrStorage.loadShared(PLUGINS) }
        plugins?.let {
            SeerrStorage.saveShared(PLUGINS, it)
            SharedPlugins.takeOver?.invoke()
        }
        val order = data[ORDER].text()?.takeIf { it != SeerrStorage.loadShared(ORDER) }
        order?.let { SeerrStorage.saveShared(ORDER, it) }
        val look = data[LOOK].text()?.takeIf { it != SeerrStorage.loadShared(LOOK) }
        look?.let {
            SeerrStorage.saveShared(LOOK, it)
            com.nuvio.app.features.settings.ThemeSettingsRepository.onProfileChanged()
        }
        val buttons = data[BAR].text()?.takeIf { it != bar }
        buttons?.let {
            SeerrStorage.saveShared(BAR, it)
            com.nuvio.app.features.settings.ThemeSettingsRepository.onProfileChanged()
        }
        if (seerr == null && key == null) return plugins != null || order != null || look != null || buttons != null
        seerr?.let { SeerrStorage.saveFor(1, it) }
        key?.let {
            val first = tmdbKey.isNullOrBlank() && it.isNotBlank()
            SeerrStorage.saveShared(TMDB, it)
            TmdbSettingsRepository.onProfileChanged()
            if (first) TmdbSettingsRepository.setEnabled(true)
        }
        arrived.value++
        return true
    }

    val bar: String? get() = SeerrStorage.loadShared(BAR)

    fun setBar(value: String) {
        if (bar == value) return
        SeerrStorage.saveShared(BAR, value)
        changes.value++
    }

    private fun looks(): Map<String, String> = SeerrStorage.loadShared(LOOK)
        ?.let { raw -> runCatching { (Json.parseToJsonElement(raw) as JsonObject).mapValues { (it.value as JsonPrimitive).content } }.getOrNull() }.orEmpty()

    /** The colours a profile chose, on whichever device. Colours mixed by hand stay where they were mixed. */
    fun themeOf(profileId: Int): String? = looks()[profileId.toString()]

    fun chooseTheme(profileId: Int, name: String?) {
        val now = looks()
        val next = if (name == null) now - profileId.toString() else now + (profileId.toString() to name)
        if (next == now) return
        SeerrStorage.saveShared(LOOK, JsonObject(next.toList().sortedBy { it.first }.associate { it.first to JsonPrimitive(it.second) }).toString())
        changes.value++
    }

    /** Another account's sign-ins are never carried over. */
    fun clear() {
        SeerrStorage.clearShared()
        SetupLeader.forget()
        arrived.value++
    }

    /** Missing on one side is never a removal: the side that has it hands it on. */
    fun combine(out: MutableMap<String, JsonElement>, local: JsonObject, remote: JsonObject) = (KEYS + SetupLeader.KEY).forEach { key ->
        val here = local[key]
        val there = remote[key]
        if (here == null && there != null) out[key] = there else if (here != null && there == null) out[key] = here
    }

    fun any(data: JsonObject): Boolean = listOf(SEERR, TMDB).any { !data[it].text().isNullOrBlank() }
}

/**
 * How the plugins of the main profile are switched, the same on every device. A plugin is named by its
 * repository's address and its own id there, because every app numbers its repositories itself. Kept is what
 * somebody chose, also for plugins this device has not fetched yet.
 */
internal object SharedPlugins {
    private const val ALL = "*"
    private const val GROUPED = "#"

    /** Set by the plugins: takes over what came in, and tells what was switched before it was shared. */
    var takeOver: (() -> Unit)? = null
    var chosenBefore: (() -> Map<String, Boolean>)? = null

    fun nameOf(repository: String, id: String): String =
        repository.trim().substringBefore('?').trimEnd('/').removeSuffix("/manifest.json").lowercase() + "|" + id

    private fun read(): Map<String, Boolean>? = SeerrStorage.loadShared(SharedAccounts.PLUGINS)?.let { raw ->
        runCatching { (Json.parseToJsonElement(raw) as JsonObject).mapValues { (it.value as JsonPrimitive).content == "true" } }.getOrNull()
    }

    fun raw(): String? {
        if (read() == null) chosenBefore?.invoke()?.takeIf { it.isNotEmpty() }?.let(::write)
        return SeerrStorage.loadShared(SharedAccounts.PLUGINS)
    }

    private fun write(all: Map<String, Boolean>) =
        SeerrStorage.saveShared(SharedAccounts.PLUGINS, JsonObject(all.toList().sortedBy { it.first }.associate { it.first to JsonPrimitive(it.second) }).toString())

    fun wants(name: String): Boolean? = read()?.get(name)
    val on: Boolean? get() = wants(ALL)
    val grouped: Boolean? get() = wants(GROUPED)

    fun choose(name: String, on: Boolean) {
        raw()
        write(read().orEmpty() + (name to on))
        SharedAccounts.changes.value++
    }
    fun chooseAll(on: Boolean) = choose(ALL, on)
    fun chooseGrouped(on: Boolean) = choose(GROUPED, on)
}

/**
 * Playlists and guides belong to the account, not to a profile. Older TV versions kept a list per profile
 * ("playlists_p2"): what only such a list has moves to the shared one, and the channels a profile starred
 * from it stay starred. The same as SharedSources in the TV app.
 */
internal object SharedSources {
    private val perProfile = Regex("""^(playlists|epg_sources|addon_enabled_by_tv)_p(\d+)$""")
    private val addonChannel = Regex("""^(addon_[0-9a-f]+)\|[^|]+\|(.+)$""")

    fun isOld(name: String): Boolean = perProfile.matches(name)

    /** Add-on channels have no guide id in their name; the PC wrote one, and no TV found them. */
    fun favorite(key: String): String = addonChannel.replace(key, "$1||$2")

    fun favorites(raw: String): String = runCatching {
        val list = (Json.parseToJsonElement(raw) as JsonArray).map { (it as JsonPrimitive).content }
        val fixed = list.map(::favorite).distinct()
        if (fixed == list) raw else JsonArray(fixed.map(::JsonPrimitive)).toString()
    }.getOrDefault(raw)

    private fun JsonObject.plain(name: String): String = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun identity(o: JsonObject): String = listOf(
        o.plain("url").trim().trimEnd('/'), o.plain("xtreamServer").trim().trimEnd('/'), o.plain("xtreamUsername"),
        o.plain("addonCatalog"), o.plain("addonType"), o["stalkerConfig"]?.toString().orEmpty(), o.plain("seriesId"), o.plain("seriesEntries"),
    ).joinToString("\u0000").lowercase()

    private fun sources(raw: String?): List<JsonObject>? =
        runCatching { (Json.parseToJsonElement(raw?.ifBlank { null } ?: "[]") as JsonArray).mapNotNull { it as? JsonObject } }.getOrNull()

    /** A whole setup with its sources in the shared lists. */
    fun of(data: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(data)
        data.forEach { (k, v) ->
            if (k != "favorites" && !k.startsWith("favorites_p")) return@forEach
            val raw = v.text() ?: return@forEach
            val fixed = favorites(raw)
            if (fixed != raw) out[k] = JsonObject((v as JsonObject) + ("v" to JsonPrimitive(fixed)))
        }
        val old = data.keys.mapNotNull { perProfile.matchEntire(it) }.sortedBy { it.groupValues[2].toInt() }
        val renames = HashMap<String, HashMap<String, String>>()
        for (base in listOf("playlists", "epg_sources")) {
            val lists = old.filter { it.groupValues[1] == base }
            if (lists.isEmpty()) continue
            val shared = sources(data[base].text())?.toMutableList() ?: continue
            val before = shared.size
            val ids = shared.mapTo(HashSet()) { it.plain("id") }
            val same = HashMap<String, String>()
            shared.forEach { o -> identity(o).let { if (it !in same) same[it] = o.plain("id") } }
            for (list in lists) for (o in sources(data[list.value].text()).orEmpty()) {
                val id = o.plain("id")
                if (id.isBlank() || id in ids) continue
                val twin = same[identity(o)]
                if (twin != null) { renames.getOrPut(list.groupValues[2]) { HashMap() }[id] = twin; continue }
                ids += id
                same[identity(o)] = id
                shared += o
            }
            if (shared.size > before) out[base] = entry(JsonArray(shared).toString())
        }
        old.forEach { out.remove(it.value) }
        renames.forEach { (profile, moved) ->
            out.keys.filter { it.endsWith("_p$profile") }.forEach { k ->
                out[k] = Json.parseToJsonElement(moved.entries.fold(out.getValue(k).toString()) { t, (from, to) -> t.replace(from, to) })
            }
        }
        return JsonObject(out)
    }
}
