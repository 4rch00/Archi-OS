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
    val names: Map<String, String> = emptyMap(),
    /** These are asked and shown every time, however far down they stand. */
    val always: Set<String> = emptySet()
) {
    fun nameOf(own: String): String = (names[own] ?: names.entries.firstOrNull { it.key.trim().equals(own.trim(), ignoreCase = true) }?.value)?.takeIf(String::isNotBlank) ?: own

    /** Ready debrid links stay on top, then what is pinned. What was added after the choice comes after everything chosen. */
    fun <T> sorted(items: List<T>, name: (T) -> String, onTop: (T) -> Boolean = { false }): List<T> {
        if (order.isEmpty() && always.isEmpty()) return items
        val place = order.withIndex().associate { it.value.trim().lowercase() to it.index }
        val pinned = always.mapTo(HashSet()) { it.trim().lowercase() }
        fun key(item: T) = name(item).trim().lowercase()
        return items.sortedWith(compareBy({ if (onTop(it)) 0 else if (key(it) in pinned) 1 else 2 }, { place[key(it)] ?: Int.MAX_VALUE }))
    }

    /** The whole ranking for lists that only know the add-ons' own [order]. */
    fun ranking(addons: List<String>): List<String> = if (order.isEmpty()) addons else (order + addons).distinct()
}

/** One choice for the whole account: every profile and every device asks the sources in the same order. */
object SourceOrder {
    private const val ALL = "all"
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(SourceChoice())
    private var preferences: SharedPreferences? = null
    private var loaded = false

    /** Call once at app start, before any stream is listed. */
    fun init(context: Context, activeProfile: () -> Int) {
        val saved = context.applicationContext.getSharedPreferences("source_order", Context.MODE_PRIVATE)
        preferences = saved
        // It used to be a choice per profile: the main one's becomes everybody's, or the first there is.
        if (!saved.contains(ALL)) {
            val old = (listOf(1) + (2..12)).firstNotNullOfOrNull { number -> saved.getString("$number", null)?.takeIf { read(it).let { c -> c.order.isNotEmpty() || c.names.isNotEmpty() } } }
            if (old != null) saved.edit().putString(ALL, old).apply()
        }
    }

    private fun read(raw: String?): SourceChoice = raw?.let { runCatching { json.decodeFromString(SourceChoice.serializer(), it) }.getOrNull() } ?: SourceChoice()

    val choice: StateFlow<SourceChoice>
        get() {
            current()
            return state.asStateFlow()
        }

    @Synchronized
    fun current(): SourceChoice {
        val saved = preferences ?: return state.value
        if (!loaded) {
            state.value = read(saved.getString(ALL, null))
            loaded = true
        }
        return state.value
    }

    /** What the other devices get; null while nobody has chosen anything. */
    fun shared(): String? = preferences?.getString(ALL, null)

    /** What another device chose. */
    @Synchronized
    fun take(raw: String) {
        if (raw == shared() || runCatching { json.decodeFromString(SourceChoice.serializer(), raw) }.isFailure) return
        preferences?.edit()?.putString(ALL, raw)?.apply()
        state.value = read(raw)
        loaded = true
    }

    /** Another account's order stays with it. */
    @Synchronized
    fun forget() {
        preferences?.edit()?.clear()?.apply()
        state.value = SourceChoice()
    }

    /** Sources only another device knows keep their place at the end. */
    fun setOrder(names: List<String>) = save(current().let { it.copy(order = names + (it.order - names.toSet())) })

    /** An empty name brings back the source's own. */
    fun rename(own: String, name: String) =
        save(current().let { it.copy(names = if (name.isBlank()) it.names - own else it.names + (own to name.trim())) })

    fun setAlways(own: String, always: Boolean) =
        save(current().let { it.copy(always = if (always) it.always + own else it.always - own) })

    fun reset() = save(SourceChoice())

    @Synchronized
    private fun save(choice: SourceChoice) {
        state.value = choice
        val saved = preferences ?: return
        saved.edit().putString(ALL, json.encodeToString(SourceChoice.serializer(), choice)).apply()
        com.nuvio.tv.livetv.sync.SharedAccounts.changes.value++
    }
}

/**
 * Two plugins can call themselves the same. The second one then gets a number, counted by their addresses, so that
 * it is the same one on every device; otherwise only one of them would be listed.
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
