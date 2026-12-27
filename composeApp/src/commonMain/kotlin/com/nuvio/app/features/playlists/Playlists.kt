package com.nuvio.app.features.playlists

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A list of films and series the user puts together, in the order they should be watched. */
@Serializable
internal data class Playlist(val id: String, val name: String, val items: List<MetaPreview> = emptyList()) {
    operator fun contains(item: MetaPreview): Boolean = items.any { it.stableKey() == item.stableKey() }
}

internal fun Playlist.with(added: List<MetaPreview>): Playlist = copy(items = (items + added).distinctBy { it.stableKey() })

internal fun Playlist.without(keys: Set<String>): Playlist = copy(items = items.filter { it.stableKey() !in keys })

/** Moves everything marked one place up (-1) or down (+1); marked titles keep their order among each other. */
internal fun Playlist.moved(keys: Set<String>, step: Int): Playlist {
    val list = items.toMutableList()
    val places = if (step < 0) list.indices else list.indices.reversed()
    for (from in places) {
        val to = from + step
        if (list[from].stableKey() !in keys || to !in list.indices || list[to].stableKey() in keys) continue
        list[from] = list[to].also { list[to] = list[from] }
    }
    return copy(items = list)
}

internal enum class WheelKind { BOTH, FILMS, SERIES }

private val seriesTypes = setOf("series", "tv", "show", "tvshow", "anime")

/** What the wheel brings: every title once, only the wanted kind, at most [count]. */
internal fun spinWheel(pool: List<MetaPreview>, kind: WheelKind, count: Int, seen: (MetaPreview) -> Boolean, random: Random = Random.Default): List<MetaPreview> =
    pool.filter {
        val type = it.type.lowercase()
        (type == "movie" && kind != WheelKind.SERIES || type in seriesTypes && kind != WheelKind.FILMS) && !seen(it)
    }.distinctBy { it.stableKey() }.shuffled(random).take(count)

/** Every profile has its own playlists. */
internal object Playlists {
    private val json = Json { ignoreUnknownKeys = true }
    private var profile: Int? = null
    private val state = MutableStateFlow(emptyList<Playlist>())
    private val adding = MutableStateFlow<MetaPreview?>(null)

    /** The title for which the playlists are being chosen. */
    val picking: StateFlow<MetaPreview?> = adding.asStateFlow()

    val all: StateFlow<List<Playlist>>
        get() {
            load()
            return state.asStateFlow()
        }

    fun pickFor(item: MetaPreview?) { adding.value = item }

    fun create(name: String, items: List<MetaPreview> = emptyList()) {
        val taken = load().mapTo(HashSet()) { it.id }
        val id = generateSequence { Random.nextLong().toULong().toString(36) }.first { it !in taken }
        save(state.value + Playlist(id, name.trim()).with(items))
    }

    fun change(id: String, change: (Playlist) -> Playlist) = save(load().map { if (it.id == id) change(it) else it })

    fun delete(id: String) = save(load().filter { it.id != id })

    private fun load(): List<Playlist> {
        val active = ProfileRepository.activeProfileId
        if (profile != active) {
            state.value = runCatching { PlaylistStorage.loadPayload()?.takeIf(String::isNotBlank)?.let { json.decodeFromString<List<Playlist>>(it) } }.getOrNull().orEmpty()
            profile = active
        }
        return state.value
    }

    private fun save(playlists: List<Playlist>) {
        state.value = playlists
        PlaylistStorage.savePayload(json.encodeToString(playlists))
    }
}

internal expect object PlaylistStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
