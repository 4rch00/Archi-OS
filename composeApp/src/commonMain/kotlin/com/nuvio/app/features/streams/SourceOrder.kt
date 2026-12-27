package com.nuvio.app.features.streams

import com.nuvio.app.features.profiles.ProfileRepository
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
) {
    fun nameOf(id: String, own: String): String = names[id]?.takeIf(String::isNotBlank) ?: own

    /** Ready debrid links stay on top. What was added after the choice comes after everything chosen. */
    fun <T> sorted(items: List<T>, id: (T) -> String, onTop: (T) -> Boolean = { false }): List<T> {
        if (order.isEmpty()) return items
        val place = order.withIndex().associate { it.value to it.index }
        return items.sortedBy { if (onTop(it)) -1 else place[id(it)] ?: Int.MAX_VALUE }
    }
}

/** Every profile has its own choice. */
internal object SourceOrder {
    private val json = Json { ignoreUnknownKeys = true }
    private var profile: Int? = null
    private val state = MutableStateFlow(SourceChoice())

    val choice: StateFlow<SourceChoice>
        get() {
            current()
            return state.asStateFlow()
        }

    fun current(): SourceChoice {
        val active = ProfileRepository.activeProfileId
        if (profile != active) {
            state.value = runCatching { SourceOrderStorage.loadPayload()?.let { json.decodeFromString(SourceChoice.serializer(), it) } }.getOrNull() ?: SourceChoice()
            profile = active
        }
        return state.value
    }

    fun setOrder(ids: List<String>) = save(current().copy(order = ids))

    /** An empty name brings back the source's own. */
    fun rename(id: String, name: String) = save(current().let { it.copy(names = if (name.isBlank()) it.names - id else it.names + (id to name.trim())) })

    fun reset() = save(SourceChoice())

    private fun save(choice: SourceChoice) {
        state.value = choice
        runCatching { SourceOrderStorage.savePayload(json.encodeToString(SourceChoice.serializer(), choice)) }
    }
}

internal expect object SourceOrderStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
