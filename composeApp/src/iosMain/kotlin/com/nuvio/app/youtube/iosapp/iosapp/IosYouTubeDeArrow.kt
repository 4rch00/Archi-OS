package com.nuvio.app.youtube.iosapp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.nuvio.app.youtube.YouTubeDeArrowRepository
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.innertube.YtVideoItem

/** What an iOS OneTube surface should render after DeArrow: the community values when available. */
internal data class IosDeArrowDisplay(
    val title: String,
    val thumbnailUrl: String?,
)

/**
 * Resolves DeArrow branding for [videoId] and returns the title/thumbnail to render.
 *
 * The original [title] and [thumbnailUrl] are returned straight away and the community values swap
 * in once the shared [YouTubeDeArrowRepository] answers, so layout never waits on the network.
 * Reads the repository's settings revision, so toggling DeArrow titles/thumbnails in the settings
 * sheet re-applies (or drops) branding on already-composed cards. Both settings off, a blank or
 * unusable id, or [enabled] false (live/upcoming videos) skip the lookup entirely and show the
 * originals. A DeArrow title that is blank or identical to [title], and a blank thumbnail URL, are
 * ignored.
 */
@Composable
internal fun rememberDeArrowDisplay(
    videoId: String?,
    title: String,
    thumbnailUrl: String?,
    enabled: Boolean = true,
): IosDeArrowDisplay {
    val revision = YouTubeDeArrowRepository.settingsRevision.value
    val titlesOn = remember(revision) { YouTubeSettings.deArrowTitles() }
    val thumbnailsOn = remember(revision) { YouTubeSettings.deArrowThumbnails() }
    val id = videoId?.trim().orEmpty()
    val active = enabled && id.isNotEmpty() && (titlesOn || thumbnailsOn)

    LaunchedEffect(id, active) {
        if (active) YouTubeDeArrowRepository.request(id)
    }

    val branding = if (active) YouTubeDeArrowRepository.brandingFor(id) else null
    val resolvedTitle = branding?.title
        ?.takeIf { titlesOn && it.isNotBlank() && it != title }
        ?: title
    val resolvedThumbnail = branding?.thumbnailUrl
        ?.takeIf { thumbnailsOn && it.isNotBlank() }
        ?: thumbnailUrl
    return IosDeArrowDisplay(title = resolvedTitle, thumbnailUrl = resolvedThumbnail)
}

/**
 * [rememberDeArrowDisplay] for a feed/card item. Live and upcoming videos are left untouched (they
 * have no community branding to pick from).
 */
@Composable
internal fun rememberDeArrowVideo(video: YtVideoItem): IosDeArrowDisplay =
    rememberDeArrowDisplay(
        videoId = video.videoId,
        title = video.title,
        thumbnailUrl = video.thumbnailUrl,
        enabled = !video.isLive && !video.isUpcoming,
    )
