package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicks
import com.nuvio.tv.core.curio.contract.CurioShelf
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.curio.contract.CurioView
import kotlin.math.ceil

/** TMDB artwork addresses. Stored as paths and turned into addresses only when a pick is made. */
object Art {
    private const val BASE = "https://image.tmdb.org/t/p/"
    fun poster(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { BASE + "w500" + it }
    fun backdrop(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { BASE + "w1280" + it }
    fun logo(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { BASE + "w500" + it }
    fun person(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { BASE + "w185" + it }
}

/**
 * Builds the shelves from scored candidates.
 *
 * - For you takes its best titles first, then the moods take turns, each choosing its best unclaimed
 *   title it is eligible for, so no title is on two shelves. A mood that runs short stays short; it never
 *   borrows another mood's title.
 * - Within a shelf: at most three titles with the same top two genres in any run of eight, at most two
 *   from one collection and two from one director, at least six films and six series where they exist,
 *   and 15 % from outside the profile's top three genres.
 * - Documentary and Anime are views with their own shelf, built the same way, and are kept out of the
 *   general view.
 */
class ShelfAssembler(
    private val profile: TasteProfile,
    /** Keys never to show: hidden or rated since the last build. */
    private val dropKeys: Set<String> = emptySet(),
) {
    fun assemble(pool: List<ScoredCandidate>, profileId: Int, nowMs: Long): CurioPicks {
        val live = pool.filter { sc -> sc.key !in dropKeys && sc.facts.ref.aliases.none { it in dropKeys } }
        val anime = live.filter { it.facts.isAnime }
        val documentary = live.filter { it.facts.isDocumentary && !it.facts.isAnime }
        val general = live.filter { !it.facts.isAnime && !it.facts.isDocumentary }

        val subtitle = if (profile.coldStart) COLD_START_SUBTITLE else null
        val shelves = ArrayList<CurioShelf>()
        shelves += generalShelves(general, subtitle)
        shelves += viewShelf(CurioView.Documentary, documentary, subtitle)
        shelves += viewShelf(CurioView.Anime, anime, subtitle)
        return CurioPicks(profileId = profileId, builtAtMs = nowMs, coldStart = profile.coldStart, shelves = shelves)
    }

    private fun generalShelves(general: List<ScoredCandidate>, subtitle: String?): List<CurioShelf> {
        val claimed = HashSet<String>()
        val byScore = general.sortedByDescending { it.score }
        val forYou = Builder(CurioWeights.FOR_YOU_SIZE, byScore, claimed)
        while (forYou.pickNext()) { /* fill */ }

        val moods = CurioMoodId.entries.filter { it != CurioMoodId.ForYou }
        val builders = moods.associateWith { mood ->
            val ranked = general.mapNotNull { sc ->
                val m = sc.moods.firstOrNull { it.first == mood } ?: return@mapNotNull null
                sc to (sc.score + CurioWeights.MOOD_RANK_MIX * m.second)
            }.sortedByDescending { it.second }.map { it.first }
            Builder(CurioWeights.MOOD_SHELF_SIZE, ranked, claimed)
        }
        do {
            var picked = false
            for (mood in moods) if (builders.getValue(mood).pickNext()) picked = true
        } while (picked)

        return CurioMoodId.entries.map { mood ->
            val picks = if (mood == CurioMoodId.ForYou) forYou.picks else builders.getValue(mood).picks
            CurioShelf(CurioView.General, mood, picks.map(::toPick), subtitle)
        }
    }

    private fun viewShelf(view: CurioView, pool: List<ScoredCandidate>, subtitle: String?): CurioShelf {
        val b = Builder(CurioWeights.VIEW_SHELF_SIZE, pool.sortedByDescending { it.score }, HashSet())
        while (b.pickNext()) { /* fill */ }
        return CurioShelf(view, null, b.picks.map(::toPick), subtitle)
    }

    /** One shelf under construction. [claimed] is shared by every shelf of a view, so a title is placed once. */
    private inner class Builder(
        private val size: Int,
        private val ranked: List<ScoredCandidate>,
        private val claimed: MutableSet<String>,
    ) {
        val picks = ArrayList<ScoredCandidate>()
        private val collections = HashMap<Int, Int>()
        private val directors = HashMap<Int, Int>()

        fun pickNext(): Boolean {
            if (picks.size >= size) return false
            val open = ranked.filter { it.key !in claimed }
            if (open.isEmpty()) return false
            val slotsLeft = size - picks.size

            val havePickedMovies = picks.count { it.facts.kind == TitleKind.Movie }
            val havePickedSeries = picks.size - havePickedMovies
            val havePickedDisc = picks.count { isDiscovery(it) }
            val needMovies = (minOf(CurioWeights.MIN_PER_KIND, havePickedMovies + open.count { it.facts.kind == TitleKind.Movie }) - havePickedMovies).coerceAtLeast(0)
            val needSeries = (minOf(CurioWeights.MIN_PER_KIND, havePickedSeries + open.count { it.facts.kind == TitleKind.Series }) - havePickedSeries).coerceAtLeast(0)
            val discTarget = ceil(CurioWeights.DISCOVERY_SHARE * size).toInt()
            val needDisc = if (profile.coldStart) 0 else (minOf(discTarget, havePickedDisc + open.count { isDiscovery(it) }) - havePickedDisc).coerceAtLeast(0)

            // When the slots left are only enough for what is still owed, only a title that pays it down fits.
            val onlyKind: TitleKind? = when {
                needMovies >= slotsLeft -> TitleKind.Movie
                needSeries >= slotsLeft -> TitleKind.Series
                else -> null
            }
            val onlyDiscovery = onlyKind == null && needDisc >= slotsLeft
            val choice = open.firstOrNull { c ->
                fits(c) && (onlyKind == null || c.facts.kind == onlyKind) && (!onlyDiscovery || isDiscovery(c))
            }
                ?: open.firstOrNull { fits(it) }
                ?: return false
            take(choice)
            return true
        }

        private fun fits(c: ScoredCandidate): Boolean {
            c.facts.collectionId?.let { if ((collections[it] ?: 0) >= CurioWeights.MAX_SAME_COLLECTION) return false }
            c.facts.directors.forEach { if ((directors[it.id] ?: 0) >= CurioWeights.MAX_SAME_DIRECTOR) return false }
            val sig = signature(c)
            if (sig.isNotEmpty()) {
                val run = picks.takeLast(CurioWeights.DIVERSITY_RUN - 1).count { signature(it) == sig }
                if (run + 1 > CurioWeights.MAX_SAME_GENRES_IN_RUN) return false
            }
            return true
        }

        private fun take(c: ScoredCandidate) {
            picks += c
            claimed += c.key
            c.facts.collectionId?.let { collections[it] = (collections[it] ?: 0) + 1 }
            c.facts.directors.forEach { directors[it.id] = (directors[it.id] ?: 0) + 1 }
        }
    }

    private fun signature(c: ScoredCandidate): String =
        Genres.normalize(c.facts.genres).take(2).sorted().joinToString("+")

    private fun isDiscovery(c: ScoredCandidate): Boolean = !profile.coldStart && !profile.isInTopGenres(c.facts)

    private fun toPick(sc: ScoredCandidate): CurioPick {
        val f = sc.facts
        val discovery = isDiscovery(sc)
        val reason = Reasons.of(sc, profile, discovery)
        return CurioPick(
            key = sc.key,
            metaId = f.ref.metaId,
            metaType = f.kind.key,
            kind = if (f.kind == TitleKind.Series) CurioTitleKind.Series else CurioTitleKind.Movie,
            title = f.name,
            year = f.year,
            poster = Art.poster(f.poster),
            backdrop = Art.backdrop(f.backdrop),
            logo = Art.logo(f.logo),
            overview = f.overview,
            runtimeMinutes = f.runtimeMinutes,
            genres = Genres.normalize(f.genres).mapNotNull { Genres.name(it) }.take(3),
            rating = f.voteAverage.takeIf { it > 0f },
            certification = f.certification,
            reason = reason.text,
            reasonTitleKey = reason.titleKey,
            isDiscovery = discovery,
            scoreParts = ScoreLabels.bars(sc),
            trailerHint = null,
            reasonPoster = reason.poster,
        )
    }

    companion object {
        const val COLD_START_SUBTITLE = "Popular picks while Curio learns your taste"

        /** A pick for one title, outside a shelf: the dice reveal uses the same shape. */
        fun pickOf(sc: ScoredCandidate, profile: TasteProfile): CurioPick = ShelfAssembler(profile).toPick(sc)
    }
}
