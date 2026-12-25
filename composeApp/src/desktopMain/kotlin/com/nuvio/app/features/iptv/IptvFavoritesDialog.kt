package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar

private val FavoriteRowHeight = 46.dp
/** "Add all" is offered up to here, so one click never stars a whole provider. */
private const val MaxAddAll = 300

/**
 * Choose favourites from a list: groups on the left, their channels in the middle (a click adds or
 * removes one, Shift+click a whole range), your favourites in their order on the right. Nothing is
 * saved until Save.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun IptvFavoritesDialog(
    /** The channels to choose from, each only once. */
    channels: List<LiveChannel>,
    groups: List<String>,
    groupNames: Map<String, String>,
    /** The favourites now, in their order. They can hold channels that [channels] hides. */
    current: List<LiveChannel>,
    onDismiss: () -> Unit,
    onSave: (List<LiveChannel>) -> Unit,
) {
    // The list can still grow while the dialog is open (sources loading); the choice stays.
    var chosen by remember { mutableStateOf(current) }
    var group by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var anchor by remember { mutableStateOf<String?>(null) }
    val chosenKeys = remember(chosen) { chosen.mapTo(HashSet()) { it.key } }
    val chosenPerGroup = remember(chosen) { chosen.groupingBy { it.group }.eachCount() }
    val shown = remember(channels, group, query) {
        val words = query.trim().split(' ').filter(String::isNotBlank)
        channels.filter { c ->
            // A search looks through every group, as in the rest of Live TV.
            if (words.isEmpty()) group == null || c.group == group
            else words.all { c.name.contains(it, ignoreCase = true) || c.group.contains(it, ignoreCase = true) }
        }
    }
    val channelState = rememberLazyListState()
    LaunchedEffect(group, query) {
        channelState.scrollToItem(0)
        anchor = null
    }
    val windowInfo = LocalWindowInfo.current

    fun click(channel: LiveChannel) {
        val from = shown.indexOfFirst { it.key == anchor }
        val to = shown.indexOfFirst { it.key == channel.key }
        val add = channel.key !in chosenKeys
        val touched = if (windowInfo.keyboardModifiers.isShiftPressed && from >= 0 && to >= 0) {
            shown.subList(minOf(from, to), maxOf(from, to) + 1)
        } else {
            listOf(channel)
        }
        chosen = IptvFavoriteChoice.set(chosen, touched, add)
        anchor = channel.key
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = IptvPanel,
            contentColor = IptvText,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.padding(24.dp).sizeIn(maxWidth = 1180.dp, maxHeight = 800.dp).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Edit favorites", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Click a channel to add or remove it. Shift+click selects everything in between.",
                            fontSize = 11.5.sp,
                            color = IptvMuted,
                        )
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("Search all channels", fontSize = 12.5.sp, color = IptvMuted) },
                        textStyle = TextStyle(fontSize = 13.sp, color = IptvText),
                        modifier = Modifier.width(300.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Groups
                    Pane(Modifier.weight(0.8f), "Groups") { state ->
                        LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
                            item {
                                GroupRow("All channels", 0, group == null && query.isBlank()) { group = null; query = "" }
                            }
                            items(groups) { title ->
                                GroupRow(
                                    groupNames[title] ?: title,
                                    chosenPerGroup[title] ?: 0,
                                    group == title && query.isBlank(),
                                ) { group = title; query = "" }
                            }
                        }
                    }
                    // Channels
                    Pane(
                        Modifier.weight(1.3f),
                        "${shown.size} channels",
                        state = channelState,
                        action = {
                            val missing = shown.count { it.key !in chosenKeys }
                            if (missing in 1..MaxAddAll) {
                                SmallAction("Add all $missing") { chosen = IptvFavoriteChoice.set(chosen, shown, true) }
                            } else if (missing == 0 && shown.isNotEmpty()) {
                                SmallAction("Remove all") { chosen = IptvFavoriteChoice.set(chosen, shown, false) }
                            }
                        },
                    ) { state ->
                        LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
                            items(shown, key = { it.key }) { channel ->
                                ChannelRow(
                                    channel,
                                    groupNames[channel.group] ?: channel.group,
                                    channel.key in chosenKeys,
                                ) { click(channel) }
                            }
                            if (shown.isEmpty()) {
                                item { Hint(if (channels.isEmpty()) "The channels are still loading." else "No channel found.") }
                            }
                        }
                    }
                    // Your favourites
                    Pane(
                        Modifier.weight(1.1f),
                        "Your favorites · ${chosen.size}",
                        action = {
                            if (chosen.size > 1) {
                                SmallAction("Sort A–Z") { chosen = chosen.sortedBy { it.name.lowercase() } }
                            }
                        },
                    ) { state ->
                        ChosenList(chosen, state) { chosen = it }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Drag ≡ to change the order.",
                        fontSize = 11.5.sp,
                        color = IptvMuted,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text("Cancel", color = IptvMuted) }
                    TextButton(onClick = { onSave(chosen) }) {
                        Text("Save", color = IptvText, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** Changes to the list of chosen channels, apart from the dialog so they can be tested. */
internal object IptvFavoriteChoice {
    /** Adds [touched] at the end (those already chosen keep their place) or takes them out. */
    fun set(chosen: List<LiveChannel>, touched: List<LiveChannel>, add: Boolean): List<LiveChannel> {
        if (!add) {
            val gone = touched.mapTo(HashSet()) { it.key }
            return chosen.filterNot { it.key in gone }
        }
        return (chosen + touched).distinctBy { it.key }
    }

    fun move(chosen: List<LiveChannel>, from: Int, to: Int): List<LiveChannel> {
        if (from !in chosen.indices || to !in chosen.indices || from == to) return chosen
        return chosen.toMutableList().apply { add(to, removeAt(from)) }
    }
}

@Composable
private fun ChosenList(
    chosen: List<LiveChannel>,
    state: LazyListState,
    onChange: (List<LiveChannel>) -> Unit,
) {
    val step = with(LocalDensity.current) { FavoriteRowHeight.toPx() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val latest by androidx.compose.runtime.rememberUpdatedState(chosen)
    val latestChange by androidx.compose.runtime.rememberUpdatedState(onChange)

    LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
        items(chosen, key = { it.key }) { channel ->
            val dragging = dragKey == channel.key
            Row(
                Modifier.then(if (dragging) Modifier else Modifier.animateItem())
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                    .fillMaxWidth().height(FavoriteRowHeight)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (dragging) Color(0xFF34343C) else Color.Transparent),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(34.dp).pointerInput(channel.key) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragKey = channel.key
                                dragOffset = 0f
                            },
                            onDragEnd = { dragKey = null },
                            onDragCancel = { dragKey = null },
                        ) { change, amount ->
                            change.consume()
                            dragOffset += amount
                            // The row trades places with each neighbour it passes the middle of.
                            val steps = (dragOffset / step).let { if (it >= 0) (it + 0.5f).toInt() else (it - 0.5f).toInt() }
                            if (steps != 0) {
                                val list = latest
                                val from = list.indexOfFirst { it.key == channel.key }
                                val to = (from + steps).coerceIn(0, list.lastIndex)
                                if (from >= 0 && to != from) {
                                    latestChange(IptvFavoriteChoice.move(list, from, to))
                                    dragOffset -= (to - from) * step
                                }
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.DragHandle, contentDescription = "Drag to move", tint = IptvMuted, modifier = Modifier.size(18.dp))
                }
                ChannelLogo(channel.name, channel.logo, 28.dp)
                Spacer(Modifier.width(9.dp))
                Text(
                    channel.name,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onChange(IptvFavoriteChoice.move(chosen, chosen.indexOfFirst { it.key == channel.key }, 0)) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.VerticalAlignTop, contentDescription = "Move to top", tint = IptvMuted, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = { onChange(IptvFavoriteChoice.set(chosen, listOf(channel), false)) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove", tint = IptvMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (chosen.isEmpty()) item { Hint("No favorites yet. Click channels in the middle to add them.") }
    }
}

@Composable
private fun Pane(
    modifier: Modifier,
    title: String,
    state: LazyListState = rememberLazyListState(),
    action: @Composable () -> Unit = {},
    content: @Composable (LazyListState) -> Unit,
) {
    Column(modifier.fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = IptvMuted, modifier = Modifier.weight(1f))
            action()
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(IptvRaised).padding(6.dp),
        ) {
            content(state)
            NuvioDesktopVerticalScrollbar(state = state, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun GroupRow(label: String, chosen: Int, active: Boolean, onClick: () -> Unit) {
    PickRow(active, 34, onClick) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (chosen > 0) Text("★ $chosen", fontSize = 10.5.sp, color = IptvStar)
    }
}

@Composable
private fun ChannelRow(channel: LiveChannel, group: String, chosen: Boolean, onClick: () -> Unit) {
    PickRow(chosen, 46, onClick) {
        Icon(
            if (chosen) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = if (chosen) "Chosen" else "Not chosen",
            tint = if (chosen) IptvStar else IptvMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(9.dp))
        ChannelLogo(channel.name, channel.logo, 28.dp)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(channel.name, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "$group · ${channel.sourceName}",
                fontSize = 10.sp,
                color = IptvMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PickRow(
    active: Boolean,
    height: Int,
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(height.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered) Color(0x24FFFFFF) else if (active) Color(0x14FFFFFF) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun SmallAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 11.5.sp,
        color = IptvText,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = IptvMuted, modifier = Modifier.padding(16.dp))
}
