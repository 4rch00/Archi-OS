package com.nuvio.app.music

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A line under the page's controls, read out when it changes: a resource and, when it has one, its argument. */
private data class ModulesStatus(val res: StringResource, val arg: String? = null)

private enum class AddMode { MENU, LINK, GITHUB }

internal fun moduleProblemText(problem: MusicModuleProblem): StringResource = when (problem) {
    MusicModuleProblem.NOT_A_LINK -> Res.string.music_modules_err_not_a_link
    MusicModuleProblem.NOT_HTTPS -> Res.string.music_modules_err_not_https
    MusicModuleProblem.UNREACHABLE -> Res.string.music_modules_err_unreachable
    MusicModuleProblem.NO_RELEASE -> Res.string.music_modules_err_no_release
    MusicModuleProblem.NO_MODULE_IN_RELEASE -> Res.string.music_modules_err_no_module_in_release
    MusicModuleProblem.DOWNLOAD_TOO_BIG -> Res.string.music_modules_err_download_too_big
    MusicModuleProblem.NOT_A_ZIP -> Res.string.music_modules_err_not_a_zip
    MusicModuleProblem.ZIP_TOO_BIG -> Res.string.music_modules_err_zip_too_big
    MusicModuleProblem.UNSAFE_ZIP -> Res.string.music_modules_err_unsafe_zip
    MusicModuleProblem.NO_MANIFEST -> Res.string.music_modules_err_no_manifest
    MusicModuleProblem.BAD_MANIFEST -> Res.string.music_modules_err_bad_manifest
    MusicModuleProblem.MANIFEST_TOO_BIG -> Res.string.music_modules_err_manifest_too_big
    MusicModuleProblem.NOT_A_MODULE -> Res.string.music_modules_err_not_a_module
    MusicModuleProblem.MISSING_FILES -> Res.string.music_modules_err_missing_files
    MusicModuleProblem.RUNS_CODE -> Res.string.music_modules_err_runs_code
    MusicModuleProblem.TOUCHES_PROTECTED -> Res.string.music_modules_err_touches_protected
    MusicModuleProblem.ID_MISMATCH -> Res.string.music_modules_err_id_mismatch
    MusicModuleProblem.NOT_INSTALLED -> Res.string.music_modules_err_not_installed
    MusicModuleProblem.CHANGED_FILE -> Res.string.music_modules_err_changed_file
    MusicModuleProblem.DATA_SAVER -> Res.string.music_modules_err_data_saver
    MusicModuleProblem.STORAGE -> Res.string.music_modules_err_storage
    MusicModuleProblem.BAD_CATALOG -> Res.string.music_modules_err_bad_catalog
    MusicModuleProblem.NO_UPDATE_SOURCE -> Res.string.music_modules_err_no_update_source
}

internal fun moduleCategoryText(category: String): StringResource = when (category) {
    MusicModuleCategories.LOOKS -> Res.string.music_modules_cat_looks
    MusicModuleCategories.SOURCES -> Res.string.music_modules_cat_sources
    MusicModuleCategories.PACKS -> Res.string.music_modules_cat_packs
    MusicModuleCategories.INTEGRATIONS -> Res.string.music_modules_cat_integrations
    MusicModuleCategories.AUDIO_FX -> Res.string.music_modules_cat_audio_fx
    MusicModuleCategories.MINIGAMES -> Res.string.music_modules_cat_minigames
    MusicModuleCategories.LYRICS -> Res.string.music_modules_cat_lyrics
    MusicModuleCategories.INFO -> Res.string.music_modules_cat_info
    else -> Res.string.music_modules_cat_tools
}

internal fun moduleCategoryIcon(category: String): ImageVector = when (category) {
    MusicModuleCategories.LOOKS -> Icons.Default.Palette
    MusicModuleCategories.SOURCES, MusicModuleCategories.LYRICS, MusicModuleCategories.INFO -> Icons.Default.MusicNote
    MusicModuleCategories.AUDIO_FX -> Icons.Default.Equalizer
    else -> Icons.Default.Extension
}

/** The overview row's one-line summary: "None installed" or "2 on of 5". */
@Composable
internal fun rememberMusicModulesSummary(): String {
    val context = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { MusicModuleHost.init(context) } }
    val installed by MusicModuleHost.installed.collectAsState()
    return if (installed.isEmpty()) {
        stringResource(Res.string.music_modules_sub_none)
    } else {
        stringResource(Res.string.music_modules_sub_count, installed.count { it.active }, installed.size)
    }
}

/**
 * The Modules page: the way back to the original interface first, then the installed modules with a switch
 * each, and sheets for adding, details and the catalogs. No module can change or cover this page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicModulesPage(startInStore: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed by MusicModuleHost.installed.collectAsState()
    var status by remember { mutableStateOf<ModulesStatus?>(null) }
    var working by remember { mutableStateOf(false) }
    var detailsId by remember { mutableStateOf<String?>(null) }
    var addMode by remember { mutableStateOf<AddMode?>(null) }
    var storeOpen by rememberSaveable { mutableStateOf(startInStore) }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { MusicModuleHost.init(context) } }

    fun report(result: MusicModuleInstallResult, updated: Boolean) {
        status = when (result) {
            is MusicModuleInstallResult.Installed -> ModulesStatus(
                if (updated) Res.string.music_modules_updated else Res.string.music_modules_added,
                result.module.name,
            )
            is MusicModuleInstallResult.Failed -> ModulesStatus(moduleProblemText(result.problem))
        }
    }

    fun launchInstall(updated: Boolean = false, block: suspend () -> MusicModuleInstallResult) {
        if (working) return
        working = true
        status = ModulesStatus(if (updated) Res.string.music_modules_updating else Res.string.music_modules_installing)
        scope.launch {
            val result = runCatching { block() }.getOrElse { MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE) }
            working = false
            report(result, updated)
            if (result is MusicModuleInstallResult.Installed) addMode = null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launchInstall { MusicModuleInstaller.installFromUri(context, uri) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Always first and always here, whatever is installed: one tap turns every module off.
        val anyOn = installed.any { it.enabled }
        MusicStateCard(
            icon = Icons.Default.Refresh,
            title = stringResource(Res.string.music_modules_back_title),
            body = stringResource(if (anyOn) Res.string.music_modules_back_detail else Res.string.music_modules_back_none),
        ) {
            if (anyOn) {
                MusicStatePill(
                    label = stringResource(Res.string.music_modules_back_title),
                    primary = true,
                    onClick = {
                        MusicModuleHost.disableAll()
                        status = ModulesStatus(Res.string.music_modules_back_done)
                    },
                )
            }
        }

        // The store comes first among the ways to add: it is where most modules are found.
        LinkRow(
            icon = Icons.Default.Extension,
            title = stringResource(Res.string.music_mstore_entry_title),
            summary = stringResource(Res.string.music_mstore_entry_detail),
            onClick = { storeOpen = true },
        )

        // Mochy's own store is a forum in its community, behind a sign-in there. Nothing is signed in here: this
        // opens the community in the browser, and a module found there is added with Add module.
        val communityContext = LocalContext.current
        LinkRow(
            icon = Icons.Default.Link,
            title = stringResource(Res.string.music_modules_community_title),
            summary = stringResource(Res.string.music_modules_community_detail),
            onClick = {
                runCatching {
                    communityContext.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(MODULE_COMMUNITY_URL))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicStatePill(
                label = stringResource(Res.string.music_modules_add),
                primary = true,
                icon = Icons.Default.Add,
                onClick = { addMode = AddMode.MENU },
            )
            if (installed.any { it.source.canUpdate }) {
                MusicStatePill(
                    label = stringResource(if (working) Res.string.music_modules_checking else Res.string.music_modules_check_updates),
                    onClick = {
                        if (!working) {
                            working = true
                            scope.launch {
                                runCatching { MusicModuleCatalogs.refresh(force = true) }
                                runCatching { MusicModuleInstaller.checkUpdates(context, force = true) }
                                working = false
                            }
                        }
                    },
                )
            }
        }

        StatusLine(status)

        Head(stringResource(Res.string.music_modules_head_installed))
        if (installed.isEmpty()) {
            SettingsNote(stringResource(Res.string.music_modules_empty))
        } else {
            SettingsCard {
                installed.forEach { module ->
                    ModuleRow(
                        module = module,
                        onToggle = { on -> MusicModuleHost.setEnabled(module.id, on) },
                        onUpdate = { launchInstall(updated = true) { MusicModuleInstaller.update(context, module.id) } },
                        onDetails = { detailsId = module.id },
                    )
                }
            }
        }
    }

    detailsId?.let { id ->
        val module = installed.firstOrNull { it.id == id }
        if (module != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            NuvioModalBottomSheet(
                onDismissRequest = { detailsId = null },
                sheetState = sheetState,
                containerColor = MusicPalette.surface,
                contentColor = MusicPalette.text,
            ) {
                ModuleDetails(
                    module = module,
                    working = working,
                    onUpdate = { launchInstall(updated = true) { MusicModuleInstaller.update(context, module.id) } },
                    onMove = { up -> MusicModuleHost.move(module.id, up) },
                    onRemove = {
                        MusicModuleHost.remove(module.id)
                        detailsId = null
                        status = ModulesStatus(Res.string.music_modules_removed)
                    },
                    onClose = { detailsId = null },
                )
            }
        }
    }

    addMode?.let { mode ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        NuvioModalBottomSheet(
            onDismissRequest = { addMode = null },
            sheetState = sheetState,
            containerColor = MusicPalette.surface,
            contentColor = MusicPalette.text,
        ) {
            SheetBody {
                when (mode) {
                    AddMode.MENU -> AddMenu(
                        onStore = {
                            addMode = null
                            storeOpen = true
                        },
                        onPick = { picked ->
                            if (picked == null) {
                                picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                            } else {
                                addMode = picked
                            }
                        },
                    )
                    AddMode.LINK -> LinkForm(
                        title = stringResource(Res.string.music_modules_src_link),
                        hint = stringResource(Res.string.music_modules_link_hint),
                        working = working,
                        status = status,
                        onSubmit = { text -> launchInstall { MusicModuleInstaller.installFromLink(context, text) } },
                    )
                    AddMode.GITHUB -> LinkForm(
                        title = stringResource(Res.string.music_modules_src_github),
                        hint = stringResource(Res.string.music_modules_github_hint),
                        working = working,
                        status = status,
                        onSubmit = { text -> launchInstall { MusicModuleInstaller.installFromGitHub(context, text) } },
                    )
                }
            }
        }
    }

    if (storeOpen) MusicModuleStoreOverlay(onClose = { storeOpen = false })
}

@Composable
private fun SheetBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun StatusLine(status: ModulesStatus?) {
    val text = status?.let { s -> s.arg?.let { stringResource(s.res, it) } ?: stringResource(s.res) }.orEmpty()
    Text(
        text = text,
        color = MusicPalette.textSecondary,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun SheetTitle(title: String, detail: String? = null) {
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, color = MusicPalette.text, fontFamily = MusicSans, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (detail != null) Text(text = detail, color = MusicPalette.textMuted, fontFamily = MusicSans, fontSize = 13.sp)
    }
}

/** A switch drawn like [ToggleRow]'s, for rows that also carry other controls. */
@Composable
internal fun ModuleSwitch(checked: Boolean, enabled: Boolean, description: String, onChange: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val track by animateColorAsState(
        targetValue = when {
            !enabled -> MusicPalette.surfaceRaised
            checked -> MusicPalette.accent
            else -> MusicPalette.surfaceFocused
        },
        animationSpec = motionTween(200),
        label = "moduleSwitchTrack"
    )
    val knob by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 0.8f, stiffness = 500f),
        label = "moduleSwitchKnob"
    )
    Box(
        Modifier
            .size(width = 58.dp, height = 44.dp)
            .clip(CircleShape)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = description }
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .width(50.dp)
                .height(30.dp)
                .clip(CircleShape)
                .background(track)
                .padding(3.dp)
        ) {
            Box(
                Modifier
                    .align(BiasAlignment(horizontalBias = knob * 2f - 1f, verticalBias = 0f))
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (enabled) Color.White else MusicPalette.textMuted)
            )
        }
    }
}

@Composable
private fun ModuleRow(
    module: InstalledModule,
    onToggle: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onDetails: () -> Unit,
) {
    val category = stringResource(moduleCategoryText(module.category))
    val detail = if (module.needsNewerApp) {
        "$category · ${stringResource(Res.string.music_modules_needs_newer)}"
    } else {
        "$category · ${module.version}"
    }
    ActionRow(
        icon = if (module.needsNewerApp) Icons.Default.Lock else moduleCategoryIcon(module.category),
        title = module.name,
        detail = detail,
        modifier = Modifier.clickable(onClick = onDetails),
    ) {
        if (module.updateAvailable && module.source.canUpdate) {
            MusicStatePill(
                label = stringResource(Res.string.music_modules_update),
                onClick = onUpdate,
            )
        }
        RoundIconButton(
            icon = Icons.Default.Info,
            description = stringResource(Res.string.music_modules_details_a11y, module.name),
            onClick = onDetails,
        )
        ModuleSwitch(
            checked = module.enabled && !module.needsNewerApp,
            enabled = !module.needsNewerApp,
            description = stringResource(Res.string.music_modules_switch_a11y, module.name),
            onChange = onToggle,
        )
    }
}

@Composable
private fun ModuleDetails(
    module: InstalledModule,
    working: Boolean,
    onUpdate: () -> Unit,
    onMove: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    SheetBody {
        SheetTitle(
            title = module.name,
            detail = stringResource(moduleCategoryText(module.category)) + " · " +
                stringResource(Res.string.music_modules_detail_version, module.version),
        )
        if (module.description.isNotBlank()) SettingsNote(module.description)
        SettingsCard {
            module.author?.let { InfoRow(Icons.Default.Info, stringResource(Res.string.music_modules_detail_by, it), "") }
            if (module.source.label.isNotBlank()) {
                InfoRow(
                    when (module.source.type) {
                        MusicModuleSourceType.GITHUB -> Icons.Default.CloudDownload
                        MusicModuleSourceType.FILE -> Icons.Default.Folder
                        else -> Icons.Default.Link
                    },
                    stringResource(Res.string.music_modules_detail_from, module.source.label),
                    stringResource(
                        Res.string.music_modules_detail_added,
                        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(module.installedAt)),
                    ),
                )
            }
            InfoRow(Icons.Default.Palette, stringResource(Res.string.music_modules_detail_kinds), module.kinds.joinToString(", "))
            val granted = MusicModulePermissions.grantedCapabilities(module.capabilities)
            val notGranted = module.capabilities - granted.toSet()
            InfoRow(
                Icons.Default.Lock,
                stringResource(Res.string.music_modules_detail_needs),
                when {
                    module.capabilities.isEmpty() -> stringResource(Res.string.music_modules_detail_needs_none)
                    notGranted.isEmpty() -> module.capabilities.joinToString(", ")
                    else -> stringResource(Res.string.music_modules_detail_not_granted, notGranted.joinToString(", "))
                },
            )
        }
        MusicModuleSourceStatusView(module)
        // a theme's own options show while it is on
        val skinModules by MusicSkinHost.modules.collectAsState()
        skinModules.firstOrNull { it.moduleId == module.id }?.let { SkinSettingsPanel(it) }
        if (module.needsNewerApp) {
            MusicStateCard(
                icon = Icons.Default.Lock,
                title = stringResource(Res.string.music_modules_needs_newer),
                body = stringResource(Res.string.music_modules_needs_newer_detail),
            )
        }
        if (module.unknownFields.isNotEmpty()) {
            SettingsNote(stringResource(Res.string.music_modules_newer_parts, module.unknownFields.joinToString(", ")))
        }
        if (module.updateAvailable && module.source.canUpdate) {
            SettingsNote(stringResource(Res.string.music_modules_detail_update_waiting, module.updateVersion.orEmpty().ifBlank { "-" }))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (module.source.canUpdate && module.updateAvailable) {
                MusicStatePill(
                    label = stringResource(if (working) Res.string.music_modules_updating else Res.string.music_modules_update),
                    primary = true,
                    onClick = { if (!working) onUpdate() },
                )
            }
            RoundIconButton(Icons.Default.ArrowUpward, stringResource(Res.string.music_modules_move_up), { onMove(true) })
            RoundIconButton(Icons.Default.ArrowDownward, stringResource(Res.string.music_modules_move_down), { onMove(false) })
        }
        if (confirmRemove) {
            SettingsNote(stringResource(Res.string.music_modules_remove_confirm, module.name))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatePill(label = stringResource(Res.string.music_modules_remove), primary = true, icon = Icons.Default.Delete, onClick = onRemove)
                MusicStatePill(label = stringResource(Res.string.music_modules_cancel), onClick = { confirmRemove = false })
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatePill(label = stringResource(Res.string.music_modules_remove), icon = Icons.Default.Delete, onClick = { confirmRemove = true })
                MusicStatePill(label = stringResource(Res.string.music_modules_close), onClick = onClose)
            }
        }
    }
}

/** The four ways in. [onPick] gets the next form, or null for the file picker. */
@Composable
private fun AddMenu(onStore: () -> Unit, onPick: (AddMode?) -> Unit) {
    SheetTitle(stringResource(Res.string.music_modules_add_title), stringResource(Res.string.music_modules_add_sub))
    SettingsCard {
        LinkRow(Icons.Default.Link, stringResource(Res.string.music_modules_src_link), stringResource(Res.string.music_modules_src_link_detail), { onPick(AddMode.LINK) }, flat = true)
        LinkRow(Icons.Default.CloudDownload, stringResource(Res.string.music_modules_src_github), stringResource(Res.string.music_modules_src_github_detail), { onPick(AddMode.GITHUB) }, flat = true)
        LinkRow(Icons.Default.Folder, stringResource(Res.string.music_modules_src_file), stringResource(Res.string.music_modules_src_file_detail), { onPick(null) }, flat = true)
        LinkRow(Icons.Default.Extension, stringResource(Res.string.music_modules_src_catalog), stringResource(Res.string.music_modules_src_catalog_detail), onStore, flat = true)
    }
}

@Composable
private fun LinkForm(
    title: String,
    hint: String,
    working: Boolean,
    status: ModulesStatus?,
    onSubmit: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    SheetTitle(title, stringResource(Res.string.music_modules_add_sub))
    MusicTextField(
        label = title,
        value = text,
        placeholder = hint,
        onValueChange = { text = it },
        onDone = { if (!working && text.isNotBlank()) onSubmit(text) },
        modifier = Modifier.fillMaxWidth()
    )
    MusicStatePill(
        label = stringResource(if (working) Res.string.music_modules_installing else Res.string.music_modules_install),
        primary = true,
        onClick = { if (!working && text.isNotBlank()) onSubmit(text) },
    )
    StatusLine(status)
}

/** Where Mochy's modules are shared; the page only opens it in the browser. */
private const val MODULE_COMMUNITY_URL = "https://discord.gg/NTmqVphbRY"
