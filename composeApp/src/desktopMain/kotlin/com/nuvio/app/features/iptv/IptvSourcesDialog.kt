package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar

/**
 * All Live TV sources: your own ones, then every add-on once. Clicking an add-on shows its lists,
 * each with its own switch.
 */
@Composable
internal fun IptvSourcesDialog(
    sources: List<IptvSource>,
    onDismiss: () -> Unit,
    onEdit: (IptvSource) -> Unit,
    onRemove: (List<IptvSource>) -> Unit,
    onToggle: (List<IptvSource>, Boolean) -> Unit,
    onRefresh: (Set<String>) -> Unit,
    onAdd: () -> Unit,
    onAddonChannels: () -> Unit,
    initiallyOpen: Set<String> = emptySet(),
) {
    val own = sources.filter { it.kind != "addon" }
    val folders = remember(sources) { IptvSourceFolders.of(sources) }
    val byId = remember(sources) { sources.associateBy { it.id } }
    var open by remember { mutableStateOf(initiallyOpen) }
    /** What "Remove" was clicked for once; the second click removes it. */
    var asking by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = IptvPanel,
            contentColor = IptvText,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.padding(24.dp).sizeIn(maxWidth = 720.dp, maxHeight = 780.dp).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Sources"), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                        Text(tr("Click an add-on to see its lists."), fontSize = 11.5.sp, color = IptvMuted)
                    }
                    Pill(tr("Choose add-on channels"), false, onAddonChannels)
                    Spacer(Modifier.width(8.dp))
                    Pill(tr("Add source"), true, onAdd)
                }
                val state = rememberLazyListState()
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(top = 16.dp, bottom = 12.dp)
                        .clip(RoundedCornerShape(12.dp)).background(IptvRaised),
                ) {
                    LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 16.dp)) {
                        item(key = "own") { Heading(tr("MY SOURCES")) }
                        if (own.isEmpty()) item(key = "none") { Note(tr("No M3U, Xtream Codes or Stalker source yet.")) }
                        items(own, key = { it.id }) { source ->
                            EntryRow(
                                title = source.name,
                                detail = kindLabel(source.kind) + " · " + IptvSourceFolders.site(source.url),
                                sign = { SourceSign(listOf(source)) },
                            ) {
                                SourceRefreshButton(setOf(source.id), source.name) { onRefresh(setOf(source.id)) }
                                TextAction(tr("Edit")) { onEdit(source) }
                                RemoveAction(asking == source.id, { asking = source.id }) { asking = null; onRemove(listOf(source)) }
                            }
                        }
                        item(key = "addons") { Heading(tr("FROM ADD-ONS")) }
                        if (folders.isEmpty()) item(key = "no-addons") { Note(tr("None yet. \"Choose add-on channels\" shows what your add-ons offer.")) }
                        folders.forEach { folder ->
                            val lists = folder.lists.mapNotNull { byId[it.sourceId] }
                            val on = lists.filter { it.enabled }
                            val isOpen = folder.key in open
                            item(key = "folder:${folder.key}") {
                                EntryRow(
                                    title = folder.name,
                                    detail = tr("{0} of {1} lists on", on.size, lists.size) + " · " + IptvSourceFolders.site(lists.firstOrNull()?.url.orEmpty()),
                                    sign = { SourceSign(on) },
                                    expanded = isOpen,
                                    onClick = { open = if (isOpen) open - folder.key else open + folder.key },
                                ) {
                                    if (on.isNotEmpty()) {
                                        val ids = on.mapTo(HashSet()) { it.id }
                                        SourceRefreshButton(ids, folder.name) { onRefresh(ids) }
                                    }
                                    RemoveAction(asking == folder.key, { asking = folder.key }) { asking = null; onRemove(lists) }
                                    OnOff(on.isNotEmpty()) { onToggle(lists, it) }
                                }
                            }
                            if (isOpen) {
                                items(folder.lists, key = { it.sourceId }) { list ->
                                    val source = byId[list.sourceId] ?: return@items
                                    EntryRow(title = list.label, detail = null, inside = true, sign = { if (source.enabled) SourceSign(listOf(source)) }) {
                                        if (source.enabled) SourceRefreshButton(setOf(source.id), list.label) { onRefresh(setOf(source.id)) }
                                        OnOff(source.enabled) { onToggle(listOf(source), it) }
                                    }
                                }
                            }
                        }
                    }
                    NuvioDesktopVerticalScrollbar(state = state, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Pill(tr("Close"), false, onDismiss) }
            }
        }
    }
}

/** In words: waiting, being read, how many channels and since when, or what went wrong. */
@Composable
internal fun SourceSign(sources: List<IptvSource>) {
    val states = sources.mapNotNull { IptvSession.states[it.id] }
    val failed = states.filterIsInstance<IptvSourceState.Failed>()
    val read = states.filterIsInstance<IptvSourceState.Read>()
    val reading = states.filterIsInstance<IptvSourceState.Reading>()
    val open = sources.count { it.id in IptvSession.loadingSources && IptvSession.states[it.id].let { state -> state == null || state is IptvSourceState.Reading } }
    val channels = read.sumOf { it.channels } + reading.sumOf { it.channels }
    val (text, color) = when {
        open > 0 && reading.isEmpty() && read.isEmpty() -> tr("Waiting its turn") to IptvMuted
        open > 0 -> (if (channels > 0) tr("Being read, {0} channels so far", channels) else tr("Being read, {0} %", reading.maxOfOrNull { it.percent } ?: 0)) to Color(0xFFFFC857)
        failed.isNotEmpty() && read.isEmpty() -> failed.first().reason to Color(0xFFFF8A9B)
        failed.isNotEmpty() -> tr("{0} channels, {1} lists do not answer", channels, failed.size) to Color(0xFFFFC857)
        read.isNotEmpty() -> (if (channels == 0 && read.any { it.movies > 0 }) tr("{0} films and series", read.sumOf { it.movies }) else tr("{0} channels", channels)) + " · " +
            java.text.SimpleDateFormat("HH:mm").format(java.util.Date(read.maxOf { it.at })) to Color(0xFF7FD8A4)
        else -> {
            val kept = remember(IptvSession.loadCount, sources) { val ids = sources.mapTo(HashSet()) { it.id }; IptvSession.guide.channels.count { it.sourceId in ids } }
            if (kept == 0) return
            tr("{0} channels", kept) to IptvMuted
        }
    }
    Text(text, fontSize = 11.5.sp, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private fun kindLabel(kind: String) = when (kind) {
    "xtream" -> "Xtream Codes"
    "stalker" -> tr("Stalker portal")
    else -> tr("M3U playlist")
}

@Composable
private fun Heading(text: String) {
    Text(
        text, fontSize = 10.5.sp, letterSpacing = 1.3.sp, fontWeight = FontWeight.SemiBold, color = IptvDim,
        modifier = Modifier.padding(start = 10.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = 12.sp, color = IptvMuted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
}

@Composable
private fun EntryRow(
    title: String,
    detail: String?,
    /** Null: nothing to open. */
    expanded: Boolean? = null,
    inside: Boolean = false,
    onClick: (() -> Unit)? = null,
    /** What is going on with it, under the address. */
    sign: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (inside) 44.dp else 58.dp).padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered && onClick != null) Color(0x14FFFFFF) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, enabled = onClick != null) { onClick?.invoke() }
            .padding(start = if (inside) 44.dp else 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (expanded != null) {
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                contentDescription = if (expanded) tr("Hide the lists") else tr("Show the lists"),
                tint = IptvMuted,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = if (inside) 13.sp else 14.sp,
                fontWeight = if (inside) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, fontSize = 11.5.sp, color = IptvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sign()
        }
        actions()
    }
}

@Composable
private fun OnOff(on: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = on,
        onCheckedChange = onChange,
        modifier = Modifier.scale(0.78f),
        colors = SwitchDefaults.colors(
            checkedTrackColor = Color(0xFFE6E6E9),
            checkedThumbColor = Color(0xFF17171A),
            uncheckedTrackColor = Color(0xFF2A2A2F),
            uncheckedThumbColor = Color(0xFF8A8A92),
            uncheckedBorderColor = Color(0xFF4A4A52),
        ),
    )
}

@Composable
private fun RemoveAction(sure: Boolean, onAsk: () -> Unit, onRemove: () -> Unit) {
    TextAction(if (sure) tr("Really remove?") else tr("Remove"), if (sure) Color(0xFFFF8A9B) else IptvMuted, if (sure) onRemove else onAsk)
}

@Composable
private fun TextAction(label: String, color: Color = IptvMuted, onClick: () -> Unit) {
    Text(
        label, fontSize = 12.sp, color = color, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 7.dp),
    )
}

@Composable
private fun Pill(label: String, strong: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
        color = if (strong) Color(0xFF101012) else IptvText,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (strong) IptvText else Color(0x17FFFFFF))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
    )
}
