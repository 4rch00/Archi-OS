package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioScorePart
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min

/**
 * Why a candidate was found, kept for the reason line. A flat record rather than a class per kind, so a
 * saved build reads back without custom code.
 *
 * [type] is one of: `rec` (recommended by a watched title), `trakt`, `discover`, `person`, `trending`,
 * `mood`, `addon`, `fresh`.
 */
data class SourceTag(
    val type: String,
    val seedKey: String? = null,
    val seedName: String? = null,
    val seedPoster: String? = null,
    val seedRating: String? = null,
    val seedWeight: Double = 0.0,
    val label: String? = null,
)

data class Candidate(val facts: TitleFacts, val sources: List<SourceTag> = emptyList())

/** One part of a score. [raw] is 0..1 and [weight] is the part's weight, negative for the ones that hold a title back. */
data class PartScore(val id: String, val raw: Double, val weight: Double) {
    val contribution: Double get() = raw * weight
}

data class ScoredCandidate(
    val candidate: Candidate,
    val score: Double,
    val parts: List<PartScore>,
    /** The strongest two moods this title is eligible for, with their 0..1 scores. */
    val moods: List<Pair<CurioMoodId, Float>> = emptyList(),
) {
    val facts: TitleFacts get() = candidate.facts
    val key: String get() = candidate.facts.canonicalKey
    fun part(id: String): PartScore? = parts.firstOrNull { it.id == id }
}

/** How often a title was shown and not opened, the only thing the scorer needs from the impressions log. */
data class ImpressionCounts(val shownNotOpened: Map<String, Int> = emptyMap())

/**
 * How well a candidate fits one profile. The score is the sum of weighted parts, and every part is kept so
 * "Why this?" can show it. Weights live in [CurioWeights].
 */
class Scorer(
    private val profile: TasteProfile,
    private val impressions: ImpressionCounts = ImpressionCounts(),
    private val nowMs: Long,
    /** A day number, so the shelf shuffles a little each day but never between two opens on one day. */
    private val daySeed: Int = (nowMs / TasteProfile.DAY_MS).toInt(),
) {
    private val year = TasteProfile.yearOf(nowMs)

    /** Whether a title may be suggested at all, before any scoring. */
    fun eligible(facts: TitleFacts): Boolean {
        if (Genres.normalize(facts.genres).isEmpty()) return false
        if (facts.poster.isNullOrBlank()) return false
        if (facts.adult) return false
        if (facts.ref.aliases.any { it in profile.excluded }) return false
        if (facts.canonicalKey in profile.excluded) return false
        return true
    }

    fun score(candidate: Candidate, tagger: MoodTagger? = null, ctx: MoodContext = MoodContext()): ScoredCandidate? {
        val f = candidate.facts
        if (!eligible(f)) return null
        val vec = FeatureVec.of(f)

        val taste = profile.longTerm.similarity(vec)
        val recent = if (profile.recent.isEmpty) 0.0 else profile.recent.similarity(vec)
        val source = sourceStrength(candidate.sources)
        val quality = ((bayes(f) - 5.0) / 5.0).coerceIn(0.0, 1.0)
        val popFit = (1.0 - abs(log10(f.voteCount.toDouble() + 1.0) - profile.popularityLog) / 3.0).coerceIn(0.0, 1.0)
        val fresh = if ((f.year ?: 0) >= year - 2) profile.freshLean else 0.0
        val negative = if (profile.negative.isEmpty) 0.0 else profile.negative.similarity(vec)
        val fatigue = min(
            CurioWeights.FATIGUE_MAX,
            (impressions.shownNotOpened[f.canonicalKey] ?: 0) * CurioWeights.FATIGUE_PER_SHOWING,
        )
        val rotation = jitter(f.canonicalKey) * CurioWeights.ROTATION_MAX

        // On a cold profile there is no taste to match, so well-rated popular titles carry the score.
        val parts = listOf(
            PartScore("taste", taste, CurioWeights.W_TASTE),
            PartScore("recent", recent, CurioWeights.W_RECENT),
            PartScore("source", source, CurioWeights.W_SOURCE),
            PartScore("quality", quality, CurioWeights.W_QUALITY),
            PartScore("popFit", popFit, CurioWeights.W_POP_FIT),
            PartScore("fresh", fresh, CurioWeights.W_FRESH),
            PartScore("negative", negative, CurioWeights.W_NEGATIVE),
            PartScore("fatigue", fatigue, -CurioWeights.W_FATIGUE),
            PartScore("rotation", rotation / CurioWeights.ROTATION_MAX, CurioWeights.ROTATION_MAX * CurioWeights.W_ROTATION),
        )
        val moods = tagger?.tag(f, ctx).orEmpty()
        return ScoredCandidate(candidate, parts.sumOf { it.contribution }, parts, moods)
    }

    /** The Bayesian average rating: few votes pull a score toward the mean, so a 9.0 from 12 votes does not win. */
    private fun bayes(f: TitleFacts): Double {
        val v = f.voteCount.toDouble()
        val m = CurioWeights.BAYES_MIN_VOTES
        return (v * f.voteAverage + m * CurioWeights.BAYES_MEAN) / (v + m)
    }

    private fun sourceStrength(tags: List<SourceTag>): Double {
        val recs = tags.filter { it.type == "rec" }.mapNotNull { it.seedKey }.distinct().size
        val fromRecs = when {
            recs >= 2 -> CurioWeights.SOURCE_MANY
            recs == 1 -> CurioWeights.SOURCE_ONE
            else -> 0.0
        }
        val fromTrakt = if (tags.any { it.type == "trakt" }) CurioWeights.SOURCE_TRAKT else 0.0
        return maxOf(fromRecs, fromTrakt)
    }

    private fun jitter(key: String): Double {
        val h = (key.hashCode() * 31 + daySeed * 7919) and 0x7fffffff
        return (h % 1000) / 1000.0
    }
}

/** The label each score part wears in "Why this?". */
object ScoreLabels {
    fun label(part: PartScore, sources: List<SourceTag>): String? = when (part.id) {
        "taste" -> "Matches your taste"
        "recent" -> "Fits what you watched lately"
        "source" -> if (sources.any { it.type == "trakt" } && sources.none { it.type == "rec" }) "Recommended on Trakt" else "Recommended from your history"
        "quality" -> "Well rated"
        "popFit" -> "As popular as what you usually watch"
        "fresh" -> "A recent release"
        "negative" -> "Close to titles you hid or skipped"
        "fatigue" -> "Shown before, not opened"
        else -> null
    }

    /** The bars for the "Why this?" view: the parts that counted, strongest first, held-back parts negative. */
    fun bars(scored: ScoredCandidate): List<CurioScorePart> {
        val sources = scored.candidate.sources
        return scored.parts.mapNotNull { p ->
            val label = label(p, sources) ?: return@mapNotNull null
            val value = if (p.weight < 0) -(p.raw.toFloat()) else p.raw.toFloat()
            if (abs(value) < 0.03f) null else CurioScorePart(label, value.coerceIn(-1f, 1f))
        }.sortedWith(compareByDescending<CurioScorePart> { it.value >= 0 }.thenByDescending { abs(it.value) })
    }
}

/** The one line under a pick. Always present. */
data class Reason(val text: String, val titleKey: String? = null, val poster: String? = null)

object Reasons {
    fun of(
        scored: ScoredCandidate,
        profile: TasteProfile,
        discovery: Boolean,
    ): Reason {
        val f = scored.facts
        val rating = if (f.voteAverage > 0f) " · %.1f on TMDB".format(java.util.Locale.US, f.voteAverage) else ""

        scored.candidate.sources.filter { it.type == "rec" && it.seedName != null }
            .maxByOrNull { it.seedWeight }?.let { src ->
                val verb = when (src.seedRating) {
                    "Loved" -> "loved"
                    "Liked" -> "liked"
                    else -> "watched"
                }
                return Reason("Because you $verb ${src.seedName}", src.seedKey, src.seedPoster)
            }

        val favoredPeople = profile.topPeople.take(6).associateBy { it.id }
        f.directors.firstOrNull { it.id in favoredPeople }?.let { return Reason("From ${it.name}") }
        f.cast.take(3).firstOrNull { it.id in favoredPeople }?.let { return Reason("With ${it.name}") }

        if (f.voteAverage >= CurioWeights.HIDDEN_GEM_RATING &&
            f.voteCount in CurioWeights.HIDDEN_GEM_MIN_VOTES..CurioWeights.HIDDEN_GEM_MAX_VOTES &&
            log10(f.voteCount.toDouble() + 1.0) <= profile.popularityLog - 0.3
        ) return Reason("Hidden gem$rating")

        // Only a real theme can be a reason. TMDB's keywords also hold production tags ("duringcreditsstinger",
        // "based on novel or book", "woman director") that mean nothing to a viewer, so those are skipped.
        val sharedKeyword = profile.topKeywords.take(24).firstOrNull { (id, name) -> id in f.keywordIds && isThemeKeyword(name) }
        if (sharedKeyword != null && !profile.coldStart) return Reason("More ${sharedKeyword.second}")

        if (scored.candidate.sources.any { it.type == "trending" }) return Reason("Trending this month")

        if (discovery) return Reason("Something different$rating")

        val genre = Genres.normalize(f.genres).firstOrNull { it in profile.topGenres.take(3) } ?: Genres.normalize(f.genres).firstOrNull()
        val genreName = genre?.let { Genres.name(it)?.lowercase() }
        return when {
            profile.coldStart && genreName != null -> Reason("Popular in $genreName$rating")
            genreName != null -> Reason("Because you like $genreName")
            else -> Reason("Well rated$rating")
        }
    }

    /** Words in a TMDB keyword that mark a production or format tag, not a theme a viewer would recognise. */
    private val NON_THEME_PARTS = listOf(
        "stinger", "credits", "based on", "woman director", "female director", "sequel", "prequel", "remake", "reboot",
        "franchise", "duringcredit", "aftercredit", "imax", "3d", "live action", "anime", "short film", "independent film",
        "directorial debut", "cameo", "title spoken", "number in title", "one word title", "ensemble cast",
    )

    /**
     * Whether a keyword reads as a theme ("time travel", "heist"): not a production tag, not a run-together tag
     * with no spaces, and not so long it would not fit on a line.
     */
    internal fun isThemeKeyword(name: String): Boolean {
        val k = name.trim().lowercase()
        if (k.length !in 3..28) return false
        if (' ' !in k && k.length > 13) return false
        return NON_THEME_PARTS.none { it in k }
    }
}
