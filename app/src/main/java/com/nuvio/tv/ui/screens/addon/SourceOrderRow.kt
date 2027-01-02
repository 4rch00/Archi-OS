@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.addon

import androidx.annotation.StringRes
import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.streams.SourceOrder
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/** [origin] tells two apart that were given the same name. */
class SourceEntry(val name: String, @StringRes val kind: Int, val origin: String = "")

/** Where a source comes from, in short: the project on GitHub, otherwise the site. */
internal fun sourceOrigin(address: String): String {
    val parts = address.substringAfter("://").split('/').filter(String::isNotBlank)
    val host = parts.firstOrNull()?.substringAfter('@').orEmpty()
    return if (host in setOf("raw.githubusercontent.com", "github.com") && parts.size > 2) "${parts[1]}/${parts[2]}" else host
}

@HiltViewModel
class SourceOrderViewModel @Inject constructor(
    private val addons: AddonRepository,
    private val plugins: PluginManager,
    private val servers: ServerRepository
) : ViewModel() {
    /** Everything that can bring streams, in the order it stands without a choice. */
    suspend fun sources(): List<SourceEntry> = buildList {
        servers.enabledConnections().forEach { add(SourceEntry(servers.sourceLabel(it), R.string.source_kind_server)) }
        addons.getInstalledAddons().first().enabledAddons()
            // Sources for sports or channels only have no place among those of films and series.
            .filter { addon -> addon.resources.any { r -> r.name == "stream" && r.types.ifEmpty { addon.rawTypes }.any { it.lowercase() in setOf("movie", "series", "anime") } } }
            .forEach { add(SourceEntry(it.displayName, R.string.source_kind_addon)) }
        if (plugins.pluginsEnabled.first()) {
            val scrapers = plugins.enabledScrapers.first()
            val collections = plugins.repositories.first().associateBy { it.id }
            if (plugins.groupStreamsByRepository.first()) {
                scrapers.forEach { scraper ->
                    val collection = collections[scraper.repositoryId]?.name?.takeIf(String::isNotBlank)
                    add(SourceEntry(collection ?: scraper.name, if (collection == null) R.string.source_kind_plugin else R.string.source_kind_plugins, sourceOrigin(collections[scraper.repositoryId]?.url.orEmpty())))
                }
            } else {
                scrapers.forEach { add(SourceEntry(it.name, R.string.source_kind_plugin, collections[it.repositoryId]?.name.orEmpty())) }
            }
        }
    }.distinctBy { it.name }
}

/** What the user calls a source; follows a new name at once. */
@Composable
internal fun sourceLabel(own: String): String = SourceOrder.choice.collectAsStateWithLifecycle().value.nameOf(own)

/** Opens the list in which add-ons, plugins and media servers are put in order and renamed. */
@Composable
internal fun SourceOrderRow() {
    var open by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.source_order_title),
        subtitle = stringResource(R.string.source_order_hint),
        onClick = { open = true },
        leadingIcon = Icons.Default.SwapVert
    )
    if (open) SourceOrderDialog(onDismiss = { open = false })
}

@Composable
internal fun SourceOrderDialog(onDismiss: () -> Unit, viewModel: SourceOrderViewModel = hiltViewModel()) {
    val choice by SourceOrder.choice.collectAsStateWithLifecycle()
    var sources by remember { mutableStateOf<List<SourceEntry>?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { sources = viewModel.sources() }
    val shown = choice.sorted(sources.orEmpty(), { it.name })

    fun move(from: Int, to: Int) = SourceOrder.setOrder(shown.map { it.name }.toMutableList().apply { add(to, removeAt(from)) })

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.source_order_title),
        subtitle = stringResource(if (sources?.isEmpty() == true) R.string.source_order_empty else R.string.source_order_how),
        width = 900.dp,
        usePlatformDefaultWidth = false,
        contentSpacing = NuvioTheme.spacing.sm,
        scrollContent = true
    ) {
        shown.forEachIndexed { index, source ->
            // The key keeps the focus on the button of the source that moves.
            key(source.name) {
                // The list follows the source that is being moved.
                val view = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                var held by remember { mutableStateOf(false) }
                LaunchedEffect(index) { if (held) view.bringIntoView() }
                Row(
                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(view).onFocusChanged { held = it.hasFocus },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${index + 1}. ${choice.nameOf(source.name)}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = NuvioTheme.colors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = listOf(stringResource(source.kind), if (choice.nameOf(source.name) != source.name) source.name else "", source.origin).filter(String::isNotBlank).joinToString(" · "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                    val always = source.name in choice.always
                    SettingsDialogActionButton(
                        text = if (always) "✓ " + tr("Always show") else tr("Always show"),
                        onClick = { SourceOrder.setAlways(source.name, !always) }, primary = always
                    )
                    // Both stay focusable at the ends, so the focus never jumps away while moving.
                    SettingsDialogActionButton(text = "▲", onClick = { if (index > 0) move(index, index - 1) })
                    SettingsDialogActionButton(text = "▼", onClick = { if (index < shown.lastIndex) move(index, index + 1) })
                    SettingsDialogActionButton(text = stringResource(R.string.source_order_rename), onClick = { renaming = source.name })
                }
            }
        }
        SettingsDialogActionRow {
            if (choice != com.nuvio.tv.core.streams.SourceChoice()) {
                SettingsDialogActionButton(text = stringResource(R.string.source_order_reset), onClick = SourceOrder::reset)
            }
            SettingsDialogActionButton(text = stringResource(R.string.source_order_done), onClick = onDismiss, primary = true)
        }
    }
    renaming?.let { own ->
        var name by remember(own) { mutableStateOf(choice.names[own].orEmpty()) }
        val save = {
            SourceOrder.rename(own, name)
            renaming = null
        }
        NuvioDialog(onDismiss = { renaming = null }, title = stringResource(R.string.source_order_rename), subtitle = own) {
            InputField(
                value = name, onValueChange = { name = it }, placeholder = stringResource(R.string.source_order_rename_hint, own),
                imeAction = ImeAction.Done, onImeAction = save, modifier = Modifier.fillMaxWidth()
            )
            SettingsDialogActionRow {
                SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = { renaming = null })
                SettingsDialogActionButton(text = stringResource(R.string.source_order_done), onClick = save, primary = true)
            }
        }
    }
}
