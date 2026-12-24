package com.nuvio.app.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** A bottom sheet in the Music look: charcoal, scrolling, with the page's own side gutters. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoreSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MusicPalette.surface,
        contentColor = MusicPalette.text,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun StoreSheetTitle(title: String, detail: String? = null) {
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, color = MusicPalette.text, fontFamily = MusicSans, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (detail != null) Text(text = detail, color = MusicPalette.textMuted, fontFamily = MusicSans, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// One module's details
// ---------------------------------------------------------------------------------------------------------------

/**
 * Everything the list says about one module, and the Add button. A module that needs a newer Nuvio can still be
 * added; the sheet says why it will stay off.
 */
@Composable
internal fun StoreDetailsSheet(
    item: MusicStoreItem,
    state: MusicStoreAddState,
    problem: MusicModuleProblem?,
    sourceName: String,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    StoreSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StoreIcon(item.icon, item.category, 72.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    color = MusicPalette.text,
                    fontFamily = MusicSans,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                val byline = storeByline(item, showCategory = true)
                if (byline.isNotEmpty()) {
                    Text(text = byline, color = MusicPalette.textMuted, fontFamily = MusicSans, fontSize = 13.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StoreCompatBadge(item.compatibility)
        }
        StoreFlairRow(item.flairs)
        if (item.description.isNotBlank()) {
            Text(
                text = item.description,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        SettingsCard {
            InfoRow(
                Icons.Default.Extension,
                stringResource(Res.string.music_mstore_detail_shelf),
                stringResource(moduleCategoryText(item.category)),
            )
            InfoRow(
                Icons.Default.Palette,
                stringResource(Res.string.music_modules_detail_kinds),
                item.kinds.joinToString(", ").ifBlank { "-" },
            )
            InfoRow(
                Icons.Default.CloudDownload,
                stringResource(Res.string.music_mstore_detail_list),
                sourceName,
            )
            InfoRow(
                Icons.Default.Link,
                stringResource(Res.string.music_mstore_detail_link),
                item.url.substringAfter("://"),
            )
            if (item.essential?.sha256 != null) {
                InfoRow(
                    Icons.Default.CheckCircle,
                    stringResource(Res.string.music_mstore_detail_checked),
                    stringResource(Res.string.music_mstore_detail_checked_body),
                )
            }
        }
        if (!item.worksNow) {
            MusicStateCard(
                icon = Icons.Default.Lock,
                title = stringResource(Res.string.music_modules_needs_newer),
                body = stringResource(Res.string.music_mstore_needs_newer_why_long),
            )
        }
        if (problem != null) {
            Text(
                text = stringResource(moduleProblemText(problem)),
                color = MusicPalette.accentCoral,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        if (state == MusicStoreAddState.ADDED) {
            SettingsNote(stringResource(Res.string.music_mstore_added_hint))
        } else if (state == MusicStoreAddState.ADD || state == MusicStoreAddState.RETRY) {
            SettingsNote(stringResource(Res.string.music_mstore_starts_off))
        }
        StoreAddButton(state = state, name = item.name, onClick = onAdd, modifier = Modifier.fillMaxWidth())
        MusicStatePill(label = stringResource(Res.string.music_modules_close), onClick = onDismiss)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Updates
// ---------------------------------------------------------------------------------------------------------------

/** Installed modules with a newer copy waiting, each with its own Update button and one Update all. */
@Composable
internal fun StoreUpdatesSheet(
    installed: List<InstalledModule>,
    working: Set<String>,
    checking: Boolean,
    onUpdate: (InstalledModule) -> Unit,
    onUpdateAll: (List<InstalledModule>) -> Unit,
    onCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    val waiting = MusicStoreLogic.updatable(installed)
    val selection = MusicStoreLogic.updateAllSelection(installed, working)
    StoreSheet(onDismiss) {
        StoreSheetTitle(
            title = stringResource(Res.string.music_mstore_updates_title),
            detail = stringResource(Res.string.music_mstore_updates_count, waiting.size),
        )
        if (waiting.isEmpty()) {
            SettingsNote(stringResource(Res.string.music_mstore_updates_none))
        } else {
            MusicStatePill(
                label = stringResource(
                    if (selection.isEmpty()) Res.string.music_modules_updating else Res.string.music_mstore_update_all
                ),
                primary = true,
                icon = Icons.Default.Download,
                onClick = { if (selection.isNotEmpty()) onUpdateAll(selection) },
            )
            SettingsCard {
                waiting.forEach { module ->
                    val busy = MusicStoreLogic.updateKey(module.id) in working
                    val newVersion = module.updateVersion?.takeIf { it.isNotBlank() }
                    ActionRow(
                        icon = moduleCategoryIcon(module.category),
                        title = module.name,
                        detail = if (newVersion != null) {
                            stringResource(Res.string.music_mstore_updates_versions, module.version, newVersion)
                        } else {
                            stringResource(Res.string.music_mstore_updates_newer_copy)
                        },
                    ) {
                        StoreAddButton(
                            state = if (busy) MusicStoreAddState.ADDING else MusicStoreAddState.UPDATE,
                            name = module.name,
                            onClick = { onUpdate(module) },
                        )
                    }
                }
            }
        }
        MusicStatePill(
            label = stringResource(if (checking) Res.string.music_modules_checking else Res.string.music_modules_check_updates),
            icon = Icons.Default.Refresh,
            onClick = { if (!checking) onCheck() },
        )
        MusicStatePill(label = stringResource(Res.string.music_modules_close), onClick = onDismiss)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Adding several essentials at once
// ---------------------------------------------------------------------------------------------------------------

/**
 * The essentials packs with a switch each (everything that is not added yet starts picked) and one button that adds
 * the picked ones in turn. Each row shows its own progress, so the sheet can stay open while they come in.
 */
@Composable
internal fun StoreBatchSheet(
    packs: List<MusicStoreItem>,
    installed: List<InstalledModule>,
    working: Set<String>,
    failed: Map<String, MusicModuleProblem>,
    onAddAll: (List<MusicStoreItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val chosen: SnapshotStateList<String> = remember(packs.map { it.key }) {
        mutableStateListOf<String>().apply {
            addAll(MusicStoreLogic.toAdd(packs, installed, emptySet()).map { it.key })
        }
    }
    val pending = MusicStoreLogic.toAdd(packs, installed, working).filter { it.key in chosen }
    StoreSheet(onDismiss) {
        StoreSheetTitle(
            title = stringResource(Res.string.music_mstore_batch_title),
            detail = stringResource(Res.string.music_mstore_batch_sub),
        )
        SettingsCard {
            packs.forEach { pack ->
                val state = MusicStoreLogic.addState(pack, installed, working, failed.keys)
                val picked = pack.key in chosen
                ActionRow(
                    icon = moduleCategoryIcon(pack.category),
                    title = pack.name,
                    detail = listOfNotNull(
                        pack.author,
                        stringResource(
                            if (pack.worksNow) Res.string.music_modules_catalog_works else Res.string.music_modules_needs_newer
                        ),
                    ).joinToString(" · "),
                ) {
                    when (state) {
                        MusicStoreAddState.ADDED,
                        MusicStoreAddState.ADDING,
                        MusicStoreAddState.UPDATE -> StoreAddButton(state = state, name = pack.name, onClick = {})
                        else -> ModuleSwitch(
                            checked = picked,
                            enabled = true,
                            description = stringResource(Res.string.music_modules_switch_a11y, pack.name),
                            onChange = { on ->
                                if (on) {
                                    if (pack.key !in chosen) chosen.add(pack.key)
                                } else {
                                    chosen.remove(pack.key)
                                }
                            },
                        )
                    }
                }
            }
        }
        failed.keys.firstOrNull { key -> packs.any { it.key == key } }?.let { key ->
            failed[key]?.let { problem ->
                Text(
                    text = stringResource(moduleProblemText(problem)),
                    color = MusicPalette.accentCoral,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        SettingsNote(stringResource(Res.string.music_mstore_starts_off))
        MusicStatePill(
            label = if (pending.isEmpty()) {
                stringResource(Res.string.music_mstore_batch_nothing)
            } else {
                stringResource(Res.string.music_mstore_batch_add, pending.size)
            },
            primary = true,
            icon = Icons.Default.Download,
            onClick = { if (pending.isNotEmpty()) onAddAll(pending) },
        )
        MusicStatePill(label = stringResource(Res.string.music_modules_close), onClick = onDismiss)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Where the store reads from
// ---------------------------------------------------------------------------------------------------------------

/**
 * The store's sources: the built-in lists can be switched off, and the listener can add or remove https catalogs
 * of their own. Nothing here installs anything.
 */
@Composable
internal fun StoreSourcesSheet(
    sources: List<MusicModuleCatalogSource>,
    snapshots: Map<String, MusicModuleCatalogSnapshot>,
    refreshing: Boolean,
    saving: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var newCatalog by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<MusicStoreNotice?>(null) }
    StoreSheet(onDismiss) {
        StoreSheetTitle(
            title = stringResource(Res.string.music_mstore_sources_title),
            detail = stringResource(Res.string.music_mstore_sources_sub),
        )
        SettingsCard {
            sources.forEach { source ->
                val snapshot = snapshots[source.id]
                val count = (snapshot?.entries?.size ?: 0) + (snapshot?.essentials?.size ?: 0)
                val sourceProblem = snapshot?.problem
                val fetchedBefore = snapshot?.fetchedAt != null
                val builtInLabel = stringResource(Res.string.music_modules_catalog_built_in)
                val detail = when {
                    !source.enabled -> stringResource(Res.string.music_mstore_source_off)
                    sourceProblem != null -> stringResource(moduleProblemText(sourceProblem))
                    fetchedBefore -> stringResource(Res.string.music_mstore_source_count, count) +
                        (if (source.builtIn) " · $builtInLabel" else "")
                    source.builtIn -> builtInLabel
                    else -> source.url.substringAfter("://")
                }
                ActionRow(
                    icon = if (source.builtIn) Icons.Default.CheckCircle else Icons.Default.Link,
                    title = source.name,
                    detail = detail,
                ) {
                    if (!source.builtIn) {
                        RoundIconButton(
                            icon = Icons.Default.Delete,
                            description = stringResource(Res.string.music_modules_catalog_remove_a11y, source.name),
                            onClick = { MusicModuleCatalogs.removeSource(source.id) },
                        )
                    }
                    ModuleSwitch(
                        checked = source.enabled,
                        enabled = true,
                        description = stringResource(Res.string.music_modules_switch_a11y, source.name),
                        onChange = { on ->
                            MusicModuleCatalogs.setSourceEnabled(source.id, on)
                            if (on) scope.launch { runCatching { MusicModuleCatalogs.refresh() } }
                        },
                    )
                }
            }
        }
        SettingsPanel(
            title = stringResource(Res.string.music_modules_catalog_add),
            detail = stringResource(Res.string.music_mstore_sources_trust),
        ) {
            MusicTextField(
                label = stringResource(Res.string.music_modules_catalog_add),
                value = newCatalog,
                placeholder = stringResource(Res.string.music_modules_catalog_hint),
                onValueChange = { newCatalog = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatePill(
                    label = stringResource(Res.string.music_modules_catalog_add),
                    primary = true,
                    onClick = {
                        val problem = MusicModuleCatalogs.addSource(newCatalog)
                        if (problem == null) {
                            newCatalog = ""
                            status = MusicStoreNotice(Res.string.music_modules_catalog_added)
                            scope.launch { runCatching { MusicModuleCatalogs.refresh() } }
                        } else {
                            status = MusicStoreNotice(moduleProblemText(problem), problem = true)
                        }
                    },
                )
                MusicStatePill(
                    label = stringResource(if (refreshing) Res.string.music_modules_checking else Res.string.music_modules_catalog_refresh),
                    icon = Icons.Default.Refresh,
                    onClick = { if (!refreshing) onRefresh() },
                )
            }
        }
        status?.let { notice ->
            Text(
                text = stringResource(notice.res),
                color = if (notice.problem) MusicPalette.accentCoral else MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        if (sources.none { it.enabled }) SettingsNote(stringResource(Res.string.music_modules_catalog_none_on))
        SettingsNote(
            stringResource(if (saving) Res.string.music_mstore_sources_data_saver_on else Res.string.music_mstore_sources_refresh_note)
        )
        MusicStatePill(label = stringResource(Res.string.music_modules_close), onClick = onDismiss)
    }
}
