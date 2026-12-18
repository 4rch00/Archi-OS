package com.nuvio.tv.core.curio

/**
 * What this profile has said about titles: loved, liked, or never show me this again.
 *
 * Kept per profile and keyed by [curioKey], so a reaction follows a title across addons that
 * spell its id differently, and so two profiles on the same TV keep separate opinions.
 */
data class CurioReactions(
    val loved: Set<String> = emptySet(),
    val liked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isHidden(key: String): Boolean = key in hidden

    /** How much a reaction lifts a title in the ranking. Hidden titles are never scored. */
    fun strength(key: String): Double = when (key) {
        in loved -> 1.5
        in liked -> 0.8
        else -> 0.0
    }

    /**
     * Genres this profile has turned down, counted from the titles it hid.
     *
     * Deliberately a lean rather than a rule: a few rejected films say "not this one", not "never
     * this kind". Some superhero films are good and some are not, so three rejections must not
     * stop the fourth from appearing — they only push it down the row.
     */
    fun dislikedGenres(titles: Collection<List<String>>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        titles.forEach { genres ->
            genres.map(::normalize).distinct().forEach { genre ->
                counts[genre] = (counts[genre] ?: 0) + 1
            }
        }
        return counts
    }

    /** How much a title is held back for the genres this profile turned down, 0 down to −1. */
    fun dislikePenalty(genres: Collection<String>, disliked: Map<String, Int>): Double {
        if (disliked.isEmpty()) return 0.0
        val hits = genres.map(::normalize).distinct().sumOf { disliked[it] ?: 0 }
        // Capped well below any positive signal, so being liked or matching a taste always wins.
        return -(hits.coerceAtMost(CURIO_DISLIKE_MAX_HITS) * CURIO_DISLIKE_PER_HIT)
    }

    /**
     * Applies a reaction, clearing any opposing one: a title cannot be both loved and liked, and
     * hiding it removes it from both.
     */
    fun withReaction(key: String, reaction: CurioReaction): CurioReactions = when (reaction) {
        CurioReaction.Loved -> copy(
            loved = loved + key,
            liked = liked - key,
            hidden = hidden - key,
        )
        CurioReaction.Liked -> copy(
            liked = liked + key,
            loved = loved - key,
            hidden = hidden - key,
        )
        CurioReaction.Hidden -> copy(
            hidden = hidden + key,
            loved = loved - key,
            liked = liked - key,
        )
        CurioReaction.Cleared -> copy(
            loved = loved - key,
            liked = liked - key,
            hidden = hidden - key,
        )
    }
}

enum class CurioReaction { Loved, Liked, Hidden, Cleared }

/**
 * One rejection is worth this much against a title of the same genre.
 *
 * Small on purpose. Taste fit is worth up to 4.0 and a direct recommendation 3.0, so no amount of
 * rejections can outvote a real match — the point is to reorder, not to exclude.
 */
internal const val CURIO_DISLIKE_PER_HIT = 0.22

/** Rejections stop counting past this many, so a whole genre cannot be buried by sheer volume. */
internal const val CURIO_DISLIKE_MAX_HITS = 4

private fun normalize(value: String): String = value.trim().lowercase()
