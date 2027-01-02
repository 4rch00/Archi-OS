package com.nuvio.app.features.streams

import com.nuvio.app.isDesktop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** In which order the sources stand and what they are called: add-ons, plugins and media servers mixed. */
@Serializable
internal data class SourceChoice(
    /** The ids of the groups ("addon:…", "plugin:…", "server:…"), first one first. */
    val order: List<String> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    /** These are asked and shown every time, however far down they stand. */
    val always: Set<String> = emptySet(),
    /** Collections of plugins by the name they are shared under, each with the sign of its address. */
    val addresses: Map<String, String> = emptyMap(),
) {
    fun nameOf(id: String, own: String): String = names[id]?.takeIf(String::isNotBlank) ?: own

    /** Ready debrid links stay on top, then what is pinned. What was added after the choice comes after everything chosen. */
    fun <T> sorted(items: List<T>, id: (T) -> String, onTop: (T) -> Boolean = { false }): List<T> {
        if (order.isEmpty() && always.isEmpty()) return items
        val place = order.withIndex().associate { it.value to it.index }
        return items.sortedWith(compareBy({ if (onTop(it)) 0 else if (id(it) in always) 1 else 2 }, { place[id(it)] ?: Int.MAX_VALUE }))
    }
}

/**
 * One choice for the whole account: every profile and every device asks the sources in the same order. What is
 * shared names the sources as they call themselves, because every app has ids of its own for them.
 */
internal object SourceOrder {
    private const val KEY = com.nuvio.app.core.sync.SharedAccounts.ORDER
    private const val FRESH_MS = 2_000L
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(SourceChoice())
    private var known: String? = null
    /** What every source seen so far calls itself: one that is not there at the moment is still passed on by its name. */
    private var seen: Map<String, String> = emptyMap()
    private var at = 0L

    val choice: StateFlow<SourceChoice>
        get() {
            current()
            return state.asStateFlow()
        }

    private fun read(raw: String?): SourceChoice = raw?.let { runCatching { json.decodeFromString(SourceChoice.serializer(), it) }.getOrNull() } ?: SourceChoice()

    fun current(): SourceChoice {
        val raw = shared()
        // Add-ons and plugins arrive one by one after the start: their names are looked up again now and then.
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        if (raw != null && raw == known && now - at in 0..FRESH_MS) return state.value
        at = now
        known = raw
        val wanted = read(raw)
        val all = if (wanted == SourceChoice()) emptyList() else sources()
        val ids = all.associate { plain(it.own) to it.id }
        state.value = wanted.onThisDevice(all.mapNotNull { source -> signOf(source.id)?.let { it to source.id } }.toMap()) { ids[plain(it)] ?: it }
        // The PC reads the collections first hand: it adds the addresses to a choice that was made without them.
        if (isDesktop && all.any { source -> signOf(source.id)?.let { it !in wanted.addresses.values } == true && source.id in state.value.order + state.value.names.keys + state.value.always }) save(state.value)
        return state.value
    }

    private fun signOf(id: String): String? = if (id.startsWith("plugin-repo:")) addressSign(id.removePrefix("plugin-repo:")) else null

    private fun sources(): List<OrderedSource> = runCatching { allSources() }.getOrDefault(emptyList()).also { all -> if (all.any { seen[it.id] != it.own }) seen = seen + all.associate { it.id to it.own } }

    /** "AIOStreams" and "aiostreams " are the same source, whoever wrote it down. */
    private fun plain(name: String) = name.trim().lowercase()

    /** What the other devices get; null while nobody has chosen anything. */
    fun shared(): String? = com.nuvio.app.features.seerr.SeerrStorage.loadShared(KEY) ?: run {
        // It used to be a choice per profile and device: the first one found becomes everybody's.
        val old = read(runCatching { SourceOrderStorage.loadPayload() }.getOrNull()).takeIf { it.order.isNotEmpty() || it.names.isNotEmpty() } ?: return null
        val own = sources().associate { it.id to it.own }
        // Too early: the sources are not there yet.
        if (old.order.none { it in own } && old.names.keys.none { it in own }) return null
        write(old, own)
    }

    private fun write(choice: SourceChoice, own: Map<String, String>): String {
        val before = read(com.nuvio.app.features.seerr.SeerrStorage.loadShared(KEY))
        val raw = json.encodeToString(SourceChoice.serializer(), choice.forAllDevices(before, ::signOf) { own[it] ?: seen[it] ?: it })
        com.nuvio.app.features.seerr.SeerrStorage.saveShared(KEY, raw)
        return raw
    }

    /** Sources only another device knows keep their place at the end. */
    fun setOrder(ids: List<String>) = save(current().let { it.copy(order = ids + (it.order - ids.toSet())) })

    /** An empty name brings back the source's own. */
    fun rename(id: String, name: String) = save(current().let { it.copy(names = if (name.isBlank()) it.names - id else it.names + (id to name.trim())) })

    fun setAlways(id: String, always: Boolean) = save(current().let { it.copy(always = if (always) it.always + id else it.always - id) })

    fun reset() = save(SourceChoice())

    private fun save(choice: SourceChoice) {
        known = write(choice, sources().associate { it.id to it.own })
        at = kotlin.time.Clock.System.now().toEpochMilliseconds()
        state.value = choice
        com.nuvio.app.core.sync.SharedAccounts.changes.value++
    }
}

/** A short sign for an address, the same on every device; the address itself is not passed on. */
internal fun addressSign(address: String): String {
    var hash = -3750763034362895579L
    address.trim().lowercase().removeSuffix("/manifest.json").trimEnd('/').forEach { hash = (hash xor it.code.toLong()) * 1099511628211L }
    return hash.toULong().toString(16)
}

/**
 * The choice as it is shared, with the names replaced by what the sources are called on this device. A collection is
 * found by its address ([signs]: sign to what it is called here) and only then by its name: a collection that renamed
 * itself is known by the old name on a device that read it earlier.
 */
internal fun SourceChoice.onThisDevice(signs: Map<String, String>, byName: (String) -> String): SourceChoice {
    val taken = addresses.values.mapNotNullTo(HashSet()) { signs[it] }
    fun here(name: String): String = addresses[name]?.let(signs::get) ?: byName(name).let { if (it in taken) "$ELSEWHERE$name" else it }
    return SourceChoice(order.map(::here).distinct(), names.mapKeys { here(it.key) }, always.mapTo(LinkedHashSet(), ::here))
}

/** The way back: every source under the name it is shared by. [signOf] and [nameOf] take what it is called here. */
internal fun SourceChoice.forAllDevices(before: SourceChoice, signOf: (String) -> String?, nameOf: (String) -> String): SourceChoice {
    val shared = before.addresses.entries.associate { it.value to it.key }
    val signs = LinkedHashMap(before.addresses)
    fun out(own: String): String {
        if (own.startsWith(ELSEWHERE)) return own.removePrefix(ELSEWHERE)
        val sign = signOf(own) ?: return nameOf(own)
        val name = shared[sign] ?: nameOf(own).let { if (signs[it] == null || signs[it] == sign) it else "$it ${sign.take(4)}" }
        signs[name] = sign
        return name
    }
    return SourceChoice(order.map(::out).distinct(), names.mapKeys { out(it.key) }, always.mapTo(LinkedHashSet(), ::out), signs)
}

private const val ELSEWHERE = "\u0000"

/**
 * Two plugins can call themselves the same. The second one then gets a number, counted by their addresses, so that
 * it is the same one on every device; otherwise they could be neither moved, pinned nor renamed.
 */
internal fun <T> numbered(items: List<T>, name: (T) -> String, address: (T) -> String): List<Pair<T, String>> {
    val seen = HashMap<String, Int>()
    return items.sortedBy { address(it).lowercase().removeSuffix("/manifest.json").trimEnd('/') }.map { item ->
        val own = name(item).trim()
        val count = (seen[own.lowercase()] ?: 0) + 1
        seen[own.lowercase()] = count
        item to if (count == 1) own else "$own $count"
    }
}

/**
 * Two add-ons with one name, such as two AIOStreams: the second is "AIOStreams (2)", counted by their addresses.
 * The TV app counts the same way, so their place and their new name are the same there.
 */
internal fun addonNames(): Map<String, String> =
    twinNames(com.nuvio.app.features.addons.AddonRepository.uiState.value.addons.filter { it.manifest != null && it.displayTitle == it.manifest.name }.map { it.manifestUrl to it.displayTitle })

internal fun twinNames(addons: List<Pair<String, String>>): Map<String, String> =
    addons.groupBy { it.second }.values.filter { it.size > 1 }.flatMap { same ->
        same.sortedBy { (address, _) -> address.substringBefore("/manifest.json").trimEnd('/').lowercase() }.mapIndexed { i, (address, name) -> address to if (i == 0) name else "$name (${i + 1})" }
    }.toMap()

/** What every plugin and collection of plugins is called, by the id it has in the list of streams. */
internal fun pluginNames(): Map<String, String> {
    val state = com.nuvio.app.features.plugins.PluginRepository.uiState.value
    return numbered(state.repositories, { it.name.ifBlank { it.manifestUrl } }, { it.manifestUrl }).associate { (it, own) -> "plugin-repo:${it.manifestUrl.lowercase()}" to own } +
        numbered(state.scrapers.filter { it.enabled }, { it.name }, { it.repositoryUrl }).associate { (it, own) -> "plugin:${it.id}" to own }
}

internal expect object SourceOrderStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
