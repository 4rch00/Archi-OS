@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.addon

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.livetv.home.HomeLiveRow
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.screens.settings.SettingsTogglePill
import com.nuvio.tv.ui.theme.NuvioTheme

/** One line on the page: a whole add-on, or one catalog. */
private data class OrderLine(val items: List<CatalogOrderItem>, val owner: String?, val open: Boolean, val inside: Boolean) {
    val first get() = items.first()
    /** An add-on's line and its first catalog start with the same key. */
    val id get() = (if (owner != null) "addon " else "row ") + first.key
}

/**
 * The rows of the start page. An add-on is one line, however many catalogs it brings: switched and moved as
 * a whole, or opened and sorted one by one.
 */
@Composable
fun CatalogOrderScreen(viewModel: CatalogOrderViewModel = hiltViewModel(), onBackPress: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    val rowsSetup: com.nuvio.tv.livetv.home.HomeRowsSetupViewModel = hiltViewModel()
    val empty by rowsSetup.emptyRowIds.collectAsState()
    val removedModel: RemovedCatalogsViewModel = hiltViewModel()
    val removed by removedModel.removed.collectAsState()
    var many by remember { mutableStateOf(false) }
    var showRemoved by remember { mutableStateOf(false) }
    if (many) CatalogOrderManyDialog(state.items, viewModel, removedModel) { many = false }
    if (showRemoved) RemovedCatalogsDialog(removedModel, removed) { showRemoved = false }

    // Which add-ons are open: remembered by name, so they stay open while they are moved.
    var open by remember { mutableStateOf(emptySet<String>()) }
    var wholeMoves by remember { mutableStateOf(false) }
    val moving = state.movingKey
    val lines = remember(state.items, open, moving, wholeMoves) {
        val byKey = state.items.associateBy { it.key }
        CatalogBlocks.of(state.items.map { it.key }) { key -> byKey[key]?.let(::ownerOf) }.flatMap { block ->
            val items = block.keys.mapNotNull(byKey::get)
            val owner = ownerOf(items.first())
            if (owner == null || items.size == 1) listOf(OrderLine(items, null, open = false, inside = false))
            else {
                // While a whole add-on moves, everything is closed: short ways and nothing jumps.
                val opened = owner in open && !(moving != null && wholeMoves)
                listOf(OrderLine(items, owner, opened, inside = false)) + if (opened) items.map { OrderLine(listOf(it), null, open = false, inside = true) } else emptyList()
            }
        }
    }
    val list = rememberLazyListState()
    val top = remember { FocusRequester() }
    val carried = remember { FocusRequester() }
    BackHandler(enabled = moving == null, onBack = onBackPress)
    // Opens at the top, with the first switch in hand.
    LaunchedEffect(state.isLoading) {
        if (state.isLoading) return@LaunchedEffect
        list.scrollToItem(0)
        repeat(12) { withFrameNanos { }; if (runCatching { top.requestFocus() }.isSuccess) return@LaunchedEffect }
    }
    val carriedLine = moving?.let { key -> lines.firstOrNull { l -> if (wholeMoves) l.items.any { it.key == key } else l.owner == null && l.first.key == key } }
    LaunchedEffect(carriedLine?.id, lines.indexOf(carriedLine), moving) {
        if (carriedLine == null) return@LaunchedEffect
        // Two lines stand before the list: the title and the switches.
        val at = lines.indexOf(carriedLine) + HEAD
        val seen = list.layoutInfo.visibleItemsInfo
        if (seen.none { it.index == at } || at <= (seen.firstOrNull()?.index ?: 0) + 1 || at >= (seen.lastOrNull()?.index ?: 0) - 1) list.scrollToItem((at - 3).coerceAtLeast(0))
        repeat(6) { withFrameNanos { }; if (runCatching { carried.requestFocus() }.isSuccess) return@LaunchedEffect }
    }

    Box(
        Modifier.fillMaxSize().background(NuvioTheme.colors.Background).onPreviewKeyEvent { event ->
            val key = moving ?: return@onPreviewKeyEvent false
            val native = event.nativeKeyEvent
            val down = native.action == KeyEvent.ACTION_DOWN
            when (native.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> if (down) viewModel.step(key, -1, wholeMoves)
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) viewModel.step(key, 1, wholeMoves)
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) viewModel.cancelMove()
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (down && native.repeatCount == 0) viewModel.confirmMove()
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> Unit
                else -> return@onPreviewKeyEvent false
            }
            true
        }
    ) {
        if (state.isLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
        else LazyColumn(
            state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xl)
        ) {
            item(key = "title") {
                Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.catalog_order_title), style = MaterialTheme.typography.headlineSmall, color = NuvioTheme.colors.TextPrimary)
                    Text(
                        tr(if (moving != null) tr("Up and down moves it, OK puts it down, Back cancels.") else tr("One line for every add-on. OK opens it, on the right you switch and move it.")),
                        style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary
                    )
                }
            }
            item(key = "switches") {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val channels = com.nuvio.tv.livetv.home.rememberHomeRowSwitch()
                    if (channels != null) SettingsToggleRow(
                        title = tr("Channels on the home page"), subtitle = tr("Your favorite and recent channels, one press of Up above the first row."),
                        checked = channels.on, onToggle = { channels.set(!channels.on) }, modifier = Modifier.focusRequester(top)
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.catalog_order_follow_addons), subtitle = stringResource(R.string.catalog_order_follow_addons_desc),
                        checked = state.followAddonsOrder, onToggle = { viewModel.toggleFollowAddonsOrder(!state.followAddonsOrder) },
                        modifier = if (channels == null) Modifier.focusRequester(top) else Modifier
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrderButton(tr("Mark several")) { many = true }
                        if (removed.isNotEmpty()) OrderButton(tr("Removed ({0})", removed.size)) { showRemoved = true }
                    }
                }
            }
            if (state.items.isEmpty()) item(key = "nothing") {
                Text(stringResource(R.string.catalog_order_empty), style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
            }
            items(lines, key = { it.id }) { line ->
                OrderRow(
                    line = line, carried = line === carriedLine, focus = carried,
                    hiddenEmpty = line.first.liveRow?.id?.let { it in empty } == true,
                    onOpen = { line.owner?.let { open = if (it in open) open - it else open + it } },
                    onShow = { on -> viewModel.setShown(line.items, on) },
                    onMove = { wholeMoves = line.owner != null; viewModel.startStepping(line.first.key) }
                )
            }
        }
    }
}

private const val HEAD = 2
private val LINE = RoundedCornerShape(12.dp)

@Composable
private fun OrderRow(
    line: OrderLine, carried: Boolean, focus: FocusRequester, hiddenEmpty: Boolean,
    onOpen: () -> Unit, onShow: (Boolean) -> Unit, onMove: () -> Unit
) {
    val item = line.first
    val whole = line.owner != null
    val shown = line.items.count { !it.isDisabled }
    val on = shown > 0
    Row(
        Modifier.fillMaxWidth().padding(start = if (line.inside) 28.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        // OK on an add-on opens it, on a single catalog it switches it.
        OrderSurface(Modifier.weight(1f), lit = carried, onClick = { if (whole) onOpen() else onShow(!on) }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (whole) item.addonName else item.catalogName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge, color = if (on) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary
                    )
                    val kind = when (item.liveRow?.kind) {
                        null -> item.typeLabel.replaceFirstChar { it.titlecase() }
                        HomeLiveRow.KIND_CHANNELS -> stringResource(R.string.home_rows_type_live)
                        HomeLiveRow.KIND_SPORTS -> stringResource(R.string.home_rows_type_sports)
                        HomeLiveRow.KIND_FRANCHISES -> stringResource(R.string.franchise_row_type)
                        else -> stringResource(R.string.home_rows_type_vod)
                    }
                    val detail = when {
                        whole -> if (shown == line.items.size) tr("{0} catalogs", shown) else tr("{0} of {1} catalogs shown", shown, line.items.size)
                        item.isPinnedToTop -> stringResource(R.string.catalog_order_pinned_to_top)
                        hiddenEmpty && on -> stringResource(R.string.home_rows_hidden_empty)
                        line.inside || item.liveRow != null -> kind
                        else -> listOf(item.addonName, kind).filter { it.isNotBlank() }.joinToString(" · ")
                    }
                    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (whole) Icon(if (line.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = tr(if (line.open) "Close" else "Open"), tint = NuvioTheme.colors.TextSecondary, modifier = Modifier.size(22.dp))
            }
        }
        OrderSurface(Modifier, onClick = { onShow(!on) }) {
            Box(Modifier.width(62.dp).heightIn(min = 44.dp), contentAlignment = Alignment.Center) { SettingsTogglePill(checked = on, enabled = true) }
        }
        OrderSurface(Modifier.then(if (carried) Modifier.focusRequester(focus) else Modifier), lit = carried, onClick = { if (!item.isPinnedToTop) onMove() }) {
            Box(Modifier.width(48.dp).heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                OrderIcon(if (item.isPinnedToTop) Icons.Rounded.Lock else Icons.Default.SwapVert, stringResource(R.string.cd_reorder))
            }
        }
    }
}

@Composable
private fun OrderIcon(icon: ImageVector, name: String) = Icon(icon, contentDescription = name, tint = NuvioTheme.colors.TextSecondary, modifier = Modifier.size(20.dp))

@Composable
private fun OrderButton(text: String, onClick: () -> Unit) = OrderSurface(Modifier, onClick = onClick) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
}

@Composable
private fun OrderSurface(modifier: Modifier, lit: Boolean = false, onClick: () -> Unit, content: @Composable () -> Unit) = Surface(
    onClick = onClick, modifier = modifier,
    shape = ClickableSurfaceDefaults.shape(LINE), scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = if (lit) NuvioTheme.colors.FocusBackground else Color.White.copy(alpha = 0.04f), focusedContainerColor = NuvioTheme.colors.FocusBackground
    ),
    border = ClickableSurfaceDefaults.border(focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = LINE))
) { content() }
