package com.nuvio.app.features.franchise

import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watched.WatchedItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi

@Serializable
internal data class FranchiseNode(
    val key: String, val imdb: String? = null, val tmdb: Int? = null, val movie: Boolean = false, val title: String, val year: Int = 0,
    val group: String? = null, val seasons: List<Int> = emptyList(), val from: Int? = null, val to: Int? = null
) {
    val id: String get() = imdb ?: "tmdb:$tmdb"
    val poster: String? get() = imdb?.let { "https://images.metahub.space/poster/medium/$it/img" }
    fun preview() = MetaPreview(id = id, type = if (movie) "movie" else "series", name = title, poster = poster, releaseInfo = year.takeIf { it > 0 }?.toString())
}

@Serializable
internal data class FranchiseRoute(val id: String, val name: String, val keys: List<String>)

@Serializable
internal data class Franchise(
    val id: String, val name: String, val accent: String = "", val popularity: Int = 0, val nodes: List<FranchiseNode>, val routes: List<FranchiseRoute>, val own: Boolean = false
) {
    /** Without a choice the order of the story, not of the releases. */
    fun route(chosen: String?): FranchiseRoute =
        routes.firstOrNull { it.id == chosen } ?: routes.firstOrNull { it.id == "story" || it.id == "chronological" } ?: routes.first()

    fun stops(route: FranchiseRoute): List<FranchiseNode> = nodes.associateBy { it.key }.let { all -> route.keys.mapNotNull(all::get) }
}

@Serializable
internal data class FranchiseChoices(
    val shown: Boolean = true, val hidden: Set<String> = emptySet(), val routes: Map<String, String> = emptyMap(), val own: List<Franchise> = emptyList()
)

internal expect object FranchiseStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

/** How far somebody is with one stop. */
internal enum class StopState { NEW, STARTED, SEEN }

/** What a profile has watched, in the form the road maps ask for it. */
internal class Seen(items: Collection<WatchedItem>, private val whole: Set<String>) {
    private val films = HashSet<String>()
    private val episodes = HashMap<String, HashSet<Pair<Int, Int>>>()

    init {
        items.forEach { item ->
            val season = item.season
            val episode = item.episode
            val id = item.id.lowercase()
            if (season != null && episode != null) episodes.getOrPut(id) { HashSet() }.add(season to episode) else films += id
        }
    }

    fun of(node: FranchiseNode): StopState {
        val ids = listOfNotNull(node.imdb, node.tmdb?.let { "tmdb:$it" })
        if (node.movie) return if (ids.any { it in films }) StopState.SEEN else StopState.NEW
        if (ids.any { id -> id in films || whole.any { it == id || it.endsWith(":$id") } }) return StopState.SEEN
        val mine = ids.flatMap { episodes[it].orEmpty() }.filter { (season, episode) ->
            (if (node.seasons.isEmpty()) season > 0 else season in node.seasons) && (node.from == null || episode >= node.from) && (node.to == null || episode <= node.to)
        }.toSet()
        // How many episodes there are is only known when the road map says so; otherwise it stays "started".
        val all = node.to?.let { it - (node.from ?: 1) + 1 }
        // Somebody who is in season three is through with season two.
        val last = node.seasons.maxOrNull()
        if (mine.isNotEmpty() && last != null && ids.any { id -> episodes[id].orEmpty().any { it.first > last } }) return StopState.SEEN
        return when { mine.isEmpty() -> StopState.NEW; all != null && mine.size >= all -> StopState.SEEN; else -> StopState.STARTED }
    }
}

internal object FranchiseRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val _packs = MutableStateFlow<List<Franchise>>(emptyList())
    private val _choices = MutableStateFlow(FranchiseChoices())
    /** The ones that come with the app. */
    val packs: StateFlow<List<Franchise>> = _packs.asStateFlow()
    val choices: StateFlow<FranchiseChoices> = _choices.asStateFlow()

    private val headers = mapOf("Accept" to "application/json", "User-Agent" to "ArchiOS (https://github.com/4rch00/Archi-OS)")
    private val facts = FranchiseFacts { url, body ->
        withTimeoutOrNull(25_000) { runCatching { if (body == null) httpGetTextWithHeaders(url, headers) else httpPostJsonWithHeaders(url, body, headers) }.getOrNull() }
    }

    /** Read again for every profile: each has its own. */
    @OptIn(ExperimentalResourceApi::class)
    fun load() {
        _choices.value = runCatching { json.decodeFromString<FranchiseChoices>(FranchiseStorage.loadPayload().orEmpty()) }.getOrDefault(FranchiseChoices())
        if (_packs.value.isEmpty()) scope.launch {
            runCatching { json.decodeFromString<List<Franchise>>(Res.readBytes("files/franchises.json").decodeToString()) }
                .onSuccess { all -> _packs.value = all.sortedByDescending { it.popularity } }
        }
    }

    private fun change(how: (FranchiseChoices) -> FranchiseChoices) {
        _choices.update(how)
        runCatching { FranchiseStorage.savePayload(json.encodeToString(FranchiseChoices.serializer(), _choices.value)) }
    }

    /** Switched on again, every one of them is back. */
    fun setShown(on: Boolean) = change { if (on) it.copy(shown = true, hidden = emptySet()) else it.copy(shown = false) }
    fun setHidden(id: String, hidden: Boolean) = change { it.copy(hidden = if (hidden) it.hidden + id else it.hidden - id) }
    fun choose(id: String, route: String) = change { it.copy(routes = it.routes + (id to route)) }
    fun remove(id: String) = change { c -> c.copy(own = c.own.filterNot { it.id == id }, hidden = c.hidden - id, routes = c.routes - id) }

    /** [titles] in the order to watch them in. */
    fun add(name: String, titles: List<FranchiseFind>, id: String) = change { c -> c.copy(own = c.own.filterNot { it.id == id } + own(name, titles, id)) }

    fun all(choices: FranchiseChoices, packs: List<Franchise>): List<Franchise> = choices.own + packs

    /** Null when nobody knows a franchise of this name; only similar names are never offered as one. */
    suspend fun find(name: String, language: String): List<FranchiseFind>? = facts.find(name, language)

    internal fun own(name: String, titles: List<FranchiseFind>, id: String): Franchise {
        val nodes = titles.distinctBy { it.id }.map { FranchiseNode(it.id.lowercase().replace(':', '-'), imdb = it.imdb, movie = it.movie, title = it.title, year = it.year, seasons = it.seasons) }
        return Franchise(id, name, nodes = nodes, own = true, routes = listOf(
            FranchiseRoute("story", tr("Story order"), nodes.map { it.key }), FranchiseRoute("release", tr("Release order"), nodes.sortedBy { it.year }.map { it.key })
        ))
    }
}
