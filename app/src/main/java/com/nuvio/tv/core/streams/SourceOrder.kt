package com.nuvio.tv.core.streams

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** In which order the sources stand and what they are called: add-ons, plugins and media servers mixed, by their own names. */
@Serializable
data class SourceChoice(
    val order: List<String> = emptyList(),
    val names: Map<String, String> = emptyMap()
) {
    fun nameOf(own: String): String = names[own]?.takeIf(String::isNotBlank) ?: own

    /** Ready debrid links stay on top. What was added after the choice comes after everything chosen. */
    fun <T> sorted(items: List<T>, name: (T) -> String, onTop: (T) -> Boolean = { false }): List<T> {
        if (order.isEmpty()) return items
        val place = order.withIndex().associate { it.value to it.index }
        return items.sortedBy { if (onTop(it)) -1 else place[name(it)] ?: Int.MAX_VALUE }
    }

    /** The whole ranking for lists that only know the add-ons' own [order]. */
    fun ranking(addons: List<String>): List<String> = if (order.isEmpty()) addons else (order + addons).distinct()
}

/** Every profile has its own choice. */
object SourceOrder {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(SourceChoice())
    private var preferences: SharedPreferences? = null
    private var activeProfile: () -> Int = { 1 }
    private var profile: Int? = null

    /** Call once at app start, before any stream is listed. */
    fun init(context: Context, activeProfile: () -> Int) {
        preferences = context.applicationContext.getSharedPreferences("source_order", Context.MODE_PRIVATE)
        this.activeProfile = activeProfile
    }

    val choice: StateFlow<SourceChoice>
        get() {
            current()
            return state.asStateFlow()
        }

    @Synchronized
    fun current(): SourceChoice {
        val saved = preferences ?: return state.value
        val active = activeProfile()
        if (profile != active) {
            state.value = runCatching { saved.getString("$active", null)?.let { json.decodeFromString(SourceChoice.serializer(), it) } }.getOrNull() ?: SourceChoice()
            profile = active
        }
        return state.value
    }

    fun setOrder(names: List<String>) = save(current().copy(order = names))

    /** An empty name brings back the source's own. */
    fun rename(own: String, name: String) =
        save(current().let { it.copy(names = if (name.isBlank()) it.names - own else it.names + (own to name.trim())) })

    fun reset() = save(SourceChoice())

    @Synchronized
    private fun save(choice: SourceChoice) {
        state.value = choice
        profile?.let { preferences?.edit()?.putString("$it", json.encodeToString(SourceChoice.serializer(), choice))?.apply() }
    }
}
