package com.nuvio.app.youtube.innertube

/**
 * UI-facing models for the native multiplatform YouTube (OneTube) data client.
 *
 * Pure Kotlin data classes so both the Android and iOS OneTube UIs can share the same
 * InnerTube client and parser. See [YouTubeiClient] and [YouTubeiParser].
 */

/** A single video card/row. [isShort] marks a vertical Shorts entry. */
data class YtVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String?,
    val thumbnailUrl: String?,
    val durationText: String? = null,
    val viewsText: String? = null,
    val publishedText: String? = null,
    val isLive: Boolean = false,
    val isUpcoming: Boolean = false,
    val isShort: Boolean = false,
    val descriptionSnippet: String? = null,
)

/** A channel result (search / shelf). */
data class YtChannelItem(
    val channelId: String,
    val title: String,
    val thumbnailUrl: String?,
    val subscriberText: String? = null,
    val handle: String? = null,
)

/** A playlist / Mix result. */
data class YtPlaylistItem(
    val playlistId: String,
    val title: String,
    val thumbnailUrl: String?,
    val videoCountText: String? = null,
    val channelName: String? = null,
)

/**
 * One entry of a mixed feed, for callers that prefer a single list over the per-type
 * lists on [YtHomeShelf] / [YtSearchResults].
 */
sealed interface YtFeedItem {
    data class Video(val video: YtVideoItem) : YtFeedItem
    data class Channel(val channel: YtChannelItem) : YtFeedItem
    data class Playlist(val playlist: YtPlaylistItem) : YtFeedItem
    data class Short(val video: YtVideoItem) : YtFeedItem
}

/** One home shelf (row) of the YouTube Home feed. */
data class YtHomeShelf(
    val title: String?,
    val videos: List<YtVideoItem> = emptyList(),
    val shorts: List<YtVideoItem> = emptyList(),
    val channels: List<YtChannelItem> = emptyList(),
    val playlists: List<YtPlaylistItem> = emptyList(),
    val continuation: String? = null,
)

/** Parsed Home feed, plus the token for the next page (null when the feed ended). */
data class YtHomeFeed(
    val shelves: List<YtHomeShelf>,
    val continuation: String? = null,
)

/** Parsed search results. Shorts are split out from regular videos. */
data class YtSearchResults(
    val videos: List<YtVideoItem> = emptyList(),
    val shorts: List<YtVideoItem> = emptyList(),
    val channels: List<YtChannelItem> = emptyList(),
    val playlists: List<YtPlaylistItem> = emptyList(),
    val continuation: String? = null,
)

/** Watch-page metadata for one video, plus the tokens needed to page related videos and comments. */
data class YtWatchInfo(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String?,
    val channelAvatarUrl: String? = null,
    val subscriberText: String? = null,
    val viewCountText: String? = null,
    val dateText: String? = null,
    val likeText: String? = null,
    val description: String? = null,
    val isLive: Boolean = false,
    val isUpcoming: Boolean = false,
    val related: List<YtVideoItem> = emptyList(),
    val relatedContinuation: String? = null,
    val commentsContinuation: String? = null,
    val commentsCountText: String? = null,
)

/** One comment row. */
data class YtComment(
    val commentId: String?,
    val author: String,
    val authorAvatarUrl: String?,
    val text: String,
    val publishedText: String? = null,
    val likeCountText: String? = null,
    val replyCountText: String? = null,
    val isPinned: Boolean = false,
    val isHearted: Boolean = false,
)

/** One page of comments, plus the token for the next page. */
data class YtCommentsPage(
    val comments: List<YtComment>,
    val continuation: String? = null,
    val commentsCountText: String? = null,
)

/** One page of related videos (for [YouTubeiParser.parseRelated]). */
data class YtRelatedPage(
    val videos: List<YtVideoItem> = emptyList(),
    val continuation: String? = null,
)

/** One tab of a channel page (e.g. Home, Videos, Shorts, Live, Playlists). */
data class YtChannelTab(
    val title: String,
    /** `browseEndpoint.params` from the tab endpoint; pass back to `channel()` to load it. */
    val params: String? = null,
    val selected: Boolean = false,
)

/**
 * Parsed channel page: header info, the available tabs and the selected tab's content.
 * Continuation pages (loaded with the token in [continuation]) carry only content items.
 */
data class YtChannelPage(
    val channelId: String,
    val title: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val handle: String? = null,
    val subscriberText: String? = null,
    val videoCountText: String? = null,
    val description: String? = null,
    val tabs: List<YtChannelTab> = emptyList(),
    val selectedTab: String? = null,
    val videos: List<YtVideoItem> = emptyList(),
    val shorts: List<YtVideoItem> = emptyList(),
    val playlists: List<YtPlaylistItem> = emptyList(),
    val continuation: String? = null,
)

/** Parsed playlist page: header/sidebar info plus the ordered video entries. */
data class YtPlaylistPage(
    val playlistId: String,
    val title: String = "",
    val authorName: String? = null,
    val authorId: String? = null,
    val authorAvatarUrl: String? = null,
    val thumbnailUrl: String? = null,
    val videoCountText: String? = null,
    val viewCountText: String? = null,
    val description: String? = null,
    val videos: List<YtVideoItem> = emptyList(),
    val continuation: String? = null,
)

/** A page of the Shorts feed (search-backed: `browseId=FEshorts` is rejected anonymously). */
data class YtShortsPage(
    val shorts: List<YtVideoItem> = emptyList(),
    val continuation: String? = null,
)
