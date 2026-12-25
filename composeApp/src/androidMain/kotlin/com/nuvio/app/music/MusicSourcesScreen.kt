package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The result of testing one source, kept until the page is left. */
private data class SourceTestResult(
    val id: String,
    val ok: Boolean,
    val body: String,
    val detail: String?,
)

/**
 * Settings → Music sources.
 *
 * A source is a web address that answers search and stream requests. Nuvio reads its manifest,
 * asks it for songs and plays what it returns. Nothing a source serves is run as code.
 *
 * The list shows every source with an on/off switch; opening one shows its status, quality,
 * a test button and the technical details.
 */
@Composable
internal fun MusicSourcesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val addons by MusicAddonRegistry.configs.collectAsState()
    val lossless by MusicLosslessOutput.state.collectAsState()
    val preferAddons by MusicSettings.preferAddonSources.collectAsState()
    val scope = rememberCoroutineScope()

    var ready by remember { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var removeId by remember { mutableStateOf<String?>(null) }
    var url by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var addDetail by remember { mutableStateOf<String?>(null) }
    var testingId by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<SourceTestResult?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val pasteFirst = stringResource(Res.string.music_src_paste_first)
    val addFailedBody = stringResource(Res.string.music_src_add_failed_body)

    LaunchedEffect(Unit) {
        MusicAddonRegistry.init(context)
        MusicLosslessOutput.init(context)
        MusicLosslessOutput.refresh()
        MusicSettings.init(context)
        ready = true
    }

    val shown = openId?.let { id -> addons.firstOrNull { it.id == id } }
    val leaveDetail: () -> Unit = { openId = null; testResult = null }

    BackHandler { if (shown != null) leaveDetail() else onClose() }

    val addNow: () -> Unit = {
        if (url.isBlank()) {
            addError = pasteFirst
            addDetail = null
        } else if (!adding) {
            adding = true
            addError = null
            addDetail = null
            scope.launch {
                val result = withContext(Dispatchers.IO) { MusicAddonRegistry.add(url) }
                result.fold(
                    onSuccess = { addon ->
                        url = ""
                        showAdd = false
                        notice = getString(Res.string.music_src_added, addon.displayName)
                    },
                    onFailure = { error ->
                        addError = addFailedBody
                        addDetail = error.message
                    }
                )
                adding = false
            }
        }
    }

    SrcPage(
        title = shown?.displayName ?: stringResource(Res.string.music_ui_music_sources),
        subtitle = if (shown != null) {
            srcHost(shown.baseUrl)
        } else {
            stringResource(Res.string.music_src_sources_subtitle)
        },
        onBack = { if (shown != null) leaveDetail() else onClose() },
        overlay = {
            if (showAdd) {
                SrcSheet(
                    title = stringResource(Res.string.music_src_add_title),
                    subtitle = stringResource(Res.string.music_src_add_sub),
                    onDismiss = { if (!adding) showAdd = false }
                ) {
                    SrcField(
                        label = stringResource(Res.string.music_src_address_label),
                        value = url,
                        onValueChange = {
                            url = it
                            addError = null
                            addDetail = null
                        },
                        placeholder = stringResource(Res.string.music_ui_https_example_com_addon),
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                        enabled = !adding,
                        onImeAction = addNow
                    )
                    addError?.let { message ->
                        SrcStateCard(
                            tone = SrcTone.Error,
                            title = stringResource(Res.string.music_src_add_failed_title),
                            body = message
                        ) {
                            addDetail?.takeIf { it.isNotBlank() }?.let { SrcDetails(text = it) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SrcPill(
                            label = stringResource(Res.string.action_cancel),
                            onClick = { showAdd = false },
                            enabled = !adding
                        )
                        SrcPill(
                            label = if (adding) {
                                stringResource(Res.string.music_ui_checking)
                            } else {
                                stringResource(Res.string.music_src_test_and_add)
                            },
                            onClick = addNow,
                            icon = Icons.Default.Add,
                            style = SrcPillStyle.Main,
                            busy = adding
                        )
                    }
                    SrcDetails(text = stringResource(Res.string.music_src_add_technical))
                }
            }
            removeId?.let { id ->
                val target = addons.firstOrNull { it.id == id }
                if (target != null) {
                    SrcConfirmSheet(
                        title = stringResource(Res.string.music_src_remove_title, target.displayName),
                        body = stringResource(Res.string.music_src_remove_body),
                        confirmLabel = stringResource(Res.string.action_remove),
                        onConfirm = {
                            val name = target.displayName
                            MusicAddonRegistry.remove(target.id)
                            removeId = null
                            openId = null
                            testResult = null
                            scope.launch { notice = getString(Res.string.music_src_removed, name) }
                        },
                        onDismiss = { removeId = null }
                    )
                }
            }
        }
    ) {
        if (!ready) {
            SrcLoadingCard(stringResource(Res.string.music_src_loading))
        } else if (shown != null) {
            SourceDetail(
                addon = shown,
                losslessCapable = lossless.capable,
                testing = testingId == shown.id,
                testResult = testResult?.takeIf { it.id == shown.id },
                onToggle = { MusicAddonRegistry.setEnabled(shown.id, it) },
                onQuality = { MusicAddonRegistry.setQuality(shown.id, it) },
                onTest = {
                    testingId = shown.id
                    testResult = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { MusicAddonRegistry.test(shown.baseUrl) }
                        testResult = result.fold(
                            onSuccess = { manifest ->
                                SourceTestResult(
                                    id = shown.id,
                                    ok = true,
                                    body = if (manifest.version.isBlank()) {
                                        getString(Res.string.music_src_test_ok_body, manifest.displayName)
                                    } else {
                                        getString(
                                            Res.string.music_src_test_ok_body_version,
                                            manifest.displayName,
                                            manifest.version
                                        )
                                    },
                                    detail = null
                                )
                            },
                            onFailure = { error ->
                                SourceTestResult(
                                    id = shown.id,
                                    ok = false,
                                    body = getString(Res.string.music_src_test_failed_body),
                                    detail = error.message
                                )
                            }
                        )
                        testingId = null
                    }
                },
                onRemove = { removeId = shown.id }
            )
        } else {
            SourcesList(
                addons = addons,
                losslessCapable = lossless.capable,
                preferAddons = preferAddons,
                notice = notice,
                onOpen = {
                    notice = null
                    openId = it
                },
                onToggle = { id, on -> MusicAddonRegistry.setEnabled(id, on) },
                onAdd = {
                    notice = null
                    addError = null
                    addDetail = null
                    showAdd = true
                },
                onPrefer = { MusicSettings.setPreferAddonSources(it) }
            )
        }
    }
}

@Composable
private fun SourcesList(
    addons: List<MusicAddonConfig>,
    losslessCapable: Boolean,
    preferAddons: Boolean,
    notice: String?,
    onOpen: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onAdd: () -> Unit,
    onPrefer: (Boolean) -> Unit,
) {
    notice?.let { SrcStateCard(tone = SrcTone.Good, title = it) }

    Row(
        Modifier.padding(start = 4.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (losslessCapable) MusicPalette.accentTeal else MusicPalette.textMuted)
        )
        Text(
            text = if (losslessCapable) {
                stringResource(Res.string.music_src_output_ok)
            } else {
                stringResource(Res.string.music_src_output_no)
            },
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }

    Head(stringResource(Res.string.music_src_head_yours))
    if (addons.isEmpty()) {
        SrcStateCard(
            title = stringResource(Res.string.music_ui_no_sources_yet),
            body = stringResource(Res.string.music_src_empty_body)
        ) {
            SrcPill(
                label = stringResource(Res.string.music_ui_add_a_source),
                onClick = onAdd,
                icon = Icons.Default.Add,
                style = SrcPillStyle.Main
            )
        }
    } else {
        SettingsCard {
            addons.forEach { addon ->
                val quality = addon.qualities
                    .firstOrNull { it.value == addon.quality }
                    ?: addon.qualities.firstOrNull()
                val waiting = addon.enabled && addon.requiresLossless && !losslessCapable
                SourceRow(
                    addon = addon,
                    summary = when {
                        !addon.enabled -> stringResource(Res.string.music_src_row_off)
                        waiting -> stringResource(Res.string.music_src_row_waiting)
                        quality != null && addon.qualities.size > 1 ->
                            stringResource(Res.string.music_src_row_on_quality, quality.label)
                        else -> stringResource(Res.string.music_src_row_on)
                    },
                    warn = waiting,
                    onOpen = { onOpen(addon.id) },
                    onToggle = { onToggle(addon.id, it) }
                )
            }
            LinkRow(
                icon = Icons.Default.Add,
                title = stringResource(Res.string.music_ui_add_a_source),
                summary = stringResource(Res.string.music_src_add_row_detail),
                onClick = onAdd,
                flat = true
            )
        }
        if (addons.size > 1) {
            Text(
                text = stringResource(Res.string.music_src_order_note),
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }

    Head(stringResource(Res.string.music_src_head_playback))
    SettingsCard {
        ToggleRow(
            icon = Icons.Default.MusicNote,
            title = stringResource(Res.string.music_src_prefer_title),
            detail = if (preferAddons) {
                stringResource(Res.string.music_src_prefer_on)
            } else {
                stringResource(Res.string.music_src_prefer_off)
            },
            checked = preferAddons,
            onChange = onPrefer,
            flat = true
        )
    }
    SrcDetails(text = stringResource(Res.string.music_src_prefer_how))
}

/** The add-ons on the Sources page of Settings: each with its switch, and the way to the page that adds and tests them. */
@Composable
internal fun AddonSourcesSection(onManage: () -> Unit) {
    val context = LocalContext.current
    val addons by MusicAddonRegistry.configs.collectAsState()
    val lossless by MusicLosslessOutput.state.collectAsState()
    LaunchedEffect(Unit) {
        MusicAddonRegistry.init(context)
        MusicLosslessOutput.init(context)
        MusicLosslessOutput.refresh()
    }
    Head(stringResource(Res.string.music_set_addons_head))
    SettingsCard {
        addons.forEach { addon ->
            val waiting = addon.enabled && addon.requiresLossless && !lossless.capable
            SourceRow(
                addon = addon,
                summary = stringResource(
                    when {
                        !addon.enabled -> Res.string.music_src_row_off
                        waiting -> Res.string.music_src_row_waiting
                        else -> Res.string.music_src_row_on
                    }
                ),
                warn = waiting,
                onOpen = onManage,
                onToggle = { MusicAddonRegistry.setEnabled(addon.id, it) }
            )
        }
        LinkRow(
            icon = Icons.Default.Add,
            title = stringResource(if (addons.isEmpty()) Res.string.music_ui_add_a_source else Res.string.music_set_addons_manage),
            summary = stringResource(Res.string.music_set_addons_manage_detail),
            onClick = onManage,
            flat = true
        )
    }
}

@Composable
private fun SourceRow(
    addon: MusicAddonConfig,
    summary: String,
    warn: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(Icons.Default.MusicNote)
        Column(Modifier.weight(1f)) {
            Text(
                text = addon.displayName,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summary,
                color = if (warn) SrcWarnText else MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        SrcSwitch(
            checked = addon.enabled,
            onChange = onToggle,
            label = stringResource(Res.string.music_src_use_named, addon.displayName)
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun SourceDetail(
    addon: MusicAddonConfig,
    losslessCapable: Boolean,
    testing: Boolean,
    testResult: SourceTestResult?,
    onToggle: (Boolean) -> Unit,
    onQuality: (String?) -> Unit,
    onTest: () -> Unit,
    onRemove: () -> Unit,
) {
    // The one card that says plainly whether this source is being used right now.
    when {
        !addon.enabled -> SrcStateCard(
            title = stringResource(Res.string.music_src_status_off_title),
            body = stringResource(Res.string.music_src_status_off_body)
        )
        addon.requiresLossless && !losslessCapable -> SrcStateCard(
            tone = SrcTone.Warn,
            kicker = stringResource(Res.string.music_src_status_wait_kicker),
            title = stringResource(Res.string.music_src_status_wait_title),
            body = stringResource(Res.string.music_src_status_wait_body)
        )
        addon.requiresLossless -> SrcStateCard(
            tone = SrcTone.Good,
            title = stringResource(Res.string.music_src_status_on_title),
            body = stringResource(Res.string.music_src_status_on_lossless)
        )
        else -> SrcStateCard(
            tone = SrcTone.Good,
            title = stringResource(Res.string.music_src_status_on_title),
            body = stringResource(Res.string.music_src_status_on_body)
        )
    }

    SettingsCard {
        ToggleRow(
            icon = Icons.Default.MusicNote,
            title = stringResource(Res.string.music_src_use_title),
            detail = if (addon.enabled) {
                stringResource(Res.string.music_src_use_on)
            } else {
                stringResource(Res.string.music_src_use_off)
            },
            checked = addon.enabled,
            onChange = onToggle,
            flat = true
        )
    }

    if (addon.qualities.size > 1) {
        Head(stringResource(Res.string.music_src_head_quality))
        val current = addon.qualities.firstOrNull { it.value == addon.quality } ?: addon.qualities.first()
        SettingsCard {
            addon.qualities.forEach { option ->
                SrcChoiceRow(
                    title = option.label,
                    selected = option.value == current.value,
                    onClick = { onQuality(option.value) }
                )
            }
        }
    }

    Head(stringResource(Res.string.music_src_head_test))
    when {
        testing -> SrcLoadingCard(stringResource(Res.string.music_ui_testing))
        testResult != null && testResult.ok -> SrcStateCard(
            tone = SrcTone.Good,
            title = stringResource(Res.string.music_src_test_ok_title),
            body = testResult.body
        )
        testResult != null -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_test_failed_title),
            body = testResult.body
        ) {
            testResult.detail?.takeIf { it.isNotBlank() }?.let { SrcDetails(text = it) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SrcPill(
            label = when {
                testing -> stringResource(Res.string.music_ui_testing)
                testResult != null && !testResult.ok -> stringResource(Res.string.music_src_try_again)
                else -> stringResource(Res.string.music_src_test_button)
            },
            onClick = onTest,
            enabled = !testing,
            busy = testing
        )
    }

    SrcDetails(
        text = stringResource(Res.string.music_src_detail_text, addon.baseUrl, addon.id)
    )

    SrcPill(
        label = stringResource(Res.string.music_src_remove_button),
        onClick = onRemove,
        icon = Icons.Default.Delete,
        style = SrcPillStyle.Danger
    )
}

// ---------------------------------------------------------------------------------------------
// Shared kit for the Music source, server and account pages. It follows the flat charcoal
// language of the Music settings pages: a back circle, a 32sp title, grouped rows with icon
// tiles, state cards for every failure, and sheets instead of dialogs.
// ---------------------------------------------------------------------------------------------

internal val SrcWarnFill = Color(0xFF23190F)
internal val SrcErrorFill = Color(0xFF241315)
internal val SrcGoodFill = Color(0xFF111F1C)
internal val SrcWarnText = Color(0xFFFFB454)
private val SrcPillFill = Color(0xFF26262A)
private val SrcSheetFill = Color(0xFF111113)
private val SrcSegmentFill = Color(0xFF161618)
private val SrcSegmentOn = Color(0xFF38383E)

/**
 * The frame every one of these pages shares: safe-area insets, a back circle, a 32sp title with a
 * plain line under it and an optional row of icon buttons on the right. Sheets go in [overlay] so
 * they sit above the page without opening a separate window.
 */
@Composable
internal fun SrcPage(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
    scrollable: Boolean = true,
    autoFocusBack: Boolean = true,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    // a swipe back goes where the back button goes, on every page built on this frame; a sheet in [overlay] is composed
    // after this and so is handed the swipe first
    BackHandler(onBack = onBack)
    val backFocus = remember { FocusRequester() }
    val wide = !isPhoneScreen()
    if (autoFocusBack && wide) {
        // Only for a remote or a keyboard; on a phone a ring around the back button would look like a bug.
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { backFocus.requestFocus() }
        }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SrcBackButton(onClick = onBack, modifier = Modifier.focusRequester(backFocus))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = MusicPalette.text,
                        fontFamily = MusicDisplay,
                        fontSize = 32.sp,
                        lineHeight = 34.sp,
                        letterSpacing = (-1.2).sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            color = MusicPalette.textSecondary,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                trailing()
            }
            if (scrollable) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 14.dp, bottom = 28.dp + LocalMusicListBottomInset.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            } else {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
        overlay()
    }
}

@Composable
internal fun SrcBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.action_back)
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MusicPalette.surfaceRaised)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = null,
            tint = MusicPalette.text,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** A round 44dp button with just an icon, for the right-hand side of a page header. */
@Composable
internal fun SrcIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MusicPalette.text,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(44.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(MusicPalette.surfaceRaised)
            .border(2.dp, if (focused && enabled) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

internal enum class SrcPillStyle { Main, Accent, Quiet, Ghost, Danger }

/** The 44dp pill from the design: white for the one main action, charcoal for the rest. */
@Composable
internal fun SrcPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: SrcPillStyle = SrcPillStyle.Quiet,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = motionTween(120),
        label = "srcPillPress"
    )
    val container = when (style) {
        SrcPillStyle.Main -> Color.White
        SrcPillStyle.Accent -> MusicPalette.accent
        SrcPillStyle.Quiet -> SrcPillFill
        SrcPillStyle.Ghost -> Color.White.copy(alpha = 0.14f)
        SrcPillStyle.Danger -> SrcPillFill
    }
    val ink = when (style) {
        SrcPillStyle.Main, SrcPillStyle.Accent -> Color.Black
        SrcPillStyle.Danger -> MusicPalette.error
        else -> MusicPalette.text
    }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.4f
            }
            .clip(CircleShape)
            .background(container)
            .border(2.dp, if (focused && enabled) MusicPalette.accent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled && !busy,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        if (busy) {
            SrcSpinner(color = ink, size = 18.dp)
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(19.dp))
        }
        Text(
            text = label,
            color = ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A small spinner that becomes a still dot when animation is off. */
@Composable
internal fun SrcSpinner(
    modifier: Modifier = Modifier,
    color: Color = MusicPalette.accent,
    size: Dp = 20.dp,
) {
    if (LocalMotionScale.current > 0f) {
        CircularProgressIndicator(color = color, strokeWidth = 2.dp, modifier = modifier.size(size))
    } else {
        Box(modifier.size(size).padding(5.dp).clip(CircleShape).background(color.copy(alpha = 0.6f)))
    }
}

/** A loading line inside a card, for the moments a page is waiting on a list or a server. */
@Composable
internal fun SrcLoadingCard(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SrcSpinner(size = 24.dp)
        Text(text = text, color = MusicPalette.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

internal enum class SrcTone { Plain, Warn, Error, Good }

/**
 * One state of a page: what happened in a few plain words and, when there is one, the next step as
 * a pill inside [content]. Errors and successes are announced to screen readers when they appear.
 */
@Composable
internal fun SrcStateCard(
    title: String,
    modifier: Modifier = Modifier,
    tone: SrcTone = SrcTone.Plain,
    kicker: String? = null,
    body: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val fill = when (tone) {
        SrcTone.Plain -> MusicPalette.surface
        SrcTone.Warn -> SrcWarnFill
        SrcTone.Error -> SrcErrorFill
        SrcTone.Good -> SrcGoodFill
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(fill)
            .then(
                if (tone == SrcTone.Error || tone == SrcTone.Good) {
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                }
            )
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
    ) {
        if (!kicker.isNullOrBlank()) {
            Text(
                text = kicker.uppercase(),
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        Text(
            text = title,
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )
        if (!body.isNullOrBlank()) {
            Text(
                text = body,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        if (content != null) {
            Column(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    }
}

/** A card for a form or a group of controls, with an icon tile, a title and a short summary on top. */
@Composable
internal fun SrcPanel(
    icon: ImageVector,
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            IconTile(icon)
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )
                if (!summary.isNullOrBlank()) {
                    Text(text = summary, color = MusicPalette.textSecondary, fontSize = 13.sp)
                }
            }
        }
        content()
    }
}

/** Technical text kept out of the way: a "Details" line that opens to show it. */
@Composable
internal fun SrcDetails(text: String, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionTween(200),
        label = "srcDetailsChevron"
    )
    Column(modifier.fillMaxWidth().animateContentSize(animationSpec = motionTween(200))) {
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(musicCorner(12.dp)))
                .semantics { role = Role.Button }
                .clickable { expanded = !expanded }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = stringResource(Res.string.music_src_details),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MusicPalette.textMuted,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
        }
        if (expanded) {
            Text(
                text = text,
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
            )
        }
    }
}

/** A labelled text box. The label sits above it, the keyboard and Enter key match what is typed. */
@Composable
internal fun SrcField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    helper: String? = null,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    password: Boolean = false,
    enabled: Boolean = true,
    onImeAction: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    val showLabel = stringResource(Res.string.music_src_show_password)
    val hideLabel = stringResource(Res.string.music_src_hide_password)
    val finish: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus()
        onImeAction()
    }
    Column(modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
                .clip(RoundedCornerShape(musicCorner(18.dp)))
                .background(MusicPalette.surfaceRaised)
                .border(
                    2.dp,
                    when {
                        error != null -> MusicPalette.error.copy(alpha = 0.8f)
                        focused -> MusicPalette.accent
                        else -> Color.Transparent
                    },
                    RoundedCornerShape(musicCorner(18.dp))
                )
                .padding(start = 16.dp, end = if (password) 4.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.weight(1f).padding(vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        color = MusicPalette.textMuted,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MusicPalette.text,
                        fontSize = 16.sp,
                        fontFamily = MusicSans
                    ),
                    cursorBrush = SolidColor(MusicPalette.accent),
                    visualTransformation = if (password && !revealed) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = if (password) KeyboardType.Password else keyboardType,
                        imeAction = imeAction
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                        onDone = { finish() },
                        onGo = { finish() },
                        onSearch = { finish() },
                        onSend = { finish() }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                )
            }
            if (password) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .semantics {
                            role = Role.Button
                            contentDescription = if (revealed) hideLabel else showLabel
                        }
                        .clickable { revealed = !revealed },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = null,
                        tint = MusicPalette.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        if (error != null) {
            Text(
                text = error,
                color = MusicPalette.error,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        } else if (!helper.isNullOrBlank()) {
            Text(
                text = helper,
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }
    }
}

/** The design's switch, with a 44dp touch area, for rows that have their own tap action. */
@Composable
internal fun SrcSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    val track by animateColorAsState(
        targetValue = if (checked) MusicPalette.accent else MusicPalette.surfaceFocused,
        animationSpec = motionTween(200),
        label = "srcSwitchTrack"
    )
    val knob by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 0.8f, stiffness = 500f),
        label = "srcSwitchKnob"
    )
    Box(
        modifier
            .defaultMinSize(minWidth = 56.dp, minHeight = 44.dp)
            .semantics { contentDescription = label }
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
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
                    .background(Color.White)
            )
        }
    }
}

/** A row inside a [SettingsCard] that picks one value, with a check on the current one. */
@Composable
internal fun SrcChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent)
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            if (!detail.isNullOrBlank()) {
                Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp)
            }
        }
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = MusicPalette.accent,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/** Two or three choices side by side, like the design's section switch. */
@Composable
internal fun SrcSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(SrcSegmentFill)
            .padding(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selectedIndex
            var focused by remember { mutableStateOf(false) }
            val fill by animateColorAsState(
                targetValue = if (on) SrcSegmentOn else Color.Transparent,
                animationSpec = motionTween(200),
                label = "srcSegment"
            )
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(musicCorner(20.dp)))
                    .background(fill)
                    .border(
                        2.dp,
                        if (focused) MusicPalette.accent else Color.Transparent,
                        RoundedCornerShape(musicCorner(20.dp))
                    )
                    .semantics {
                        this.selected = on
                        role = Role.Tab
                    }
                    .onFocusChanged { focused = it.isFocused }
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (on) MusicPalette.text else Color.White.copy(alpha = 0.68f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * A row for a long list (folders, albums, queue): optional leading art, a title and a line under
 * it, and anything on the right. It is tappable when [onClick] is given.
 */
@Composable
internal fun SrcListRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    leading: @Composable () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, RoundedCornerShape(musicCorner(18.dp)))
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onClick != null) {
                    Modifier.semantics { role = Role.Button }.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing()
    }
}

/** A square tile with an icon, used as the picture of a folder or file row. */
@Composable
internal fun SrcIconBox(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = MusicPalette.text) {
    Box(
        modifier
            .size(48.dp)
            .clip(RoundedCornerShape(musicCorner(14.dp)))
            .background(MusicPalette.surfaceRaised),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/**
 * A bottom sheet drawn inside the page, in place of a dialog. It slides up on the Music spring (or
 * just appears when animation is off), dims the page and closes on a tap outside or on Back.
 */
@Composable
internal fun SrcSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    maxHeightFraction: Float = 0.86f,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val scale = LocalMotionScale.current
    var shown by remember { mutableStateOf(scale <= 0f) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 300f),
        label = "srcSheet"
    )
    var sheetHeight by remember { mutableIntStateOf(0) }
    val closeLabel = stringResource(Res.string.action_close)
    val maxHeight = (LocalConfiguration.current.screenHeightDp * maxHeightFraction).dp
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress }
                .background(Color(0x8C000000))
                .semantics {
                    role = Role.Button
                    contentDescription = closeLabel
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .onSizeChanged { sheetHeight = it.height }
                .graphicsLayer { translationY = (1f - progress) * sheetHeight }
                .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
                .background(SrcSheetFill)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 24.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.3f))
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.9).sp
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

/** A sheet that asks one yes-or-no question before something that is hard to undo. */
@Composable
internal fun SrcConfirmSheet(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    SrcSheet(title = title, subtitle = body, onDismiss = onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = stringResource(Res.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            SrcPill(
                label = confirmLabel,
                onClick = onConfirm,
                style = SrcPillStyle.Danger,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** The host part of an address, or the address itself when it cannot be read. */
internal fun srcHost(url: String): String =
    runCatching { java.net.URI(url.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url.trim()
