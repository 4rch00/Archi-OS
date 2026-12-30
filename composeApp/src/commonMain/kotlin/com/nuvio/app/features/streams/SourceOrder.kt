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

    /** Ready debrid links stay on top. What was added after the choice comes after everything chosen. */
    fun <T> sorted(items: List<T>, id: (T) -> String, onTop: (T) -> Boolean = { false }): List<T> {
        if (order.isEmpty()) return items
        val place = order.withIndex().associate { it.value to it.index }
        return items.sortedBy { if (onTop(it)) -1 else place[id(it)] ?: Int.MAX_VALUE }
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
        val ids = if (wanted == SourceChoice()) emptyMap() else sources().associate { it.own to it.id }
        state.value = SourceChoice(wanted.order.map { ids[it] ?: it }, wanted.names.mapKeys { ids[it.key] ?: it.key }, wanted.always.map { ids[it] ?: it }.toSet())
        return state.value
    }

    private fun sources(): List<OrderedSource> = runCatching { allSources() }.getOrDefault(emptyList())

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
        val raw = json.encodeToString(SourceChoice.serializer(), SourceChoice(choice.order.map { own[it] ?: it }.distinct(), choice.names.mapKeys { own[it.key] ?: it.key }, choice.always.map { own[it] ?: it }.toSet()))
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

internal expect object SourceOrderStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
