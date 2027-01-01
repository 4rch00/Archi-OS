package com.nuvio.app.features.streams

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
        val ids = if (wanted == SourceChoice()) emptyMap() else sources().associate { plain(it.own) to it.id }
        fun id(name: String) = ids[plain(name)] ?: name
        state.value = SourceChoice(wanted.order.map(::id), wanted.names.mapKeys { id(it.key) }, wanted.always.map(::id).toSet())
        return state.value
    }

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
        fun name(id: String) = own[id] ?: seen[id] ?: id
        val raw = json.encodeToString(SourceChoice.serializer(), SourceChoice(choice.order.map(::name).distinct(), choice.names.mapKeys { name(it.key) }, choice.always.map(::name).toSet()))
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
