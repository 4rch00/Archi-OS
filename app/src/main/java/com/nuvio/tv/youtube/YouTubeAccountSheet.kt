package com.nuvio.tv.youtube

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import kotlinx.coroutines.delay

/*
 * The mockup's sign-in and account sheet: a tall card on the right edge, over a dimmed page, with a
 * title and a quiet line under it. Sign-in shows the QR code, the address and the code to type; the
 * account view lists who is signed in, adds another account, or signs out.
 */

@Composable
private fun OtSideSheet(
    title: String,
    sub: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    // A window of its own, so the remote stays on the card until it is closed. The window dims the page behind.
    com.nuvio.tv.keyboard.KeyboardDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
    Box(Modifier.fillMaxSize()) {
        val shape = RoundedCornerShape(topStart = 30.mpx, bottomStart = 30.mpx)
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(760.mpx)
                .shadow(28.dp, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(Color(0xFF17171A))
                .padding(horizontal = 46.mpx, vertical = 50.mpx)
        ) {
            Text(title, color = OtInk, fontSize = 42.msp, fontWeight = FontWeight.ExtraBold)
            Text(
                sub,
                color = OtInk3,
                fontSize = 24.msp,
                modifier = Modifier.padding(top = 6.mpx, bottom = 24.mpx)
            )
            content()
        }
    }
    }
}

/** The code to type on a phone, with its QR code. */
@Composable
internal fun OtSignInSheet(account: YouTubeAccountState, onCancel: () -> Unit) {
    val qr = remember(account.activateLink) {
        account.activateLink?.let { link ->
            runCatching { QrCodeGenerator.generate(link, 480, margin = 1).asImageBitmap() }.getOrNull()
        }
    }
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { cancelFocus.requestFocus() }
    }
    OtSideSheet(
        title = stringResource(R.string.onetube_sign_in_title),
        sub = stringResource(R.string.onetube_sheet_sign_in_sub),
        onDismiss = onCancel
    ) {
        Row(
            Modifier.padding(top = 10.mpx, bottom = 26.mpx),
            horizontalArrangement = Arrangement.spacedBy(30.mpx),
            verticalAlignment = Alignment.CenterVertically
        ) {
            qr?.let {
                Image(
                    it,
                    contentDescription = stringResource(R.string.onetube_qr_sign_in),
                    modifier = Modifier.size(230.mpx).clip(RoundedCornerShape(16.mpx))
                )
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.onetube_go_to), color = OtInk3, fontSize = 23.msp)
                Text(
                    account.url,
                    color = OtInk,
                    fontSize = 34.msp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(top = 2.mpx, bottom = 10.mpx),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(account.code.orEmpty(), color = OtInk, fontSize = 44.msp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Text(
            stringResource(R.string.onetube_waiting_approval),
            color = OtInk3,
            fontSize = 22.msp,
            modifier = Modifier.padding(bottom = 18.mpx)
        )
        OtChip(
            label = stringResource(R.string.action_cancel),
            selected = false,
            onClick = onCancel,
            modifier = Modifier.focusRequester(cancelFocus)
        )
    }
}

/** Who is signed in, with add another account and sign out. */
@Composable
internal fun OtAccountsSheet(
    account: YouTubeAccountState,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { first.requestFocus() }
    }
    OtSideSheet(
        title = stringResource(R.string.onetube_your_account),
        sub = stringResource(R.string.onetube_sheet_account_sub),
        onDismiss = onDismiss
    ) {
        account.accounts.forEachIndexed { index, a ->
            OtAccountRow(
                title = a.name,
                detail = a.detail,
                avatarUrl = a.avatar,
                letter = a.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                checked = a.selected,
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier
            ) { onSelect(a.id) }
        }
        OtAccountRow(
            title = stringResource(R.string.onetube_add_account),
            detail = null,
            avatarUrl = null,
            letter = null,
            icon = Icons.Default.Add,
            checked = false,
            modifier = if (account.accounts.isEmpty()) Modifier.focusRequester(first) else Modifier
        ) { onAdd() }
        OtAccountRow(
            title = stringResource(
                R.string.onetube_sign_out_of,
                account.accountName ?: stringResource(R.string.onetube_this_account)
            ),
            detail = null,
            avatarUrl = null,
            letter = null,
            icon = Icons.Default.Lock,
            checked = false,
            modifier = Modifier
        ) { onSignOut() }
    }
}

@Composable
private fun OtAccountRow(
    title: String,
    detail: String?,
    avatarUrl: String?,
    letter: String?,
    checked: Boolean,
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.mpx)
    Row(
        modifier
            .fillMaxWidth()
            .padding(bottom = 8.mpx)
            .height(92.mpx)
            .otDepth(shape, focused)
            .clip(shape)
            .background(if (focused) OtFocusFill else OtSoft)
            .otRim(shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        when {
            !avatarUrl.isNullOrBlank() -> AsyncImage(
                model = avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(56.mpx).clip(CircleShape)
            )
            letter != null -> OtAvatar(title, 56.mpx)
            else -> Box(
                Modifier.size(56.mpx).clip(CircleShape).background(Color(0xFF555555)),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.mpx))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (focused) OtFocusInk else OtInk,
                fontSize = 27.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    color = if (focused) OtFocusInk.copy(alpha = 0.7f) else OtInk3,
                    fontSize = 21.msp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (checked) {
            Icon(Icons.Default.Check, contentDescription = null, tint = if (focused) OtFocusInk else OtInk, modifier = Modifier.size(34.mpx))
        }
    }
}
