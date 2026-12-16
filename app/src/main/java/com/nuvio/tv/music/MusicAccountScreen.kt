package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Logout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.youtube.YouTubeAccountState

/** The Music section's YouTube account panel, using the same TV device-code sign-in as YouTube. */
@Composable
internal fun MusicAccountScreen(
    account: YouTubeAccountState,
    onClose: () -> Unit,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSelectAccount: (Int) -> Unit,
    onAddAccount: () -> Unit,
    onSignOut: () -> Unit
) {
    BackHandler(onBack = onClose)

    val firstActionFocus = remember { FocusRequester() }

    StageSheet(
        title = if (account.signedIn && account.code == null) {
            stringResource(R.string.music_account_title)
        } else {
            stringResource(R.string.music_p2_sign_in_to_youtube_music)
        },
        subtitle = when {
            account.code != null -> stringResource(R.string.music_account_waiting_approval)
            account.signedIn -> account.accountName ?: stringResource(R.string.music_account_fallback)
            else -> stringResource(R.string.music_account_not_signed_in)
        },
        onClose = onClose,
        initialFocus = firstActionFocus
    ) {
        when {
            account.code != null -> SignInCodePanel(account, onCancelSignIn, firstActionFocus)
            account.signedIn -> AccountsPanel(
                account = account,
                onSelectAccount = onSelectAccount,
                onAddAccount = onAddAccount,
                onSignOut = onSignOut,
                firstActionFocus = firstActionFocus
            )
            else -> SignedOutPanel(account.error, onSignIn, firstActionFocus)
        }
    }
}

@Composable
private fun SignInCodePanel(
    account: YouTubeAccountState,
    onCancel: () -> Unit,
    firstActionFocus: FocusRequester
) {
    val qr = remember(account.activateLink) {
        account.activateLink?.let { link ->
            runCatching {
                QrCodeGenerator.generate(link, 480, margin = 1).asImageBitmap()
            }.getOrNull()
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstActionFocus.requestFocus() }
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(30.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        qr?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(R.string.music_account_qr),
                modifier = Modifier
                    .size(260.mpx)
                    .clip(RoundedCornerShape(20.mpx))
                    .background(Color.White)
                    .padding(12.mpx)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.mpx)) {
            Text(
                text = if (qr != null) {
                    stringResource(R.string.music_account_scan_or_go, account.url)
                } else {
                    stringResource(R.string.music_account_go_and_enter, account.url)
                },
                color = StageInk2,
                fontSize = 26.msp
            )
            Text(
                text = account.code.orEmpty(),
                color = StageInk,
                fontFamily = MusicDisplay,
                fontSize = 64.msp,
                letterSpacing = 4.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = stringResource(R.string.music_account_waiting_approve),
                color = StageInk3,
                fontSize = 23.msp
            )
        }
    }
    Spacer(Modifier.height(14.mpx))
    StageButton(
        label = stringResource(R.string.action_cancel),
        icon = Icons.Default.Close,
        modifier = Modifier.focusRequester(firstActionFocus),
        onClick = onCancel
    )
}

@Composable
private fun AccountsPanel(
    account: YouTubeAccountState,
    onSelectAccount: (Int) -> Unit,
    onAddAccount: () -> Unit,
    onSignOut: () -> Unit,
    firstActionFocus: FocusRequester
) {
    LaunchedEffect(account.accounts.size, account.accountName) {
        withFrameNanos { }
        runCatching { firstActionFocus.requestFocus() }
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.mpx)
    ) {
        account.accounts.forEachIndexed { index, item ->
            AccountAction(
                icon = if (item.selected) Icons.Default.Check else Icons.Default.AccountCircle,
                label = item.name,
                detail = item.detail,
                selected = item.selected,
                firstFocus = if (index == 0) firstActionFocus else null,
                onClick = { onSelectAccount(item.id) }
            )
        }
        Spacer(Modifier.height(12.mpx))
        AccountAction(
            icon = Icons.Default.Add,
            label = stringResource(R.string.music_account_add),
            firstFocus = if (account.accounts.isEmpty()) firstActionFocus else null,
            onClick = onAddAccount
        )
        AccountAction(
            icon = Icons.Default.Logout,
            label = stringResource(R.string.music_account_sign_out_youtube),
            onClick = onSignOut
        )
    }
}

@Composable
private fun SignedOutPanel(
    error: String?,
    onSignIn: () -> Unit,
    firstActionFocus: FocusRequester
) {
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstActionFocus.requestFocus() }
    }

    Column(
        Modifier.widthIn(max = 900.mpx),
        verticalArrangement = Arrangement.spacedBy(16.mpx)
    ) {
        Box(
            Modifier
                .size(96.mpx)
                .clip(RoundedCornerShape(26.mpx))
                .background(StageSoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.AccountCircle,
                contentDescription = null,
                tint = StageInk2,
                modifier = Modifier.size(52.mpx)
            )
        }
        Text(
            text = stringResource(R.string.music_account_follow_google),
            color = StageInk2,
            fontSize = 27.msp
        )
        error?.let {
            Text(it, color = MusicPalette.error, fontSize = 26.msp)
        }
        StageButton(
            label = stringResource(R.string.music_account_tv_code),
            icon = Icons.Default.AccountCircle,
            primary = true,
            modifier = Modifier
                .padding(top = 8.mpx)
                .focusRequester(firstActionFocus),
            onClick = onSignIn
        )
    }
}

/**
 * One focus target for a menu action. Up/Down are handled explicitly so the panel works on
 * Fire TV even though it lives inside a scroll container.
 */
@Composable
private fun AccountAction(
    icon: ImageVector,
    label: String,
    detail: String? = null,
    selected: Boolean = false,
    firstFocus: FocusRequester? = null,
    onClick: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
            .heightIn(min = 92.mpx)
            .stageRowSurface(focused)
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
            .padding(horizontal = 30.mpx, vertical = 14.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.mpx)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                focused -> StageFocusInk
                selected -> MusicPalette.accent
                else -> StageInk2
            },
            modifier = Modifier.size(40.mpx)
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (focused) StageFocusInk else StageInk,
                fontSize = 29.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
            detail?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk3,
                    fontSize = 23.msp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (selected) {
            Text(
                text = stringResource(R.string.music_account_current),
                color = if (focused) StageFocusInk else MusicPalette.accent,
                fontSize = 24.msp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
