package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.youtube.YouTubeAccountState
import com.nuvio.app.youtube.YouTubeSignInReturn
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The Music section's YouTube account page, using the same device-code sign-in as YouTube.
 *
 * It lists every signed-in account from [MusicAccountRepository] and offers the same actions as
 * the account switcher (switch, rename, remove). [onSelectAccount] and [onSignOut] stay in the
 * signature so existing call sites keep compiling; accounts are switched and removed through
 * the repository, which reloads Music by itself, so neither is called any more.
 *
 * Rename and remove ask their question in a sheet on this page, not in a dialog.
 */
@Composable
internal fun MusicAccountScreen(
    account: YouTubeAccountState,
    profileName: String?,
    onClose: () -> Unit,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSelectAccount: (Int) -> Unit,
    onAddAccount: () -> Unit,
    onSignOut: () -> Unit,
    onLinkToNuvioOne: () -> Unit,
    onOpenSync: (() -> Unit)? = null
) {
    BackHandler(onBack = onClose)

    val firstActionFocus = remember { FocusRequester() }
    val registry by MusicAccountRepository.accounts.collectAsState()
    val actions = rememberMusicAccountActions()
    // Until the engine has been read once, fall back to what the YouTube section reports.
    val signedIn = if (registry.ready) registry.activeId != null else account.signedIn
    val activeName = registry.active?.label ?: account.accountName
    val profile = profileName ?: stringResource(Res.string.music_src_this_profile)
    val accountLabel = stringResource(Res.string.compose_settings_page_account)
    val linked = account.linkedAccount

    val subtitle = when {
        account.code != null -> stringResource(Res.string.music_ui_waiting_for_sign_in_approval)
        signedIn && linked != null -> stringResource(
            Res.string.music_src_account_signed_linked,
            activeName ?: accountLabel,
            profile
        )
        signedIn -> activeName ?: accountLabel
        linked != null -> stringResource(Res.string.music_src_account_linked_as, linked.name)
        else -> stringResource(Res.string.music_ui_not_signed_in)
    }

    SrcPage(
        title = stringResource(Res.string.music_src_account_title),
        subtitle = subtitle,
        onBack = onClose,
        overlay = {
            actions.renameTarget?.let { target ->
                AccountRenameSheet(
                    target = target,
                    onSave = { actions.rename(target, it) },
                    onDismiss = actions::dismissDialogs
                )
            }
            actions.removeTarget?.let { target ->
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_accounts_remove_title, target.label),
                    body = if (registry.accounts.size <= 1) {
                        stringResource(Res.string.music_accounts_remove_body_last, target.label)
                    } else {
                        stringResource(Res.string.music_accounts_remove_body, target.label)
                    },
                    confirmLabel = stringResource(Res.string.music_accounts_remove_confirm),
                    onConfirm = { actions.remove(target) },
                    onDismiss = actions::dismissDialogs
                )
            }
        }
    ) {
        when {
            account.code != null -> SignInCodePanel(account, profile, onCancelSignIn, onSignIn, firstActionFocus)
            signedIn -> AccountsPanel(
                account = account,
                profile = profile,
                registry = registry,
                actions = actions,
                onAddAccount = onAddAccount,
                onLinkToNuvioOne = onLinkToNuvioOne,
                onOpenSync = onOpenSync,
                firstActionFocus = firstActionFocus
            )
            else -> SignedOutPanel(account, profile, onSignIn, firstActionFocus)
        }
    }
}

/** Hands the first control the remote's focus on a big screen; phones keep touch focus quiet. */
@Composable
private fun RequestFirstFocus(requester: FocusRequester, key: Any?) {
    val wide = !isPhoneScreen()
    if (wide) {
        LaunchedEffect(key) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
}

@Composable
private fun SignInCodePanel(
    account: YouTubeAccountState,
    profile: String,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    firstActionFocus: FocusRequester
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = account.activateLink
    val code = account.code.orEmpty()
    RequestFirstFocus(firstActionFocus, Unit)

    SrcPanel(
        icon = Icons.Default.AccountCircle,
        title = stringResource(Res.string.music_ui_sign_in_to_youtube_music),
        summary = null
    ) {
        Text(
            text = stringResource(Res.string.music_ui_we_opened_youtube_in_your_browser_enter_this_code_to_sign_in) +
                stringResource(Res.string.music_src_account_links_profile, profile),
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(22.dp)))
                .background(MusicPalette.surfaceRaised)
                .padding(vertical = 22.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = code,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 40.sp,
                letterSpacing = 4.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SrcSpinner(size = 18.dp)
                Text(
                    text = stringResource(Res.string.music_ui_waiting_for_you_to_approve_it),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp
                )
            }
        }
        SrcPill(
            label = stringResource(Res.string.music_ui_open_youtube),
            onClick = { link?.let { YouTubeSignInReturn.openActivatePage(context, it) } },
            icon = Icons.Default.PlayArrow,
            style = SrcPillStyle.Main,
            enabled = link != null,
            modifier = Modifier.fillMaxWidth().focusRequester(firstActionFocus)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = stringResource(Res.string.settings_tracking_device_code_copy),
                onClick = { clipboard.setText(AnnotatedString(code)) },
                icon = Icons.Default.ContentCopy
            )
            SrcPill(
                label = stringResource(Res.string.action_cancel),
                onClick = onCancel,
                style = SrcPillStyle.Ghost
            )
        }
        account.error?.let { raw ->
            SrcStateCard(
                tone = SrcTone.Error,
                title = stringResource(Res.string.music_src_account_failed_title),
                body = stringResource(Res.string.music_src_account_failed_body)
            ) {
                if (raw.isNotBlank()) SrcDetails(text = raw)
                SrcPill(
                    label = stringResource(Res.string.music_src_try_again),
                    onClick = onRetry,
                    icon = Icons.Default.Refresh
                )
            }
        }
        SrcDetails(text = stringResource(Res.string.music_src_account_how_it_works))
    }
}

@Composable
private fun AccountsPanel(
    account: YouTubeAccountState,
    profile: String,
    registry: MusicAccountsState,
    actions: MusicAccountActions,
    onAddAccount: () -> Unit,
    onLinkToNuvioOne: () -> Unit,
    onOpenSync: (() -> Unit)?,
    firstActionFocus: FocusRequester
) {
    RequestFirstFocus(firstActionFocus, registry.accounts.size to registry.activeId)

    when {
        actions.failure == MusicAccountFailure.SWITCH -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_accounts_switch_failed)
        )
        actions.failure == MusicAccountFailure.REMOVE -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_accounts_remove_failed)
        )
        actions.busy -> SrcLoadingCard(stringResource(Res.string.music_accounts_switching))
    }

    Head(stringResource(Res.string.music_src_account_head_accounts))
    SettingsCard {
        registry.accounts.forEachIndexed { index, item ->
            AccountListRow(
                info = item,
                enabled = !actions.busy,
                firstFocus = if (index == 0) firstActionFocus else null,
                onSwitch = { actions.switchTo(item) },
                onRename = { actions.requestRename(item) },
                onRemove = { actions.requestRemove(item) }
            )
        }
        AccountRow(
            icon = Icons.Default.Add,
            title = stringResource(Res.string.music_ui_add_another_account),
            firstFocus = if (registry.accounts.isEmpty()) firstActionFocus else null,
            onClick = onAddAccount
        )
    }

    if (onOpenSync != null) {
        SettingsCard {
            AccountRow(
                icon = Icons.Default.Sync,
                title = stringResource(Res.string.music_ytsync_row_title),
                detail = stringResource(Res.string.music_ytsync_row_detail),
                onClick = onOpenSync
            )
        }
    }

    Head(stringResource(Res.string.music_src_account_head_nuvio))
    val linked = account.linkedAccount
    if (linked != null) {
        SrcStateCard(
            tone = SrcTone.Good,
            title = stringResource(Res.string.music_src_account_linked_title),
            body = stringResource(Res.string.music_src_account_linked_body, linked.name, profile)
        )
    } else {
        SettingsCard {
            AccountRow(
                icon = Icons.Default.Link,
                title = stringResource(Res.string.youtube_settings_link_to_nuvio),
                detail = stringResource(Res.string.music_ui_not_linked_to_nuvio_one),
                onClick = onLinkToNuvioOne
            )
        }
    }
}

/**
 * One account on the page: a flat row with the avatar initial, an active mark and rename / remove
 * controls. The row and each control take focus on their own so the page works with a remote.
 */
@Composable
private fun AccountListRow(
    info: MusicAccountInfo,
    enabled: Boolean,
    firstFocus: FocusRequester?,
    onSwitch: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val switchLabel = stringResource(Res.string.music_accounts_switch_to, info.label)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent)
            .semantics { selected = info.active },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .weight(1f)
                .then(if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
                .heightIn(min = 66.dp)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter -> {
                            if (enabled) onSwitch()
                            true
                        }
                        Key.DirectionUp -> {
                            focusManager.moveFocus(FocusDirection.Up)
                            true
                        }
                        Key.DirectionDown -> {
                            focusManager.moveFocus(FocusDirection.Down)
                            true
                        }
                        else -> false
                    }
                }
                .clickable(enabled = enabled, onClickLabel = switchLabel, role = Role.Button, onClick = onSwitch)
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            MusicAccountAvatar(label = info.label, active = info.active, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = info.label,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                info.detail?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (info.active) {
                Text(
                    text = stringResource(Res.string.music_accounts_active),
                    color = MusicPalette.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        AccountIconAction(
            icon = Icons.Default.Edit,
            description = stringResource(Res.string.music_accounts_rename_action, info.label),
            onClick = onRename
        )
        AccountIconAction(
            icon = Icons.Default.Close,
            description = stringResource(Res.string.music_accounts_remove_action, info.label),
            onClick = onRemove
        )
        androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
    }
}

/** A round icon-only control (44dp) that works with touch and with a remote. */
@Composable
private fun AccountIconAction(icon: ImageVector, description: String, onClick: () -> Unit) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        onClick()
                        true
                    }
                    Key.DirectionUp -> {
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }
                    Key.DirectionDown -> {
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }
                    else -> false
                }
            }
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused) MusicPalette.background else MusicPalette.textSecondary,
            modifier = Modifier.size(20.dp)
        )
    }
}

/** The rename question as a sheet: a labelled name field, with a way back to the original name. */
@Composable
private fun AccountRenameSheet(
    target: MusicAccountInfo,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(target.id) { mutableStateOf(target.label) }
    SrcSheet(
        title = stringResource(Res.string.music_accounts_rename_title),
        onDismiss = onDismiss
    ) {
        SrcField(
            label = stringResource(Res.string.music_accounts_rename_hint),
            value = text,
            onValueChange = { text = it },
            imeAction = ImeAction.Done,
            onImeAction = { onSave(text) }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = stringResource(Res.string.action_cancel),
                onClick = onDismiss
            )
            SrcPill(
                label = stringResource(Res.string.music_accounts_rename_save),
                onClick = { onSave(text) },
                style = SrcPillStyle.Main
            )
        }
        SrcPill(
            label = stringResource(Res.string.music_accounts_rename_original),
            onClick = { onSave("") },
            style = SrcPillStyle.Ghost
        )
    }
}

@Composable
private fun SignedOutPanel(
    account: YouTubeAccountState,
    profile: String,
    onSignIn: () -> Unit,
    firstActionFocus: FocusRequester
) {
    RequestFirstFocus(firstActionFocus, Unit)

    SrcPanel(
        icon = Icons.Default.AccountCircle,
        title = stringResource(Res.string.music_ui_sign_in_to_youtube_music),
        summary = null
    ) {
        Text(
            text = stringResource(Res.string.music_ui_your_likes_playlists_and_personalised_home_follow_the_google) +
                stringResource(Res.string.music_ui_use_for_youtube_and_onetube_signing_in_links_it_to_your_nuvi) +
                profile + ".",
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        account.linkedAccount?.let { linked ->
            Text(
                text = stringResource(Res.string.music_src_account_linked_signin_note, linked.name),
                color = MusicPalette.textMuted,
                fontSize = 13.sp
            )
        }
        account.error?.let { raw ->
            SrcStateCard(
                tone = SrcTone.Error,
                title = stringResource(Res.string.music_src_account_failed_title),
                body = stringResource(Res.string.music_src_account_failed_body)
            ) {
                if (raw.isNotBlank()) SrcDetails(text = raw)
            }
        }
        SrcPill(
            label = if (account.error != null) {
                stringResource(Res.string.music_src_try_again)
            } else {
                stringResource(Res.string.music_ui_sign_in_with_youtube)
            },
            onClick = onSignIn,
            icon = Icons.Default.AccountCircle,
            style = SrcPillStyle.Main,
            modifier = Modifier.fillMaxWidth().focusRequester(firstActionFocus)
        )
    }
}

/**
 * One row of an account menu. Up and Down are handled explicitly so the page still works with a
 * remote even though it sits inside a scrolling column.
 */
@Composable
private fun AccountRow(
    icon: ImageVector,
    title: String,
    detail: String? = null,
    firstFocus: FocusRequester? = null,
    onClick: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
            .heightIn(min = 66.dp)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        onClick()
                        true
                    }
                    Key.DirectionUp -> {
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }
                    Key.DirectionDown -> {
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }
                    else -> false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            detail?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
