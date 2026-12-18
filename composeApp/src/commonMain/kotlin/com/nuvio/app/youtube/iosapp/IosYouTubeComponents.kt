package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.innertube.YtChannelItem
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtVideoItem

/** Dark OneTube palette shared by the iOS OneTube screens. */
internal object YtIosColors {
    val background = Color(0xFF0B0B0F)
    val surface = Color(0xFF17171D)
    val surfaceRaised = Color(0xFF22222B)
    val border = Color(0xFF2C2C36)
    val text = Color(0xFFF5F5F7)
    val textSecondary = Color(0xFFA9A9B8)
    val textMuted = Color(0xFF6E6E7C)
    val accent = Color(0xFFFF0033)
    val badge = Color(0xCC000000)
    val error = Color(0xFFFF6B6B)
}

/** Joins non-blank metadata parts with " · ". */
internal fun ytMetaLine(vararg parts: String?): String =
    parts.mapNotNull { it?.trim()?.takeIf { part -> part.isNotEmpty() } }.joinToString(" · ")

@Composable
internal fun IosLiveBadge(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(YtIosColors.accent)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(4.dp))
        Text(
            text = "LIVE",
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

@Composable
internal fun IosTag(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = YtIosColors.surfaceRaised,
    foreground: Color = YtIosColors.textSecondary,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
        )
    }
}

/** 16:9 (or custom aspect) thumbnail with an optional duration / live / upcoming badge. */
@Composable
internal fun IosThumbnail(
    url: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    badgeText: String? = null,
    isLive: Boolean = false,
    isUpcoming: Boolean = false,
    previewVideo: YtVideoItem? = null,
    previewActive: Boolean = false,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(modifier.clip(shape).background(YtIosColors.surface)) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Default.Videocam,
                contentDescription = null,
                tint = YtIosColors.textMuted,
                modifier = Modifier.size(26.dp).align(Alignment.Center),
            )
        }
        if (previewActive && previewVideo != null && !previewVideo.isLive && !previewVideo.isUpcoming) {
            IosFeedPreview(video = previewVideo, modifier = Modifier.fillMaxSize())
        }
        when {
            isLive -> IosLiveBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp))
            isUpcoming -> IosTag(
                text = "UPCOMING",
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                background = YtIosColors.badge,
                foreground = Color.White,
            )
            !badgeText.isNullOrBlank() -> Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(YtIosColors.badge)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Horizontal Home shelf video card: 16:9 thumbnail, title (2 lines), channel, views/published. */
@Composable
internal fun IosVideoCard(
    video: YtVideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 280.dp,
    previewActive: Boolean = false,
) {
    val display = rememberDeArrowVideo(video)
    Column(
        modifier
            .width(width)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp),
    ) {
        IosThumbnail(
            url = display.thumbnailUrl,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            badgeText = video.durationText,
            isLive = video.isLive,
            isUpcoming = video.isUpcoming,
            previewVideo = video,
            previewActive = previewActive,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = display.title.ifBlank { "Untitled video" },
            color = YtIosColors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (video.channelName.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = video.channelName,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = ytMetaLine(video.viewsText, video.publishedText)
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = YtIosColors.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Vertical 9:16 Shorts card. */
@Composable
internal fun IosShortCard(
    video: YtVideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 148.dp,
) {
    val display = rememberDeArrowVideo(video)
    Column(
        modifier
            .width(width)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp),
    ) {
        IosThumbnail(
            url = display.thumbnailUrl,
            modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f),
            badgeText = video.durationText,
            isLive = video.isLive,
            isUpcoming = video.isUpcoming,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = display.title.ifBlank { "Short" },
            color = YtIosColors.text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (video.channelName.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = video.channelName,
                color = YtIosColors.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val meta = ytMetaLine(video.viewsText)
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = YtIosColors.textMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Vertical list row: 16:9 thumbnail on the left, metadata on the right. */
@Composable
internal fun IosVideoRow(
    video: YtVideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showDescriptionSnippet: Boolean = false,
    onChannelClick: (() -> Unit)? = null,
    previewActive: Boolean = false,
) {
    val display = rememberDeArrowVideo(video)
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosThumbnail(
            url = display.thumbnailUrl,
            modifier = Modifier.width(156.dp).aspectRatio(16f / 9f),
            cornerRadius = 10.dp,
            badgeText = video.durationText,
            isLive = video.isLive,
            isUpcoming = video.isUpcoming,
            previewVideo = video,
            previewActive = previewActive,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = display.title.ifBlank { "Untitled video" },
                color = YtIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (video.channelName.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = video.channelName,
                    color = YtIosColors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (onChannelClick != null) {
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onChannelClick)
                    } else {
                        Modifier
                    },
                )
            }
            val meta = ytMetaLine(video.viewsText, video.publishedText)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = meta,
                    color = YtIosColors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showDescriptionSnippet && !video.descriptionSnippet.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = video.descriptionSnippet,
                    color = YtIosColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun IosChannelCard(
    channel: YtChannelItem,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val clickModifier = if (onClick != null) {
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
    } else {
        Modifier
    }
    Column(
        modifier
            .width(132.dp)
            .then(clickModifier)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(YtIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (!channel.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = channel.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = channel.title.take(1).uppercase().ifBlank { "?" },
                    color = YtIosColors.textSecondary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = channel.title.ifBlank { "Channel" },
            color = YtIosColors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val subtitle = channel.subscriberText?.takeIf { it.isNotBlank() }
            ?: channel.handle?.takeIf { it.isNotBlank() }
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = YtIosColors.textSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun IosPlaylistCard(
    playlist: YtPlaylistItem,
    modifier: Modifier = Modifier,
    width: Dp = 220.dp,
    onClick: (() -> Unit)? = null,
) {
    val clickModifier = if (onClick != null) {
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
    } else {
        Modifier
    }
    Column(
        modifier
            .width(width)
            .then(clickModifier)
            .padding(bottom = 2.dp),
    ) {
        IosThumbnail(
            url = playlist.thumbnailUrl,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            badgeText = playlist.videoCountText,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = playlist.title.ifBlank { "Playlist" },
            color = YtIosColors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = ytMetaLine(playlist.channelName)
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = meta,
                color = YtIosColors.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun IosSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        color = YtIosColors.text,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
    )
}

/** Back bar for channel / playlist sub-pages (matches the watch page's top bar). */
@Composable
internal fun IosPageTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onBack)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = YtIosColors.text,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = "Back",
                color = YtIosColors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title,
            color = YtIosColors.textSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        trailing?.invoke()
    }
}

@Composable
internal fun IosPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val background = if (accent) YtIosColors.accent else YtIosColors.surfaceRaised
    val foreground = if (accent) Color.White else YtIosColors.text
    Row(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (accent) Color.Transparent else YtIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            color = foreground,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Small rounded filter chip: light fill with dark text when selected, raised surface otherwise. */
@Composable
internal fun IosFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) YtIosColors.text else YtIosColors.surface)
            .border(1.dp, if (selected) YtIosColors.text else YtIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) YtIosColors.background else YtIosColors.textSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
internal fun IosLoadingState(
    modifier: Modifier = Modifier,
    label: String = "Loading…",
) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            color = YtIosColors.accent,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp),
        )
        if (label.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = label,
                color = YtIosColors.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun IosEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(YtIosColors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = YtIosColors.textMuted,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            color = YtIosColors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                color = YtIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
        }
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            IosPillButton(
                text = actionText,
                onClick = onAction,
                icon = actionIcon,
            )
        }
    }
}

@Composable
internal fun IosErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Something went wrong",
) {
    IosEmptyState(
        title = title,
        message = message,
        modifier = modifier,
        actionText = "Retry",
        actionIcon = Icons.Default.Refresh,
        onAction = onRetry,
    )
}

/** Compact banner for a failed refresh while stale content is still on screen. */
@Composable
internal fun IosInlineError(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "Retry",
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(YtIosColors.surface)
            .border(1.dp, YtIosColors.border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            color = YtIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f),
        )
        IosPillButton(
            text = retryLabel,
            onClick = onRetry,
            icon = Icons.Default.Refresh,
        )
    }
}

@Composable
internal fun IosInlineLoading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            color = YtIosColors.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            color = YtIosColors.textSecondary,
            fontSize = 12.sp,
        )
    }
}

/** Footer for paginated feeds: loading spinner, retry row, or an end-of-list message. */
@Composable
internal fun IosListFooter(
    loading: Boolean,
    error: String?,
    hasMore: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    endMessage: String? = null,
) {
    when {
        loading -> IosInlineLoading(text = "Loading more…", modifier = modifier)
        error != null -> Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = error,
                color = YtIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            IosPillButton(
                text = "Retry",
                onClick = onRetry,
                icon = Icons.Default.Refresh,
            )
        }
        !hasMore && endMessage != null -> Box(
            modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = endMessage,
                color = YtIosColors.textMuted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
        else -> Spacer(modifier.height(16.dp))
    }
}

/** Home row of videos started but not finished, with the watched bar on each card. */
@Composable
internal fun IosContinueWatchingRow(
    entries: List<YouTubeProgress.YouTubeContinueEntry>,
    onOpen: (YouTubeProgress.YouTubeContinueEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        IosSectionHeader(title = "Continue watching")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries, key = { entry -> "continue-${entry.videoId}" }) { entry ->
                IosContinueWatchingCard(
                    entry = entry,
                    onClick = { onOpen(entry) },
                )
            }
        }
    }
}

@Composable
private fun IosContinueWatchingCard(
    entry: YouTubeProgress.YouTubeContinueEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val display = rememberDeArrowDisplay(
        videoId = entry.videoId,
        title = entry.title,
        thumbnailUrl = entry.poster,
    )
    val fraction = if (entry.durationMs > 0L) {
        (entry.positionMs.toDouble() / entry.durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMs = (entry.durationMs - entry.positionMs).coerceAtLeast(0L)
    Column(
        modifier
            .width(220.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp),
    ) {
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(YtIosColors.surface)) {
            if (!display.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = display.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = YtIosColors.textMuted,
                    modifier = Modifier.size(26.dp).align(Alignment.Center),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color.Black.copy(alpha = 0.5f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(4.dp)
                        .background(YtIosColors.accent),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = display.title.ifBlank { "Untitled video" },
            color = YtIosColors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.durationMs > 0L) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = "${ytFormatTime(remainingMs)} left",
                color = YtIosColors.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
