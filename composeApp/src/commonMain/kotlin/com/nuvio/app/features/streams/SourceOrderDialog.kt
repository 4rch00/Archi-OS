package com.nuvio.app.features.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsNavigationRow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** One source as it stands in the list: [own] is what it calls itself, [origin] tells two of the same name apart. */
internal class OrderedSource(val id: String, val own: String, val kind: StringResource, val origin: String = "")

/** Where a source comes from, in short: the project on GitHub, otherwise the site. */
internal fun sourceOrigin(address: String): String {
    val parts = address.substringAfter("://").split('/').filter(String::isNotBlank)
    val host = parts.firstOrNull()?.substringAfter('@').orEmpty()
    return if (host in setOf("raw.githubusercontent.com", "github.com") && parts.size > 2) "${parts[1]}/${parts[2]}" else host
}

/** Sources for sports or channels only have no place among those of films and series. */
private fun isFilmOrSeries(type: String) = type.lowercase() in setOf("movie", "series", "anime")

/** Everything that can bring streams, in the order it has without a choice. */
internal fun allSources(): List<OrderedSource> {
    PluginRepository.initialize()
    val twins = addonNames()
    val addons = AddonRepository.uiState.value.addons.enabledAddons().mapNotNull { addon ->
        val manifest = addon.manifest?.takeIf { it.resources.any { resource -> resource.name == "stream" && resource.types.any(::isFilmOrSeries) } } ?: return@mapNotNull null
        OrderedSource(addon.streamAddonInstanceId(manifest.id), twins[addon.manifestUrl] ?: addon.displayTitle.ifBlank { manifest.name }, Res.string.source_kind_addon)
    }
    val plugins = PluginRepository.uiState.value.takeIf { AppFeaturePolicy.pluginsEnabled && it.pluginsEnabled }?.let { state ->
        val names = pluginNames()
        val scrapers = state.scrapers.filter { it.enabled }
        if (state.groupStreamsByRepository) scrapers.map { it.repositoryUrl }.distinct().map { OrderedSource("plugin-repo:${it.lowercase()}", names["plugin-repo:${it.lowercase()}"] ?: it, Res.string.source_kind_plugins, sourceOrigin(it)) }
        else scrapers.map { OrderedSource("plugin:${it.id}", names["plugin:${it.id}"] ?: it.name, Res.string.source_kind_plugin, names["plugin-repo:${it.repositoryUrl.lowercase()}"] ?: sourceOrigin(it.repositoryUrl)) }
    }.orEmpty()
    val servers = ServerRepository.enabledConnections().map { OrderedSource(ServerStreams.groupId(it.id), ServerRepository.sourceLabel(it), Res.string.source_kind_server) }
    return addons + plugins + servers
}

/** Leads to the list, from the add-ons as well as from the plugins. */
@Composable
internal fun SourceOrderRow() {
    val profiles by com.nuvio.app.features.profiles.ProfileRepository.state.collectAsStateWithLifecycle()
    if (profiles.activeProfile?.let { it.profileIndex != 1 && (it.usesPrimaryAddons || it.usesPrimaryPlugins) } == true) {
        Text(stringResource(Res.string.profile_primary_addons_required), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    var open by remember { mutableStateOf(false) }
    SettingsGroup(isTablet = true) {
        SettingsNavigationRow(
            title = stringResource(Res.string.source_order_title), description = stringResource(Res.string.source_order_hint),
            isTablet = true, onClick = { open = true },
        )
    }
    if (open) SourceOrderDialog { open = false }
}

@Composable
internal fun SourceOrderDialog(onDismiss: () -> Unit) {
    val choice by SourceOrder.choice.collectAsStateWithLifecycle()
    val sources = remember(choice) { choice.sorted(allSources(), OrderedSource::id) }
    var renaming by remember { mutableStateOf<OrderedSource?>(null) }
    val state = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(state) { from, to ->
        SourceOrder.setOrder(sources.map { it.id }.toMutableList().apply { add(to.index, removeAt(from.index)) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.source_order_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (sources.isEmpty()) Res.string.source_order_empty else Res.string.source_order_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (sources.isNotEmpty()) Text(tr("The pin keeps a source always in the list, on all your devices."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(sources, key = { _, source -> source.id }) { index, source ->
                        ReorderableItem(reorder, key = source.id) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(choice.nameOf(source.id, source.own), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val kind = stringResource(source.kind)
                                    // A renamed one still says what it is.
                                    Text(listOf(kind, if (source.id in choice.names) source.own else "", source.origin).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                val always = source.id in choice.always
                                IconButton(onClick = { SourceOrder.setAlways(source.id, !always) }) {
                                    Icon(if (always) Icons.Rounded.PushPin else Icons.Outlined.PushPin, tr("Always show"), Modifier.size(18.dp), tint = if (always) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { renaming = source }) { Icon(Icons.Rounded.Edit, stringResource(Res.string.source_order_rename), Modifier.size(18.dp)) }
                                IconButton(onClick = {}, modifier = Modifier.draggableHandle()) { Icon(Icons.Rounded.DragHandle, stringResource(Res.string.source_order_move), Modifier.size(20.dp)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done)) } },
        dismissButton = { TextButton(onClick = SourceOrder::reset) { Text(stringResource(Res.string.source_order_reset)) } },
    )
    renaming?.let { source ->
        var name by remember(source.id) { mutableStateOf(choice.nameOf(source.id, source.own)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(Res.string.source_order_rename)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, supportingText = { Text(stringResource(Res.string.source_order_rename_hint, source.own)) }) },
            confirmButton = {
                TextButton(onClick = {
                    SourceOrder.rename(source.id, name.takeIf { it.trim() != source.own }.orEmpty())
                    renaming = null
                }) { Text(stringResource(Res.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}
