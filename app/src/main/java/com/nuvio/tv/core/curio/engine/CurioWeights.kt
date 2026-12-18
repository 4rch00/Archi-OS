package com.nuvio.tv.core.curio.engine

/**
 * Every number that tunes Curio, in one place. A change here is a one-line change, and the golden tests
 * (`CurioGoldenTest`) show what it did to each test profile's shelves.
 */
object CurioWeights {
    // Taste: how a watched or rated title counts.
    const val FINISHED_MOVIE = 1.0
    const val PARTLY_WATCHED = 0.5
    const val SERIES_BASE = 0.8
    const val SERIES_DEPTH = 0.4
    const val SERIES_DEPTH_SATURATION_EPISODES = 12
    const val LOVED = 3.0
    const val LIKED = 2.0
    const val NOT_FOR_ME = -2.0
    const val ABANDONED = -0.5
    const val IGNORED = -0.2
    const val HALF_LIFE_DAYS = 180.0
    const val DECAY_FLOOR = 0.35
    const val RECENT_WINDOW_DAYS = 30L
    const val COLD_START_TITLES = 5
    const val FINISHED_FRACTION = 0.88f
    const val ABANDON_BELOW_FRACTION = 0.25f
    const val ABANDON_AFTER_DAYS = 21L
    const val IGNORED_AFTER_SHOWS = 6
    /** A title watched on Trakt but with no time on this device counts as watched this long ago. */
    const val UNKNOWN_WATCH_AGE_DAYS = 120L

    // Similarity: how the five taste features mix into one number.
    const val SIM_GENRES = 0.25
    const val SIM_KEYWORDS = 0.35
    const val SIM_PEOPLE = 0.20
    const val SIM_DECADE = 0.10
    const val SIM_LANGUAGE = 0.10

    // Scorer: weight of each part of a candidate's score.
    const val W_TASTE = 4.0
    const val W_RECENT = 1.0
    const val W_SOURCE = 1.0
    const val W_QUALITY = 1.5
    const val W_POP_FIT = 0.5
    const val W_FRESH = 0.4
    const val W_NEGATIVE = -2.5
    const val W_FATIGUE = 1.0
    const val W_ROTATION = 1.0
    const val ROTATION_MAX = 0.3
    const val FATIGUE_PER_SHOWING = 0.15
    const val FATIGUE_MAX = 0.9
    const val BAYES_MIN_VOTES = 300.0
    const val BAYES_MEAN = 6.5
    const val SOURCE_ONE = 0.5
    const val SOURCE_MANY = 1.0
    const val SOURCE_TRAKT = 0.7

    // Moods and shelves.
    const val MOOD_ELIGIBLE = 0.5f
    const val MOODS_PER_TITLE = 2
    const val HIDDEN_GEM_RATING = 7.3f
    const val HIDDEN_GEM_MIN_VOTES = 300
    const val HIDDEN_GEM_MAX_VOTES = 6_000
    const val MOOD_SHELF_SIZE = 20
    const val FOR_YOU_SIZE = 30
    const val VIEW_SHELF_SIZE = 20
    const val MIN_PER_KIND = 6
    /** Share of each shelf that comes from outside the profile's top three genres. Fixed, no user setting. */
    const val DISCOVERY_SHARE = 0.15
    const val MAX_SAME_COLLECTION = 2
    const val MAX_SAME_DIRECTOR = 2
    const val MAX_SAME_GENRES_IN_RUN = 3
    const val DIVERSITY_RUN = 8
    const val MOOD_RANK_MIX = 1.5

    // Candidates and builds.
    const val FULL_FETCH_TOP = 300
    const val FULL_FETCH_PER_MOOD = 25
    /** Documentaries and anime each get this many full records, so their views have something to show. */
    const val FULL_FETCH_PER_VIEW = 40
    const val POOL_SIZE = 400
    const val MIN_QUALITY_ROLL = 6.5

    // Dice.
    const val DICE_TOP = 60
    const val DICE_BACKUPS = 4
    const val DICE_FEW_MATCHES = 5
}
