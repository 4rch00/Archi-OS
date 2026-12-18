package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTasteBar
import com.nuvio.tv.core.curio.contract.CurioTasteSummary
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A bag of weighted features for one title, or for a whole profile. Keys are plain strings per group. */
class FeatureVec {
    val genres = HashMap<String, Double>()
    val keywords = HashMap<String, Double>()
    val people = HashMap<String, Double>()
    val decades = HashMap<String, Double>()
    val languages = HashMap<String, Double>()

    val isEmpty: Boolean
        get() = genres.isEmpty() && keywords.isEmpty() && people.isEmpty() && decades.isEmpty() && languages.isEmpty()

    fun add(other: FeatureVec, weight: Double) {
        addInto(genres, other.genres, weight)
        addInto(keywords, other.keywords, weight)
        addInto(people, other.people, weight)
        addInto(decades, other.decades, weight)
        addInto(languages, other.languages, weight)
    }

    /** How alike two vectors are, 0 to 1: a weighted mix of the cosine of each group. */
    fun similarity(other: FeatureVec): Double =
        CurioWeights.SIM_GENRES * cosine(genres, other.genres) +
            CurioWeights.SIM_KEYWORDS * cosine(keywords, other.keywords) +
            CurioWeights.SIM_PEOPLE * cosine(people, other.people) +
            CurioWeights.SIM_DECADE * cosine(decades, other.decades) +
            CurioWeights.SIM_LANGUAGE * cosine(languages, other.languages)

    companion object {
        /** One title's features. Each group is scaled so a title with many genres does not outweigh one with few. */
        fun of(facts: TitleFacts): FeatureVec {
            val v = FeatureVec()
            val g = Genres.normalize(facts.genres).filter { it !in Genres.bland }
            unit(g.map { it.toString() }, v.genres)
            unit(facts.keywordIds.map { it.toString() }, v.keywords)
            val people = LinkedHashMap<String, Double>()
            facts.directors.forEach { people["p${it.id}"] = 1.0 }
            facts.cast.take(5).forEach { people.putIfAbsent("p${it.id}", 0.5) }
            facts.writers.forEach { people.putIfAbsent("p${it.id}", 0.4) }
            if (people.isNotEmpty()) {
                val norm = sqrt(people.values.sumOf { it * it })
                people.forEach { (k, w) -> v.people[k] = w / norm }
            }
            facts.decade?.let { v.decades[it.toString()] = 1.0 }
            facts.originalLanguage?.let { v.languages[it] = 1.0 }
            return v
        }

        private fun unit(ids: List<String>, into: MutableMap<String, Double>) {
            if (ids.isEmpty()) return
            val w = 1.0 / sqrt(ids.size.toDouble())
            ids.forEach { into[it] = w }
        }

        private fun addInto(into: MutableMap<String, Double>, from: Map<String, Double>, weight: Double) {
            from.forEach { (k, w) -> into[k] = (into[k] ?: 0.0) + w * weight }
        }

        fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            var dot = 0.0
            val (small, large) = if (a.size <= b.size) a to b else b to a
            small.forEach { (k, w) -> large[k]?.let { dot += w * it } }
            if (dot <= 0.0) return 0.0
            val na = sqrt(a.values.sumOf { it * it })
            val nb = sqrt(b.values.sumOf { it * it })
            return if (na == 0.0 || nb == 0.0) 0.0 else (dot / (na * nb)).coerceIn(0.0, 1.0)
        }
    }
}

/** A watched title as the history reports it, with its id already resolved. */
data class WatchedEntry(
    val ref: TitleRef,
    /** How far through the title, 0..1. For a series, the furthest episode. */
    val progress: Float,
    val episodesWatched: Int = 0,
    val lastWatchedMs: Long,
    /** Finished, by Curio's own rule: past 88 % counts, since leaving as the credits roll is finishing. */
    val finished: Boolean = progress >= CurioWeights.FINISHED_FRACTION,
)

data class RatedEntry(val ref: TitleRef, val rating: CurioRating, val ratedAtMs: Long)

/** Everything the taste is learned from. Built by the history reader, so the profile itself is pure. */
data class TasteInputs(
    val watched: List<WatchedEntry>,
    val rated: List<RatedEntry>,
    /** Started, stopped below 25 %, not touched for 21 days, never finished elsewhere. */
    val abandoned: List<TitleRef> = emptyList(),
    /** Shown six or more times and never opened. */
    val ignored: List<TitleRef> = emptyList(),
    val nowMs: Long,
)

/** A title the profile's taste leans on, in the order the recommendation search uses them. */
data class TasteSeed(val facts: TitleFacts, val weight: Double, val rating: CurioRating?)

/**
 * What this profile likes, learned from everything it watched and rated.
 *
 * The weight of a title is its base (a finished film 1.0, a series scaled by episodes) times the rating
 * multiplier (Love it 3, Like it 2) times a recency decay with a half-life of 180 days, floored so
 * all-time favourites keep counting. Abandoned, ignored and Not for me titles pull their features down
 * through [negative], and the last 30 days are kept apart in [recent] so a phase shows without erasing
 * long-term taste.
 */
class TasteProfile(
    val longTerm: FeatureVec,
    val recent: FeatureVec,
    val negative: FeatureVec,
    val seeds: List<TasteSeed>,
    val coldStart: Boolean,
    val weightedTitles: Int,
    /** The median of log10(votes) over what the profile finished: blockbusters near 5, deep cuts near 3. */
    val popularityLog: Double,
    /** 0..1: how much of what the profile watches is recent. */
    val freshLean: Double,
    val topGenres: List<Int>,
    val topKeywords: List<Pair<Int, String>>,
    val topPeople: List<FactPerson>,
    val topDecades: List<Int>,
    val topLanguages: List<String>,
    /** Canonical keys of everything watched, in progress past 25 %, rated or hidden: never suggested. */
    val excluded: Set<String>,
    val loved: Set<String>,
    val liked: Set<String>,
    val hidden: Set<String>,
) {
    /** Whether [facts] belongs to the profile's top three genres, for the "Something different" slot. */
    fun isInTopGenres(facts: TitleFacts): Boolean {
        val top = topGenres.take(3).toSet()
        return Genres.normalize(facts.genres).any { it in top }
    }

    fun summary(): CurioTasteSummary {
        fun bars(map: Map<String, Double>, label: (String) -> String?, take: Int): List<CurioTasteBar> {
            val total = map.values.sum()
            if (total <= 0.0) return emptyList()
            return map.entries.sortedByDescending { it.value }.mapNotNull { (k, w) ->
                label(k)?.let { CurioTasteBar(it, (w / total).toFloat()) }
            }.take(take)
        }
        val lately = recent.genres.entries.sortedByDescending { it.value }.take(2)
            .mapNotNull { Genres.name(it.key.toInt())?.lowercase() }
        return CurioTasteSummary(
            genres = bars(longTerm.genres, { Genres.name(it.toInt()) }, 5),
            decades = bars(longTerm.decades, { "${it}s" }, 4),
            languages = bars(longTerm.languages, { LanguageNames.of(it) }, 3),
            people = topPeople.take(3).map { it.name to it.photo },
            lately = if (lately.isEmpty()) null else "Lately: " + lately.joinToString(" and "),
        )
    }

    /** The part of the profile the shelves, the reason lines and the dice read, kept with a saved build. */
    fun snapshot(): TasteSnapshot = TasteSnapshot(
        coldStart = coldStart,
        weightedTitles = weightedTitles,
        popularityLog = popularityLog,
        freshLean = freshLean,
        topGenres = topGenres.take(12),
        topKeywords = topKeywords.take(20).map { SnapshotKeyword(it.first, it.second) },
        topPeople = topPeople.take(12),
        topDecades = topDecades.take(6),
        topLanguages = topLanguages.take(6),
        nonEnglishShare = nonEnglishShare(),
        excluded = excluded.toList(),
        loved = loved.toList(),
        liked = liked.toList(),
        hidden = hidden.toList(),
    )

    /** How much of the taste is outside English, 0..1. */
    fun nonEnglishShare(): Double {
        val total = longTerm.languages.values.sum()
        if (total <= 0.0) return 0.0
        return 1.0 - (longTerm.languages["en"] ?: 0.0) / total
    }

    companion object {
        /** A profile rebuilt from a snapshot: no feature vectors, so it cannot score, but it can lay out shelves and roll. */
        fun restore(s: TasteSnapshot): TasteProfile = TasteProfile(
            longTerm = FeatureVec(), recent = FeatureVec(), negative = FeatureVec(), seeds = emptyList(),
            coldStart = s.coldStart, weightedTitles = s.weightedTitles, popularityLog = s.popularityLog,
            freshLean = s.freshLean, topGenres = s.topGenres, topKeywords = s.topKeywords.map { it.id to it.name },
            topPeople = s.topPeople, topDecades = s.topDecades, topLanguages = s.topLanguages,
            excluded = s.excluded.toSet(), loved = s.loved.toSet(), liked = s.liked.toSet(), hidden = s.hidden.toSet(),
        )

        fun empty(nowMs: Long = 0L) = build(TasteInputs(emptyList(), emptyList(), nowMs = nowMs)) { null }

        /**
         * @param factsOf looks a title's facts up by its ref. A title with no facts yet is left out of the
         *   features, and the next build, after the facts are fetched, counts it.
         */
        fun build(inputs: TasteInputs, factsOf: (TitleRef) -> TitleFacts?): TasteProfile {
            val now = inputs.nowMs
            val ratings = inputs.rated.associateBy { it.ref.key }
            val watched = inputs.watched.associateBy { it.ref.key }
            val keys = (ratings.keys + watched.keys)

            val longTerm = FeatureVec()
            val recent = FeatureVec()
            val negative = FeatureVec()
            val seeds = ArrayList<TasteSeed>()
            val keywordDf = HashMap<String, Int>()
            val votesLog = ArrayList<Double>()
            var positiveTitles = 0
            var freshCount = 0
            val year = yearOf(now)
            val peopleWeight = HashMap<Int, Pair<FactPerson, Double>>()
            val keywordNames = HashMap<Int, String>()

            val loved = HashSet<String>()
            val liked = HashSet<String>()
            val hidden = HashSet<String>()
            val excluded = HashSet<String>()

            for (key in keys) {
                val w = watched[key]
                val r = ratings[key]
                val ref = (w?.ref ?: r?.ref) ?: continue
                excluded += ref.aliases
                when (r?.rating) {
                    CurioRating.Loved -> loved += ref.aliases
                    CurioRating.Liked -> liked += ref.aliases
                    CurioRating.NotForMe -> hidden += ref.aliases
                    else -> {}
                }
                val facts = factsOf(ref)
                val lastTouch = max(w?.lastWatchedMs ?: 0L, r?.ratedAtMs ?: 0L)
                val decay = decay(now, lastTouch)

                if (r?.rating == CurioRating.NotForMe) {
                    if (facts != null) negative.add(FeatureVec.of(facts), -CurioWeights.NOT_FOR_ME * decay)
                    continue
                }
                val base = baseWeight(w, r != null) ?: continue
                val multiplier = when (r?.rating) {
                    CurioRating.Loved -> CurioWeights.LOVED
                    CurioRating.Liked -> CurioWeights.LIKED
                    else -> 1.0
                }
                if (facts == null) continue
                val vec = FeatureVec.of(facts)
                val weight = base * multiplier * decay
                longTerm.add(vec, weight)
                if (now - lastTouch <= CurioWeights.RECENT_WINDOW_DAYS * DAY_MS) recent.add(vec, base * multiplier)
                vec.keywords.keys.forEach { keywordDf[it] = (keywordDf[it] ?: 0) + 1 }
                positiveTitles++
                if (w?.finished == true || r != null) votesLog += log10(facts.voteCount.toDouble() + 1.0)
                if ((facts.year ?: 0) >= year - 3) freshCount++
                seeds += TasteSeed(facts, weight, r?.rating)
                facts.directors.forEach { p -> peopleWeight.merge(p.id, p to weight) { a, b -> a.first to (a.second + b.second) } }
                facts.cast.take(3).forEach { p -> peopleWeight.merge(p.id, p to weight * 0.5) { a, b -> a.first to (a.second + b.second) } }
                facts.keywordIds.zip(facts.keywordNames).forEach { (id, name) -> keywordNames.putIfAbsent(id, name) }
            }

            for (ref in inputs.abandoned) factsOf(ref)?.let { negative.add(FeatureVec.of(it), -CurioWeights.ABANDONED) }
            for (ref in inputs.ignored) factsOf(ref)?.let { negative.add(FeatureVec.of(it), -CurioWeights.IGNORED) }
            inputs.abandoned.forEach { excluded += it.aliases }

            // Keywords that nearly every watched title shares say little, so they are scaled down.
            if (positiveTitles > 0) {
                longTerm.keywords.keys.toList().forEach { k ->
                    val df = keywordDf[k] ?: 1
                    longTerm.keywords[k] = longTerm.keywords.getValue(k) * max(0.1, ln(1.0 + positiveTitles.toDouble() / df))
                }
            }

            val sortedSeeds = seeds.sortedByDescending { it.weight }
            return TasteProfile(
                longTerm = longTerm,
                recent = recent,
                negative = negative,
                seeds = sortedSeeds,
                coldStart = positiveTitles < CurioWeights.COLD_START_TITLES,
                weightedTitles = positiveTitles,
                // With nothing watched yet, lean toward well-known titles: a cold profile gets popular picks.
                popularityLog = if (votesLog.isEmpty()) COLD_POPULARITY_LOG else votesLog.sorted()[votesLog.size / 2],
                freshLean = if (positiveTitles == 0) 0.0 else freshCount.toDouble() / positiveTitles,
                topGenres = longTerm.genres.entries.sortedByDescending { it.value }.map { it.key.toInt() },
                topKeywords = longTerm.keywords.entries.sortedByDescending { it.value }
                    .mapNotNull { e -> keywordNames[e.key.toInt()]?.let { e.key.toInt() to it } },
                topPeople = peopleWeight.values.sortedByDescending { it.second }.map { it.first },
                topDecades = longTerm.decades.entries.sortedByDescending { it.value }.map { it.key.toInt() },
                topLanguages = longTerm.languages.entries.sortedByDescending { it.value }.map { it.key },
                excluded = excluded + hidden,
                loved = loved,
                liked = liked,
                hidden = hidden,
            )
        }

        /**
         * A finished film counts 1.0, a series 0.8 to 1.2 by how many episodes were watched, and one only
         * partly watched half. A title with nothing watched and a rating counts as a finished film.
         * Null when the title says nothing positive (barely started, or nothing at all).
         */
        private fun baseWeight(w: WatchedEntry?, rated: Boolean): Double? {
            if (w == null) return if (rated) CurioWeights.FINISHED_MOVIE else null
            val isSeries = w.ref.kind == TitleKind.Series
            return when {
                isSeries && w.episodesWatched >= 1 && (w.finished || w.progress >= CurioWeights.ABANDON_BELOW_FRACTION || w.episodesWatched >= 2) ->
                    min(
                        1.2,
                        CurioWeights.SERIES_BASE + CurioWeights.SERIES_DEPTH *
                            ln(1.0 + w.episodesWatched) / ln(1.0 + CurioWeights.SERIES_DEPTH_SATURATION_EPISODES),
                    )
                w.finished -> CurioWeights.FINISHED_MOVIE
                w.progress >= CurioWeights.ABANDON_BELOW_FRACTION -> CurioWeights.PARTLY_WATCHED
                rated -> CurioWeights.FINISHED_MOVIE
                else -> null
            }
        }

        /** 1.0 for something touched now, halving every 180 days, never below 0.35. */
        fun decay(nowMs: Long, thenMs: Long): Double {
            if (thenMs <= 0L) return CurioWeights.DECAY_FLOOR
            val days = max(0.0, (nowMs - thenMs).toDouble() / DAY_MS)
            return max(CurioWeights.DECAY_FLOOR, exp(-ln(2.0) * days / CurioWeights.HALF_LIFE_DAYS))
        }

        internal fun yearOf(ms: Long): Int =
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }.get(Calendar.YEAR)

        const val DAY_MS = 86_400_000L
        const val COLD_POPULARITY_LOG = 4.3
    }
}

data class SnapshotKeyword(val id: Int, val name: String)

/** See [TasteProfile.snapshot]. Plain data so it saves and loads as JSON. */
data class TasteSnapshot(
    val coldStart: Boolean,
    val weightedTitles: Int,
    val popularityLog: Double,
    val freshLean: Double,
    val topGenres: List<Int>,
    val topKeywords: List<SnapshotKeyword>,
    val topPeople: List<FactPerson>,
    val topDecades: List<Int>,
    val topLanguages: List<String>,
    val nonEnglishShare: Double,
    val excluded: List<String>,
    val loved: List<String>,
    val liked: List<String>,
    val hidden: List<String>,
)

/** Language codes as the taste summary shows them. */
object LanguageNames {
    private val names = mapOf(
        "en" to "English", "ja" to "Japanese", "ko" to "Korean", "fr" to "French", "de" to "German",
        "es" to "Spanish", "it" to "Italian", "hi" to "Hindi", "zh" to "Chinese", "cn" to "Cantonese",
        "pt" to "Portuguese", "ru" to "Russian", "sv" to "Swedish", "da" to "Danish", "no" to "Norwegian",
        "nl" to "Dutch", "tr" to "Turkish", "th" to "Thai", "pl" to "Polish", "ar" to "Arabic",
    )

    fun of(code: String): String = names[code] ?: code.uppercase()
}
