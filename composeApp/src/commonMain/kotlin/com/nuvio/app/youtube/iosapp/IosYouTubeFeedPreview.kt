package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.youtube.innertube.YtVideoItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/** How long the feed must be still with a card in view before its preview starts. */
private const val IOS_PREVIEW_DWELL_MS = 900L

/** How long a feed preview plays before the card returns to its thumbnail. */
private const val IOS_PREVIEW_LENGTH_MS = 20_000L

/** Highest stream height requested for a feed preview (low resolution keeps data and decode light). */
private const val IOS_PREVIEW_MAX_HEIGHT = 360

/**
 * List item key for a Home shelf card. Regular videos use the "v:" prefix so they are eligible
 * for previews; live/upcoming cards use "x:" so they are never chosen.
 */
internal fun iosHomeVideoKey(shelfIndex: Int, video: YtVideoItem): String =
    "${if (video.isLive || video.isUpcoming) "x" else "v"}:home-$shelfIndex-${video.videoId}"

/** List item key for a Search video row; same "v:" / "x:" convention as [iosHomeVideoKey]. */
internal fun iosSearchVideoKey(video: YtVideoItem): String =
    "${if (video.isLive || video.isUpcoming) "x" else "v"}:search-${video.videoId}"

/** A card that is on screen, for deciding which one should play a preview. */
internal class IosPreviewCandidate(
    val key: String,
    val visibleFraction: Float,
    val fromStart: Float,
)

/** One Home video row's scroll state and its bounds in the root layout, for active-card checks. */
internal class IosHomeRowTracker(val state: LazyListState) {
    var bounds by mutableStateOf(Rect.Zero)
}

/**
 * Key of the card that should preview: the first (top/left-most) card that is mostly in view
 * once scrolling has stopped for a moment. Null while scrolling, when previews are off, or when
 * nothing is mostly in view.
 */
@Composable
internal fun rememberIosActivePreviewKey(
    enabled: Boolean,
    isScrolling: () -> Boolean,
    candidates: () -> List<IosPreviewCandidate>,
): State<String?> = produceState<String?>(initialValue = null, enabled) {
    if (!enabled) {
        value = null
        return@produceState
    }
    snapshotFlow {
        if (isScrolling()) {
            null
        } else {
            candidates().filter { it.visibleFraction >= 0.6f }.minByOrNull { it.fromStart }?.key
        }
    }.distinctUntilChanged().collect { key ->
        value = null
        if (key != null) {
            delay(IOS_PREVIEW_DWELL_MS)
            value = key
        }
    }
}

/**
 * Visible card candidates along the main scroll axis of a list or row. Only keys starting with
 * [keyPrefix] are considered (regular video cards use the "v:" prefix; live/upcoming cards use
 * "x:" and are never previewed).
 */
internal fun LazyListState.iosPreviewCandidates(keyPrefix: String): List<IosPreviewCandidate> {
    val layout = layoutInfo
    val start = layout.viewportStartOffset
    val end = layout.viewportEndOffset
    return layout.visibleItemsInfo.mapNotNull { item ->
        val key = item.key as? String ?: return@mapNotNull null
        if (!key.startsWith(keyPrefix) || item.size <= 0) return@mapNotNull null
        val visible = (minOf(end, item.offset + item.size) - maxOf(start, item.offset)).coerceAtLeast(0)
        IosPreviewCandidate(
            key = key,
            visibleFraction = visible / item.size.toFloat(),
            fromStart = (item.offset - start).toFloat(),
        )
    }
}

/**
 * Home candidates: the video row that is mostly visible vertically (within the Home list's
 * bounds) and topmost, then the first mostly-visible card in that row.
 */
internal fun iosHomePreviewCandidates(
    listBounds: Rect,
    rows: Map<Int, IosHomeRowTracker>,
): List<IosPreviewCandidate> {
    if (listBounds.height <= 0f) return emptyList()
    val visibleRows = rows.entries.mapNotNull { (index, tracker) ->
        val bounds = tracker.bounds
        if (bounds.width <= 0f || bounds.height <= 0f) return@mapNotNull null
        val overlap = (minOf(bounds.bottom, listBounds.bottom) - maxOf(bounds.top, listBounds.top))
            .coerceAtLeast(0f)
        if (overlap / bounds.height < 0.5f) return@mapNotNull null
        index to bounds.top
    }.sortedBy { it.second }
    for ((index, _) in visibleRows) {
        val tracker = rows[index] ?: continue
        val candidates = tracker.state.iosPreviewCandidates("v:home-$index-")
        if (candidates.isNotEmpty()) return candidates
    }
    return emptyList()
}

/**
 * Muted low-resolution preview of [video] drawn over a feed card's thumbnail. Resolves the
 * stream on demand, fades in once MPV is playing, and removes itself after 20 seconds or when
 * the card is no longer the active one (leaving composition destroys the MPV surface).
 */
@Composable
internal fun IosFeedPreview(
    video: YtVideoItem,
    modifier: Modifier = Modifier,
) {
    if (video.videoId.isBlank() || video.isLive || video.isUpcoming) return
    var urls by remember(video.videoId) { mutableStateOf<YtPlaybackUrls?>(null) }
    var finished by remember(video.videoId) { mutableStateOf(false) }
    var showing by remember(video.videoId) { mutableStateOf(false) }

    LaunchedEffect(video.videoId) {
        val resolved = YtPlayerClient.playbackUrls(video.videoId, maxHeight = IOS_PREVIEW_MAX_HEIGHT)
            .getOrNull()
        val isHls = resolved != null && (
            (resolved.hlsUrl != null && resolved.hlsUrl == resolved.videoUrl) ||
                resolved.videoUrl.contains(".m3u8", ignoreCase = true)
            )
        if (resolved != null && resolved.videoUrl.isNotBlank() && !isHls) {
            urls = resolved
        } else {
            finished = true
        }
    }
    LaunchedEffect(video.videoId, urls) {
        if (urls == null) return@LaunchedEffect
        delay(IOS_PREVIEW_LENGTH_MS)
        finished = true
    }

    val ready = urls
    if (finished || ready == null) return
    val controller = remember(video.videoId) {
        OneTubePlayerController().apply { feedPreview = true }
    }
    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = ready.videoUrl,
            // Preview streams are video-only (or muted in the iOS bridge when only a muxed
            // fallback exists), so no audio URL is passed and the audio session is untouched.
            audioUrl = null,
            headers = ready.headers,
            startPositionMs = 0L,
            playWhenReady = true,
            controller = controller,
            clientName = ready.clientName,
            onState = { state ->
                if (state.positionMs > 0L) showing = true
            },
            onEnded = { finished = true },
            modifier = Modifier.fillMaxSize().alpha(if (showing) 1f else 0f),
        )
    }
}
