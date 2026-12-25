package com.nuvio.tv.franchise

import androidx.compose.runtime.Immutable

enum class StopStatus { WATCHED, IN_PROGRESS, NOT_STARTED }

/** What the current profile has watched, whichever tracker it came from. Ids are lower case. */
@Immutable
data class WatchedSnapshot(
    val movies: Set<String> = emptySet(),
    /** Movies started and not finished: how far through, 0..1. */
    val startedMovies: Map<String, Float> = emptyMap(),
    val episodes: Map<String, Set<Pair<Int, Int>>> = emptyMap(),
    val startedEpisodes: Map<String, Set<Pair<Int, Int>>> = emptyMap(),
    /** The same show's other ids, when the tracker knows them. */
    val siblings: Map<String, Set<String>> = emptyMap()
) {
    fun idsOf(node: FranchiseNode): Set<String> {
        val own = node.ids.map { it.lowercase() }
        return own.toHashSet().apply { own.forEach { id -> siblings[id]?.let(::addAll) } }
    }
}

/** One title on a road with where this profile is with it. */
@Immutable
data class FranchiseStop(
    val node: FranchiseNode,
    val status: StopStatus,
    val watchedEpisodes: Int = 0,
    /** Null when it isn't known how many episodes the stop has. */
    val totalEpisodes: Int? = null,
    /** How far through, 0..1, while in progress. */
    val fraction: Float = 0f,
    /** The episode this stop opens on: the first unfinished one in its range. Null for movies. */
    val season: Int? = null,
    val episode: Int? = null
) {
    val isWatched: Boolean get() = status == StopStatus.WATCHED
    val videoId: String get() = if (season != null && episode != null) "${node.contentId}:$season:$episode" else node.contentId
    val episodeLabel: String? get() = if (season != null && episode != null) "S$season E$episode" else null
}

object FranchiseProgress {
    /** True when only the show's episode counts can tell whether this stop is finished. */
    fun needsEpisodeCounts(node: FranchiseNode, watched: WatchedSnapshot): Boolean =
        node.tv && node.tmdb != null && node.episodeTo == null &&
            watched.idsOf(node).any { id -> watched.episodes[id].orEmpty().any { covers(node, it) } }

    /** @param counts episodes per season, when known */
    fun resolve(
        node: FranchiseNode,
        watched: WatchedSnapshot,
        counts: Map<Int, Int>? = null
    ): FranchiseStop {
        val ids = watched.idsOf(node)
        if (!node.tv) {
            if (ids.any { it in watched.movies }) return FranchiseStop(node, StopStatus.WATCHED)
            ids.firstNotNullOfOrNull { watched.startedMovies[it] }
                ?.let { return FranchiseStop(node, StopStatus.IN_PROGRESS, fraction = it) }
            return FranchiseStop(node, StopStatus.NOT_STARTED)
        }
        val seen = ids.flatMapTo(HashSet()) { id -> watched.episodes[id].orEmpty().filter { covers(node, it) } }
        val started = ids.any { id -> watched.startedEpisodes[id].orEmpty().any { covers(node, it) } }
        val from = node.episodeFrom ?: 1
        val seasons = node.seasons.ifEmpty { counts?.keys?.filter { it > 0 }?.sorted().orEmpty() }
        val total = when {
            node.episodeTo != null -> node.episodeTo - from + 1
            seasons.isNotEmpty() && counts != null && seasons.all { (counts[it] ?: 0) > 0 } ->
                (seasons.sumOf { counts.getValue(it) } - (from - 1)).coerceAtLeast(1)
            else -> null
        }
        val done = total != null && seen.size >= total
        val (season, episode) = if (done) (seasons.firstOrNull() ?: 1) to from else firstUnseen(node, seasons, counts, seen)
        val status = when {
            done -> StopStatus.WATCHED
            seen.isNotEmpty() || started -> StopStatus.IN_PROGRESS
            else -> StopStatus.NOT_STARTED
        }
        return FranchiseStop(
            node, status,
            watchedEpisodes = if (total != null) seen.size.coerceAtMost(total) else seen.size,
            totalEpisodes = total,
            fraction = if (total != null) seen.size.toFloat() / total else if (seen.isEmpty()) 0.05f else 0.4f,
            season = season,
            episode = episode
        )
    }

    /** The stop to watch next: one already started, else the first one not watched. */
    fun nextUp(stops: List<FranchiseStop>): FranchiseStop? =
        stops.firstOrNull { it.status == StopStatus.IN_PROGRESS }
            ?: stops.firstOrNull { it.status != StopStatus.WATCHED }

    private fun covers(node: FranchiseNode, at: Pair<Int, Int>): Boolean {
        val (season, episode) = at
        if (if (node.seasons.isEmpty()) season < 1 else season !in node.seasons) return false
        // A starting episode belongs to the first season; an ending one only exists for a single season.
        if (node.episodeFrom != null && season == (node.seasons.firstOrNull() ?: 1) && episode < node.episodeFrom) return false
        return node.episodeTo == null || episode <= node.episodeTo
    }

    private fun firstUnseen(
        node: FranchiseNode, seasons: List<Int>, counts: Map<Int, Int>?, seen: Set<Pair<Int, Int>>
    ): Pair<Int, Int> {
        val from = node.episodeFrom ?: 1
        // Without counts a season's end isn't known: once it has been started, stay in the last one started.
        val list = seasons.ifEmpty { seen.map { it.first }.distinct().sorted().ifEmpty { listOf(1) } }
        list.forEachIndexed { i, s ->
            val first = if (i == 0) from else 1
            val last = node.episodeTo ?: counts?.get(s)
                ?: if (list.drop(i + 1).any { later -> seen.any { it.first == later } }) seen.filter { it.first == s }.maxOfOrNull { it.second } ?: first else Int.MAX_VALUE
            var e = first
            while (e <= last) {
                if ((s to e) !in seen) return s to e
                e++
            }
        }
        return list.first() to from
    }
}
