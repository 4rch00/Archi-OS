package com.nuvio.tv.core.curio

enum class CurioKind(val key: String) {
    Movie("movie"),
    Series("series"),
}

/** The quick answer to "what do I feel like", which reorders the shelf. */
enum class CurioMood(val storageKey: String) {
    ForYou("for_you"),
    FeelGood("feel_good"),
    Cozy("cozy"),
    Funny("funny"),
    Romantic("romantic"),
    Moving("moving"),
    Scary("scary"),
    Thriller("thriller"),
    Gritty("gritty"),
    MindBending("mind_bending"),
    Strange("strange"),
    HiddenGems("hidden_gems"),
    Family("family"),
    International("international"),
    Quick("quick");

    companion object {
        fun fromStorageKey(value: String?): CurioMood =
            entries.firstOrNull { it.storageKey == value } ?: ForYou
    }
}

