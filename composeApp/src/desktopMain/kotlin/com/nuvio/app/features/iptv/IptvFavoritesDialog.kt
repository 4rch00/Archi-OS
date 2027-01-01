package com.nuvio.app.features.iptv

import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.itemsIndexed
import com.nuvio.app.core.i18n.tr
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Remove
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
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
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
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val FavoriteRowHeight = 46.dp

/**
 * Choose favourites from a list: groups on the left, their channels in the middle (a click adds or
 * removes one, Shift+click a whole range, + on a group the whole group), your favourites in their
 * order on the right, where several can be marked and moved together. Nothing is saved until Save.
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
    /** The first profile's name and favourites, for one that has none of its own yet. */
    others: Pair<String, List<LiveChannel>>? = null,
) {
    // The list can still grow while the dialog is open (sources loading); the choice stays.
    var chosen by remember { mutableStateOf(current) }
    var group by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var anchor by remember { mutableStateOf<String?>(null) }
    /** Marked on the right, to be moved or removed together. */
    var marked by remember { mutableStateOf(emptySet<String>()) }
    val chosenKeys = remember(chosen) { chosen.mapTo(HashSet()) { it.key } }
    val chosenPerGroup = remember(chosen) { chosen.groupingBy { it.group }.eachCount() }
    val perGroup = remember(channels) { channels.groupBy { it.group } }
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
                        Text(stringResource(Res.string.browser_edit_favorites), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                        Text(
                            stringResource(Res.string.favorites_hint),
                            fontSize = 11.5.sp,
                            color = IptvMuted,
                        )
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(Res.string.live_search_hint), fontSize = 12.5.sp, color = IptvMuted) },
                        textStyle = TextStyle(fontSize = 13.sp, color = IptvText),
                        modifier = Modifier.width(300.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Groups
                    Pane(Modifier.weight(0.8f), stringResource(Res.string.favorites_groups)) { state ->
                        LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
                            item {
                                GroupRow(stringResource(Res.string.live_all_channels), 0, group == null && query.isBlank()) { group = null; query = "" }
                            }
                            items(groups) { title ->
                                val own = perGroup[title].orEmpty()
                                val complete = own.isNotEmpty() && own.all { it.key in chosenKeys }
                                GroupRow(
                                    groupNames[title] ?: title,
                                    chosenPerGroup[title] ?: 0,
                                    group == title && query.isBlank(),
                                    complete = complete,
                                    onWhole = if (own.isEmpty()) null else {
                                        { chosen = IptvFavoriteChoice.set(chosen, own, !complete) }
                                    },
                                ) { group = title; query = "" }
                            }
                        }
                    }
                    // Channels
                    Pane(
                        Modifier.weight(1.3f),
                        stringResource(Res.string.live_channel_count, shown.size),
                        state = channelState,
                        action = {
                            val missing = shown.count { it.key !in chosenKeys }
                            // Not for the whole list at once: that would star every channel there is.
                            if (group == null && query.isBlank()) {
                                // Choose a group or search first.
                            } else if (missing > 0) {
                                SmallAction(stringResource(Res.string.favorites_add_all, missing)) { chosen = IptvFavoriteChoice.set(chosen, shown, true) }
                            } else if (missing == 0 && shown.isNotEmpty()) {
                                SmallAction(stringResource(Res.string.favorites_remove_these)) { chosen = IptvFavoriteChoice.set(chosen, shown, false) }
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
                                item { Hint(stringResource(if (channels.isEmpty()) Res.string.browser_loading else Res.string.browser_nothing_found)) }
                            }
                        }
                    }
                    // Your favourites
                    Pane(
                        Modifier.weight(1.1f),
                        if (marked.isEmpty()) stringResource(Res.string.favorites_yours, chosen.size) else stringResource(Res.string.favorites_marked, marked.size),
                        action = {
                            if (marked.isNotEmpty()) {
                                SmallAction(stringResource(Res.string.favorites_to_top)) { chosen = IptvFavoriteChoice.moveBy(chosen, marked, -chosen.size) }
                                SmallAction(stringResource(Res.string.favorites_to_end)) { chosen = IptvFavoriteChoice.moveBy(chosen, marked, chosen.size) }
                                SmallAction(stringResource(Res.string.favorites_remove)) {
                                    chosen = chosen.filterNot { it.key in marked }
                                    marked = emptySet()
                                }
                                SmallAction(stringResource(Res.string.favorites_unmark)) { marked = emptySet() }
                            } else if (chosen.size > 1) {
                                SmallAction(tr("Sort automatically")) { chosen = IptvFavoriteSort.sorted(chosen) { it.name } }
                                SmallAction(stringResource(Res.string.favorites_sort)) { chosen = chosen.sortedBy { it.name.lowercase() } }
                                // Nothing is lost before Save.
                                SmallAction(stringResource(Res.string.favorites_remove_all)) { chosen = emptyList() }
                            } else if (others != null && others.second.isNotEmpty()) {
                                SmallAction(stringResource(Res.string.favorites_take_over, others.first)) { chosen = others.second }
                            }
                        },
                    ) { state ->
                        ChosenList(chosen, marked, state, { marked = it }, onChange = { chosen = it })
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.favorites_hint_right),
                        fontSize = 11.5.sp,
                        color = IptvMuted,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel), color = IptvMuted) }
                    TextButton(onClick = { onSave(chosen) }) {
                        Text(stringResource(Res.string.action_save), color = IptvText, fontWeight = FontWeight.Bold)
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

    /**
     * Moves the channels in [keys] together by [steps] places among the others. They end up next to
     * each other, in the order they had.
     */
    fun moveBy(chosen: List<LiveChannel>, keys: Set<String>, steps: Int): List<LiveChannel> {
        val (block, others) = chosen.partition { it.key in keys }
        if (block.isEmpty()) return chosen
        val at = (chosen.indexOfFirst { it.key in keys } + steps).coerceIn(0, others.size)
        return others.take(at) + block + others.drop(at)
    }

    /** Puts the channels in [keys] on [place], counted from 1; everything else moves down. */
    fun moveTo(chosen: List<LiveChannel>, keys: Set<String>, place: Int): List<LiveChannel> =
        moveBy(chosen, keys, place - 1 - chosen.indexOfFirst { it.key in keys })

    /** What is marked after a click on [key]: only it, with Ctrl it as well, with Shift all up to it. */
    fun mark(order: List<String>, marked: Set<String>, anchor: String?, key: String, ctrl: Boolean, shift: Boolean): Set<String> {
        val from = order.indexOf(anchor)
        val to = order.indexOf(key)
        return when {
            shift && from >= 0 && to >= 0 -> {
                val range = order.subList(minOf(from, to), maxOf(from, to) + 1).toSet()
                if (ctrl) marked + range else range
            }
            ctrl -> if (key in marked) marked - key else marked + key
            marked == setOf(key) -> emptySet()
            else -> setOf(key)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChosenList(
    chosen: List<LiveChannel>,
    marked: Set<String>,
    state: LazyListState,
    onMark: (Set<String>) -> Unit,
    /** Whether a row can be taken out; in a group the channels only change places. */
    canRemove: Boolean = true,
    onChange: (List<LiveChannel>) -> Unit,
) {
    val step = with(LocalDensity.current) { FavoriteRowHeight.toPx() }
    var dragged by remember { mutableStateOf(emptySet<String>()) }
    var dragOffset by remember { mutableStateOf(0f) }
    var anchor by remember { mutableStateOf<String?>(null) }
    val latest by rememberUpdatedState(chosen)
    val latestMarked by rememberUpdatedState(marked)
    val latestChange by rememberUpdatedState(onChange)
    val windowInfo = LocalWindowInfo.current

    LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
        itemsIndexed(chosen, key = { _, channel -> channel.key }) { index, channel ->
            val dragging = channel.key in dragged
            val isMarked = channel.key in marked
            Row(
                Modifier.then(if (dragging) Modifier else Modifier.animateItem())
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                    .fillMaxWidth().height(FavoriteRowHeight)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (dragging) Color(0xFF34343C) else if (isMarked) Color(0x2EFFFFFF) else Color.Transparent)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        val keys = windowInfo.keyboardModifiers
                        onMark(
                            IptvFavoriteChoice.mark(
                                chosen.map { it.key }, marked, anchor, channel.key,
                                ctrl = keys.isCtrlPressed || keys.isMetaPressed,
                                shift = keys.isShiftPressed,
                            ),
                        )
                        if (!keys.isShiftPressed) anchor = channel.key
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(34.dp).pointerInput(channel.key) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                // A marked channel takes the other marked ones along.
                                dragged = if (channel.key in latestMarked) latestMarked else setOf(channel.key)
                                dragOffset = 0f
                                if (dragged.size > 1) latestChange(IptvFavoriteChoice.moveBy(latest, dragged, 0))
                            },
                            onDragEnd = { dragged = emptySet() },
                            onDragCancel = { dragged = emptySet() },
                        ) { change, amount ->
                            change.consume()
                            dragOffset += amount
                            // The rows trade places with each neighbour they pass the middle of.
                            val steps = (dragOffset / step).let { if (it >= 0) (it + 0.5f).toInt() else (it - 0.5f).toInt() }
                            if (steps != 0) {
                                val list = latest
                                val moved = IptvFavoriteChoice.moveBy(list, dragged, steps)
                                val by = moved.indexOfFirst { it.key in dragged } - list.indexOfFirst { it.key in dragged }
                                if (by != 0) {
                                    latestChange(moved)
                                    dragOffset -= by * step
                                }
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.DragHandle, contentDescription = stringResource(Res.string.browser_drag), tint = IptvMuted, modifier = Modifier.size(18.dp))
                }
                PlaceField(index + 1) { place ->
                    // A marked channel takes the other marked ones along.
                    val moving = if (channel.key in marked) marked else setOf(channel.key)
                    onChange(IptvFavoriteChoice.moveTo(chosen, moving, place))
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
                    onClick = { onChange(IptvFavoriteChoice.moveBy(chosen, setOf(channel.key), -chosen.size)) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.VerticalAlignTop, contentDescription = stringResource(Res.string.favorites_to_top), tint = IptvMuted, modifier = Modifier.size(16.dp))
                }
                if (canRemove) IconButton(
                    onClick = {
                        onChange(IptvFavoriteChoice.set(chosen, listOf(channel), false))
                        onMark(marked - channel.key)
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.favorites_remove), tint = IptvMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (chosen.isEmpty()) item { Hint(stringResource(Res.string.favorites_none)) }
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
private fun GroupRow(
    label: String,
    chosen: Int,
    active: Boolean,
    complete: Boolean = false,
    onWhole: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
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
        if (onWhole != null) {
            IconButton(onClick = onWhole, modifier = Modifier.size(28.dp)) {
                Icon(
                    if (complete) Icons.Filled.Remove else Icons.Filled.Add,
                    contentDescription = stringResource(if (complete) Res.string.favorites_group_out else Res.string.favorites_group_in),
                    tint = IptvMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(channel: LiveChannel, group: String, chosen: Boolean, onClick: () -> Unit) {
    PickRow(chosen, 46, onClick) {
        Icon(
            if (chosen) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = null,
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
internal fun SmallAction(label: String, onClick: () -> Unit) {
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

/** The number of a channel: click, type another one and press Enter, and it stands there. */
@Composable
private fun PlaceField(place: Int, onPlace: (Int) -> Unit) {
    var typed by remember(place) { mutableStateOf<String?>(null) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.foundation.text.BasicTextField(
        value = typed ?: "$place",
        onValueChange = { text -> typed = text.filter(Char::isDigit).take(4) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = if (typed == null) IptvMuted else IptvText, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(IptvText),
        modifier = Modifier.width(34.dp).padding(end = 8.dp)
            .onFocusChanged { state -> typed = if (state.isFocused) "" else null }
            .onPreviewKeyEvent { event ->
                val enter = event.key == androidx.compose.ui.input.key.Key.Enter || event.key == androidx.compose.ui.input.key.Key.NumPadEnter
                if (enter && event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                    val wanted = typed?.toIntOrNull()
                    focus.clearFocus()
                    if (wanted != null && wanted > 0 && wanted != place) onPlace(wanted)
                }
                enter
            },
    )
}
