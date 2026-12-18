package com.nuvio.tv.core.curio

import com.nuvio.tv.domain.model.ContentType
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * The key a title is rated under for Curio, or null when Curio does not rank it (only films and series are).
 * Matches the key the Curio page and its shelf use, so a rating from any screen moves the same title.
 */
internal fun curioRatingKey(apiType: String, id: String): String? {
    val kind = when (ContentType.fromString(apiType)) {
        ContentType.MOVIE -> com.nuvio.tv.core.curio.engine.TitleKind.Movie
        ContentType.SERIES, ContentType.TV -> com.nuvio.tv.core.curio.engine.TitleKind.Series
        else -> return null
    }
    return com.nuvio.tv.core.curio.engine.TitleKeys.key(kind, id)
}

/** The rating a title already has in the saved reactions, or null when it has none. */
internal fun curioRatingOf(reactions: CurioReactions, key: String): CurioReaction? = when (key) {
    in reactions.loved -> CurioReaction.Loved
    in reactions.liked -> CurioReaction.Liked
    in reactions.hidden -> CurioReaction.Hidden
    else -> null
}

/**
 * Lets composables that are not Hilt-injected reach the Curio store, so the poster menus on Home and Search
 * can rate a title the same way the Curio page does.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CurioStoreEntryPoint {
    fun curioStore(): CurioStore
}
