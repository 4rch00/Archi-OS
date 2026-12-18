package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioDiceEra
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceLength
import com.nuvio.tv.core.curio.contract.CurioDiceLoosen
import com.nuvio.tv.core.curio.contract.CurioDiceResult
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

/**
 * Roll the dice: one random pick that still fits the profile's taste, for when nobody can decide.
 *
 * The pool is the scored candidates saved with the last build, so a roll makes no network calls and takes
 * a few milliseconds. The pick is drawn from the 60 best matches, weighted by score: a surprise, but never
 * from the bottom of the list. Each roll also returns four backups so rerolling is instant.
 *
 * "Never a bad roll": nothing watched, rated or hidden, a Bayesian rating of at least 6.5, a poster, and
 * documentaries only when chosen as the genre, and anime only when chosen as the type (or the genre).
 */
class CurioDice(
    private val profile: TasteProfile,
    private val pool: List<ScoredCandidate>,
    private val dropKeys: Set<String> = emptySet(),
    private val nowMs: Long,
    private val random: Random = Random.Default,
) {
    private val year = TasteProfile.yearOf(nowMs)

    private val safe: List<ScoredCandidate> = pool.filter { sc ->
        val f = sc.facts
        sc.key !in dropKeys && f.ref.aliases.none { it in dropKeys || it in profile.hidden } &&
            !f.poster.isNullOrBlank() && bayes(f) >= CurioWeights.MIN_QUALITY_ROLL
    }

    /** Genre choices, the profile's favourites first. Documentary and Anime come last, since they are opt-in. */
    fun genres(): List<String> {
        val present = safe.flatMap { Genres.normalize(it.facts.genres) }.toSet()
        val favourite = profile.topGenres.filter { it in present && it != Genres.DOCUMENTARY }.mapNotNull { Genres.name(it) }
        val rest = present.filter { it != Genres.DOCUMENTARY }.mapNotNull { Genres.name(it) }.sorted()
        val extra = buildList {
            if (safe.any { it.facts.isDocumentary && !it.facts.isAnime }) add(DOCUMENTARY)
            if (safe.any { it.facts.isAnime }) add(ANIME)
        }
        return (favourite + rest).distinct() + extra
    }

    fun matches(filter: CurioDiceFilter): List<ScoredCandidate> = safe.filter { fits(it, filter) }

    fun count(filter: CurioDiceFilter): Int = matches(filter).size

    fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val all = matches(filter)
        val open = all.filter { it.key !in exclude }
        val count = all.size
        val loosen = if (count < CurioWeights.DICE_FEW_MATCHES) loosenSuggestion(filter, count) else null
        if (open.isEmpty()) return CurioDiceResult(pick = null, backups = emptyList(), matchCount = count, loosen = loosen)

        val top = open.sortedByDescending { it.score }.take(CurioWeights.DICE_TOP).toMutableList()
        val chosen = ArrayList<ScoredCandidate>()
        repeat(1 + CurioWeights.DICE_BACKUPS) {
            if (top.isEmpty()) return@repeat
            val next = draw(top)
            top.remove(next)
            chosen += next
        }
        return CurioDiceResult(
            pick = chosen.first().let { ShelfAssembler.pickOf(it, profile) },
            backups = chosen.drop(1).map { ShelfAssembler.pickOf(it, profile) },
            matchCount = count,
            loosen = loosen,
        )
    }

    /** A weighted draw: a better score is likelier, nothing is certain. */
    private fun draw(from: List<ScoredCandidate>): ScoredCandidate {
        val floor = from.minOf { it.score }
        val weights = from.map { (it.score - floor + 0.05).pow(1.5) }
        var r = random.nextDouble() * weights.sum()
        for (i in from.indices) {
            r -= weights[i]
            if (r <= 0.0) return from[i]
        }
        return from.last()
    }

    private fun fits(sc: ScoredCandidate, f: CurioDiceFilter): Boolean {
        val facts = sc.facts
        if (f.anime) {
            // The Anime type: only anime, whatever its kind, and any genre but Documentary narrows it further.
            if (!facts.isAnime) return false
            val genre = f.genre
            if (genre != null && genre != ANIME) {
                val id = Genres.idOf(genre) ?: return false
                if (id !in Genres.normalize(facts.genres)) return false
            }
        } else {
            f.kind?.let { kind ->
                val wanted = if (kind == CurioTitleKind.Series) TitleKind.Series else TitleKind.Movie
                if (facts.kind != wanted) return false
            }
            val genre = f.genre
            if (genre == null) {
                if (facts.isDocumentary || facts.isAnime) return false
            } else when (genre) {
                DOCUMENTARY -> if (!(facts.isDocumentary && !facts.isAnime)) return false
                ANIME -> if (!facts.isAnime) return false
                else -> {
                    if (facts.isDocumentary || facts.isAnime) return false
                    val id = Genres.idOf(genre) ?: return false
                    if (id !in Genres.normalize(facts.genres)) return false
                }
            }
        }
        f.era?.let { era ->
            val y = facts.year ?: return false
            if (y !in eraRange(era)) return false
        }
        f.length?.let { len ->
            val m = facts.runtimeMinutes ?: return false
            val ok = when (len) {
                CurioDiceLength.Under90 -> m < 90
                CurioDiceLength.From90To120 -> m in 90..120
                CurioDiceLength.Over120 -> m > 120
            }
            if (!ok) return false
        }
        f.mood?.let { mood ->
            if (mood != CurioMoodId.ForYou && sc.moods.none { it.first == mood }) return false
        }
        return true
    }

    private fun eraRange(era: CurioDiceEra): IntRange = when (era) {
        CurioDiceEra.Seventies -> 1970..1979
        CurioDiceEra.Eighties -> 1980..1989
        CurioDiceEra.Nineties -> 1990..1999
        CurioDiceEra.TwoThousands -> 2000..2009
        CurioDiceEra.TwentyTens -> 2010..2019
        CurioDiceEra.Recent -> (year - 4)..year
    }

    /** The one filter that, dropped, gives the most matches, or null when dropping any gives no more. */
    private fun loosenSuggestion(filter: CurioDiceFilter, current: Int): CurioDiceLoosen? {
        val options = buildList {
            if (filter.genre != null) add("genre" to filter.copy(genre = null))
            if (filter.era != null) add("era" to filter.copy(era = null))
            if (filter.length != null) add("length" to filter.copy(length = null))
            if (filter.mood != null) add("mood" to filter.copy(mood = null))
            if (filter.anime) add("kind" to filter.copy(anime = false, kind = null))
            else if (filter.kind != null) add("kind" to filter.copy(kind = null))
        }
        val best = options.map { (name, f) -> name to count(f) }.maxByOrNull { it.second } ?: return null
        return if (best.second > max(current, 0)) CurioDiceLoosen(best.first, best.second) else null
    }

    private fun bayes(f: TitleFacts): Double {
        val v = f.voteCount.toDouble()
        val m = CurioWeights.BAYES_MIN_VOTES
        return (v * f.voteAverage + m * CurioWeights.BAYES_MEAN) / (v + m)
    }

    companion object {
        const val DOCUMENTARY = "Documentary"
        const val ANIME = "Anime"
    }
}
