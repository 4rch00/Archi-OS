package com.nuvio.tv.core.curio

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.WatchProgress

/**
 * Builds a Curio deck from the state Home has already loaded.
 *
 * Nothing is fetched here. The catalogs are the ones already on screen, so suggesting from them
 * costs no extra request, and anything the profile has already seen is left out rather than
 * recommended again.
 */
internal object CurioDeckBuilder {

    /**
     * @param catalogRows the Home catalogs, already loaded
     * @param history this profile's watch progress
     * @param watchedKeys titles already watched, keyed `type:id`
     * @param inProgressKeys titles part way through, which are not suggestions either
     */
    fun buildShelves(
        catalogRows: List<CatalogRow>,
        history: List<WatchProgress>,
        watchedKeys: Set<String> = emptySet(),
        inProgressKeys: Set<String> = emptySet(),
        reactions: CurioReactions = CurioReactions(),
        dismissed: Set<String> = emptySet(),
        rotationSeed: Int = 0,
        nowYear: Int? = null,
        /** Restricts the shelf to one genre; null means every taste. */
        genre: String? = null,
        /** Restricts the shelf to a documentary or anime filter; null means no filter. */
        filter: CurioFilter? = null,
        /** Episodes watched per show (lowercased content id), so a show weighs by how much was watched. */
        episodesWatched: Map<String, Int> = emptyMap(),
        /** TMDB's recommendations keyed by the watched title they came from; each keeps that title as its reason. */
        recommendations: Map<String, List<MetaPreview>> = emptyMap(),
        /** Each mood's own list of titles (see CurioMoodLists). A mood without one ranks the shared pool. */
        moodPools: Map<CurioMood, List<MetaPreview>> = emptyMap(),
        /** Caps each shelf the way the Curio page does; Home's rows pass false to show every title they have. */
        capped: Boolean = true,
    ): Map<CurioMood, CurioDeck> {
        if (catalogRows.isEmpty() || history.isEmpty()) return emptyMap()

        val seeds = CurioSeeds.build(history, reactions, dismissed, episodesWatched = episodesWatched)
        if (seeds.isEmpty()) return emptyMap()

        // Genres live in the catalog, not the history, so a seed learns them from the same
        // candidates it will be ranked against. Only the keys a seed or a rejection needs are
        // collected, rather than a map of every title in the catalog.
        val neededKeys = HashSet<String>()
        seeds.forEach { seed -> neededKeys += keyFor(seed.kind, seed.id) }
        dismissed.forEach { key -> neededKeys += key }
        val byKey = HashMap<String, MetaPreview>()
        catalogRows.forEach { row ->
            row.items.forEach { item ->
                val kind = curioKindOf(item.type) ?: return@forEach
                val key = keyFor(kind, item.id)
                if (key in neededKeys) byKey.putIfAbsent(key, item)
            }
        }
        val seedsWithGenres = seeds.map { seed ->
            val match = byKey[keyFor(seed.kind, seed.id)]
            if (match == null) seed
            else seed.copy(genres = match.genres.mapTo(linkedSetOf(), ::normalize))
        }.filter { it.genres.isNotEmpty() }
        if (seedsWithGenres.isEmpty()) return emptyMap()

        // Recommendations come first, so a title both recommended and in a catalogue keeps the watched title as its reason.
        val candidates = ArrayList<CurioCandidate>()
        val seenKeys = HashSet<String>()
        fun addCandidate(item: MetaPreview, relatedTo: Set<String>) {
            val kind = curioKindOf(item.type) ?: return
            val key = keyFor(kind, item.id)
            if (key in watchedKeys || key in inProgressKeys) return
            if (!seenKeys.add(key)) return
            candidates += CurioCandidate(item = item, kind = kind, relatedTo = relatedTo)
        }
        recommendations.forEach { (seedName, items) ->
            val related = setOf(seedName)
            items.forEach { item -> addCandidate(item, related) }
        }
        catalogRows.forEach { row -> row.items.forEach { item -> addCandidate(item, emptySet()) } }
        if (candidates.isEmpty()) return emptyMap()

        // Each mood's own titles, minus what the viewer has already watched, filtered the same way as the pool.
        val pools = moodPools.mapValues { (mood, items) ->
            val asCandidates = items.mapNotNull { item ->
                val kind = curioKindOf(item.type) ?: return@mapNotNull null
                val key = keyFor(kind, item.id)
                if (key in watchedKeys || key in inProgressKeys) return@mapNotNull null
                CurioCandidate(item = item, kind = kind)
            }
            val filtered = filterByCurioFilter(filterByGenre(asCandidates, genre), filter)
            // Kids titles only reach the Family mood; the other moods are for adults.
            if (mood == CurioMood.Family) filtered else filtered.filterNot { it.isKidsTitle() }
        }

        // Every mood's shelf is worked out together, so the shelf shown for this mood never repeats a
        // title that another mood holds.
        val shelves = buildCurioMoodDecks(
            candidates = filterByCurioFilter(filterByGenre(candidates, genre), filter).filterNot { it.isKidsTitle() },
            moodPools = pools,
            seeds = seedsWithGenres,
            reactions = reactions,
            dismissed = dismissed,
            rotationSeed = rotationSeed,
            nowYear = nowYear,
            dislikedGenres = reactions.dislikedGenres(
                dismissed.mapNotNull { key ->
                    // The genres behind a rejected title, looked up in the same catalog the
                    // candidates came from, so a rejection can lean against its kind.
                    byKey[key]?.genres
                }
            ),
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

    /** A kids title: one the catalogue tags as kids. Adult profiles don't see these outside the Family mood. */
    private fun CurioCandidate.isKidsTitle(): Boolean = item.genres.any { normalize(it) == "kids" }

    /** One mood's deck, as the Curio page asks for it. */
    fun build(
        catalogRows: List<CatalogRow>,
        history: List<WatchProgress>,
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
        catalogRows = catalogRows,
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

    /** The key a title is remembered under, matching [CurioSeeds] and the reaction store. */
    fun keyOf(item: MetaPreview): String? =
        curioKindOf(item.type)?.let { keyFor(it, item.id) }

    /** One shape for every key: lowercased kind, then the lowercased id. */
    fun keyFor(kind: CurioKind, id: String): String = "${kind.key}:${id.trim().lowercase()}"

    /**
     * The day number the shelf rotates on.
     *
     * Deliberately derived from the date rather than a clock reading, so the shelf is identical
     * all day and only changes once, rather than drifting while someone is looking at it.
     */
    fun rotationSeed(nowMs: Long = System.currentTimeMillis()): Int = (nowMs / 86_400_000L).toInt()
}
