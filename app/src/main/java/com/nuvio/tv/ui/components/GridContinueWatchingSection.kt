package com.nuvio.tv.ui.components

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import com.nuvio.tv.ui.screens.home.continueWatchingItemKey

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import kotlin.math.abs

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun GridContinueWatchingSection(
    items: List<ContinueWatchingItem>,
    onItemClick: (ContinueWatchingItem) -> Unit,
    onDetailsClick: (ContinueWatchingItem) -> Unit = onItemClick,
    onRemoveItem: (ContinueWatchingItem) -> Unit,
    onStartFromBeginning: (ContinueWatchingItem) -> Unit = {},
    showManualPlayOption: Boolean = false,
    onPlayManually: (ContinueWatchingItem) -> Unit = {},
    onMarkWatched: (ContinueWatchingItem) -> Unit = {},
    modifier: Modifier = Modifier,
    title: String? = null,
    showLiveTvHint: Boolean = true,
    showOptionsMenu: Boolean = true,
    fullWidth: Dp = Dp.Unspecified,
    focusedItemIndex: Int = -1,
    lastFocusedIndex: MutableIntState = remember { mutableIntStateOf(-1) },
    focusRequesters: MutableMap<Int, FocusRequester> = remember { mutableMapOf() },
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = (lastFocusedIndex.intValue - 1).coerceAtLeast(0)
    ),
    onItemFocused: (Int) -> Unit = {},
    rowFocusRequester: FocusRequester = remember { FocusRequester() },
    blurUnwatchedEpisodes: Boolean = false,
    useEpisodeThumbnails: Boolean = true,
    cardStyle: ContinueWatchingCardStyle = ContinueWatchingCardStyle.CARD,
    cornerRadius: Dp = NuvioTheme.radii.md,
    posterCardWidth: Dp? = null,
    posterCardHeight: Dp? = null,
    isUpcomingSection: Boolean = false,
    /** False for a row whose cards have no details page (YouTube videos). */
    showDetailsOption: Boolean = true,
    rowAlignmentKey: String? = null,
    rowFirstItemKeys: MutableMap<String, String?>? = null
) {
    if (items.isEmpty()) return
    val upcomingWidthScale = rememberUpcomingHomeRowScale()

    var optionsItem by remember { mutableStateOf<ContinueWatchingItem?>(null) }
    var lastRequestedFocusIndex by remember { mutableIntStateOf(-1) }
    var pendingFocusIndex by remember { mutableStateOf<Int?>(null) }
    var rowHasFocus by remember { mutableStateOf(false) }

    // Same shifted-row fix as the other Continue Watching rows: a changed first item anchors
    // the scroll state, leaving the row shifted left while it is not focused (issue #91).
    val firstItemKey = items.firstOrNull()?.let { continueWatchingItemKey(it) }
    val localFirstItemKeys = remember { mutableMapOf<String, String?>() }
    val alignmentMap = rowFirstItemKeys ?: localFirstItemKeys
    val alignmentKey = rowAlignmentKey ?: "cw:${title ?: "continue_watching"}"
    val focusRestorePending = focusedItemIndex >= 0 && focusedItemIndex < items.size &&
        lastRequestedFocusIndex != focusedItemIndex
    LaunchedEffect(alignmentKey, firstItemKey, rowHasFocus, focusRestorePending, items.isNotEmpty()) {
        if (firstItemKey == null || items.isEmpty()) return@LaunchedEffect
        val previous = alignmentMap[alignmentKey]
        if (previous == null) {
            alignmentMap[alignmentKey] = firstItemKey
            return@LaunchedEffect
        }
        if (shouldResetHomeRowToStart(
                previousAlignedFirstKey = previous,
                currentFirstKey = firstItemKey,
                hasFocus = rowHasFocus,
                focusRestorePending = focusRestorePending,
                hasItems = items.isNotEmpty()
            )
        ) {
            runCatching { listState.scrollToItem(0) }
            alignmentMap[alignmentKey] = firstItemKey
        }
    }

    LaunchedEffect(focusedItemIndex) {
        if (focusedItemIndex >= 0 && focusedItemIndex < items.size) {
            if (lastRequestedFocusIndex == focusedItemIndex) return@LaunchedEffect
            var focused = false
            for (attempt in 0 until 3) {
                withFrameNanos { }
                val requester = focusRequesters[focusedItemIndex] ?: continue
                focused = runCatching { requester.requestFocus() }.isSuccess
                if (focused) break
            }
            if (focused) {
                lastRequestedFocusIndex = focusedItemIndex
            }
        } else {
            lastRequestedFocusIndex = -1
        }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = NuvioTheme.spacing.xl, bottom = NuvioTheme.spacing.md)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title ?: stringResource(R.string.continue_watching),
                        style = MaterialTheme.typography.headlineMedium,
                        color = NuvioTheme.colors.TextPrimary
                    )
                    // Live TV fork: "Live TV ▲" hint when this is the top row.
                    if (showLiveTvHint) com.nuvio.tv.livetv.home.LiveTvHomeHint()
                }
            }
        }

        LazyRow(
            state = listState,
            modifier = Modifier
                .then(
                    if (fullWidth != Dp.Unspecified)
                        Modifier.requiredWidth(fullWidth)
                    else
                        Modifier.fillMaxWidth()
                )
                .focusRequester(rowFocusRequester)
                .onFocusChanged { rowHasFocus = it.hasFocus }
                .focusRestorer {
                    // Take the remembered card when it is on screen, otherwise the nearest one
                    // that is, the way the classic row does it. Falling back to whichever
                    // requester was registered first can hand focus to a card that is not
                    // composed, and focus then lands wherever the directional search goes.
                    val visible = listState.layoutInfo.visibleItemsInfo
                        .map { it.index }
                        .filter { it in items.indices }
                    val remembered = lastFocusedIndex.intValue
                    val idx = remembered.takeIf { it in visible }
                        ?: visible.minByOrNull { abs(it - remembered) }
                    idx?.let { focusRequesters[it] }
                        ?: FocusRequester.Default
                }
                .focusGroup(),
            contentPadding = PaddingValues(horizontal = 36.dp, vertical = NuvioTheme.spacing.none),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            itemsIndexed(
                items = items,
                key = { _, item -> continueWatchingItemKey(item) }
            ) { index, progress ->
                val requester = focusRequesters.getOrPut(index) { FocusRequester() }
                val focusModifier = Modifier.focusRequester(requester)
                val stableOnClick = remember(progress) { { onItemClick(progress) } }
                val stableOnLongPress = remember(progress, showOptionsMenu) {
                    { if (showOptionsMenu) optionsItem = progress }
                }
                var isCardFocused by remember { mutableStateOf(false) }

                ContinueWatchingCard(
                    item = progress,
                    onClick = stableOnClick,
                    onLongPress = stableOnLongPress,
                    blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                    useEpisodeThumbnails = useEpisodeThumbnails,
                    cardStyle = cardStyle,
                    cornerRadius = cornerRadius,
                    isFocused = isCardFocused,
                    isUpcomingCard = isUpcomingSection,
                    modifier = focusModifier
                        .onFocusChanged { focusState ->
                            isCardFocused = focusState.isFocused
                            if (focusState.isFocused) {
                                if (lastFocusedIndex.intValue != index) {
                                    lastFocusedIndex.intValue = index
                                }
                                onItemFocused(index)
                            }
                        },
                    cardWidth = when {
                        isUpcomingSection -> UPCOMING_SCHEDULE_CARD_WIDTH * upcomingWidthScale
                        cardStyle == ContinueWatchingCardStyle.POSTER -> posterCardWidth ?: posterCardHeight?.let { it * (2f / 3f) } ?: 120.dp
                        cardStyle == ContinueWatchingCardStyle.WIDE -> 320.dp
                        else -> 220.dp
                    },
                    imageHeight = when {
                        isUpcomingSection -> 124.dp
                        cardStyle == ContinueWatchingCardStyle.POSTER -> posterCardHeight ?: posterCardWidth?.let { it * 1.5f } ?: 180.dp
                        cardStyle == ContinueWatchingCardStyle.WIDE -> 128.dp
                        else -> 124.dp
                    }
                )
            }
        }
    }

    val menuItem = optionsItem
    if (menuItem != null) {
        ContinueWatchingOptionsDialog(
            item = menuItem,
            onDismiss = { optionsItem = null },
            onRemove = {
                val targetIndex = if (items.size <= 1) null else minOf(lastFocusedIndex.intValue, items.size - 2)
                pendingFocusIndex = targetIndex
                onRemoveItem(menuItem)
                optionsItem = null
            },
            onDetails = {
                onDetailsClick(menuItem)
                optionsItem = null
            },
            onStartFromBeginning = {
                onStartFromBeginning(menuItem)
                optionsItem = null
            },
            showPlayManually = showManualPlayOption,
            onPlayManually = {
                onPlayManually(menuItem)
                optionsItem = null
            },
            onMarkWatched = {
                pendingFocusIndex = if (items.size <= 1) null else minOf(lastFocusedIndex.intValue, items.lastIndex)
                onMarkWatched(menuItem)
                optionsItem = null
            },
            showDetails = showDetailsOption
        )
    }

    LaunchedEffect(items.size, pendingFocusIndex) {
        val target = pendingFocusIndex
        if (target != null && target >= 0) {
            val requester = focusRequesters[target]
            if (requester != null) {
                var focused = false
                for (attempt in 0 until 3) {
                    withFrameNanos { }
                    focused = runCatching { requester.requestFocus() }.isSuccess
                    if (focused) break
                }
                if (focused) {
                    lastRequestedFocusIndex = target
                }
            }
            pendingFocusIndex = null
        }
    }
}
