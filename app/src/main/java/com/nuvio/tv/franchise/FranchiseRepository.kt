package com.nuvio.tv.franchise

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.core.tmdb.TmdbImages
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.livetv.data.BackgroundWork
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.startup.AppSettled
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** What this profile chose on its road maps. */
@Immutable
data class FranchiseChoices(
    /** Only hidden franchises are kept, so new ones show up by themselves. */
    val hidden: Set<String> = emptySet(),
    /** Newly added franchises this profile has already opened. */
    val opened: Set<String> = emptySet(),
    val routes: Map<String, String> = emptyMap(),
    /** The viewer's own franchises, written like every other pack. */
    val own: List<String> = emptyList(),
    /** The order the viewer gave them; empty: the ones under way first, then by popularity. */
    val order: List<String> = emptyList()
) {
    fun encode(): String = JSONObject().put("hidden", JSONArray(hidden)).put("opened", JSONArray(opened))
        .put("routes", JSONObject(routes)).put("own", JSONArray(own)).put("order", JSONArray(order)).toString()

    companion object {
        fun decode(json: String?): FranchiseChoices = runCatching {
            val o = JSONObject(json ?: return FranchiseChoices())
            fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } }.orEmpty()
            fun map(k: String) = o.optJSONObject(k)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
            FranchiseChoices(set("hidden"), set("opened"), map("routes"), set("own").toList(), set("order").toList())
        }.getOrDefault(FranchiseChoices())
    }
}

/** Everything the road maps are drawn from. */
@Immutable
data class FranchiseState(
    val packs: List<FranchisePack>,
    val choices: FranchiseChoices,
    val watched: WatchedSnapshot,
    val counts: Map<Int, Map<Int, Int>>,
    val added: Set<String>,
    /** When the saved packs were last current, set while GitHub can't be reached. */
    val offlineSince: Long?
) {
    fun pack(id: String): FranchisePack? = packs.firstOrNull { it.id == id }
    fun route(pack: FranchisePack): FranchiseRoute = pack.route(choices.routes[pack.id])
    fun stops(pack: FranchisePack, route: FranchiseRoute = route(pack)): List<FranchiseStop> =
        pack.nodesOf(route).map { FranchiseProgress.resolve(it, watched, it.tmdb?.let(counts::get)) }

    fun isNew(pack: FranchisePack): Boolean = pack.id in added && pack.id !in choices.opened

    /** Franchises on Home: the ones under way first, then newly added ones, then by popularity. */
    fun covers(): List<FranchiseCover> = packs.filter { it.id !in choices.hidden }.map { p ->
        val route = route(p)
        val stops = stops(p, route)
        FranchiseCover(p, route, stops, stops.count { it.isWatched }, isNew(p))
    }.sortedWith(compareByDescending<FranchiseCover> { it.underWay }.thenByDescending { it.isNew }).let { l -> FranchiseOrder.sorted(l, choices.order) { it.pack.id } }
}

/** The order somebody gave the franchises, the same on every device of the account. */
internal object FranchiseOrder {
    const val KEY = "archi_franchise_order_"

    /** "-" and not nothing, so the other devices can tell "on its own" from "never chosen". */
    fun textOf(ids: List<String>): String = ids.joinToString(",").ifEmpty { "-" }
    fun of(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "-" }

    /** Those that were given a place stand in it; what is not in [order] follows as it came. */
    fun <T> sorted(list: List<T>, order: List<String>, id: (T) -> String): List<T> {
        if (order.isEmpty()) return list
        val place = order.withIndex().associate { it.value to it.index }
        return list.sortedBy { place[id(it)] ?: Int.MAX_VALUE }
    }
}

@Immutable
data class FranchiseCover(
    val pack: FranchisePack, val route: FranchiseRoute, val stops: List<FranchiseStop>, val watched: Int, val isNew: Boolean
) {
    val underWay: Boolean = watched < stops.size && (watched > 0 || stops.any { it.status == StopStatus.IN_PROGRESS })
    val nextUp: FranchiseStop? = FranchiseProgress.nextUp(stops)
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Singleton
class FranchiseRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val watchProgress: WatchProgressRepository,
    private val profiles: ProfileManager,
    private val stores: ProfileDataStoreFactory,
    private val tmdb: TmdbService,
    private val tmdbApi: TmdbApi,
    private val account: HomeCatalogSettingsSyncService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.filesDir, "franchises")
    private val store = FranchisePackStore(dir, { context.assets.open("franchises/$it") }, ForkHttp.builder().build())

    private val loaded = MutableStateFlow<FranchisePackStore.Loaded?>(null)
    private val updateFailed = MutableStateFlow(false)

    // ------------------------------------------------------------------ this profile

    private fun choiceStore(profile: Int) = stores.get(profile, "franchise_roadmaps")

    private val choices: Flow<FranchiseChoices> = profiles.activeProfileId
        .flatMapLatest { choiceStore(it).data.map { p -> FranchiseChoices.decode(p[CHOICES]) } }
        .distinctUntilChanged()

    private fun choose(change: (FranchiseChoices) -> FranchiseChoices) {
        val profile = profiles.activeProfileId.value
        scope.launch {
            choiceStore(profile).edit { it[CHOICES] = change(FranchiseChoices.decode(it[CHOICES])).encode() }
        }
    }

    fun setHidden(ids: Set<String>) = choose { it.copy(hidden = ids) }

    private var sending: Job? = null

    /** [ids] as they shall stand on Home; empty: on their own again. */
    fun sort(ids: List<String>) {
        choose { it.copy(order = ids) }
        val key = FranchiseOrder.KEY + profiles.activeProfileId.value
        sending?.cancel()
        sending = scope.launch {
            delay(1_500)
            runCatching { account.saveShared(key, FranchiseOrder.textOf(ids)) }
        }
    }

    /** What was sorted on another device, asked for once per profile. */
    private suspend fun fetchOrders() {
        val done = HashSet<Int>()
        profiles.activeProfileId.collectLatest { profile ->
            while (profile !in done) {
                val there = runCatching { account.loadShared(FranchiseOrder.KEY + profile) }.getOrNull()
                if (there == null) { delay(60_000); continue }
                done += profile
                if (there.isNotBlank() && sending?.isActive != true) choiceStore(profile).edit {
                    it[CHOICES] = FranchiseChoices.decode(it[CHOICES]).copy(order = FranchiseOrder.of(there)).encode()
                }
            }
        }
    }

    fun chooseRoute(pack: String, route: String) = choose { it.copy(routes = it.routes + (pack to route)) }
    fun addOwn(pack: String) = choose { it.copy(own = it.own + pack) }
    fun removeOwn(id: String) = choose { c ->
        c.copy(own = c.own.filter { FranchisePackParser.parse(it)?.id != id }, hidden = c.hidden - id, routes = c.routes - id)
    }
    fun markOpened(pack: String) {
        if (loaded.value?.added?.contains(pack) == true) choose { it.copy(opened = it.opened + pack) }
    }

    /** What this profile has watched. Null only while a profile's history hasn't been read yet. */
    @Volatile private var snapshotProfile: Int? = null
    private val watched: Flow<WatchedSnapshot?> = profiles.activeProfileId.flatMapLatest { profile ->
        channelFlow {
            if (snapshotProfile != profile) send(null)
            val first = launch {
                // A tracker that can't be reached shouldn't keep the road maps off the screen.
                delay(2_500)
                if (snapshotProfile != profile) send(WatchedSnapshot())
            }
            combine(
                watchProgress.allProgress, watchProgress.watchedItems, watchProgress.observeWatchedMovieIds()
            ) { progress, _, movies -> progress to movies }
                .debounce(300)
                .conflate()
                .collect { (progress, movies) ->
                    val (finished, started) = progress.filter { it.isCompleted() || it.progressPercentage > 0.01f }
                        .partition { it.isCompleted() }
                    val episodes = HashMap<String, MutableSet<Pair<Int, Int>>>()
                    watchProgress.getWatchedShowEpisodes().forEach { (id, eps) -> episodes.getOrPut(id.lowercase()) { HashSet() } += eps }
                    fun episodesOf(list: List<com.nuvio.tv.domain.model.WatchProgress>, into: MutableMap<String, MutableSet<Pair<Int, Int>>>) =
                        list.forEach { p ->
                            val s = p.season
                            val e = p.episode
                            if (s != null && e != null) into.getOrPut(p.contentId.lowercase()) { HashSet() } += s to e
                        }
                    episodesOf(finished, episodes)
                    val startedEpisodes = HashMap<String, MutableSet<Pair<Int, Int>>>().also { episodesOf(started, it) }
                    val snapshot = WatchedSnapshot(
                        movies = movies.mapTo(HashSet()) { it.lowercase() },
                        startedMovies = started.filter { it.season == null }
                            .associate { it.contentId.lowercase() to it.progressPercentage },
                        episodes = episodes,
                        startedEpisodes = startedEpisodes,
                        siblings = watchProgress.getShowIdSiblings().entries
                            .associate { (id, others) -> id.lowercase() to others.mapTo(HashSet()) { it.lowercase() } }
                    )
                    first.cancel()
                    snapshotProfile = profile
                    send(snapshot)
                }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    // ------------------------------------------------------------------ episode counts, faces

    private val countsFile = File(dir, "episode_counts.json")
    private val facesFile = File(dir, "faces.json")

    /** TMDB show id -> episodes per season. */
    private val counts = MutableStateFlow<Map<Int, Map<Int, Int>>>(emptyMap())
    private val countsAt = ConcurrentHashMap<Int, Long>()

    private val _faces = MutableStateFlow<Map<String, String>>(emptyMap())
    /** An actor's portrait on TMDB by [faceKey]; blank when TMDB has none. */
    val faces: StateFlow<Map<String, String>> = _faces

    val state: StateFlow<FranchiseState?> = combine(
        combine(loaded, updateFailed) { l, failed -> l to failed },
        choices, watched, counts
    ) { (l, failed), choice, seen, count ->
        if (l == null || seen == null) null
        else FranchiseState(choice.own.mapNotNull { FranchisePackParser.parse(it) } + l.packs, choice, seen, count, l.added, l.currentAt.takeIf { failed })
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val covers: StateFlow<List<FranchiseCover>?> = state.map { it?.covers() }.distinctUntilChanged()
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        scope.launch {
            // Reading the packs waits for Home's first picture.
            AppSettled.awaitDrawn(4_000)
            readSaved()
            runCatching { loaded.value = store.load() }.onFailure { Log.e(TAG, "Packs could not be read", it) }
            launch { state.collect { s -> if (s != null) fetchCounts(s) } }
            launch { fetchOrders() }
            keepCurrent()
        }
    }

    /** Checks GitHub once a day, never while something is playing. */
    private suspend fun keepCurrent() {
        delay(60_000)
        while (true) {
            val playing = BackgroundWork.nuvioPlaying.value || BackgroundWork.onDemandPlaying.value || BackgroundWork.liveChannelPlaying.value
            if (!playing && System.currentTimeMillis() - store.checkedAt() !in 0 until UPDATE_EVERY_MS) {
                try {
                    val changed = store.update()
                    updateFailed.value = false
                    if (changed) loaded.value = store.load()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Packs not updated, using the saved copy: ${e.message}")
                    updateFailed.value = true
                    // Packs that did arrive are kept.
                    runCatching { loaded.value = store.load() }
                }
            }
            delay(if (playing) 5 * 60_000L else 60 * 60_000L)
        }
    }

    private fun readSaved() {
        runCatching {
            val o = JSONObject(countsFile.readText())
            counts.value = o.keys().asSequence().associate { show ->
                val e = o.getJSONObject(show)
                countsAt[show.toInt()] = e.getLong("at")
                val s = e.getJSONObject("seasons")
                show.toInt() to s.keys().asSequence().associate { it.toInt() to s.getInt(it) }
            }
        }
        runCatching {
            val o = JSONObject(facesFile.readText())
            _faces.value = o.keys().asSequence().associateWith(o::getString)
        }
    }

    /** Episode counts, only for shows this profile has started: nothing else needs them. */
    private suspend fun fetchCounts(s: FranchiseState) {
        val cutoff = System.currentTimeMillis() - COUNTS_KEPT_MS
        val shows = s.packs.asSequence().flatMap { p -> p.nodes + listOfNotNull(p.finale?.node) }
            .filter { FranchiseProgress.needsEpisodeCounts(it, s.watched) }
            .mapNotNull { it.tmdb }.distinct().filter { (countsAt[it] ?: 0L) < cutoff }.toList()
        var changed = false
        for (show in shows) {
            BackgroundWork.awaitIdle()
            // Tried once per app start at most, found or not.
            countsAt[show] = System.currentTimeMillis()
            val seasons = attempt { tmdbApi.getTvDetails(show, tmdb.apiKey()).body()?.seasons }
                ?.mapNotNull { x -> x.seasonNumber?.let { n -> x.episodeCount?.let { n to it } } }?.toMap() ?: continue
            counts.update { it + (show to seasons) }
            changed = true
        }
        if (changed) runCatching {
            replace(countsFile, JSONObject().apply {
                counts.value.forEach { (show, seasons) ->
                    put("$show", JSONObject().put("at", countsAt[show] ?: 0L)
                        .put("seasons", JSONObject(seasons.mapKeys { it.key.toString() })))
                }
            }.toString())
        }
    }

    private val facesLock = Mutex()
    private val facesTried = ConcurrentHashMap.newKeySet<String>()

    /** Finds portraits for the characters these stops introduce. */
    fun wantFaces(nodes: List<FranchiseNode>) {
        scope.launch {
            facesLock.withLock {
                var changed = false
                for (n in nodes) {
                    val id = n.tmdb ?: continue
                    val wanted = n.introduces.filter { it.image == null && it.actor.isNotBlank() }.map { faceKey(it.actor) }
                    if (wanted.all { it in _faces.value } || !facesTried.add("${n.contentType}:$id")) continue
                    val cast = attempt {
                        if (n.tv) tmdbApi.getTvAggregateCredits(id, tmdb.apiKey()).body()?.cast?.map { listOf(it.name, it.originalName) to it.profilePath }
                        else tmdbApi.getMovieCredits(id, tmdb.apiKey()).body()?.cast?.map { listOf(it.name, it.originalName) to it.profilePath }
                    } ?: continue
                    val byName = cast.flatMap { (names, path) -> names.filterNotNull().map { faceKey(it) to path.orEmpty() } }
                        .filter { it.second.isNotEmpty() }.toMap()
                    _faces.update { known -> known + wanted.filter { known[it].isNullOrEmpty() }.associateWith { byName[it].orEmpty() } }
                    changed = true
                }
                if (changed) runCatching {
                    // Names without a portrait are looked up again next time.
                    replace(facesFile, JSONObject(_faces.value.filterValues { it.isNotEmpty() }).toString())
                }
            }
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ pictures

    private val emblems = ConcurrentHashMap<String, String>()

    fun emblem(name: String): String = emblems[name] ?: store.emblem(name)?.also { emblems[name] = it }
        ?: "file:///android_asset/franchises/emblems/${FranchisePackParser.DEFAULT_EMBLEM}.svg"

    /**
     * The franchise's own logo: one that comes with the app, or its first title's when that is what
     * the franchise is called. Null for newly added franchises.
     */
    fun logo(pack: String): String? =
        if (pack in ownLogos) "file:///android_asset/franchises/logos/$pack.webp"
        else (titleLogos[pack] ?: state.value?.pack(pack)?.let { own -> own.nodes.firstOrNull { FranchiseFacts.plain(it.title) == FranchiseFacts.plain(own.name) }?.imdb })?.let { "https://images.metahub.space/logo/medium/$it/img" }

    private val images = ConcurrentHashMap<String, TmdbImages>()

    /** TMDB's pictures, for a title the usual ones don't exist for. */
    suspend fun images(node: FranchiseNode): TmdbImages? = images[node.contentId]
        ?: node.imdb?.let { id -> attempt { tmdb.fetchImdbImages(id, node.contentType) } }?.also { images[node.contentId] = it }

    companion object {
        private const val TAG = "Franchises"
        private val CHOICES = stringPreferencesKey("choices")
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val UPDATE_EVERY_MS = DAY_MS
        private const val COUNTS_KEPT_MS = 7 * DAY_MS
        internal val ownLogos = setOf("mcu", "harry-potter", "middle-earth", "indiana-jones", "james-bond", "monsterverse",
            "dceu", "arrowverse", "dcau")
        internal val titleLogos = mapOf(
            "alien-predator" to "tt0370263", "avatar-last-airbender" to "tt0417299", "battlestar-galactica" to "tt0407362",
            "blade-runner" to "tt0083658", "breaking-bad" to "tt0903747", "conjuring" to "tt1457767", "doctor-who" to "tt0436992",
            "evil-dead" to "tt0083907", "fast-and-furious" to "tt1013752", "final-destination" to "tt0195714",
            "hunger-games" to "tt1392170", "john-wick" to "tt2911666", "jurassic-park" to "tt0107290", "mad-max" to "tt0079501",
            "matrix" to "tt0133093", "mission-impossible" to "tt0117060", "rocky" to "tt0075148", "stargate" to "tt0111282",
            "startrek" to "tt0060028", "starwars" to "tt0076759", "the-boys" to "tt1190634", "transformers" to "tt0418279",
            "unbreakable" to "tt0217869", "xmen" to "tt0120903"
        )
        fun faceKey(actor: String): String = actor.trim().lowercase()
    }
}
