package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler

/**
 * Local watch history page for the iOS OneTube UI: every video or Short opened on this device,
 * newest first, with per-row remove and a confirmed "Clear" action. Tapping a row opens the
 * regular watch flow through [onOpenEntry].
 */
@Composable
internal fun IosYouTubeHistoryScreen(
    onBack: () -> Unit,
    onOpenEntry: (IosYouTubeHistoryEntry) -> Unit,
    showTopBar: Boolean = true,
) {
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
    var entries by remember { mutableStateOf(IosYouTubeHistory.all()) }
    var confirmClear by remember { mutableStateOf(false) }

    if (showTopBar) {
        PlatformBackHandler(enabled = true) {
            if (confirmClear) confirmClear = false else onBack()
        }
    }

    LaunchedEffect(Unit) {
        entries = IosYouTubeHistory.all()
        IosYouTubeHistory.changes.collect { _ ->
            entries = IosYouTubeHistory.all()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            .then(if (showTopBar) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (showTopBar) IosPageTopBar(
                title = if (entries.isEmpty()) "History" else "History · ${entries.size}",
                onBack = onBack,
                trailing = {
                    if (entries.isNotEmpty()) {
                        IosPillButton(
                            text = "Clear",
                            onClick = { confirmClear = true },
                            icon = Icons.Default.Delete,
                        )
                    }
                },
            )
            if (!showTopBar) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (entries.isEmpty()) "Watch history on this device"
                        else "Watch history on this device \u00B7 ${entries.size}",
                        color = YtIosColors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (entries.isNotEmpty()) {
                        IosPillButton(
                            text = "Clear",
                            onClick = { confirmClear = true },
                            icon = Icons.Default.Delete,
                        )
                    }
                }
            }
            when {
                entries.isEmpty() -> IosEmptyState(
                    title = "No watch history yet",
                    message = "Videos and Shorts you open in OneTube show up here on this device.",
                    modifier = Modifier.fillMaxSize(),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 24.dp),
                ) {
                    items(entries, key = { entry -> entry.videoId }) { entry ->
                        IosHistoryRow(
                            entry = entry,
                            onClick = { onOpenEntry(entry) },
                            onRemove = { IosYouTubeHistory.remove(entry.videoId) },
                        )
                    }
                }
            }
        }
        if (confirmClear) {
            IosClearHistoryConfirm(
                onDismiss = { confirmClear = false },
                onConfirm = {
                    confirmClear = false
                    IosYouTubeHistory.clear()
                },
            )
        }
    }
}

@Composable
private fun IosHistoryRow(
    entry: IosYouTubeHistoryEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val display = rememberDeArrowDisplay(
        videoId = entry.videoId,
        title = entry.title,
        thumbnailUrl = entry.thumbnailUrl ?: youtubeThumbnailUrl(entry.videoId),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onClick),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IosThumbnail(
                url = display.thumbnailUrl,
                modifier = Modifier.width(132.dp).aspectRatio(16f / 9f),
                cornerRadius = 10.dp,
                badgeText = entry.durationText,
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
                if (entry.channelName.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = entry.channelName,
                        color = YtIosColors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val watched = formatHistoryWatchedTime(entry.watchedAtMs)
                if (watched.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = watched,
                        color = YtIosColors.textMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove from history",
                tint = YtIosColors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun IosClearHistoryConfirm(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            // Swallow taps so the list behind the confirm card doesn't react.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(YtIosColors.surface)
                .border(1.dp, YtIosColors.border, RoundedCornerShape(16.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Clear watch history?",
                color = YtIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "This removes every video and Short from your history on this device. It can't be undone.",
                color = YtIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IosPillButton(
                    text = "Cancel",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                IosPillButton(
                    text = "Clear history",
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    accent = true,
                )
            }
        }
    }
}
