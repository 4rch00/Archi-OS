package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The compact account switcher: a bottom sheet listing every signed-in YouTube Music account.
 * Tapping a row makes that account active (Home, library, likes and picks reload on their own);
 * each row can also be renamed or removed, after a confirmation.
 *
 * [onAddAccount] should start the sign-in; the sheet closes itself right after calling it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicAccountSwitcherSheet(
    onDismiss: () -> Unit,
    onAddAccount: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val actions = rememberMusicAccountActions()
    val state by MusicAccountRepository.accounts.collectAsState()

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
        containerColor = MusicPalette.surface,
        contentColor = MusicPalette.text
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(Res.string.music_accounts_title),
                    color = MusicPalette.text,
                    fontFamily = MusicSans,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = actions.statusText() ?: stringResource(Res.string.music_accounts_subtitle),
                    color = if (actions.failure != null) MusicPalette.error else MusicPalette.textMuted,
                    fontFamily = MusicSans,
                    fontSize = 13.sp
                )
            }

            if (state.accounts.isEmpty()) {
                Text(
                    text = stringResource(Res.string.music_accounts_empty),
                    color = MusicPalette.textSecondary,
                    fontFamily = MusicSans,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                )
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.accounts.forEach { account ->
                        MusicAccountRow(
                            account = account,
                            enabled = !actions.busy,
                            onSwitch = { actions.switchTo(account, onDone = onDismiss) },
                            onRename = { actions.requestRename(account) },
                            onRemove = { actions.requestRemove(account) }
                        )
                    }
                }
            }

            MusicAccountAddRow(
                onClick = {
                    onAddAccount()
                    onDismiss()
                }
            )
        }
    }

    MusicAccountDialogs(
        actions = actions,
        isLastAccount = state.accounts.size <= 1,
        onRemoved = { /* the list updates itself; the sheet stays open */ }
    )
}

/** What a failed or running action says under the title. */
@Composable
private fun MusicAccountActions.statusText(): String? = when {
    failure == MusicAccountFailure.SWITCH -> stringResource(Res.string.music_accounts_switch_failed)
    failure == MusicAccountFailure.REMOVE -> stringResource(Res.string.music_accounts_remove_failed)
    busy -> stringResource(Res.string.music_accounts_switching)
    else -> null
}

internal enum class MusicAccountFailure { SWITCH, REMOVE }

/**
 * The actions the switcher and the Account page share, so both behave the same: switch, rename
 * and remove, with the two dialogs they need. Work runs off the main thread.
 */
@Stable
internal class MusicAccountActions(private val scope: CoroutineScope) {
    var renameTarget by mutableStateOf<MusicAccountInfo?>(null)
        private set
    var removeTarget by mutableStateOf<MusicAccountInfo?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<MusicAccountFailure?>(null)
        private set

    fun requestRename(account: MusicAccountInfo) {
        failure = null
        renameTarget = account
    }

    fun requestRemove(account: MusicAccountInfo) {
        failure = null
        removeTarget = account
    }

    fun dismissDialogs() {
        renameTarget = null
        removeTarget = null
    }

    /** Makes [account] active. [onDone] runs after it took effect (also if it already was active). */
    fun switchTo(account: MusicAccountInfo, onDone: () -> Unit = {}) {
        if (busy) return
        failure = null
        if (account.active) {
            onDone()
            return
        }
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { MusicAccountRepository.switchTo(account.id) }.getOrDefault(false)
            }
            busy = false
            if (ok) onDone() else failure = MusicAccountFailure.SWITCH
        }
    }

    /** Saves a new name; a blank [label] goes back to the name YouTube reports. */
    fun rename(account: MusicAccountInfo, label: String) {
        renameTarget = null
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { MusicAccountRepository.rename(account.id, label) } }
        }
    }

    fun remove(account: MusicAccountInfo, onDone: () -> Unit = {}) {
        removeTarget = null
        if (busy) return
        failure = null
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { MusicAccountRepository.remove(account.id) }.getOrDefault(false)
            }
            busy = false
            if (ok) onDone() else failure = MusicAccountFailure.REMOVE
        }
    }
}

/** Creates the shared actions and makes sure the account list is current when it appears. */
@Composable
internal fun rememberMusicAccountActions(): MusicAccountActions {
    val scope = rememberCoroutineScope()
    val actions = remember(scope) { MusicAccountActions(scope) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { MusicAccountRepository.reconcile() } }
    }
    return actions
}

/** The rename and remove dialogs for [actions]; draws nothing while neither is open. */
@Composable
internal fun MusicAccountDialogs(
    actions: MusicAccountActions,
    isLastAccount: Boolean,
    onRemoved: () -> Unit
) {
    actions.renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.label) }
        AlertDialog(
            onDismissRequest = actions::dismissDialogs,
            containerColor = MusicPalette.surface,
            titleContentColor = MusicPalette.text,
            textContentColor = MusicPalette.textSecondary,
            title = {
                Text(
                    stringResource(Res.string.music_accounts_rename_title),
                    fontFamily = MusicSans,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(MusicAccountsLogic.MAX_LABEL_LENGTH) },
                        singleLine = true,
                        label = { Text(stringResource(Res.string.music_accounts_rename_hint)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = MusicPalette.text,
                            unfocusedTextColor = MusicPalette.text,
                            cursorColor = MusicPalette.accent,
                            focusedBorderColor = MusicPalette.accent,
                            unfocusedBorderColor = MusicPalette.border,
                            focusedLabelColor = MusicPalette.accent,
                            unfocusedLabelColor = MusicPalette.textMuted
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (target.customLabel) {
                        TextButton(
                            onClick = { actions.rename(target, "") },
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text(
                                stringResource(Res.string.music_accounts_rename_original),
                                color = MusicPalette.accent,
                                fontFamily = MusicSans
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { actions.rename(target, text) },
                    enabled = text.isNotBlank(),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        stringResource(Res.string.music_accounts_rename_save),
                        color = if (text.isNotBlank()) MusicPalette.accent else MusicPalette.textMuted,
                        fontFamily = MusicSans,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = actions::dismissDialogs, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(
                        stringResource(Res.string.action_cancel),
                        color = MusicPalette.textSecondary,
                        fontFamily = MusicSans
                    )
                }
            }
        )
    }

    actions.removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = actions::dismissDialogs,
            containerColor = MusicPalette.surface,
            titleContentColor = MusicPalette.text,
            textContentColor = MusicPalette.textSecondary,
            title = {
                Text(
                    stringResource(Res.string.music_accounts_remove_title, target.label),
                    fontFamily = MusicSans,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isLastAccount) {
                            Res.string.music_accounts_remove_body_last
                        } else {
                            Res.string.music_accounts_remove_body
                        },
                        target.label
                    ),
                    fontFamily = MusicSans,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { actions.remove(target, onDone = onRemoved) },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        stringResource(Res.string.music_accounts_remove_confirm),
                        color = MusicPalette.error,
                        fontFamily = MusicSans,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = actions::dismissDialogs, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(
                        stringResource(Res.string.action_cancel),
                        color = MusicPalette.textSecondary,
                        fontFamily = MusicSans
                    )
                }
            }
        )
    }
}

/** One account in the switcher: avatar initial, name, an active check, then rename and remove. */
@Composable
private fun MusicAccountRow(
    account: MusicAccountInfo,
    enabled: Boolean,
    onSwitch: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit
) {
    val shape = RoundedCornerShape(musicCorner(18.dp))
    val switchLabel = stringResource(Res.string.music_accounts_switch_to, account.label)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(MusicPalette.surfaceRaised)
            .border(1.5.dp, if (account.active) MusicPalette.accent else Color.Transparent, shape)
            .semantics { selected = account.active },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .clickable(
                    enabled = enabled,
                    onClickLabel = switchLabel,
                    role = Role.Button,
                    onClick = onSwitch
                )
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MusicAccountAvatar(label = account.label, active = account.active)
            Column(Modifier.weight(1f)) {
                Text(
                    text = account.label,
                    color = MusicPalette.text,
                    fontFamily = MusicSans,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                account.detail?.let {
                    Text(
                        text = it,
                        color = MusicPalette.textSecondary,
                        fontFamily = MusicSans,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (account.active) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = stringResource(Res.string.music_accounts_active_description),
                    tint = MusicPalette.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        MusicAccountIconButton(
            icon = Icons.Default.Edit,
            description = stringResource(Res.string.music_accounts_rename_action, account.label),
            onClick = onRename
        )
        MusicAccountIconButton(
            icon = Icons.Default.Close,
            description = stringResource(Res.string.music_accounts_remove_action, account.label),
            onClick = onRemove
        )
        Spacer(Modifier.size(4.dp))
    }
}

@Composable
private fun MusicAccountAddRow(onClick: () -> Unit) {
    val shape = RoundedCornerShape(musicCorner(18.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(MusicPalette.surfaceRaised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MusicPalette.surface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = stringResource(Res.string.music_accounts_add),
            color = MusicPalette.text,
            fontFamily = MusicSans,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** A round icon-only control with a 44dp touch target. */
@Composable
internal fun MusicAccountIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MusicPalette.textSecondary
) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** The round avatar: the first letter of the account's name. */
@Composable
internal fun MusicAccountAvatar(label: String, active: Boolean, size: Dp = 40.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (active) MusicPalette.accent else MusicPalette.accentSoft),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = MusicAccountsLogic.initialOf(label),
            color = if (active) MusicPalette.background else MusicPalette.accent,
            fontFamily = MusicSans,
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.Bold
        )
    }
}
