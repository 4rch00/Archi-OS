package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import kotlin.math.roundToInt

/**
 * The left rail: built-in views, then each playlist with its categories nested underneath, and a
 * pinned footer for managing playlists.
 *
 * The hierarchy and its ordering live in [playlistRailItems] so they can be tested without a UI.
 * Edit mode (the button at the top of the rail) shows a rename pencil and a drag handle on each
 * category. Dragging a category moves it among its own playlist's categories; the new place becomes
 * "Your order", which the TVs share. The rows slide into place as the dragged one passes them.
 */
@Composable
internal fun IptvPlaylistRail(
    items: List<PlaylistRailItem>,
    selectedGroup: String,
    width: Dp,
    iconOnly: Boolean,
    sourceCount: Int,
    showCounts: Boolean,
    onSelectGroup: (String) -> Unit,
    onSelectSource: (String) -> Unit,
    onToggleSource: (String) -> Unit,
    onManageSources: () -> Unit,
    onEditFavorites: () -> Unit = {},
    groupNames: Map<String, String> = emptyMap(),
    onRenameGroup: (String, String?) -> Unit = { _, _ -> },
    onMoveGroup: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val gapPx = with(density) { 1.dp.toPx() }
    val latestMove by rememberUpdatedState(onMoveGroup)
    var editing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var rowHeightPx by remember { mutableStateOf(0f) }

    // The category being dragged and its sibling categories (the same playlist, in list order).
    val stepPx = rowHeightPx + gapPx
    val dragged = items.firstOrNull { it.key == dragKey } as? PlaylistRailItem.Category
    val siblingIndexes = dragged?.let { d ->
        items.indices.filter { i -> (items[i] as? PlaylistRailItem.Category)?.sourceId == d.sourceId }
    }.orEmpty()
    val contiguous = siblingIndexes.isNotEmpty() &&
        siblingIndexes.last() - siblingIndexes.first() == siblingIndexes.size - 1
    val siblings = siblingIndexes.map { items[it] as PlaylistRailItem.Category }
    val fromIndex = siblings.indexOfFirst { it.key == dragKey }
    val toIndex = if (dragged == null || !contiguous || fromIndex < 0 || stepPx <= 0f) {
        fromIndex
    } else {
        (fromIndex + (dragOffset / stepPx).roundToInt()).coerceIn(0, siblings.lastIndex)
    }
    val moving = dragged != null && contiguous && fromIndex >= 0 && toIndex >= 0 && toIndex != fromIndex
    // How far the dragged row has already moved in the list; its own translation makes up the rest.
    val shiftPx = if (moving) (toIndex - fromIndex) * stepPx else 0f

    // While dragging, the playlist's categories are shown in the order they would land.
    val displayItems = if (!moving) {
        items
    } else {
        val reordered = siblings.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)
        val first = siblingIndexes.first()
        items.toMutableList().also { list ->
            reordered.forEachIndexed { i, category -> list[first + i] = category }
        }
    }

    // Drop: the category takes the place the preview showed. onMoveGroup puts it right after the
    // target when moving down and right before it when moving up, which matches the preview.
    val drop = {
        if (moving && dragged != null) latestMove(dragged.group, siblings[toIndex].group)
        dragKey = null
        dragOffset = 0f
    }
    val latestDrop by rememberUpdatedState(drop)

    Column(modifier.width(width).fillMaxHeight().background(IptvSidebar)) {
        if (!iconOnly) {
            // The edit switch sits at the top, out of the way, so the rows stay clean until you want them.
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onEditFavorites,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.height(24.dp),
                ) {
                    Text("★ Edit favorites", fontSize = 11.sp, color = IptvStar, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        editing = !editing
                        dragKey = null
                        dragOffset = 0f
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.height(24.dp),
                ) {
                    Text(
                        if (editing) "Done" else "✎ Edit",
                        fontSize = 11.sp,
                        color = if (editing) IptvAccent else IptvMuted,
                    )
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 8.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                items(displayItems, key = { it.key }) { item ->
                    when (item) {
                        is PlaylistRailItem.BuiltIn -> RailRow(
                            label = builtInLabel(item.group, iconOnly),
                            count = item.count,
                            active = selectedGroup == item.group,
                            indent = false,
                            showCount = showCounts,
                            iconOnly = iconOnly,
                            onClick = { onSelectGroup(item.group) },
                        )
                        is PlaylistRailItem.Playlist -> RailRow(
                            label = item.name,
                            count = item.count,
                            // A playlist header highlights only while one of its own
                            // categories is the current filter.
                            active = item.sourceId in items
                                .filterIsInstance<PlaylistRailItem.Category>()
                                .filter { it.group == selectedGroup }
                                .map { it.sourceId },
                            indent = false,
                            showCount = showCounts,
                            iconOnly = iconOnly,
                            chevronExpanded = !item.collapsed,
                            boldLabel = true,
                            onClick = { onSelectSource(item.sourceId) },
                            onChevron = { onToggleSource(item.sourceId) },
                        )
                        is PlaylistRailItem.Category -> {
                            val isDragging = dragKey == item.key
                            RailRow(
                                label = groupNames[item.group] ?: item.group,
                                count = item.count,
                                // A category row is active when it is the current group filter.
                                active = selectedGroup == item.group,
                                indent = true,
                                showCount = showCounts,
                                iconOnly = iconOnly,
                                onClick = { onSelectGroup(item.group) },
                                editing = editing && !iconOnly,
                                dragging = isDragging,
                                onRename = { renaming = item.group },
                                dragOffsetPx = if (isDragging) dragOffset - shiftPx else 0f,
                                onMeasured = { rowHeightPx = it },
                                // The dragged row follows the finger; its neighbours slide out of its way.
                                placement = if (isDragging) Modifier else Modifier.animateItem(),
                                dragHandle = if (editing && !iconOnly) {
                                    Modifier.pointerInput(item.key) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                dragKey = item.key
                                                dragOffset = 0f
                                            },
                                            onVerticalDrag = { change, amount ->
                                                change.consume()
                                                dragOffset += amount
                                            },
                                            onDragEnd = { latestDrop() },
                                            onDragCancel = {
                                                dragKey = null
                                                dragOffset = 0f
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
            NuvioDesktopVerticalScrollbar(
                state = listState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }

        // Pinned so "Manage" is never buried under a long playlist list.
        Row(
            Modifier.fillMaxWidth().height(1.dp).background(IptvBorderSoft),
        ) {}
        if (iconOnly) {
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                TextButton(onClick = onManageSources) {
                    Text("⚙", fontSize = 15.sp, color = IptvMuted)
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$sourceCount source${if (sourceCount == 1) "" else "s"}",
                    fontSize = 10.5.sp,
                    color = IptvDim,
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onManageSources,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.height(26.dp),
                ) {
                    Text("Manage", fontSize = 11.5.sp, color = IptvMuted)
                }
            }
        }
    }

    renaming?.let { original ->
        var text by remember(original) { mutableStateOf(groupNames[original] ?: original) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename group") },
            text = {
                Column {
                    Text(
                        "The new name shows in this list. Clear it to go back to \"$original\".",
                        fontSize = 12.sp,
                        color = IptvMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = text.trim()
                    onRenameGroup(original, name.takeIf { it.isNotBlank() && it != original })
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun RailRow(
    label: String,
    count: Int,
    active: Boolean,
    indent: Boolean,
    showCount: Boolean,
    iconOnly: Boolean,
    // Null for rows without a chevron; otherwise whether the playlist is expanded.
    chevronExpanded: Boolean? = null,
    // Playlist headers are always bold so they stand apart from categories.
    boldLabel: Boolean = false,
    onClick: () -> Unit,
    onChevron: (() -> Unit)? = null,
    editing: Boolean = false,
    dragging: Boolean = false,
    onRename: (() -> Unit)? = null,
    dragHandle: Modifier? = null,
    dragOffsetPx: Float = 0f,
    onMeasured: ((Float) -> Unit)? = null,
    placement: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth()
            .then(placement)
            .zIndex(if (dragging) 1f else 0f)
            .onSizeChanged { onMeasured?.invoke(it.height.toFloat()) }
            .padding(start = if (indent) 14.dp else 6.dp, end = 6.dp)
            .graphicsLayer { translationY = dragOffsetPx }
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    dragging -> androidx.compose.ui.graphics.Color(0x3DFFFFFF)
                    active -> IptvAccent.copy(alpha = 0.26f)
                    hovered -> androidx.compose.ui.graphics.Color(0x1AFFFFFF)
                    else -> androidx.compose.ui.graphics.Color.Transparent
                },
            )
            .then(
                if (active) {
                    Modifier.border(
                        1.dp,
                        IptvAccent.copy(alpha = 0.85f),
                        RoundedCornerShape(8.dp),
                    )
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = if (iconOnly) 11.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Solid accent bar: the clearest possible "this one" marker in a long list.
        Box(
            Modifier.width(3.dp)
                .height(if (iconOnly) 18.dp else 16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (active) IptvAccent else androidx.compose.ui.graphics.Color.Transparent),
        )
        Spacer(Modifier.width(5.dp))
        if (chevronExpanded != null) {
            // A drawn arrow, pointing down when the playlist is open and right when it is closed.
            Box(
                Modifier.size(22.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (chevronExpanded) IptvAccent.copy(alpha = 0.22f) else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { (onChevron ?: onClick)() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (chevronExpanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                    contentDescription = if (chevronExpanded) "Collapse playlist" else "Expand playlist",
                    tint = if (chevronExpanded) IptvAccent else IptvMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Text(
            if (iconOnly) initialsOf(label) else label,
            fontSize = if (indent) 11.5.sp else 12.5.sp,
            fontWeight = if (active || boldLabel) FontWeight.Bold else FontWeight.Normal,
            color = when {
                active -> IptvText
                hovered -> IptvText
                else -> IptvText.copy(alpha = 0.78f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showCount && !iconOnly) {
            Text(
                compactCountLabel(count),
                fontSize = 10.sp,
                color = if (active) androidx.compose.ui.graphics.Color(0xFFFFB3C2) else IptvDim,
            )
        }
        if (editing && onRename != null) {
            Box(
                Modifier.clip(RoundedCornerShape(4.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRename,
                    )
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text("✎", fontSize = 11.sp, color = IptvDim)
            }
        }
        if (editing && dragHandle != null) {
            Box(dragHandle.padding(horizontal = 4.dp, vertical = 1.dp)) {
                Text("≡", fontSize = 13.sp, color = IptvDim)
            }
        }
    }
}

private fun builtInLabel(group: String, iconOnly: Boolean): String {
    val full = when (group) {
        "Favorites" -> "Favorites"
        "Recent" -> "Recently viewed"
        "All" -> "All channels"
        else -> group
    }
    return full
}

/** Two characters is enough to tell categories apart in the collapsed rail. */
private fun initialsOf(label: String): String =
    label.split(' ').filter(String::isNotBlank).take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
        .ifBlank { label.take(2) }

private fun compactCountLabel(count: Int): String = when {
    count >= 10_000 -> "${count / 1_000}k"
    count >= 1_000 -> "${count / 100 / 10.0}k"
    else -> "$count"
}
