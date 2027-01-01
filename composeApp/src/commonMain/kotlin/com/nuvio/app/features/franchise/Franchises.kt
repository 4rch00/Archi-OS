package com.nuvio.app.features.franchise

import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.watched.WatchedItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import nuvio.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi

@Serializable
internal data class FranchiseNode(
    val key: String, val imdb: String? = null, val tmdb: Int? = null, val movie: Boolean = false, val title: String, val year: Int = 0,
    val group: String? = null, val seasons: List<Int> = emptyList(), val from: Int? = null, val to: Int? = null,
    val introduces: List<FranchiseCharacter> = emptyList()
) {
    fun art(kind: String): String? = imdb?.let { "https://images.metahub.space/$kind/medium/$it/img" }

    /** A single episode that belongs to a crossover event. */
    val isCrossover: Boolean get() = !movie && from != null && to == from && ':' in title

    /** "S3 E1–7", "S1–6", "Special"; null for a film or a whole show. */
    val part: String?
        get() {
            if (movie || seasons.isEmpty()) return null
            if (seasons == listOf(0)) return if (from != null && to == from) "Special" else "Specials"
            if (from == null) return if (seasons.size > 2 && seasons.last() - seasons.first() == seasons.size - 1) "S${seasons.first()}–${seasons.last()}" else seasons.joinToString(", ") { "S$it" }
            return "S${seasons.first()} E$from" + when (to) { null -> "+"; from -> ""; else -> "–$to" }
        }
    val id: String get() = imdb ?: "tmdb:$tmdb"
    val poster: String? get() = imdb?.let { "https://images.metahub.space/poster/medium/$it/img" }
    fun preview() = MetaPreview(id = id, type = if (movie) "movie" else "series", name = title, poster = poster, releaseInfo = year.takeIf { it > 0 }?.toString())
}

@Serializable
internal data class FranchiseCharacter(val name: String, val actor: String = "", val image: String? = null)

/** What a franchise is heading for. Once it is out it is a stop on the road too. */
@Serializable
internal data class FranchiseFinale(
    val title: String, val date: String, val streaming: Boolean = false, val backdrop: String? = null,
    val introduces: List<FranchiseCharacter> = emptyList(), val tmdb: Int? = null, val imdb: String? = null, val movie: Boolean = false
) {
    val node: FranchiseNode? get() = if (tmdb == null && imdb == null) null else FranchiseNode(KEY, imdb, tmdb, movie, title, date.take(4).toIntOrNull() ?: 0, introduces = introduces)
    companion object { const val KEY = "finale:" }
}

@Serializable
internal data class FranchiseRoute(val id: String, val name: String, val keys: List<String>)

@Serializable
internal data class Franchise(
    val id: String, val name: String, val accent: String = "", val popularity: Int = 0, val nodes: List<FranchiseNode>, val routes: List<FranchiseRoute>, val own: Boolean = false,
    val shortName: String? = null, val emblem: String = "clapperboard", val logo: String? = null, val finale: FranchiseFinale? = null
) {
    /** Somebody's own one has a colour too, always the same for the same name. */
    val colour: Long get() = accent.removePrefix("#").toLongOrNull(16)?.let { 0xFF000000 or it } ?: Colours[name.hashCode().mod(Colours.size)]

    /** Without a choice the order of the story, not of the releases. */
    fun route(chosen: String?): FranchiseRoute =
        routes.firstOrNull { it.id == chosen } ?: routes.firstOrNull { it.id == "story" || it.id == "chronological" } ?: routes.first()

    fun stops(route: FranchiseRoute, today: String = com.nuvio.app.features.watchprogress.CurrentDateProvider.todayIsoDate()): List<FranchiseNode> {
        val list = nodes.associateBy { it.key }.let { all -> route.keys.mapNotNull(all::get) }
        val last = finale?.takeIf { it.date <= today }?.node ?: return list
        return if (list.any { it.tmdb == last.tmdb && it.movie == last.movie }) list else list + last
    }

    companion object { private val Colours = listOf(0xFF4F9D6B, 0xFFE0A030, 0xFF4A86D8, 0xFFB04FC4, 0xFFD85A4A, 0xFF2FA6A0, 0xFF8C7AE6, 0xFFC9A227) }
}

@Serializable
internal data class FranchiseChoices(
    val shown: Boolean = true, val hidden: Set<String> = emptySet(), val routes: Map<String, String> = emptyMap(), val own: List<Franchise> = emptyList(),
    /** The order somebody gave them; empty: the ones begun come first, then the best known. */
    val order: List<String> = emptyList()
)

internal expect object FranchiseStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

/** How far somebody is with one stop. */
internal enum class StopState { NEW, STARTED, SEEN }

/** What a profile has watched, in the form the road maps ask for it. */
internal class Seen(items: Collection<WatchedItem>, private val whole: Set<String>, /** Films and shows begun and not finished: how far, 0..1. */ private val begun: Map<String, Float> = emptyMap()) {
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

    /** How many episodes of this stop were watched, and of how many where the road map says so. */
    fun episodes(node: FranchiseNode): Pair<Int, Int?> = if (node.movie) 0 to null else
        listOfNotNull(node.imdb, node.tmdb?.let { "tmdb:$it" }).flatMap { episodes[it].orEmpty() }.toSet().count { (season, episode) ->
            (if (node.seasons.isEmpty()) season > 0 else season in node.seasons) && (node.from == null || episode >= node.from) && (node.to == null || episode <= node.to)
        } to node.to?.let { it - (node.from ?: 1) + 1 }

    /** The same with how far somebody is in it. */
    fun stop(node: FranchiseNode): RoadStop {
        val state = of(node)
        val (seen, total) = episodes(node)
        val film = if (node.movie && state == StopState.NEW) listOfNotNull(node.imdb, node.tmdb?.let { "tmdb:$it" }).firstNotNullOfOrNull { begun[it] } else null
        return RoadStop(node, if (film != null) StopState.STARTED else state, seen, total, when { film != null -> film; total != null -> seen / total.toFloat(); seen > 0 -> .4f; else -> .05f })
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

/** A drawing of one colour: how large its paper is, and its outlines. */
@Serializable
internal data class FranchiseEmblem(val size: Float, val paths: List<String>)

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

    private val _faces = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Portraits by the actor's name; they need a TMDB key, without one there are initials. */
    val faces: StateFlow<Map<String, String>> = _faces.asStateFlow()
    private val asked = HashSet<String>()

    fun wantFaces(nodes: List<FranchiseNode>) {
        val key = TmdbSettingsRepository.effectiveApiKey().ifBlank { return }
        val open = nodes.filter { n -> n.tmdb != null && n.introduces.any { it.image == null && it.actor.isNotBlank() && it.actor.trim().lowercase() !in _faces.value } && asked.add("${n.movie}:${n.tmdb}") }
        if (open.isNotEmpty()) scope.launch {
            for (n in open) {
                val text = withTimeoutOrNull(12_000) { runCatching { httpGetText(buildTmdbUrl(if (n.movie) "movie/${n.tmdb}/credits" else "tv/${n.tmdb}/aggregate_credits", key)) }.getOrNull() } ?: continue
                val wanted = n.introduces.mapTo(HashSet()) { it.actor.trim().lowercase() }
                val found = runCatching {
                    json.parseToJsonElement(text).jsonObject["cast"]?.jsonArray.orEmpty().flatMap { entry ->
                        val who = entry.jsonObject
                        val path = (who["profile_path"] as? JsonPrimitive)?.contentOrNull ?: return@flatMap emptyList()
                        listOfNotNull(who["name"], who["original_name"]).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }.filter { it in wanted }.map { it to path }
                    }.toMap()
                }.getOrDefault(emptyMap())
                _faces.update { it + found }
            }
        }
    }

    /** Read again for every profile: each has its own. */
    @OptIn(ExperimentalResourceApi::class)
    fun load(profileId: Int) {
        _choices.value = runCatching { json.decodeFromString<FranchiseChoices>(FranchiseStorage.loadPayload().orEmpty()) }.getOrDefault(FranchiseChoices())
        if (_packs.value.isEmpty()) scope.launch {
            runCatching { json.decodeFromString<List<Franchise>>(Res.readBytes("files/franchises.json").decodeToString()) }
                .onSuccess { all -> _packs.value = all.sortedByDescending { it.popularity } }
            runCatching { _emblems.value = json.decodeFromString<Map<String, FranchiseEmblem>>(Res.readBytes("files/franchises/emblems.json").decodeToString()) }
        }
        profile = profileId
        if (profileId !in fetched) scope.launch {
            val there = runCatching { HomeCatalogSettingsSyncService.loadShared(ORDER + profileId) }.getOrNull() ?: return@launch
            fetched += profileId
            if (there.isNotBlank() && profile == profileId && sending?.isActive != true) change { it.copy(order = orderOf(there)) }
        }
    }

    private var profile = 1
    private val fetched = HashSet<Int>()
    private var sending: Job? = null

    /** [ids] as they shall stand on the start page, on every device of the account; empty: on its own again. */
    fun sort(ids: List<String>) {
        change { it.copy(order = ids) }
        val key = ORDER + profile
        sending?.cancel()
        sending = scope.launch {
            delay(1_500)
            runCatching { HomeCatalogSettingsSyncService.saveShared(key, textOf(ids)) }
        }
    }

    private val _emblems = MutableStateFlow<Map<String, FranchiseEmblem>>(emptyMap())
    val emblems: StateFlow<Map<String, FranchiseEmblem>> = _emblems.asStateFlow()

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

    private const val ORDER = "archi_franchise_order_"

    /** "-" and not nothing, so the other devices can tell "on its own" from "never chosen". */
    internal fun textOf(ids: List<String>): String = ids.joinToString(",").ifEmpty { "-" }
    internal fun orderOf(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "-" }

    /** Those that were given a place stand in it; what is not in [order] follows as it came. */
    internal fun <T> sorted(list: List<T>, order: List<String>, id: (T) -> String): List<T> {
        if (order.isEmpty()) return list
        val place = order.withIndex().associate { it.value to it.index }
        return list.sortedBy { place[id(it)] ?: Int.MAX_VALUE }
    }

    /** Null when nobody knows a franchise of this name; only similar names are never offered as one. */
    suspend fun find(name: String, language: String): List<FranchiseFind>? = facts.find(name, language)

    internal fun own(name: String, titles: List<FranchiseFind>, id: String): Franchise {
        val nodes = titles.distinctBy { it.id }.map { FranchiseNode(it.id.lowercase().replace(':', '-'), imdb = it.imdb, movie = it.movie, title = it.title, year = it.year, seasons = it.seasons) }
        return Franchise(id, name, nodes = nodes, own = true, routes = listOf(
            FranchiseRoute("story", tr("Story order"), nodes.map { it.key }), FranchiseRoute("release", tr("Release order"), nodes.sortedBy { it.year }.map { it.key })
        ))
    }
}
