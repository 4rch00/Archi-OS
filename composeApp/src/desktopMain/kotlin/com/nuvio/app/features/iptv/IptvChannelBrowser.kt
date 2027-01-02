package com.nuvio.app.features.iptv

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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Where the left column is: the start page, one source's groups, or a channel list. */
internal sealed interface BrowserPlace {
    data object Start : BrowserPlace

    /** An add-on's lists. */
    data class Folder(val key: String) : BrowserPlace

    data class Groups(val sourceId: String) : BrowserPlace

    /** The channels of the selected group; [sourceId] limits them to one source (null: all of them). */
    data class Channels(val sourceId: String?) : BrowserPlace

    /** As text, so the place survives leaving the page. */
    fun save(): String = when (this) {
        Start -> "start"
        is Folder -> "folder:$key"
        is Groups -> "groups:$sourceId"
        is Channels -> "channels:${sourceId.orEmpty()}"
    }

    companion object {
        fun restore(text: String): BrowserPlace = when {
            text.startsWith("folder:") -> Folder(text.removePrefix("folder:"))
            text.startsWith("groups:") -> Groups(text.removePrefix("groups:"))
            text.startsWith("channels:") -> Channels(text.removePrefix("channels:").ifBlank { null })
            else -> Start
        }

        /** One step back from a source: to its add-on's lists when there are several, else to the start. */
        fun above(sourceId: String, items: List<PlaylistRailItem>, folders: List<SourceFolder>): BrowserPlace {
            val folder = folders.firstOrNull { f -> f.lists.any { it.sourceId == sourceId } } ?: return Start
            val loaded = items.count { item -> item is PlaylistRailItem.Playlist && folder.lists.any { it.sourceId == item.sourceId } }
            return if (loaded > 1) Folder(folder.key) else Start
        }

        /** Opening a source: straight to its channels when there is only one group to choose from. */
        fun ofSource(sourceId: String, items: List<PlaylistRailItem>): Pair<BrowserPlace, String?> {
            val groups = items.filterIsInstance<PlaylistRailItem.Category>().filter { it.sourceId == sourceId }
            return if (groups.size <= 1) Channels(sourceId) to (groups.firstOrNull()?.group ?: "All")
            else Groups(sourceId) to null
        }
    }
}

/** How large the channels are shown ("channel_list_size"). */
internal enum class ChannelListSize(val id: String, val label: String, val row: Dp, val text: Float, val column: Dp) {
    SMALL("small", "S", 52.dp, 12.5f, 290.dp),
    MEDIUM("medium", "M", 68.dp, 14f, 340.dp),
    LARGE("large", "L", 88.dp, 16.5f, 410.dp);

    fun next(): ChannelListSize = entries[(ordinal + 1) % entries.size]

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

/**
 * The left column of Live TV, one step at a time: sources, then the groups of a source, then its
 * channels with what is on now. The picture keeps the rest of the page.
 */
@Composable
internal fun IptvChannelBrowser(
    place: BrowserPlace,
    onPlace: (BrowserPlace) -> Unit,
    items: List<PlaylistRailItem>,
    /** Source id -> its kind ("m3u", "xtream", "stalker", "addon"). */
    sourceKinds: Map<String, String>,
    selectedGroup: String,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    selectedChannel: LiveChannel?,
    favorites: Set<String>,
    now: Long,
    settings: IptvSettings,
    loading: Boolean,
    search: String,
    width: Dp,
    onClearSearch: () -> Unit,
    onSelectGroup: (String) -> Unit,
    onPlay: (LiveChannel) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    onEditFavorites: () -> Unit,
    onHideRecent: () -> Unit = {},
    favoritesOffer: FavoritesOffer? = null,
    onRenameGroup: (String, String?) -> Unit,
    onMoveGroup: (String, String) -> Unit,
    onAddSource: () -> Unit,
    onAddonChannels: () -> Unit,
    onRefreshSources: (Set<String>) -> Unit,
    folders: List<SourceFolder>,
    onManageSources: () -> Unit,
) {
    fun open(sourceId: String?, group: String) {
        onSelectGroup(group)
        onPlace(BrowserPlace.Channels(sourceId))
    }
    Column(Modifier.width(width).fillMaxHeight().background(IptvSidebar)) {
        val searching = search.isNotBlank()
        when {
            // A search shows its hits here whatever was open; leaving it goes back there.
            searching || place is BrowserPlace.Channels -> {
                // In an open list or group the search stays there, unless all channels are asked for.
                val openSource = (place as? BrowserPlace.Channels)?.sourceId ?: (place as? BrowserPlace.Groups)?.sourceId
                val openGroup = selectedGroup.takeIf { place is BrowserPlace.Channels && it != "All" }
                val oneList = openSource != null || openGroup != null
                var everywhere by remember(place, selectedGroup) { mutableStateOf(openSource == null && (openGroup == null || openGroup == "Recent" || openGroup == "Favorites")) }
                val sourceId = openSource.takeIf { place is BrowserPlace.Channels && !searching }
                val shown = remember(channels, sourceId, searching, everywhere, openSource, openGroup, favorites) {
                    when {
                        searching && (everywhere || !oneList) -> channels
                        searching -> channels.filter { c ->
                            (openSource == null || c.sourceId == openSource) && when (openGroup) {
                                null -> true
                                "Favorites" -> c.key in favorites
                                "Recent" -> c.key in settings.recentChannelKeys
                                else -> c.group == openGroup
                            }
                        }
                        sourceId == null -> channels
                        else -> channels.filter { it.sourceId == sourceId }
                    }
                }
                val source = items.firstOrNull { it is PlaylistRailItem.Playlist && it.sourceId == sourceId } as? PlaylistRailItem.Playlist
                val favoritesShown = !searching && selectedGroup == "Favorites"
                BrowserHeader(
                    title = when {
                        searching -> stringResource(Res.string.live_search_results)
                        selectedGroup == "All" && source != null -> source.name
                        selectedGroup == "Recent" || selectedGroup == "Favorites" -> groupLabel(selectedGroup)
                        selectedGroup == "All" -> stringResource(Res.string.live_all_channels)
                        else -> settings.groupNames[selectedGroup] ?: selectedGroup
                    },
                    subtitle = when {
                        searching -> stringResource(Res.string.browser_found, shown.size, search.trim())
                        else -> listOfNotNull(
                            source?.name?.takeIf { selectedGroup != "All" },
                            stringResource(Res.string.live_channel_count, shown.size),
                        ).joinToString(" · ")
                    },
                    onBack = {
                        when {
                            searching -> onClearSearch()
                            sourceId == null -> onPlace(BrowserPlace.Start)
                            else -> onPlace(
                                BrowserPlace.ofSource(sourceId, items).first.takeIf { it is BrowserPlace.Groups }
                                    ?: BrowserPlace.above(sourceId, items, folders),
                            )
                        }
                    },
                ) {
                    if (favoritesShown) {
                        SmallIcon(Icons.Filled.Edit, stringResource(Res.string.browser_edit_favorites), onEditFavorites)
                    }
                }
                if (searching && oneList) {
                    val here = openGroup?.let { if (it == "Recent" || it == "Favorites") groupLabel(it) else settings.groupNames[it] ?: it }
                        ?: (items.firstOrNull { it is PlaylistRailItem.Playlist && it.sourceId == openSource } as? PlaylistRailItem.Playlist)?.name.orEmpty()
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f, fill = false)) { IptvChip(tr("Only in {0}", if (here.length > 24) here.take(23).trim() + "…" else here), !everywhere) { everywhere = false } }
                        IptvChip(tr("All channels"), everywhere) { everywhere = true }
                    }
                }
                ChannelList(
                    listKey = if (searching) "search/$everywhere" else "${sourceId.orEmpty()}/$selectedGroup",
                    channels = shown,
                    programs = programs,
                    selectedChannel = selectedChannel,
                    favorites = favorites,
                    now = now,
                    settings = settings,
                    emptyText = when {
                        searching -> stringResource(Res.string.browser_nothing_found)
                        loading -> stringResource(Res.string.browser_loading)
                        favoritesShown -> stringResource(Res.string.browser_no_favorites)
                        else -> stringResource(Res.string.live_guide_empty)
                    },
                    onPlay = onPlay,
                    onToggleFavorite = onToggleFavorite,
                    modifier = Modifier.weight(1f),
                )
            }

            place is BrowserPlace.Groups -> {
                val source = items.firstOrNull { it is PlaylistRailItem.Playlist && it.sourceId == place.sourceId } as? PlaylistRailItem.Playlist
                val groups = remember(items, place.sourceId) {
                    items.filterIsInstance<PlaylistRailItem.Category>().filter { it.sourceId == place.sourceId }
                }
                // The source was removed or is not loaded any more.
                LaunchedEffect(source == null, loading) { if (source == null && !loading) onPlace(BrowserPlace.Start) }
                var editing by remember(place.sourceId) { mutableStateOf(false) }
                BrowserHeader(
                    title = source?.name ?: stringResource(Res.string.browser_loading_short),
                    subtitle = stringResource(Res.string.browser_groups, groups.size),
                    onBack = { onPlace(BrowserPlace.above(place.sourceId, items, folders)) },
                ) {
                    if (editing) {
                        TextButton(onClick = { editing = false }) { Text(stringResource(Res.string.browser_done), fontSize = 12.sp, color = IptvText) }
                    } else {
                        SmallIcon(Icons.Filled.Edit, stringResource(Res.string.browser_edit_groups)) { editing = true }
                    }
                }
                GroupList(
                    groups = groups,
                    total = source?.count ?: 0,
                    selectedGroup = selectedGroup,
                    settings = settings,
                    editing = editing,
                    onOpen = { group -> open(place.sourceId, group) },
                    onRenameGroup = onRenameGroup,
                    onMoveGroup = onMoveGroup,
                    modifier = Modifier.weight(1f),
                )
            }

            place is BrowserPlace.Folder -> {
                val folder = folders.firstOrNull { it.key == place.key }
                val counts = items.filterIsInstance<PlaylistRailItem.Playlist>().associate { it.sourceId to it.count }
                val lists = folder?.lists.orEmpty().filter { it.sourceId in counts }
                LaunchedEffect(lists.isEmpty(), loading) { if (lists.isEmpty() && !loading) onPlace(BrowserPlace.Start) }
                BrowserHeader(
                    title = folder?.name ?: stringResource(Res.string.browser_loading_short),
                    subtitle = stringResource(Res.string.browser_lists, lists.size),
                    onBack = { onPlace(BrowserPlace.Start) },
                ) {}
                ScrollList(Modifier.weight(1f)) { state ->
                    LazyColumn(
                        state = state,
                        modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 12.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
                    ) {
                        items(lists, key = { it.sourceId }) { list ->
                            StepRow(label = list.label, count = counts[list.sourceId].takeIf { settings.showGroupCounts }, onClick = {
                                val (next, group) = BrowserPlace.ofSource(list.sourceId, items)
                                group?.let(onSelectGroup)
                                onPlace(next)
                            }) {
                                SourceRefreshButton(setOf(list.sourceId), list.label) { onRefreshSources(setOf(list.sourceId)) }
                            }
                        }
                    }
                }
            }

            else -> StartList(
                items = items,
                sourceKinds = sourceKinds,
                showCounts = settings.showGroupCounts,
                loading = loading,
                onBuiltIn = { group -> open(null, group) },
                onSource = { id ->
                    val (next, group) = BrowserPlace.ofSource(id, items)
                    group?.let(onSelectGroup)
                    onPlace(next)
                },
                onEditFavorites = onEditFavorites,
                onHideRecent = onHideRecent,
                favoritesOffer = favoritesOffer,
                onAddSource = onAddSource,
                onAddonChannels = onAddonChannels,
                onRefreshSources = onRefreshSources,
                folders = folders,
                onFolder = { onPlace(BrowserPlace.Folder(it)) },
                onManageSources = onManageSources,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The first profile's favourites, for a profile that has none of its own yet. */
internal class FavoritesOffer(val from: String, val count: Int, val takeOver: () -> Unit)

/* ------------------------------------------------------------------ start page */

@Composable
private fun StartList(
    items: List<PlaylistRailItem>,
    sourceKinds: Map<String, String>,
    showCounts: Boolean,
    loading: Boolean,
    onBuiltIn: (String) -> Unit,
    onSource: (String) -> Unit,
    onEditFavorites: () -> Unit,
    onHideRecent: () -> Unit = {},
    favoritesOffer: FavoritesOffer? = null,
    onAddSource: () -> Unit,
    onAddonChannels: () -> Unit,
    onRefreshSources: (Set<String>) -> Unit,
    folders: List<SourceFolder>,
    onFolder: (String) -> Unit,
    onManageSources: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sources = items.filterIsInstance<PlaylistRailItem.Playlist>()
    val own = sources.filter { sourceKinds[it.sourceId] != "addon" }
    val addons = sources.filter { sourceKinds[it.sourceId] == "addon" }
    ScrollList(modifier) { state ->
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp),
        ) {
            items(items.filterIsInstance<PlaylistRailItem.BuiltIn>(), key = { it.key }) { item ->
                StepRow(
                    icon = when (item.group) {
                        "Favorites" -> Icons.Filled.Star
                        "Recent" -> Icons.Filled.History
                        else -> Icons.Filled.GridView
                    },
                    iconTint = if (item.group == "Favorites") IptvStar else IptvMuted,
                    label = if (item.group == "All") stringResource(Res.string.live_all_channels) else groupLabel(item.group),
                    count = item.count.takeIf { showCounts && it > 0 },
                    onClick = { onBuiltIn(item.group) },
                ) {
                    if (item.group == "Favorites") SmallIcon(Icons.Filled.Edit, stringResource(Res.string.browser_edit_favorites), onEditFavorites)
                    if (item.group == "Recent") SmallIcon(Icons.Filled.VisibilityOff, stringResource(Res.string.browser_hide_recent), onHideRecent)
                }
            }
            favoritesOffer?.let { offer ->
                item(key = "favoritesOffer") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AddSourceRow("★  " + stringResource(Res.string.favorites_offer_own), stringResource(Res.string.favorites_offer_hint), onEditFavorites)
                        AddSourceRow(stringResource(Res.string.favorites_offer_take_over, offer.from), stringResource(Res.string.live_channel_count, offer.count), offer.takeOver)
                    }
                }
            }
            item(key = "own") {
                SectionHeader(stringResource(Res.string.browser_my_sources)) { if (own.isNotEmpty()) HeaderButton("+ " + stringResource(Res.string.add_source_add), onAddSource) }
            }
            if (own.isEmpty() && !loading) {
                item(key = "add") {
                    AddSourceRow(stringResource(Res.string.add_source_title), stringResource(Res.string.browser_add_detail), onAddSource)
                }
            }
            items(own, key = { it.key }) { source ->
                StepRow(
                    label = source.name,
                    detail = when (sourceKinds[source.sourceId]) {
                        "xtream" -> Res.string.add_source_kind_xtream
                        "stalker" -> Res.string.add_source_kind_stalker
                        else -> Res.string.add_source_kind_m3u
                    }.let { stringResource(it) },
                    count = source.count.takeIf { showCounts },
                    onClick = { onSource(source.sourceId) },
                ) { SourceRefreshButton(setOf(source.sourceId), source.name) { onRefreshSources(setOf(source.sourceId)) } }
            }
            item(key = "addons") {
                SectionHeader(stringResource(Res.string.browser_from_addons)) { HeaderButton(stringResource(Res.string.browser_choose), onAddonChannels) }
            }
            // Every add-on once; its lists are one step further.
            items(folders.filter { f -> f.lists.any { list -> addons.any { it.sourceId == list.sourceId } } }, key = { "folder:${it.key}" }) { folder ->
                val own = addons.filter { source -> folder.lists.any { it.sourceId == source.sourceId } }
                val ids = own.mapTo(HashSet()) { it.sourceId }
                StepRow(
                    label = folder.name,
                    detail = if (own.size == 1) folder.lists.firstOrNull { it.sourceId == own.first().sourceId }?.label else stringResource(Res.string.browser_lists, own.size),
                    count = own.sumOf { it.count }.takeIf { showCounts },
                    onClick = { if (own.size == 1) onSource(own.first().sourceId) else onFolder(folder.key) },
                ) { SourceRefreshButton(ids, folder.name) { onRefreshSources(ids) } }
            }
            if (addons.isEmpty()) {
                item(key = "no-addons") {
                    Text(
                        stringResource(if (loading) Res.string.browser_loading_short else Res.string.browser_none_on),
                        fontSize = 12.sp, color = IptvDim, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            item(key = "manage") {
                TextButton(onClick = onManageSources, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(Res.string.browser_manage), fontSize = 12.sp, color = IptvMuted)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 10.5.sp, letterSpacing = 1.3.sp, fontWeight = FontWeight.SemiBold, color = IptvDim, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun HeaderButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = IptvText,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(IptvPanel).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

@Composable
private fun AddSourceRow(title: String, detail: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) RowHover else IptvPanel)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IptvText)
        Text(detail, fontSize = 11.sp, color = IptvMuted)
    }
}

/** A row that leads one step further. */
@Composable
private fun StepRow(
    label: String,
    count: Int?,
    onClick: () -> Unit,
    active: Boolean = false,
    icon: ImageVector? = null,
    iconTint: Color = IptvMuted,
    modifier: Modifier = Modifier,
    detail: String? = null,
    extra: @Composable RowScope.() -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        modifier.fillMaxWidth().height(if (detail == null) 46.dp else 54.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) RowHover else if (active) RowActive else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = IptvText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, fontSize = 11.sp, color = IptvDim, maxLines = 1)
        }
        if (count != null) Text(countLabel(count), fontSize = 11.5.sp, color = IptvDim, modifier = Modifier.padding(horizontal = 6.dp))
        extra()
        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = IptvDim, modifier = Modifier.size(18.dp))
    }
}

/* ------------------------------------------------------------------ groups */

/** A source's groups. In edit mode they can be renamed and dragged; the new place becomes "Your order". */
@Composable
private fun GroupList(
    groups: List<PlaylistRailItem.Category>,
    total: Int,
    selectedGroup: String,
    settings: IptvSettings,
    editing: Boolean,
    onOpen: (String) -> Unit,
    onRenameGroup: (String, String?) -> Unit,
    onMoveGroup: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groupNames = settings.groupNames
    var renaming by remember { mutableStateOf<String?>(null) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var stepPx by remember { mutableStateOf(0f) }
    val latestMove by rememberUpdatedState(onMoveGroup)
    val from = groups.indexOfFirst { it.key == dragKey }
    val to = if (from < 0 || stepPx <= 0f) from else (from + (dragOffset / stepPx).roundToInt()).coerceIn(0, groups.lastIndex)
    val moving = from >= 0 && to != from
    // While dragging, the groups are shown in the order they would land.
    val shown = if (!moving) groups else groups.toMutableList().apply { add(to, removeAt(from)) }
    val latestDrop by rememberUpdatedState {
        if (moving) latestMove(groups[from].group, groups[to].group)
        dragKey = null
        dragOffset = 0f
    }
    ScrollList(modifier) { state ->
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 10.dp),
        ) {
            if (!editing) item(key = "all") {
                StepRow(label = stringResource(Res.string.browser_all_of_source), count = total.takeIf { settings.showGroupCounts }, onClick = { onOpen("All") })
            }
            items(shown, key = { it.key }) { item ->
                val dragging = dragKey == item.key
                StepRow(
                    label = groupNames[item.group] ?: item.group,
                    count = item.count.takeIf { settings.showGroupCounts },
                    active = dragging || selectedGroup == item.group,
                    onClick = { if (editing) renaming = item.group else onOpen(item.group) },
                    modifier = Modifier
                        .then(if (dragging) Modifier else Modifier.animateItem())
                        .zIndex(if (dragging) 1f else 0f)
                        .onSizeChanged { stepPx = it.height.toFloat() }
                        .graphicsLayer { translationY = if (dragging) dragOffset - (if (moving) (to - from) * stepPx else 0f) else 0f },
                ) {
                    if (editing) {
                        Icon(Icons.Filled.Edit, contentDescription = stringResource(Res.string.browser_rename_group), tint = IptvMuted, modifier = Modifier.size(15.dp))
                        Box(
                            Modifier.size(34.dp).pointerInput(item.key) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragKey = item.key; dragOffset = 0f },
                                    onVerticalDrag = { change, amount -> change.consume(); dragOffset += amount },
                                    onDragEnd = { latestDrop() },
                                    onDragCancel = { dragKey = null; dragOffset = 0f },
                                )
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.DragHandle, contentDescription = stringResource(Res.string.browser_drag), tint = IptvMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    renaming?.let { original ->
        var text by remember(original) { mutableStateOf(groupNames[original] ?: original) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(Res.string.browser_rename_group)) },
            text = {
                Column {
                    Text(
                        stringResource(Res.string.browser_rename_hint, original),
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
                }) { Text(stringResource(Res.string.action_save)) }
            },
            dismissButton = {
                Row {
                    if (groupNames[original] != null) {
                        TextButton(onClick = { onRenameGroup(original, null); renaming = null }) { Text(tr("Original name")) }
                    }
                    TextButton(onClick = { renaming = null }) { Text(stringResource(Res.string.action_cancel)) }
                }
            },
        )
    }
}

/* ------------------------------------------------------------------ channels */

@Composable
private fun ChannelList(
    /** Changes when another list is shown, which then starts at the playing channel. */
    listKey: String,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    selectedChannel: LiveChannel?,
    favorites: Set<String>,
    now: Long,
    settings: IptvSettings,
    emptyText: String,
    onPlay: (LiveChannel) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val size = ChannelListSize.of(settings.channelListSize)
    val state = rememberLazyListState()
    LaunchedEffect(listKey, channels.isEmpty()) {
        val at = channels.indexOfFirst { it.key == selectedChannel?.key }
        state.scrollToItem((at - 2).coerceAtLeast(0))
    }
    ScrollList(modifier, state) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(channels, key = { _, c -> c.key }) { _, channel ->
                ChannelListRow(
                    channel = channel,
                    program = programs[channel.key]?.firstOrNull { it.isLive(now) },
                    now = now,
                    size = size,
                    settings = settings,
                    active = channel.key == selectedChannel?.key,
                    favorite = channel.key in favorites,
                    onClick = { onPlay(channel) },
                    onToggleFavorite = { onToggleFavorite(channel) },
                )
            }
            if (channels.isEmpty()) {
                item { Text(emptyText, fontSize = 13.sp, color = IptvMuted, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}

/** A channel you recognise from across the room: a large logo, its name, and what is on now. */
@Composable
private fun ChannelListRow(
    channel: LiveChannel,
    program: EpgProgram?,
    now: Long,
    size: ChannelListSize,
    settings: IptvSettings,
    active: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(size.row)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) RowActive else if (hovered) RowHover else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The channel that is playing.
        Box(
            Modifier.padding(horizontal = 3.dp).width(3.dp).height(size.row * 0.5f)
                .clip(RoundedCornerShape(999.dp))
                .background(if (active) IptvText else Color.Transparent),
        )
        if (settings.showChannelLogos) {
            ChannelTile(channel.name, channel.logo, size.row - 14.dp)
            Spacer(Modifier.width(12.dp))
        }
        // What is left for the name beside the logo and the star.
        val name = wholeNameSize(channel.name, size.column.value - 86f - (if (settings.showChannelLogos) (size.row.value - 14f) * 1.45f else 0f), size.text, smallest = 11f)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                channel.name,
                fontSize = name.sp,
                lineHeight = (name * 1.15f).sp,
                fontWeight = FontWeight.Medium,
                color = IptvText,
                maxLines = 3,
            )
            val number = "${channel.number}".takeIf { settings.showChannelNumbers && channel.number > 0 }
            // Most names already say how sharp the picture is.
            val quality = (channel.quality ?: qualityOf(channel.name))?.takeIf { settings.showQualityBadges && !channel.name.contains(it, ignoreCase = true) }
            val below = listOfNotNull(number, quality, program?.title).joinToString(" · ")
            if (below.isNotEmpty()) {
                Text(below, fontSize = (size.text - 2f).sp, lineHeight = (size.text + 1f).sp, color = IptvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (program != null && size != ChannelListSize.SMALL) {
                ProgressLine(programProgress(program, now), Modifier.fillMaxWidth(0.9f), Color(0xFFB9B9BE))
            }
        }
        if (favorite || hovered) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(999.dp)).clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = stringResource(if (favorite) Res.string.browser_unstar else Res.string.browser_star),
                    tint = if (favorite) IptvStar else IptvMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * A channel's logo, whole and on a calm background, wide enough for the usual lettering. Without a
 * logo (or while it loads) the start of the name stands there instead.
 */
@Composable
internal fun ChannelTile(name: String, logo: String?, height: Dp, modifier: Modifier = Modifier) {
    var loaded by remember(logo) { mutableStateOf(false) }
    Box(
        modifier.width(height * 1.45f).height(height).clip(RoundedCornerShape(10.dp)).background(Color(0xFF29292E)),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                shortName(name),
                color = IptvText,
                fontWeight = FontWeight.Bold,
                fontSize = (height.value * 0.27f).sp,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
        if (!logo.isNullOrBlank()) {
            NuvioAsyncImage(
                model = logo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(5.dp),
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = { loaded = false },
            )
        }
    }
}

/** Up to five letters that say which channel it is: "DE: RTL ZWEI HD" gives "RTL". */
internal fun shortName(name: String): String {
    val plain = name.substringAfterLast(": ").substringAfterLast("| ").trim().ifBlank { name.trim() }
    return plain.split(' ').firstOrNull(String::isNotBlank)?.take(5)?.uppercase().orEmpty()
}

/* ------------------------------------------------------------------ pieces */

private val RowHover = Color(0x14FFFFFF)
private val RowActive = Color(0x24FFFFFF)

@Composable
private fun BrowserHeader(title: String, subtitle: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.browser_back), onBack)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = IptvText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.sp, color = IptvDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

/** Reads these sources again; turns while they are being read. */
@Composable
internal fun SourceRefreshButton(ids: Set<String>, name: String, onClick: () -> Unit) {
    if (ids.any { it in IptvSession.loadingSources }) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(15.dp), color = IptvMuted, strokeWidth = 2.dp)
        }
    } else {
        SmallIcon(Icons.Filled.Refresh, stringResource(Res.string.browser_update, name), onClick)
    }
}

@Composable
private fun SmallIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(999.dp))
            .background(if (hovered) RowActive else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = if (hovered) IptvText else IptvMuted, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun ScrollList(
    modifier: Modifier,
    state: LazyListState = rememberLazyListState(),
    content: @Composable (LazyListState) -> Unit,
) {
    Box(modifier.fillMaxWidth()) {
        content(state)
        NuvioDesktopVerticalScrollbar(state = state, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

private fun countLabel(count: Int): String = when {
    count >= 10_000 -> "${count / 1_000}k"
    count >= 1_000 -> "${count / 100 / 10.0}k"
    else -> "$count"
}
