package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview
import kotlin.math.ln1p

/**
 * Curio's ranking, ported from the TV app (core/curio/CurioEngine.kt, CurioSeeds.kt and CurioDeckBuilder.kt).
 *
 * Everything is local and deterministic: the same catalogs and history always give the same shelf. Watched titles
 * are grouped into tastes, each taste ranks the candidates, a mood is a hard filter, and the shelves for every mood
 * are filled in turns so no title sits on two shelves.
 */
internal object CurioEngine {

    /**
     * Every mood's shelf, keyed by mood. [catalog] is what the sources offered (Home's loaded rows plus the chip's own
     * titles); [recommendations] are keyed by the watched title they came from; [moodPools] are each mood's own list.
     */
    fun buildShelves(
        catalog: List<MetaPreview>,
        history: List<CurioHistoryEntry>,
        watchedKeys: Set<String> = emptySet(),
        inProgressKeys: Set<String> = emptySet(),
        reactions: CurioReactions = CurioReactions(),
        dismissed: Set<String> = emptySet(),
        rotationSeed: Int = 0,
        nowYear: Int? = null,
        genre: String? = null,
        filter: CurioFilter? = null,
        episodesWatched: Map<String, Int> = emptyMap(),
        recommendations: Map<String, List<MetaPreview>> = emptyMap(),
        moodPools: Map<CurioMood, List<MetaPreview>> = emptyMap(),
        capped: Boolean = true,
    ): Map<CurioMood, CurioDeck> {
        val prepared = prepareRanking(
            catalog = catalog,
            history = history,
            watchedKeys = watchedKeys,
            inProgressKeys = inProgressKeys,
            reactions = reactions,
            dismissed = dismissed,
            genre = genre,
            filter = filter,
            episodesWatched = episodesWatched,
            recommendations = recommendations,
            moodPools = moodPools,
        ) ?: return emptyMap()

        val shelves = buildMoodDecks(
            candidates = prepared.candidates,
            moodPools = prepared.pools,
            seeds = prepared.seeds,
            reactions = reactions,
            dismissed = dismissed,
            rotationSeed = rotationSeed,
            nowYear = nowYear,
            dislikedGenres = prepared.dislikedGenres,
        )
        // Anime has no moods: its shelf is one flat list of suggestions.
        return shelves.mapValues { (_, deck) ->
            when {
                filter == CurioFilter.Anime -> deck.flatAnimeShelf()
                capped -> deck.capTotal()
                else -> deck
            }
        }
    }

    /** What every ranking starts from: the candidates, each mood's own pool, the seeds with their genres, disliked genres. */
    private class CurioPrepared(
        val candidates: List<CurioCandidate>,
        val pools: Map<CurioMood, List<CurioCandidate>>,
        val seeds: List<CurioSeed>,
        val dislikedGenres: Map<String, Int>,
    )

    private fun prepareRanking(
        catalog: List<MetaPreview>,
        history: List<CurioHistoryEntry>,
        watchedKeys: Set<String>,
        inProgressKeys: Set<String>,
        reactions: CurioReactions,
        dismissed: Set<String>,
        genre: String?,
        filter: CurioFilter?,
        episodesWatched: Map<String, Int>,
        recommendations: Map<String, List<MetaPreview>>,
        moodPools: Map<CurioMood, List<MetaPreview>>,
    ): CurioPrepared? {
        if (catalog.isEmpty() || history.isEmpty()) return null

        val seeds = CurioSeeds.build(history, reactions, dismissed, episodesWatched = episodesWatched)
        if (seeds.isEmpty()) return null

        // Genres live in the catalog, not the history, so a seed learns them from the same candidates it is ranked against.
        val byKey = HashMap<String, MetaPreview>()
        catalog.forEach { item ->
            val kind = curioKindOf(item.type) ?: return@forEach
            byKey.getOrPut(curioKeyFor(kind, item.id)) { item }
        }
        val seedsWithGenres = seeds.map { seed ->
            val match = byKey[curioKeyFor(seed.kind, seed.id)]
            if (match == null) seed
            else seed.copy(genres = match.genres.mapTo(linkedSetOf(), ::normalize))
        }.filter { it.genres.isNotEmpty() }
        if (seedsWithGenres.isEmpty()) return null

        // Recommendations come first, so a title both recommended and in the catalog keeps the watched title as its reason.
        val recommended = recommendations.flatMap { (seedName, items) ->
            items.mapNotNull { item ->
                val kind = curioKindOf(item.type) ?: return@mapNotNull null
                val key = curioKeyFor(kind, item.id)
                if (key in watchedKeys || key in inProgressKeys) return@mapNotNull null
                CurioCandidate(item = item, kind = kind, relatedTo = setOf(seedName))
            }
        }
        val fromCatalog = catalog.mapNotNull { item ->
            val kind = curioKindOf(item.type) ?: return@mapNotNull null
            val key = curioKeyFor(kind, item.id)
            if (key in watchedKeys || key in inProgressKeys) return@mapNotNull null
            CurioCandidate(item = item, kind = kind)
        }
        val candidates = (recommended + fromCatalog).distinctBy { curioKeyFor(it.kind, it.item.id) }
        if (candidates.isEmpty()) return null

        // Each mood's own titles, minus what was watched, filtered the same way as the pool.
        val pools = moodPools.mapValues { (mood, items) ->
            val asCandidates = items.mapNotNull { item ->
                val kind = curioKindOf(item.type) ?: return@mapNotNull null
                val key = curioKeyFor(kind, item.id)
                if (key in watchedKeys || key in inProgressKeys) return@mapNotNull null
                CurioCandidate(item = item, kind = kind)
            }
            val filtered = filterByCurioFilter(filterByGenre(asCandidates, genre), filter)
            // Kids titles only reach the Family mood; the other moods are for adults.
            if (mood == CurioMood.Family) filtered else filtered.filterNot { it.isKidsTitle() }
        }

        return CurioPrepared(
            candidates = filterByCurioFilter(filterByGenre(candidates, genre), filter).filterNot { it.isKidsTitle() },
            pools = pools,
            seeds = seedsWithGenres,
            dislikedGenres = reactions.dislikedGenres(dismissed.mapNotNull { key -> byKey[key]?.genres?.map(::normalize) }),
        )
    }

    /**
     * Every title the dice can roll: each mood's full ranking, joined, so a title carries every mood that ranks it and
     * its best place in any of them. Documentaries are left out; anime comes only from [filter] being Anime.
     */
    fun buildDicePool(
        catalog: List<MetaPreview>,
        history: List<CurioHistoryEntry>,
        watchedKeys: Set<String> = emptySet(),
        inProgressKeys: Set<String> = emptySet(),
        reactions: CurioReactions = CurioReactions(),
        dismissed: Set<String> = emptySet(),
        rotationSeed: Int = 0,
        nowYear: Int? = null,
        filter: CurioFilter? = null,
        episodesWatched: Map<String, Int> = emptyMap(),
        recommendations: Map<String, List<MetaPreview>> = emptyMap(),
        moodPools: Map<CurioMood, List<MetaPreview>> = emptyMap(),
    ): List<CurioDiceEntry> {
        val prepared = prepareRanking(
            catalog = catalog,
            history = history,
            watchedKeys = watchedKeys,
            inProgressKeys = inProgressKeys,
            reactions = reactions,
            dismissed = dismissed,
            genre = null,
            filter = filter,
            episodesWatched = episodesWatched,
            recommendations = recommendations,
            moodPools = moodPools,
        ) ?: return emptyList()
        val moodsByKey = LinkedHashMap<String, MutableSet<CurioMood>>()
        val bestRank = HashMap<String, Int>()
        val picks = LinkedHashMap<String, CurioPick>()
        CurioKind.entries.forEach { kind ->
            val ranked = rankedForKind(
                kind, prepared.candidates, prepared.seeds, CurioMood.entries, reactions, dismissed,
                rotationSeed, nowYear, CURIO_DICE_DEPTH, prepared.dislikedGenres, prepared.pools,
            )
            ranked.forEach { (mood, list) ->
                list.forEachIndexed { index, pick ->
                    val key = pickKey(pick)
                    picks.putIfAbsent(key, pick)
                    moodsByKey.getOrPut(key) { linkedSetOf() } += mood
                    bestRank[key] = minOf(bestRank[key] ?: Int.MAX_VALUE, index)
                }
            }
        }
        return picks.map { (key, pick) ->
            CurioDiceEntry(
                pick = pick,
                moods = moodsByKey[key].orEmpty(),
                rank = bestRank[key] ?: Int.MAX_VALUE,
                anime = filter == CurioFilter.Anime,
            )
        }
    }

    /** One mood's deck, as the Curio page asks for it. */
    fun build(
        catalog: List<MetaPreview>,
        history: List<CurioHistoryEntry>,
        watchedKeys: Set<String> = emptySet(),
        inProgressKeys: Set<String> = emptySet(),
        reactions: CurioReactions = CurioReactions(),
        dismissed: Set<String> = emptySet(),
        mood: CurioMood = CurioMood.ForYou,
        rotationSeed: Int = 0,
        nowYear: Int? = null,
        genre: String? = null,
        filter: CurioFilter? = null,
        episodesWatched: Map<String, Int> = emptyMap(),
        recommendations: Map<String, List<MetaPreview>> = emptyMap(),
        moodPools: Map<CurioMood, List<MetaPreview>> = emptyMap(),
    ): CurioDeck = buildShelves(
        catalog = catalog,
        history = history,
        watchedKeys = watchedKeys,
        inProgressKeys = inProgressKeys,
        reactions = reactions,
        dismissed = dismissed,
        rotationSeed = rotationSeed,
        nowYear = nowYear,
        genre = genre,
        filter = filter,
        episodesWatched = episodesWatched,
        recommendations = recommendations,
        moodPools = moodPools,
    )[mood] ?: CurioDeck()

    private fun CurioCandidate.isKidsTitle(): Boolean = item.genres.any { normalize(it) == "kids" }
}

// ------------------------------------------------------------------------------ seeds

/**
 * Turns watch history into the taste anchors Curio ranks against. A series is one seed, not one per episode, and
 * how a title was watched decides how much it counts.
 */
internal object CurioSeeds {

    fun build(
        history: List<CurioHistoryEntry>,
        reactions: CurioReactions = CurioReactions(),
        dismissed: Set<String> = emptySet(),
        limit: Int = CURIO_SEED_LIMIT,
        episodesWatched: Map<String, Int> = emptyMap(),
    ): List<CurioSeed> =
        history
            .asSequence()
            .filter { it.contentId.isNotBlank() && it.name.isNotBlank() }
            .filterNot { it.seedKey() in dismissed }
            .groupBy { it.seedKey() }
            .mapNotNull { (key, entries) -> seedFor(key, entries, reactions, episodesWatched) }
            .sortedByDescending { it.lastWatched }
            .distinctBy { curioKeyFor(it.kind, it.id) }
            .take(limit)
            .mapIndexed { index, entry ->
                CurioSeed(
                    id = entry.id,
                    name = entry.name,
                    kind = entry.kind,
                    genres = emptySet(),
                    weight = entry.weight,
                    recency = index,
                )
            }

    private fun seedFor(
        key: String,
        entries: List<CurioHistoryEntry>,
        reactions: CurioReactions,
        episodesWatched: Map<String, Int>,
    ): SeedEntry? {
        val newest = entries.maxByOrNull { it.lastWatched } ?: return null
        val isSeries = entries.any { it.season != null && it.episode != null } ||
            newest.contentType.equals("series", ignoreCase = true)
        val completion = if (isSeries) {
            val base = if (newest.countsAsFinished()) SERIES_FINISHED else seriesProgressWeight(entries)
            val contentId = key.substringAfter(':')
            val watchedEpisodes = maxOf(
                episodesWatched[contentId] ?: 0,
                entries.mapNotNullTo(HashSet<Pair<Int, Int>>()) { e -> e.season?.let { s -> e.episode?.let { s to it } } }.size,
            )
            base * episodeDepthWeight(watchedEpisodes)
        } else {
            if (newest.countsAsFinished()) MOVIE_FINISHED else progressWeight(newest.progressFraction)
        }
        val reactionWeight = when (key) {
            in reactions.loved -> LOVE_WEIGHT
            in reactions.liked -> LIKE_WEIGHT
            else -> 1.0
        }
        return SeedEntry(
            id = newest.contentId,
            name = newest.name,
            kind = if (isSeries) CurioKind.Series else CurioKind.Movie,
            weight = completion * reactionWeight,
            lastWatched = newest.lastWatched,
        )
    }

    /** Curio's own view of "finished": credits start before the end, so past 88% counts. Nothing is written back. */
    private fun CurioHistoryEntry.countsAsFinished(): Boolean =
        completed || progressFraction >= CURIO_FINISHED_FRACTION

    private fun seriesProgressWeight(entries: List<CurioHistoryEntry>): Double {
        val started = entries.count { it.position > 0L || it.progressFraction > 0f }
        val finished = entries.count { it.countsAsFinished() }
        return when {
            finished >= SERIES_FINISHED_EPISODES -> SERIES_WELL_WATCHED
            started >= 2 -> SERIES_STARTED
            else -> progressWeight(entries.maxOfOrNull { it.progressFraction } ?: 0f)
        }
    }

    /** A multiplier from 0.85 (one episode) up to 1.25 (a long run), rising with the log of the count. */
    internal fun episodeDepthWeight(episodes: Int): Double {
        if (episodes <= 0) return 1.0
        val depth = ln1p(episodes.toDouble()) / ln1p(CURIO_EPISODE_SATURATION.toDouble())
        return EPISODE_DEPTH_FLOOR + (EPISODE_DEPTH_CEILING - EPISODE_DEPTH_FLOOR) * depth.coerceAtMost(1.0)
    }

    private fun progressWeight(fraction: Float): Double = when {
        fraction >= 0.5f -> 1.0
        fraction >= 0.1f -> 0.7
        fraction > 0f -> 0.5
        else -> 1.0
    }

    /** A film and a series are different seeds even when a source gave them the same id. */
    private fun CurioHistoryEntry.seedKey(): String {
        val kind = if (season != null || contentType.equals("series", ignoreCase = true)) "series" else "movie"
        return "$kind:${contentId.trim().lowercase()}"
    }

    private data class SeedEntry(
        val id: String,
        val name: String,
        val kind: CurioKind,
        val weight: Double,
        val lastWatched: Long,
    )
}

// ------------------------------------------------------------------------------ clustering

/**
 * Groups seeds into the tastes they belong to: two titles join one taste when one's genres are largely contained in
 * the other's. Clusters grow from the strongest seed outwards.
 */
internal fun buildCurioTastes(seeds: List<CurioSeed>, maxTastes: Int = CURIO_MAX_TASTES): List<CurioTaste> {
    if (seeds.isEmpty()) return emptyList()
    val remaining = seeds.sortedByDescending { it.strength }.toMutableList()
    val tastes = mutableListOf<CurioTaste>()

    while (remaining.isNotEmpty() && tastes.size < maxTastes) {
        val head = remaining.removeAt(0)
        val members = mutableListOf(head)
        val sharedGenres = head.genres.mapTo(linkedSetOf(), ::normalize)
        val iterator = remaining.iterator()
        while (iterator.hasNext()) {
            val candidate = iterator.next()
            if (curioAffinity(sharedGenres, candidate.genres) >= CURIO_CLUSTER_THRESHOLD) {
                members += candidate
                sharedGenres += candidate.genres.map(::normalize)
                iterator.remove()
            }
        }
        tastes += CurioTaste(
            name = tasteName(members, sharedGenres),
            seeds = members.sortedBy { it.recency },
            genres = sharedGenres,
        )
    }
    return tastes
}

/** How much of the smaller genre set the two share, 0..1. */
internal fun curioAffinity(left: Set<String>, right: Set<String>): Double {
    if (left.isEmpty() || right.isEmpty()) return 0.0
    val a = left.mapTo(linkedSetOf(), ::normalize)
    val b = right.mapTo(linkedSetOf(), ::normalize)
    return a.intersect(b).size.toDouble() / minOf(a.size, b.size)
}

private fun tasteName(members: List<CurioSeed>, genres: Set<String>): String {
    if (members.size == 1) return members.first().name
    val genreSets: List<Set<String>> = members.map { seed -> seed.genres.mapTo(linkedSetOf(), ::normalize) }
    val shared: Set<String> = genreSets.reduce { a, b -> a.intersect(b).toSet() }
    val label = shared.firstOrNull() ?: genres.firstOrNull()
    return label?.replaceFirstChar { it.uppercase() } ?: "Something new"
}

// ------------------------------------------------------------------------------ scoring

/** Ranks [candidates] against [taste] and returns the best [limit]. */
internal fun pickForTaste(
    candidates: List<CurioCandidate>,
    taste: CurioTaste,
    mood: CurioMood = CurioMood.ForYou,
    reactions: CurioReactions = CurioReactions(),
    dismissed: Set<String> = emptySet(),
    rotationSeed: Int = 0,
    nowYear: Int? = null,
    limit: Int = CURIO_ROW_SIZE,
    dislikedGenres: Map<String, Int> = emptyMap(),
): List<CurioPick> {
    if (limit <= 0 || candidates.isEmpty()) return emptyList()
    val scored = scoreForTaste(candidates, taste, mood, reactions, dismissed, rotationSeed, nowYear, dislikedGenres)
    if (scored.isEmpty()) return emptyList()
    return spreadAcrossGenres(scored, limit).map { entry -> toPick(entry, taste, mood) }
}

/**
 * Every title that fits [taste] and [mood], best first. Ties fall back to name so the order is the same on every run.
 * [tier] sets how strictly a title must fit: 0 needs the mood and the taste, 1 the taste (tone still holds), 2 only tone.
 */
private fun scoreForTaste(
    candidates: List<CurioCandidate>,
    taste: CurioTaste,
    mood: CurioMood,
    reactions: CurioReactions,
    dismissed: Set<String>,
    rotationSeed: Int,
    nowYear: Int?,
    dislikedGenres: Map<String, Int>,
    tier: Int = 0,
): List<ScoredPick> = candidates
    .asSequence()
    .filter { it.item.id.isNotBlank() && it.item.name.isNotBlank() }
    .filterNot { curioKeyFor(it.kind, it.item.id) in dismissed }
    .filterNot { reactions.isHidden(curioKeyFor(it.kind, it.item.id)) }
    .filter { moodAllows(it.item, mood) }
    .distinctBy { curioKeyFor(it.kind, it.item.id) }
    .mapNotNull { candidate ->
        val key = curioKeyFor(candidate.kind, candidate.item.id)
        val genres = candidate.item.genres.mapTo(linkedSetOf(), ::normalize)
        if (genres.isEmpty()) return@mapNotNull null
        if (!moodFits(genres, mood, candidate.item.ageRating)) return@mapNotNull null
        val overlap = genres.intersect(taste.genres.mapTo(linkedSetOf(), ::normalize))
        // Up to tier 1 a title sharing nothing with the taste has no business in its row.
        if (tier <= 1 && overlap.isEmpty() && candidate.relatedTo.isEmpty()) return@mapNotNull null

        val tasteFit = taste.seeds.sumOf { seed ->
            val shared = genres.intersect(seed.genres.mapTo(linkedSetOf(), ::normalize)).size
            if (shared == 0) 0.0 else shared.toDouble() / genres.size * seed.strength
        }
        val direct = candidate.relatedTo.isNotEmpty()
        val quality = curioRatingOf(candidate.item)?.coerceIn(0.0, 10.0)?.div(10.0) ?: 0.0
        val popularity = candidate.item.popularity
            ?.let { (ln1p(it.coerceAtLeast(0.0)) / 12.0).coerceIn(0.0, 1.0) }
            ?: 0.0

        ScoredPick(
            candidate = candidate,
            genres = genres,
            matchedGenre = overlap.firstOrNull(),
            score = tasteFit * 4.0 +
                (if (direct) 3.0 else 0.0) +
                quality * 0.25 +
                popularity * 0.15 +
                reactions.strength(key) * 0.75 +
                moodScore(candidate.item, genres, mood, nowYear) +
                rotationValue(key, rotationSeed) +
                reactions.dislikePenalty(genres, dislikedGenres),
        )
    }
    .sortedWith(compareByDescending<ScoredPick> { it.score }.thenBy { it.candidate.item.name.lowercase() })
    .toList()

/** Orders scored titles so the first [limit] are spread across genres. Repeats of a picked genre only fill gaps. */
private fun spreadAcrossGenres(scored: List<ScoredPick>, limit: Int): List<ScoredPick> {
    val picked = mutableListOf<ScoredPick>()
    val deferred = mutableListOf<ScoredPick>()
    for (entry in scored) {
        if (picked.size >= limit) break
        if (picked.any { sharedGenreShare(entry.genres, it.genres) >= CURIO_DIVERSITY_THRESHOLD }) deferred += entry
        else picked += entry
    }
    if (picked.size < limit) {
        for (entry in deferred) {
            if (picked.size >= limit) break
            picked += entry
        }
    }
    return picked
}

private fun toPick(entry: ScoredPick, taste: CurioTaste, mood: CurioMood): CurioPick =
    CurioPick(
        item = entry.candidate.item,
        reason = when {
            entry.candidate.relatedTo.isNotEmpty() -> CurioReason.Taste(taste.name)
            mood == CurioMood.HiddenGems && entry.candidate.item.isHiddenGem() -> CurioReason.HiddenGem
            entry.matchedGenre != null -> CurioReason.Genre(entry.matchedGenre)
            else -> CurioReason.Popular
        },
        taste = taste,
    )

/**
 * One shelf per mood, with no title on two of them. Every mood ranks its own pool; the shelves are filled in turns so
 * a title that suits two moods lands on whichever mood reaches it first.
 */
internal fun buildMoodDecks(
    candidates: List<CurioCandidate>,
    seeds: List<CurioSeed>,
    moods: List<CurioMood> = CurioMood.entries,
    reactions: CurioReactions = CurioReactions(),
    dismissed: Set<String> = emptySet(),
    rotationSeed: Int = 0,
    nowYear: Int? = null,
    shelfSize: Int = CURIO_SHELF_SIZE,
    dislikedGenres: Map<String, Int> = emptyMap(),
    moodPools: Map<CurioMood, List<CurioCandidate>> = emptyMap(),
): Map<CurioMood, CurioDeck> {
    val movies = shelvesForKind(CurioKind.Movie, candidates, seeds, moods, reactions, dismissed, rotationSeed, nowYear, shelfSize, dislikedGenres, moodPools)
    val series = shelvesForKind(CurioKind.Series, candidates, seeds, moods, reactions, dismissed, rotationSeed, nowYear, shelfSize, dislikedGenres, moodPools)
    return moods.associateWith { mood ->
        CurioDeck(
            movieRows = movies[mood]?.let { listOf(CurioRow(taste = null, kind = CurioKind.Movie, picks = it)) }.orEmpty(),
            seriesRows = series[mood]?.let { listOf(CurioRow(taste = null, kind = CurioKind.Series, picks = it)) }.orEmpty(),
        )
    }
}

internal fun rankedForKind(
    kind: CurioKind,
    candidates: List<CurioCandidate>,
    seeds: List<CurioSeed>,
    moods: List<CurioMood>,
    reactions: CurioReactions,
    dismissed: Set<String>,
    rotationSeed: Int,
    nowYear: Int?,
    shelfSize: Int,
    dislikedGenres: Map<String, Int>,
    moodPools: Map<CurioMood, List<CurioCandidate>>,
): Map<CurioMood, List<CurioPick>> {
    // A kind with no seeds of its own borrows the other's.
    val ownSeeds = seeds.filter { it.kind == kind }.ifEmpty { seeds }
    val ownCandidates = candidates.filter { it.kind == kind }
    if (ownCandidates.isEmpty() || ownSeeds.isEmpty()) return emptyMap()
    val tastes = buildCurioTastes(ownSeeds)

    val ranked = moods.associateWith { mood ->
        // Once the lists exist, a mood ranks only its own list, so an empty list gives an empty shelf rather than the
        // whole catalogue. ForYou, and any use before the first list is saved, rank the shared pool.
        val pool = if (moodPools.isEmpty() || mood == CurioMood.ForYou) {
            ownCandidates
        } else {
            moodPools[mood]?.filter { it.kind == kind }.orEmpty()
        }
        // Filled in tiers, strongest fit first; every tier skips titles an earlier tier already holds.
        val picks = mutableListOf<CurioPick>()
        val claimed = HashSet<String>()
        val needed = shelfSize * (moods.size + 1)
        for (tier in 0..CURIO_LAST_FILL_TIER) {
            val best = LinkedHashMap<String, Pair<ScoredPick, CurioTaste>>()
            for (taste in tastes) {
                for (entry in scoreForTaste(pool, taste, mood, reactions, dismissed, rotationSeed, nowYear, dislikedGenres, tier)) {
                    val key = curioKeyFor(entry.candidate.kind, entry.candidate.item.id)
                    if (key in claimed) continue
                    val current = best[key]
                    if (current == null || entry.score > current.first.score) best[key] = entry to taste
                }
            }
            val ordered = best.values
                .sortedWith(compareByDescending<Pair<ScoredPick, CurioTaste>> { it.first.score }
                    .thenBy { it.first.candidate.item.name.lowercase() })
                .take(needed)
            val byKey = ordered.associateBy { curioKeyFor(it.first.candidate.kind, it.first.candidate.item.id) }
            spreadAcrossGenres(ordered.map { it.first }, Int.MAX_VALUE).forEach { entry ->
                val key = curioKeyFor(entry.candidate.kind, entry.candidate.item.id)
                claimed += key
                picks += toPick(entry, byKey.getValue(key).second, mood)
            }
            if (picks.size >= needed) break
        }
        picks
    }
    return ranked
}

private fun shelvesForKind(
    kind: CurioKind,
    candidates: List<CurioCandidate>,
    seeds: List<CurioSeed>,
    moods: List<CurioMood>,
    reactions: CurioReactions,
    dismissed: Set<String>,
    rotationSeed: Int,
    nowYear: Int?,
    shelfSize: Int,
    dislikedGenres: Map<String, Int>,
    moodPools: Map<CurioMood, List<CurioCandidate>>,
): Map<CurioMood, List<CurioPick>> = allocateCurioShelves(
    rankedForKind(kind, candidates, seeds, moods, reactions, dismissed, rotationSeed, nowYear, shelfSize, dislikedGenres, moodPools),
    shelfSize,
)

/** Fills each mood's shelf in turns, so no title is taken by two moods. */
internal fun allocateCurioShelves(
    ranked: Map<CurioMood, List<CurioPick>>,
    shelfSize: Int,
): Map<CurioMood, List<CurioPick>> {
    val claimed = HashSet<String>()
    val shelves = LinkedHashMap<CurioMood, MutableList<CurioPick>>()
    val cursors = HashMap<CurioMood, Int>()
    ranked.keys.forEach { mood ->
        shelves[mood] = mutableListOf()
        cursors[mood] = 0
    }
    var progressed = true
    while (progressed) {
        progressed = false
        for ((mood, options) in ranked) {
            val shelf = shelves.getValue(mood)
            if (shelf.size >= shelfSize) continue
            var index = cursors.getValue(mood)
            while (index < options.size && pickKey(options[index]) in claimed) index++
            if (index < options.size) {
                val pick = options[index]
                shelf += pick
                claimed += pickKey(pick)
                progressed = true
                index++
            }
            cursors[mood] = index
        }
    }
    // A shelf the turns left short is topped up from its own ranking, so a mood still shows a full shelf.
    ranked.forEach { (mood, options) ->
        val shelf = shelves.getValue(mood)
        if (shelf.size >= shelfSize) return@forEach
        val own = shelf.mapTo(HashSet()) { pickKey(it) }
        for (pick in options) {
            if (shelf.size >= shelfSize) break
            if (own.add(pickKey(pick))) shelf += pick
        }
    }
    return shelves.filterValues { it.isNotEmpty() }
}

private fun pickKey(pick: CurioPick): String = curioKeyFor(curioKindOf(pick.item.type) ?: CurioKind.Movie, pick.item.id)

/** The genres a profile actually watches, most-watched first. */
internal fun curioGenreStrip(seeds: List<CurioSeed>, limit: Int = CURIO_GENRE_STRIP_SIZE): List<String> {
    if (seeds.isEmpty()) return emptyList()
    val counts = HashMap<String, Double>()
    val seen = HashMap<String, Int>()
    seeds.forEach { seed ->
        val share = seed.strength
        seed.genres.map(::normalize).distinct().forEach { genre ->
            counts[genre] = (counts[genre] ?: 0.0) + share
            seen[genre] = (seen[genre] ?: 0) + 1
        }
    }
    return counts.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, Double>> { it.value }
                .thenByDescending { seen[it.key] ?: 0 }
                .thenBy { it.key },
        )
        .take(limit)
        .map { it.key }
}

/** A shelf filtered to one genre. Unlike the mood strip, this restricts: a title without the genre is the wrong answer. */
internal fun filterByGenre(candidates: List<CurioCandidate>, genre: String?): List<CurioCandidate> {
    if (genre.isNullOrBlank()) return candidates
    val wanted = normalize(genre)
    return candidates.filter { candidate -> candidate.item.genres.any { normalize(it) == wanted } }
}

/** Keeps only the titles a filter picks. With no filter (All), anime is left out, because it has its own chip. */
internal fun filterByCurioFilter(candidates: List<CurioCandidate>, filter: CurioFilter?): List<CurioCandidate> = when (filter) {
    null -> candidates.filterNot(::isAnimeCandidate)
    CurioFilter.Documentary -> candidates.filter { candidate ->
        candidate.item.genres.any { normalize(it) == "documentary" }
    }
    CurioFilter.Anime -> candidates.filter(::isAnimeCandidate)
}

/**
 * Anime has no genre of its own in the catalog: it is animation in Japanese, or any title tagged anime. Mobile
 * metadata has no country field, so an animated series with no language is treated as anime, as on TV.
 */
private fun isAnimeCandidate(candidate: CurioCandidate): Boolean {
    val genres = candidate.item.genres.map(::normalize)
    val language = normalize(candidate.item.language.orEmpty())
    val japanese = language in CurioJapaneseLanguages
    val originUnknown = language.isEmpty()
    val unknownAnimatedSeries = originUnknown && candidate.kind == CurioKind.Series
    return genres.any { it.contains("anime") } || ("animation" in genres && (japanese || unknownAnimatedSeries))
}

private val CurioJapaneseLanguages = setOf("ja", "jpn", "japanese")

/** Caps a mood's shelf at [total] titles across films and series, taken in turn so both kinds stay in the mix. */
internal fun CurioDeck.capTotal(total: Int = CURIO_MOOD_SHELF_TOTAL): CurioDeck {
    val films = movieRows.flatMap { it.picks }
    val series = seriesRows.flatMap { it.picks }
    var filmCount = 0
    var seriesCount = 0
    while (filmCount + seriesCount < total) {
        val canFilm = filmCount < films.size
        val canSeries = seriesCount < series.size
        if (!canFilm && !canSeries) break
        if (canFilm && (filmCount <= seriesCount || !canSeries)) filmCount++ else seriesCount++
    }
    return CurioDeck(
        movieRows = if (filmCount > 0) {
            listOf(CurioRow(taste = null, kind = CurioKind.Movie, picks = films.take(filmCount)))
        } else {
            emptyList()
        },
        seriesRows = if (seriesCount > 0) {
            listOf(CurioRow(taste = null, kind = CurioKind.Series, picks = series.take(seriesCount)))
        } else {
            emptyList()
        },
    )
}

/** The anime shelf: one flat list of suggestions with no moods, films and series taken in turn. */
internal fun CurioDeck.flatAnimeShelf(size: Int = CURIO_ANIME_SHELF_SIZE): CurioDeck {
    val films = movieRows.flatMap { it.picks }
    val series = seriesRows.flatMap { it.picks }
    val picks = mutableListOf<CurioPick>()
    var index = 0
    while (picks.size < size && (index < films.size || index < series.size)) {
        films.getOrNull(index)?.let { picks += it }
        if (picks.size < size) series.getOrNull(index)?.let { picks += it }
        index++
    }
    if (picks.isEmpty()) return CurioDeck()
    return CurioDeck(movieRows = listOf(CurioRow(taste = null, kind = null, picks = picks)))
}

// ------------------------------------------------------------------------------ helpers

private data class ScoredPick(
    val candidate: CurioCandidate,
    val genres: Set<String>,
    val matchedGenre: String?,
    val score: Double,
)

/** Jaccard overlap of two normalised sets, cheap in a loop. */
private fun sharedGenreShare(left: Set<String>, right: Set<String>): Double {
    if (left.isEmpty() || right.isEmpty()) return 0.0
    val shared = left.count { it in right }
    return shared.toDouble() / (left.size + right.size - shared)
}

/** A title is a hidden gem when it is well rated but nobody has heard of it. */
internal fun MetaPreview.isHiddenGem(): Boolean {
    val rating = curioRatingOf(this) ?: return false
    if (rating < CURIO_HIDDEN_GEM_MIN_RATING) return false
    val votes = voteCount
    if (votes != null) return votes in 1..CURIO_HIDDEN_GEM_MAX_VOTES
    val pop = popularity
    return pop == null || pop < CURIO_HIDDEN_GEM_MAX_POPULARITY
}

/** A small, stable daily nudge so the shelf is not identical every day. Deterministic on purpose. */
internal fun rotationValue(key: String, rotationSeed: Int): Double {
    if (rotationSeed == 0) return 0.0
    var hash = 2166136261L
    for (character in key) {
        hash = hash xor character.code.toLong()
        hash = (hash * 16777619L) and 0xFFFFFFFFL
    }
    val mixed = (hash xor rotationSeed.toLong()) and 0xFFFFFFFFL
    return (mixed % 1000L) / 1000.0 * CURIO_ROTATION_WEIGHT
}

private fun moodAllows(item: MetaPreview, mood: CurioMood): Boolean {
    if (mood == CurioMood.Family) {
        val rating = item.ageRating?.trim()?.lowercase()
        if (rating != null && rating in CurioAdultRatings) return false
        if (item.genres.any { normalize(it) == "horror" }) return false
    }
    if (mood == CurioMood.Quick) {
        val minutes = runtimeMinutes(item.runtime)
        if (minutes != null && minutes > CURIO_QUICK_MAX_MINUTES && item.isMovie()) return false
    }
    // The calm moods also turn away badly rated films.
    if (mood == CurioMood.FeelGood || mood == CurioMood.Cozy) {
        val rating = curioRatingOf(item)
        if (rating != null && rating < CURIO_CALM_MIN_RATING) return false
    }
    return true
}

/**
 * A mood is a hard filter: a title must carry at least one genre that belongs to the mood, and must not carry a
 * genre that vetoes it.
 */
private fun moodFits(genres: Set<String>, mood: CurioMood, ageRating: String?): Boolean {
    val wanted: Set<String> = when (mood) {
        CurioMood.FeelGood -> CurioFeelGoodGenres
        CurioMood.Cozy -> CurioCozyGenres
        CurioMood.Funny -> setOf("comedy")
        CurioMood.Romantic -> setOf("romance")
        CurioMood.Moving -> CurioMovingGenres
        CurioMood.Scary -> setOf("horror")
        CurioMood.Thriller -> CurioThrillerGenres
        CurioMood.Gritty -> CurioGrittyGenres
        CurioMood.MindBending -> CurioMindGenres
        CurioMood.Strange -> CurioStrangeGenres
        CurioMood.Family -> setOf("family", "kids")
        else -> return true
    }
    if (genres.none { it in wanted }) return false
    val vetoes: Set<String> = when (mood) {
        CurioMood.FeelGood, CurioMood.Cozy -> CurioDarkGenres + CurioActionGenres + CurioSciFiGenres
        CurioMood.Family -> CurioDarkGenres + CurioFamilySciFiGenres
        CurioMood.Strange -> CurioActionGenres + setOf("crime", "horror", "war")
        CurioMood.Thriller, CurioMood.Gritty -> CurioKidsGenres
        else -> emptySet()
    }
    return genres.none { it in vetoes }
}

private fun moodScore(item: MetaPreview, genres: Set<String>, mood: CurioMood, nowYear: Int?): Double {
    val rating = curioRatingOf(item) ?: 0.0
    return when (mood) {
        CurioMood.ForYou -> 0.0
        CurioMood.FeelGood ->
            genres.count { it in CurioFeelGoodGenres } * 0.9 - genres.count { it in CurioDarkGenres } * 0.5 +
                (if (rating >= 7.0) 0.5 else 0.0)
        CurioMood.Cozy ->
            genres.count { it in CurioCozyGenres } * 0.9 - genres.count { it in CurioDarkGenres } * 0.6 +
                (runtimeMinutes(item.runtime)?.let { if (it <= 110) 0.4 else 0.0 } ?: 0.0)
        CurioMood.Funny ->
            genres.count { it == "comedy" } * 1.0 - genres.count { it in CurioGrimGenres } * 0.4
        CurioMood.Romantic ->
            genres.count { it == "romance" } * 1.0 + genres.count { it == "comedy" } * 0.3
        CurioMood.Moving ->
            genres.count { it in CurioMovingGenres } * 0.9 - genres.count { it == "comedy" } * 0.3 +
                (if (rating >= 7.0) 0.3 else 0.0)
        CurioMood.Scary ->
            genres.count { it == "horror" } * 1.2 + genres.count { it == "thriller" } * 0.3 -
                genres.count { it == "comedy" } * 0.4
        CurioMood.Thriller ->
            genres.count { it in CurioThrillerGenres } * 0.9 - genres.count { it == "comedy" } * 0.4
        CurioMood.Gritty ->
            genres.count { it in CurioGrittyGenres } * 0.8 - genres.count { it == "family" || it == "animation" } * 0.5
        CurioMood.MindBending ->
            genres.count { it in CurioMindGenres } * 0.8 - genres.count { it == "comedy" } * 0.3
        CurioMood.Strange ->
            genres.count { it in CurioStrangeGenres } * 0.8 - genres.count { it == "drama" } * 0.2
        CurioMood.HiddenGems -> if (item.isHiddenGem()) 1.5 else -0.4
        CurioMood.Family ->
            (if (item.ageRating?.trim()?.lowercase() in CurioFamilyRatings) 0.9 else 0.0) +
                (if ("family" in genres || "animation" in genres) 0.7 else 0.0)
        CurioMood.International -> when {
            item.language.isNullOrBlank() -> -0.1
            normalize(item.language) in CurioEnglishLanguages -> -0.5
            else -> 1.2
        }
        CurioMood.Quick -> {
            val minutes = runtimeMinutes(item.runtime)
            when {
                minutes == null -> 0.0
                minutes <= CURIO_QUICK_MAX_MINUTES -> 0.6
                minutes <= CURIO_QUICK_MAX_MINUTES + 20 -> -0.6
                else -> -1.6
            }
        }
    }
}

/** Minutes from a runtime label such as "1h 42m", "102 min" or "102". */
internal fun runtimeMinutes(runtime: String?): Int? {
    val text = runtime?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val hours = Regex("(\\d+)\\s*h").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    val fromUnit = Regex("(\\d+)\\s*m").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val minutes = when {
        fromUnit != null -> fromUnit
        hours > 0 -> 0
        else -> Regex("(\\d+)").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
    return (hours * 60 + minutes).takeIf { it > 0 }
}

private fun MetaPreview.isMovie(): Boolean = type.trim().lowercase() in setOf("movie", "film")

internal const val CURIO_SEED_LIMIT = 8
internal const val CURIO_MAX_TASTES = 3
internal const val CURIO_GENRE_STRIP_SIZE = 10
internal const val CURIO_ROW_SIZE = 12
internal const val CURIO_MIN_ROW_SIZE = 3
internal const val CURIO_CLUSTER_THRESHOLD = 0.5
internal const val CURIO_DIVERSITY_THRESHOLD = 0.6
internal const val CURIO_ROTATION_WEIGHT = 2.0
internal const val CURIO_LAST_FILL_TIER = 2
internal const val CURIO_HIDDEN_GEM_MIN_RATING = 7.5
internal const val CURIO_HIDDEN_GEM_MAX_VOTES = 20_000
internal const val CURIO_HIDDEN_GEM_MAX_POPULARITY = 30.0
internal const val CURIO_QUICK_MAX_MINUTES = 100
/** Titles on each mood's shelf, per kind: fifteen films, fifteen series. */
internal const val CURIO_SHELF_SIZE = 15
internal const val CURIO_ANIME_SHELF_SIZE = 20
/** How deep each mood is ranked for the dice, per kind. A shelf shows 15; the dice rolls from far more. */
internal const val CURIO_DICE_DEPTH = 40
/** How many suggestions a mood shows in total, films and series together. */
internal const val CURIO_MOOD_SHELF_TOTAL = 12
/** Feel-good and cozy turn away anything rated below this, when it has a rating at all. */
internal const val CURIO_CALM_MIN_RATING = 6.0

private const val MOVIE_FINISHED = 1.3
private const val SERIES_FINISHED = 1.25
private const val SERIES_WELL_WATCHED = 1.1
private const val SERIES_STARTED = 0.9
private const val SERIES_FINISHED_EPISODES = 3
internal const val CURIO_EPISODE_SATURATION = 12
private const val EPISODE_DEPTH_FLOOR = 0.85
private const val EPISODE_DEPTH_CEILING = 1.25
private const val LOVE_WEIGHT = 3.0
private const val LIKE_WEIGHT = 2.0
private const val CURIO_FINISHED_FRACTION = 0.88f

private val CurioFeelGoodGenres = setOf("comedy", "romance", "family")
private val CurioCozyGenres = setOf("comedy", "family")
private val CurioActionGenres = setOf("action", "action & adventure", "war & politics")
private val CurioGrimGenres = setOf("thriller", "horror", "war")
private val CurioMovingGenres = setOf("drama", "romance")
private val CurioThrillerGenres = setOf("thriller", "crime", "mystery")
private val CurioGrittyGenres = setOf("crime", "drama", "war")
private val CurioMindGenres = setOf("science fiction", "sci-fi", "sci-fi & fantasy", "mystery", "thriller")
private val CurioStrangeGenres = setOf("fantasy", "science fiction", "sci-fi", "sci-fi & fantasy")
private val CurioDarkGenres = setOf("horror", "thriller", "crime", "mystery", "drama", "war")
private val CurioSciFiGenres = setOf("sci-fi & fantasy", "fantasy", "science fiction", "sci-fi")
private val CurioFamilySciFiGenres = setOf("sci-fi & fantasy", "science fiction", "sci-fi")
private val CurioKidsGenres = setOf("animation", "family")
private val CurioEnglishLanguages = setOf("en", "eng", "english")
private val CurioAdultRatings = setOf("r", "tv-ma", "nc-17", "18", "18+", "mature")
private val CurioFamilyRatings = setOf("g", "pg", "tv-g", "tv-y", "tv-y7", "tv-pg", "u", "all", "0+", "6+", "7+")
