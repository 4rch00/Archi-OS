package com.nuvio.tv.core.curio.engine

import com.google.gson.Gson
import com.nuvio.tv.core.curio.contract.CurioMoodId
import kotlin.math.min

/** One mood's rules, as written in `assets/curio_moods.json`. */
data class MoodRule(
    val id: String = "",
    /** "rules" (genres and keywords), "hidden" (Hidden gems) or "international". */
    val type: String = "rules",
    /** At least one of these genres is required, when any are listed. */
    val genres: List<Int>? = null,
    /** At least one of these keywords is required, when any are listed. Matched as a whole word. */
    val keywords: List<String>? = null,
    /** Genres that are the mood itself (Comedy for Funny). One of them is enough to qualify with no keyword at all. */
    val core_genres: List<Int>? = null,
    val boost_keywords: List<String>? = null,
    val veto_genres: List<Int>? = null,
    val veto_keywords: List<String>? = null,
    val max_runtime: Int? = null,
    val min_rating: Float? = null,
    val max_cert: String? = null,
    val movies_only: Boolean? = null,
)

data class MoodRuleFile(val version: Int = 1, val moods: List<MoodRule> = emptyList())

/** Where a title stands against the profile, which two of the moods need. */
data class MoodContext(
    /** The median log10(votes) of what the profile finished. */
    val popularityLog: Double = 3.5,
    /** How much of the profile's taste is outside English, 0..1. */
    val nonEnglishShare: Double = 0.0,
)

/**
 * Says which moods a title belongs to, from the rules in `curio_moods.json`.
 *
 * Each title gets a 0 to 1 score for every mood. It is eligible for a mood at [CurioWeights.MOOD_ELIGIBLE]
 * and above, and it is given only to its strongest [CurioWeights.MOODS_PER_TITLE]. That alone stops "every
 * movie is ten moods". For you is not a mood the tagger decides; it is the top of the overall score.
 */
class MoodTagger(val rules: List<MoodRule>) {
    private val byMood: Map<CurioMoodId, MoodRule> = rules.mapNotNull { rule ->
        CurioMoodId.entries.firstOrNull { it.name == rule.id }?.let { it to rule }
    }.toMap()

    /** Every eligible mood and its score, strongest first, cut to the strongest two. */
    fun tag(facts: TitleFacts, ctx: MoodContext = MoodContext()): List<Pair<CurioMoodId, Float>> =
        byMood.mapNotNull { (mood, rule) ->
            val s = score(rule, facts, ctx)
            if (s >= CurioWeights.MOOD_ELIGIBLE) mood to s else null
        }.sortedWith(compareByDescending<Pair<CurioMoodId, Float>> { it.second }.thenBy { it.first.ordinal })
            .take(CurioWeights.MOODS_PER_TITLE)

    /** The score for one mood, 0 when the title is not eligible. */
    fun score(mood: CurioMoodId, facts: TitleFacts, ctx: MoodContext = MoodContext()): Float =
        byMood[mood]?.let { score(it, facts, ctx) } ?: 0f

    private fun score(rule: MoodRule, facts: TitleFacts, ctx: MoodContext): Float = when (rule.type) {
        "hidden" -> hiddenScore(facts, ctx)
        "international" -> internationalScore(rule, facts, ctx)
        else -> ruleScore(rule, facts)
    }

    private val patterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    /** Whether a keyword name holds [term] as a whole word (or its plural), so "war" does not match "star wars" or "award". */
    private fun hit(names: List<String>, term: String): Boolean {
        // A plural is accepted only on longer words: "wars" is not "war".
        val re = patterns.getOrPut(term) {
            val plural = if (term.length >= 5) "(s|es)?" else ""
            Regex("(?<![a-z0-9])" + Regex.escape(term.lowercase()) + plural + "(?![a-z0-9])")
        }
        return names.any { re.containsMatchIn(it) }
    }

    private fun ruleScore(rule: MoodRule, facts: TitleFacts): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        if (rule.movies_only == true && facts.kind != TitleKind.Movie) return 0f
        val genres = Genres.normalize(facts.genres)
        val names = facts.keywordNames.map { it.lowercase() }

        if (rule.veto_genres.orEmpty().any { it in genres }) return 0f
        if (rule.veto_keywords.orEmpty().any { v -> hit(names, v) }) return 0f

        val needGenres = rule.genres.orEmpty()
        val genreOk = needGenres.isEmpty() || needGenres.any { it in genres }
        if (!genreOk) return 0f
        val needKeywords = rule.keywords.orEmpty()
        val keywordOk = needKeywords.isEmpty() || needKeywords.any { k -> hit(names, k) }
        if (!keywordOk) return 0f

        rule.max_runtime?.let { limit -> val r = facts.runtimeMinutes ?: return 0f; if (r > limit) return 0f }
        rule.min_rating?.let { floor -> if (facts.voteCount >= MIN_VOTES_FOR_RATING_RULE && facts.voteAverage < floor) return 0f }
        rule.max_cert?.let { cap ->
            val rank = certRank(facts.certification)
            if (rank != null && rank > (certRank(cap) ?: Int.MAX_VALUE)) return 0f
        }

        // A genre match alone is not enough: the title needs the mood's own genre, a required keyword that fit,
        // or a boost keyword, or it stays under the eligibility line.
        val boosts = rule.boost_keywords.orEmpty().count { b -> hit(names, b) }
        // A rule that is only filters (Quick: short films) has nothing else to earn a score with.
        val onlyFilters = needGenres.isEmpty() && needKeywords.isEmpty() && rule.core_genres.isNullOrEmpty() && rule.boost_keywords.isNullOrEmpty()
        var s = (if (onlyFilters) 0.5f else 0.35f) + min(0.3f, boosts * 0.1f)
        if (needKeywords.isNotEmpty()) s += 0.15f
        if (rule.core_genres.orEmpty().any { it in genres }) s += 0.2f
        if (needGenres.isNotEmpty() && needKeywords.isNotEmpty()) s += 0.05f
        if (facts.voteAverage >= 7.5f) s += 0.05f
        return min(1f, s)
    }

    private fun hiddenScore(facts: TitleFacts, ctx: MoodContext): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        val r = facts.voteAverage
        val v = facts.voteCount
        if (r < CurioWeights.HIDDEN_GEM_RATING) return 0f
        if (v < CurioWeights.HIDDEN_GEM_MIN_VOTES || v > CurioWeights.HIDDEN_GEM_MAX_VOTES) return 0f
        // "Well below the profile's usual popularity": a pick everyone has heard of is not a gem.
        if (kotlin.math.log10(v.toDouble() + 1.0) > ctx.popularityLog - 0.5) return 0f
        return min(1f, 0.5f + (r - CurioWeights.HIDDEN_GEM_RATING) / 4f)
    }

    private fun internationalScore(rule: MoodRule, facts: TitleFacts, ctx: MoodContext): Float {
        if (facts.isDocumentary || facts.isAnime) return 0f
        val lang = facts.originalLanguage ?: return 0f
        if (lang == "en") return 0f
        rule.min_rating?.let { floor -> if (facts.voteCount >= MIN_VOTES_FOR_RATING_RULE && facts.voteAverage < floor) return 0f }
        val allows = min(0.3, ctx.nonEnglishShare * 2.0).toFloat()
        // A profile that never watches subtitled titles still gets the best of them, but only the best.
        if (ctx.nonEnglishShare < 0.03 && facts.voteAverage < 7.5f) return 0f
        return min(1f, 0.5f + allows + if (facts.voteAverage >= 7.5f) 0.1f else 0f)
    }

    companion object {
        private const val MIN_VOTES_FOR_RATING_RULE = 50

        fun parse(json: String): MoodTagger {
            val file = Gson().fromJson(json, MoodRuleFile::class.java)
            return MoodTagger(file.moods)
        }

        /** US and TV ratings on one scale: 0 all ages, 1 parental guidance, 2 teens, 3 adults, 4 strictly adults. */
        fun certRank(cert: String?): Int? = when (cert?.trim()?.uppercase()) {
            "G", "TV-Y", "TV-Y7", "TV-G" -> 0
            "PG", "TV-PG" -> 1
            "PG-13", "TV-14" -> 2
            "R", "TV-MA" -> 3
            "NC-17" -> 4
            else -> null
        }
    }
}
