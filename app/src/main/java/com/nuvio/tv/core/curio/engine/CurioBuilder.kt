package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPicks
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTasteSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A title the watch history reports, with whatever id the history used. One per title, not per episode. */
data class RawWatched(
    val kind: TitleKind,
    val id: String,
    /** 0..1: how far through; for a series, the furthest episode. */
    val progress: Float,
    val episodes: Int = 0,
    val lastWatchedMs: Long,
)

/** A rating as stored: the key it was given under, what it was, and when. */
data class RawRating(val key: String, val rating: CurioRating, val ratedAtMs: Long)

data class BuildInputs(
    val watched: List<RawWatched>,
    val ratings: List<RawRating>,
    val impressions: ImpressionCounts = ImpressionCounts(),
    /** Titles shown many times and never opened. */
    val ignoredKeys: Set<String> = emptySet(),
    /** Titles on Home's catalog rows that are already on file, so they cost no request. */
    val addonFacts: List<TitleFacts> = emptyList(),
)

data class BuildResult(
    val picks: CurioPicks,
    val pool: List<ScoredCandidate>,
    val taste: TasteProfile,
    val summary: CurioTasteSummary,
    /** Keys opened from Curio that were then played, and finished, for the health card. */
    val playedKeys: Set<String>,
    val finishedKeys: Set<String>,
    val requests: Int,
)

/**
 * One build: taste, then candidates, then scores, moods and shelves.
 *
 *  1. Resolve every watched and rated title to one id, and make sure its facts are on the device.
 *  2. Learn the [TasteProfile].
 *  3. Search for candidates and score them roughly from what a discover page says.
 *  4. Fetch full facts for the best of them (and the best for each mood), then score again with keywords,
 *     people and certification, and tag moods.
 *  5. Lay out the shelves.
 *
 * Everything the build decides is a plain function of its inputs and the facts, so the golden tests run it
 * against recorded data with no network.
 */
class CurioBuilder(
    private val tmdb: TmdbGateway,
    private val facts: TitleFactsStore,
    private val resolver: TitleIdResolver,
    private val search: CandidateSearch,
    private val tagger: MoodTagger,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxTasteFetches: Int = 150,
    private val maxFullFetches: Int = 450,
    /** Progress lines for the log: which stage a build is in, so a slow or stuck one can be found. */
    private val stage: (String) -> Unit = {},
) {
    private val lookups = Semaphore(4)

    suspend fun build(profileId: Int, inputs: BuildInputs): BuildResult = coroutineScope {
        val now = clock()
        stage("start: ${inputs.watched.size} watched, ${inputs.ratings.size} rated")

        // 1. Identity and facts for everything the profile has touched.
        val watched = resolveWatched(inputs.watched)
        val rated = resolveRated(inputs.ratings)
        val ratedKeys = rated.mapTo(HashSet()) { it.ref.key }
        val finishedKeys = watched.filter { it.finished }.mapTo(HashSet()) { it.ref.key }
        val abandoned = watched.filter {
            it.progress < CurioWeights.ABANDON_BELOW_FRACTION && it.episodesWatched <= 1 &&
                now - it.lastWatchedMs >= CurioWeights.ABANDON_AFTER_DAYS * TasteProfile.DAY_MS &&
                it.ref.key !in finishedKeys && it.ref.key !in ratedKeys
        }.map { it.ref }
        val ignored = inputs.ignoredKeys.mapNotNull { key ->
            val kind = TitleKeys.kindOf(key) ?: return@mapNotNull null
            resolver.resolve(kind, TitleKeys.idOf(key))
        }

        val touched = (rated.map { it.ref } + watched.sortedByDescending { it.lastWatchedMs }.map { it.ref } + abandoned + ignored)
            .distinctBy { it.key }
        stage("resolved ${watched.size} watched, ${rated.size} rated; fetching facts for ${touched.size} touched titles")
        var requests = ensureFacts(touched, maxTasteFetches)
        stage("taste facts done ($requests requests)")

        // 2. Taste.
        val inputsForTaste = TasteInputs(
            watched = watched.filter { it.progress >= CurioWeights.ABANDON_BELOW_FRACTION || it.episodesWatched >= 1 },
            rated = rated, abandoned = abandoned, ignored = ignored, nowMs = now,
        )
        val taste = TasteProfile.build(inputsForTaste) { facts.get(it) }
        stage("taste learned, coldStart=${taste.coldStart}, top genres ${taste.topGenres.take(3)}")

        // 3. Candidates, scored roughly.
        stage("searching for candidates")
        val candidates = search.search(taste, addonFacts = inputs.addonFacts).map { c ->
            facts.get(c.facts.ref)?.takeIf { !it.partial }?.let { c.copy(facts = it) } ?: run { facts.put(c.facts); c }
        }
        val scorer = Scorer(taste, inputs.impressions, now)
        stage("search found ${candidates.size} candidates")
        val rough = candidates.mapNotNull { scorer.score(it) }
        stage("rough score kept ${rough.size}")

        // 4. Full facts for the best, and the best of each mood.
        // The request cap cuts from the end, so the order matters: the best overall come first, then every group that
        // would otherwise starve (documentaries, anime, each mood), then the rest of the overall best.
        val wanted = LinkedHashMap<String, ScoredCandidate>()
        val topAll = rough.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_TOP)
        topAll.take(CurioWeights.FULL_FETCH_TOP / 2).forEach { wanted[it.key] = it }
        // Documentaries and anime rarely rank in the overall top, so without this they never get a full record
        // and their views stay empty.
        rough.filter { it.facts.isDocumentary && !it.facts.isAnime }.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_VIEW)
            .forEach { wanted.putIfAbsent(it.key, it) }
        rough.filter { it.facts.isAnime }.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_VIEW)
            .forEach { wanted.putIfAbsent(it.key, it) }
        rough.filter { sc -> sc.candidate.sources.any { it.type == "mood" } }
            .groupBy { sc -> sc.candidate.sources.first { it.type == "mood" }.label }
            .values.forEach { group ->
                group.sortedByDescending { it.score }.take(CurioWeights.FULL_FETCH_PER_MOOD).forEach { wanted.putIfAbsent(it.key, it) }
            }
        topAll.drop(CurioWeights.FULL_FETCH_TOP / 2).forEach { wanted.putIfAbsent(it.key, it) }
        requests += ensureFacts(wanted.values.map { it.facts.ref }.filter { facts.get(it)?.partial != false }, maxFullFetches)

        stage("full facts done ($requests requests so far)")
        val full = candidates.mapNotNull { c ->
            facts.get(c.facts.ref)?.takeIf { !it.partial }?.let { c.copy(facts = it) }
        }
        val ctx = MoodContext(popularityLog = taste.popularityLog, nonEnglishShare = taste.nonEnglishShare())
        val scored = full.mapNotNull { scorer.score(it, tagger, ctx) }

        // 5. Pool and shelves.
        stage("scored ${scored.size} with full facts")
        val pool = selectPool(scored)
        val picks = ShelfAssembler(taste).assemble(pool, profileId, now)

        val played = HashSet<String>()
        val finished = HashSet<String>()
        watched.forEach { w ->
            if (w.progress >= 0.05f) played += w.ref.aliases
            if (w.finished) finished += w.ref.aliases
        }
        facts.flush()
        resolver.flush()

        BuildResult(picks, pool, taste, taste.summary(), played, finished, requests)
    }

    private suspend fun resolveWatched(raw: List<RawWatched>): List<WatchedEntry> = coroutineScope {
        raw.map { w ->
            async {
                val ref = lookups.withPermit { resolver.resolve(w.kind, w.id) } ?: return@async null
                WatchedEntry(ref, w.progress, w.episodes, w.lastWatchedMs)
            }
        }.awaitAll().filterNotNull()
            .groupBy { it.ref.key }
            .map { (_, rows) ->
                val first = rows.first()
                first.copy(
                    progress = rows.maxOf { it.progress },
                    episodesWatched = rows.maxOf { it.episodesWatched },
                    lastWatchedMs = rows.maxOf { it.lastWatchedMs },
                    finished = rows.any { it.finished },
                )
            }
    }

    private suspend fun resolveRated(raw: List<RawRating>): List<RatedEntry> = coroutineScope {
        raw.map { r ->
            async {
                val kind = TitleKeys.kindOf(r.key) ?: return@async null
                val ref = lookups.withPermit { resolver.resolve(kind, TitleKeys.idOf(r.key)) } ?: return@async null
                RatedEntry(ref, r.rating, r.ratedAtMs)
            }
        }.awaitAll().filterNotNull().distinctBy { it.ref.key }
    }

    /** Fetches full facts for up to [limit] titles that need them. Returns the number of requests made. */
    private suspend fun ensureFacts(refs: List<TitleRef>, limit: Int): Int = coroutineScope {
        val todo = refs.filter { it.tmdb != null && facts.needsFull(it) }.take(limit)
        val failed = java.util.concurrent.ConcurrentLinkedQueue<TitleRef>()
        todo.map { ref ->
            async {
                val f = tmdb.full(ref.kind, ref.tmdb!!)
                if (f != null) {
                    facts.put(f)
                    resolver.learn(ref.kind, f.imdbId, f.tmdbId)
                } else failed.add(ref)
            }
        }.awaitAll()
        // Most of them failing means TMDB or the network is out, not that the titles are gone. Nothing is marked as
        // failed (that would block a retry for hours) and the build stops, so it cannot be saved as a thin one.
        if (todo.size >= 10 && failed.size * 2 > todo.size) {
            throw java.io.IOException("TMDB did not answer for ${failed.size} of ${todo.size} titles")
        }
        failed.forEach { facts.markFailed(it.key) }
        todo.size
    }

    /**
     * What is kept for shelves and the dice: the best overall, the best for each mood, and a few documentaries
     * and anime, so no view starves.
     */
    internal fun selectPool(scored: List<ScoredCandidate>): List<ScoredCandidate> {
        val chosen = LinkedHashMap<String, ScoredCandidate>()
        val general = scored.filter { !it.facts.isAnime && !it.facts.isDocumentary }
        general.sortedByDescending { it.score }.take(CurioWeights.POOL_SIZE).forEach { chosen[it.key] = it }
        CurioMoodId.entries.filter { it != CurioMoodId.ForYou }.forEach { mood ->
            general.mapNotNull { sc -> sc.moods.firstOrNull { it.first == mood }?.let { sc to sc.score + CurioWeights.MOOD_RANK_MIX * it.second } }
                .sortedByDescending { it.second }.take(40).forEach { chosen.putIfAbsent(it.first.key, it.first) }
        }
        scored.filter { it.facts.isDocumentary && !it.facts.isAnime }.sortedByDescending { it.score }.take(60).forEach { chosen[it.key] = it }
        scored.filter { it.facts.isAnime }.sortedByDescending { it.score }.take(60).forEach { chosen[it.key] = it }
        return chosen.values.toList()
    }
}
