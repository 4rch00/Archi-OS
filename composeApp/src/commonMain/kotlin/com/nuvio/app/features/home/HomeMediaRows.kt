package com.nuvio.app.features.home

import kotlinx.coroutines.flow.StateFlow

/**
 * `parentMetaType` of a card on the Home OneTube row.
 *
 * It marks the item as OneTube's so the shared Continue Watching action sheet can treat its
 * Remove as "hide from this row" rather than deleting real watch progress.
 */
const val OneTubeParentMetaType = "youtube"

data class HomeYouTubeContinueWatchingItem(
    val videoId: String,
    val title: String,
    val author: String?,
    val thumbnailUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val progressFraction: Float,
)

data class HomeLiveTvFavoriteChannel(
    val key: String,
    val name: String,
    val logo: String?,
    val channelNumber: Int = 0,
    val nowPlaying: String? = null,
    val remainingLabel: String? = null,
    val progressFraction: Float? = null,
    val nextProgramLabel: String? = null,
)

internal expect object HomeYouTubeContinueWatchingSource {
    val enabled: StateFlow<Boolean>
    val items: StateFlow<List<HomeYouTubeContinueWatchingItem>>
    fun setEnabled(enabled: Boolean)
    suspend fun refresh()

    /** Takes one video off the Home row only, leaving watch history untouched. */
    fun hide(videoId: String)
}

/** The channels of the playlists for the search page; set where there is Live TV. */
internal object ChannelSearch {
    var find: (suspend (words: String) -> List<HomeLiveTvFavoriteChannel>)? = null
}

internal expect object HomeLiveTvFavoritesSource {
    val items: StateFlow<List<HomeLiveTvFavoriteChannel>>
    /** Whether the row is wanted on Home; every profile decides for itself. */
    val shown: StateFlow<Boolean>
    fun setShown(shown: Boolean)
    fun refresh()
}
