package com.nuvio.tv.core.curio.engine

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.nuvio.tv.core.curio.CurioCatalogFeed
import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.contract.CurioBuildState
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceResult
import com.nuvio.tv.core.curio.contract.CurioHealth
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicks
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTasteSummary
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What is written to `curio/picks_<profile>.json`: the picks, and everything needed to re-lay them without the network. */
data class SavedBuild(
    val version: Int = SAVED_VERSION,
    val profileId: Int = 0,
    val builtAtMs: Long = 0L,
    val inputsHash: String = "",
    val picks: CurioPicks,
    val pool: List<ScoredCandidate>,
    val taste: TasteSnapshot,
    val summary: CurioTasteSummary,
    val playedKeys: List<String> = emptyList(),
    val finishedKeys: List<String> = emptyList(),
)

const val SAVED_VERSION = 11

/**
 * The engine behind the Curio page: it implements [CurioPicksSource] with saved picks.
 *
 * Reading is cheap: the page reads the last build from disk, so shelves are there in well under 300 ms and
 * switching mood is only a read. Building happens in the background: once a day, two minutes after a
 * rating or new watch history, on request, and never while the player is open. A rating or Hide re-lays the
 * shelves from the saved pool at once, with no network, and the full build catches up later. A build that
 * fails keeps the previous picks.
 */
@Singleton
class CurioPicksStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileManager,
    private val curioStore: CurioStore,
    private val history: CurioHistoryReader,
    private val progressRepo: WatchProgressRepository,
    private val gateway: TmdbGatewayImpl,
    private val tmdbService: TmdbService,
    private val traktRecs: CurioTraktRecommendations,
    private val traktSync: CurioTraktSync,
    private val trackerRatings: CurioTrackerRatings,
    private val catalogFeed: CurioCatalogFeed,
    private val kitsuTmdb: com.nuvio.tv.core.curio.CurioKitsuTmdb,
) : CurioPicksSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gson = Gson()
    private val dir = File(context.filesDir, "curio")
    private val buildMutex = Mutex()

    private val factsStore = TitleFactsStore(File(dir, "facts"))
    private val resolver = TitleIdResolver(TmdbIdLookup(tmdbService, kitsuTmdb), File(dir, "aliases.txt"))
    private val searchCache = SearchCache(File(dir, "search_cache.json"))
    private val tagger: MoodTagger by lazy {
        runCatching { MoodTagger.parse(context.assets.open("curio_moods.json").bufferedReader().use { it.readText() }) }
            .getOrElse { Log.w(TAG, "curio_moods.json would not load", it); MoodTagger(emptyList()) }
    }
    private val search by lazy { CandidateSearch(gateway, searchCache, traktRecs, tagger.rules) }
    private val builder by lazy { CurioBuilder(gateway, factsStore, resolver, search, tagger, stage = { Log.i(TAG, "build: $it") }) }

    private class Loaded(
        val saved: SavedBuild,
        val profile: TasteProfile,
        val picks: CurioPicks,
        val dice: CurioDice,
    )

    private val current = MutableStateFlow<Loaded?>(null)
    private val build = MutableStateFlow(CurioBuildState.Idle)
    private val healthTick = MutableStateFlow(0)
    private val eventLogs = HashMap<Int, CurioEvents>()
    private var pending: Job? = null
    private var flushJob: Job? = null
    private var lastRatings: Map<String, CurioRating>? = null
    private var lastRatingsProfile: Int? = null
    /** Set when a rating or new history arrives while a build is running: one more build follows it. */
    @Volatile private var rebuildAfter = false
    @Volatile private var building = false
    private val startedAtMs = System.currentTimeMillis()

    override val picks: Flow<CurioPicks?> = current.map { it?.picks }
    override val buildState: Flow<CurioBuildState> = build.asStateFlow()
    override val taste: Flow<CurioTasteSummary?> = current.map { it?.saved?.summary }

    override val health: Flow<CurioHealth?> = combine(current, healthTick) { c, _ -> c }.map { c ->
        c?.let {
            events(it.saved.profileId).health(it.saved.playedKeys.toSet(), it.saved.finishedKeys.toSet())
        }
    }

    init {
        scope.launch {
            profiles.activeProfileId.collectLatest { id ->
                current.value = null
                val loaded = withContext(Dispatchers.IO) { load(id) }
                current.value = loaded
                val age = if (loaded == null) Long.MAX_VALUE else System.currentTimeMillis() - loaded.saved.builtAtMs
                Log.i(TAG, "profile $id loaded, saved picks: ${if (loaded == null) "none" else "built " + age / 60000 + " min ago"}")
                // Wait a little after launch so the build does not compete with start-up.
                if (age >= DAY_MS) scheduleBuild(if (loaded == null) FIRST_BUILD_DELAY_MS else STALE_BUILD_DELAY_MS)
            }
        }
        scope.launch {
            curioStore.state
                .map { s ->
                    RatingsSnapshot(
                        s.loved.associateWith { CurioRating.Loved } + s.liked.associateWith { CurioRating.Liked } +
                            s.dismissed.associateWith { CurioRating.NotForMe },
                        s.ratedAt.orEmpty(),
                    )
                }
                .distinctUntilChanged()
                .collect { onRatingsChanged(it) }
        }
        scope.launch {
            // New watch history, from here or from Trakt, is a reason to rebuild, but not right away.
            progressRepo.allProgress
                .map { rows -> rows.size to (rows.maxOfOrNull { it.lastWatched } ?: 0L) }
                .distinctUntilChanged()
                .drop(1)
                .collect { scheduleBuild(REBUILD_DELAY_MS) }
        }
    }

    // ── Reading ──────────────────────────────────────────────────────────────────────────────────────

    override fun ratingOf(key: String): Flow<CurioRating?> = curioStore.state.map { s ->
        when (key) {
            in s.loved -> CurioRating.Loved
            in s.liked -> CurioRating.Liked
            in s.dismissed -> CurioRating.NotForMe
            else -> null
        }
    }.distinctUntilChanged()

    // ── Rating, hiding and reporting ─────────────────────────────────────────────────────────────────

    override suspend fun rate(key: String, rating: CurioRating) {
        val reaction = when (rating) {
            CurioRating.Loved -> CurioReaction.Loved
            CurioRating.Liked -> CurioReaction.Liked
            CurioRating.NotForMe -> CurioReaction.Hidden
            CurioRating.Cleared -> CurioReaction.Cleared
        }
        // Everything that follows a rating (the shelf re-laying itself, the log, Trakt, the next build) runs from
        // the store's own change, so a rating made on Home or the details page does the same as one made here.
        curioStore.react(key, reaction)
    }

    /** What changed in the saved ratings since the last look, and what to do about it. */
    private fun onRatingsChanged(snapshot: RatingsSnapshot) {
        val profileId = profiles.activeProfileId.value
        // Another profile's ratings are loading, not changing: diffing them would read every title the old profile
        // rated as cleared, and send that to Trakt.
        if (lastRatingsProfile != profileId) {
            lastRatingsProfile = profileId
            lastRatings = snapshot.ratings
            return
        }
        val before = lastRatings
        lastRatings = snapshot.ratings
        if (before == null) return
        val now = snapshot.ratings
        val changed = (before.keys + now.keys).filter { before[it] != now[it] }
        if (changed.isEmpty()) return
        for (key in changed) {
            val rating = now[key]
            // Ratings that were already saved when the app started are only being loaded, not given now.
            val givenNow = rating == null || (snapshot.times[key] ?: 0L) >= startedAtMs
            if (!givenNow) continue
            when (rating) {
                CurioRating.NotForMe -> events(profileId).add(CurioEvents.HIDDEN, key)
                null -> {}
                else -> events(profileId).add(CurioEvents.RATED, key)
            }
            val ratedAt = snapshot.times[key]
            scope.launch { runCatching { traktSync.enqueue(key, rating ?: CurioRating.Cleared, ratedAt) } }
            // The other connected trackers take the rating too, when the user has turned that on.
            scope.launch { runCatching { trackerRatings.send(key, rating ?: CurioRating.Cleared) } }
        }
        healthTick.value++
        scheduleFlush()
        // The shelf reacts at once: the saved pool is laid out again without what was hidden.
        reassemble()
        scheduleBuild(REBUILD_DELAY_MS)
    }

    private data class RatingsSnapshot(val ratings: Map<String, CurioRating>, val times: Map<String, Long>)

    override fun reportShown(keys: List<String>) {
        if (keys.isEmpty()) return
        events(profiles.activeProfileId.value).addAll(CurioEvents.SHOWN, keys)
        healthTick.value++
        scheduleFlush()
    }

    override fun reportOpened(key: String) {
        events(profiles.activeProfileId.value).add(CurioEvents.OPENED, key)
        healthTick.value++
        scheduleFlush()
    }

    override fun requestRebuild() {
        if (build.value == CurioBuildState.Building) return
        scheduleBuild(0L)
    }

    // ── Roll the dice ────────────────────────────────────────────────────────────────────────────────

    override suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val loaded = current.value
            ?: return CurioDiceResult(pick = null, backups = emptyList(), matchCount = 0, loosen = null)
        // Rolling past a title counts as a light skip: one more showing that was not opened.
        exclude.lastOrNull()?.let { events(loaded.saved.profileId).add(CurioEvents.SHOWN, it, source = "dice") }
        return withContext(Dispatchers.Default) { diceFor(loaded).roll(filter, exclude) }
    }

    override fun diceMatches(filter: CurioDiceFilter): Int =
        current.value?.let { diceFor(it).count(filter) } ?: 0

    override fun diceGenres(): List<String> = current.value?.let { diceFor(it).genres() } ?: emptyList()

    override fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> =
        current.value?.let { loaded ->
            diceFor(loaded).matches(filter).sortedByDescending { it.score }.take(limit).map { ShelfAssembler.pickOf(it, loaded.profile) }
        } ?: emptyList()

    override fun ratedTitles(keys: List<String>): List<com.nuvio.tv.core.curio.contract.CurioRatedTitle> =
        keys.mapNotNull { key ->
            factsStore.get(key)?.let { f -> com.nuvio.tv.core.curio.contract.CurioRatedTitle(key, f.name, Art.poster(f.poster)) }
        }

    private fun diceFor(loaded: Loaded): CurioDice =
        CurioDice(loaded.profile, loaded.saved.pool, hiddenNow(), System.currentTimeMillis())

    // ── Building ─────────────────────────────────────────────────────────────────────────────────────

    /** Builds after [delayMs], when the player is closed. A later request replaces an earlier one. */
    @Synchronized
    fun scheduleBuild(delayMs: Long) {
        // A build that is already running is never cancelled: what changed is picked up by one more build after it.
        if (building) { rebuildAfter = true; return }
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            PlayerSessionTracker.isSessionOpen.first { open -> !open }
            runBuild()
            if (rebuildAfter) { rebuildAfter = false; scheduleBuild(REBUILD_DELAY_MS) }
        }
    }

    private suspend fun runBuild() = buildMutex.withLock {
        val profileId = profiles.activeProfileId.value
        building = true
        build.value = CurioBuildState.Building
        try {
            // What was rated here goes out first, so an import cannot bring back a rating that was just cleared.
            runCatching { traktSync.flushQueue() }
            if (curioStore.traktImport.value) runCatching { traktSync.importRatings() }

            val now = System.currentTimeMillis()
            val state = curioStore.state.value
            val log = events(profileId)
            Log.i(TAG, "reading watch history")
            val inputs = BuildInputs(
                watched = history.read(now),
                ratings = state.rawRatings(now),
                impressions = log.impressions(),
                ignoredKeys = log.ignored(),
                addonFacts = addonFacts(),
            )
            val result = builder.build(profileId, inputs)
            // A build with nothing in it (TMDB unreachable, say) must not replace the last good picks or count as today's.
            check(result.pool.isNotEmpty()) { "the build produced no candidates" }
            // A build made while TMDB was out of reach comes back thin or with no taste. It must not replace good picks
            // and must not count as today's.
            current.value?.takeIf { it.saved.profileId == profileId }?.let { previous ->
                val lostTaste = !previous.picks.coldStart && result.picks.coldStart
                val shrunk = previous.saved.pool.size >= 200 && result.pool.size < previous.saved.pool.size / 2
                check(!lostTaste && !shrunk) { "the build came back degraded (cold=$lostTaste, pool ${result.pool.size} vs ${previous.saved.pool.size})" }
            }
            searchCache.flush()

            val saved = SavedBuild(
                profileId = profileId,
                builtAtMs = now,
                inputsHash = "${inputs.watched.size}:${inputs.ratings.size}",
                picks = result.picks,
                pool = result.pool,
                taste = result.taste.snapshot(),
                summary = result.summary,
                playedKeys = result.playedKeys.toList(),
                finishedKeys = result.finishedKeys.toList(),
            )
            withContext(Dispatchers.IO) { write(saved) }
            if (profiles.activeProfileId.value == profileId) current.value = loadedFrom(saved)
            Log.i(TAG, "build for profile $profileId: ${result.pool.size} candidates, ${result.requests} requests, ${System.currentTimeMillis() - now} ms")
            result.picks.shelves.forEach { s -> Log.i(TAG, "shelf ${s.view}/${s.mood ?: "-"} (${s.picks.size}): " + s.picks.take(10).joinToString(" | ") { it.title }) }
            build.value = CurioBuildState.Idle
        } catch (e: CancellationException) {
            build.value = CurioBuildState.Idle
            throw e
        } catch (e: Exception) {
            // A build that fails keeps the previous picks.
            Log.w(TAG, "Curio build failed", e)
            build.value = CurioBuildState.Failed
        } finally {
            building = false
        }
    }

    /** Titles already on Home's rows and already on file: they join the candidates without a request. */
    private fun addonFacts(): List<TitleFacts> =
        catalogFeed.rows.value.filter { it.addonId != "curio" }.flatMap { it.items }.mapNotNull { item ->
            val kind = when (item.type) {
                ContentType.MOVIE -> TitleKind.Movie
                ContentType.SERIES, ContentType.TV -> TitleKind.Series
                else -> return@mapNotNull null
            }
            val id = item.id.takeIf { TitleKeys.isImdb(it) } ?: return@mapNotNull null
            factsStore.get(TitleRef(kind, imdb = id))?.takeIf { !it.partial }
        }.distinctBy { it.key }

    /** Lays the saved pool out again with what has been hidden since the build. */
    private fun reassemble() {
        // Compare-and-set, so a build that finishes at the same moment is not thrown away.
        while (true) {
            val loaded = current.value ?: return
            val picks = ShelfAssembler(loaded.profile, hiddenNow()).assemble(loaded.saved.pool, loaded.saved.profileId, loaded.saved.builtAtMs)
            if (current.compareAndSet(loaded, Loaded(loaded.saved, loaded.profile, picks, loaded.dice))) return
        }
    }

    private fun hiddenNow(): Set<String> = curioStore.state.value.dismissed.toSet()

    // ── Saved builds ─────────────────────────────────────────────────────────────────────────────────

    private fun file(profileId: Int) = File(dir, "picks_$profileId.json")

    private fun load(profileId: Int): Loaded? = runCatching {
        val f = file(profileId)
        if (!f.exists()) return null
        val saved = gson.fromJson(f.readText(), SavedBuild::class.java)
        if (saved == null || saved.version != SAVED_VERSION) null else loadedFrom(saved)
    }.getOrNull()

    private fun loadedFrom(saved: SavedBuild): Loaded {
        val profile = TasteProfile.restore(saved.taste)
        // What was hidden since the build is applied now, so the page never shows it.
        val picks = ShelfAssembler(profile, hiddenNow()).assemble(saved.pool, saved.profileId, saved.builtAtMs)
        Log.i(TAG, "loaded: coldStart=${picks.coldStart}, pool ${saved.pool.size}, shelves " + picks.shelves.joinToString(" ") { "${it.view}/${it.mood ?: "-"}=${it.picks.size}" })
        return Loaded(saved, profile, picks, CurioDice(profile, saved.pool, hiddenNow(), saved.builtAtMs))
    }

    private fun write(saved: SavedBuild) {
        dir.mkdirs()
        val target = file(saved.profileId)
        val tmp = File(dir, "picks_${saved.profileId}.tmp")
        tmp.writeText(gson.toJson(saved))
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }

    @Synchronized
    private fun events(profileId: Int): CurioEvents =
        eventLogs.getOrPut(profileId) { CurioEvents(File(dir, "events_$profileId.json")) }

    private fun scheduleFlush() {
        flushJob?.cancel()
        flushJob = scope.launch {
            delay(FLUSH_DELAY_MS)
            withContext(Dispatchers.IO) { eventLogs.values.forEach { it.flush() } }
        }
    }

    private companion object {
        const val TAG = "CurioPicks"
        const val DAY_MS = 24L * 3600 * 1000
        const val FIRST_BUILD_DELAY_MS = 5_000L
        const val STALE_BUILD_DELAY_MS = 20_000L
        const val REBUILD_DELAY_MS = 2L * 60 * 1000
        const val FLUSH_DELAY_MS = 5_000L
    }
}
