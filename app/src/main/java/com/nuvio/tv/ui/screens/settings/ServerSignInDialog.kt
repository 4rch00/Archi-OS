@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerProvider
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.NuvioTheme

internal data class ServerSignInRequest(
    val provider: ServerProvider,
    val address: String = "",
    val username: String = "",
    /** The server that is there already and only needs signing in again. */
    val connection: ServerConnection? = null
)

@Composable
internal fun ServerSignInDialog(
    request: ServerSignInRequest,
    viewModel: MediaServersViewModel,
    onConnected: (ServerConnection) -> Unit,
    onDismiss: () -> Unit
) {
    val state by viewModel.signIn.collectAsStateWithLifecycle()
    var address by remember { mutableStateOf(request.address) }
    var username by remember { mutableStateOf(request.username) }
    var password by remember { mutableStateOf("") }
    var readable by remember { mutableStateOf(false) }
    val provider = request.provider
    val canConnect = !state.connecting && address.isNotBlank() && username.isNotBlank()
    val connect = {
        if (canConnect) {
            viewModel.connect(provider, address, username, password) { connection ->
                password = ""
                onConnected(connection)
            }
        }
    }

    LaunchedEffect(Unit) { viewModel.resetSignIn() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { viewModel.resetSignIn() } }

    NuvioDialog(
        onDismiss = { if (!state.connecting) onDismiss() },
        title = stringResource(R.string.servers_sign_in_title, provider.displayName),
        subtitle = stringResource(R.string.servers_sign_in_subtitle, provider.displayName),
        width = 760.dp,
        actions = {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = com.nuvio.tv.core.i18n.tr(if (readable) tr("Hide password") else tr("Show password")),
                    onClick = { readable = !readable },
                    enabled = !state.connecting
                )
                request.connection?.let { known ->
                    SettingsDialogActionButton(
                        text = com.nuvio.tv.core.i18n.tr("From my account"),
                        onClick = { viewModel.signInFromAccount(known, onConnected) },
                        enabled = !state.connecting
                    )
                }
                if (provider.signsInByCode) SettingsDialogActionButton(
                    text = com.nuvio.tv.core.i18n.tr("With a code"),
                    onClick = { viewModel.connectByCode(provider, address, onConnected) },
                    enabled = !state.connecting && address.isNotBlank()
                )
            }
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                    enabled = !state.connecting
                )
                SettingsDialogActionButton(
                    text = stringResource(if (state.connecting) R.string.servers_connecting else R.string.servers_connect),
                    onClick = connect,
                    primary = true,
                    enabled = canConnect
                )
            }
        }
    ) {
        SignInField(label = stringResource(R.string.servers_address)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                InputField(
                    value = address,
                    onValueChange = { address = it },
                    placeholder = stringResource(R.string.servers_address_hint),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            SignInField(label = stringResource(R.string.servers_username), modifier = Modifier.weight(1f)) {
                InputField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = stringResource(R.string.servers_username),
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            SignInField(label = stringResource(R.string.servers_password), modifier = Modifier.weight(1f)) {
                InputField(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = stringResource(R.string.servers_password),
                    keyboardType = KeyboardType.Password,
                    isPassword = !readable,
                    imeAction = ImeAction.Done,
                    onImeAction = connect,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (password != password.trim()) Text(
            text = com.nuvio.tv.core.i18n.tr("There is a space before or after the password."),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        if (state.notInAccount) Text(
            text = com.nuvio.tv.core.i18n.tr("No sign-in in your account works for this server any more. Sign in to it once on the phone or PC, then press this again."),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.Error
        )
        state.code?.let { code ->
            Text(text = code, style = MaterialTheme.typography.displaySmall, color = NuvioTheme.colors.TextPrimary)
            Text(
                text = com.nuvio.tv.core.i18n.tr("Open this server in 4R0S on a phone or PC that is signed in, choose \"Sign in another device\" and type the code. The TV goes on by itself."),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary
            )
        }
        if (state.noCode) Text(
            text = com.nuvio.tv.core.i18n.tr("This server does not allow signing in with a code. Whoever runs it can switch on Quick Connect."),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.Error
        )
        state.error?.let { failure ->
            Text(
                text = failure.signInMessage(provider),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.Error
            )
        }
    }
}

@Composable
private fun SignInField(label: String, modifier: Modifier = Modifier.fillMaxWidth(), field: @Composable () -> Unit) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        field()
    }
}

@Composable
private fun ServerFailure.signInMessage(provider: ServerProvider): String = when (this) {
    ServerFailure.AUTH_REQUIRED -> stringResource(R.string.servers_error_auth)
    ServerFailure.NOT_FOUND -> stringResource(R.string.servers_error_address)
    ServerFailure.UNREACHABLE -> stringResource(R.string.servers_error_unreachable)
    ServerFailure.BUSY -> stringResource(R.string.servers_failure_busy)
    ServerFailure.UNSUPPORTED -> stringResource(R.string.servers_error_unsupported, provider.displayName, provider.minimumVersion)
    ServerFailure.FORBIDDEN -> stringResource(R.string.servers_error_forbidden)
    ServerFailure.REMOTE_PLAYBACK_BLOCKED -> stringResource(R.string.servers_failure_remote_playback)
    ServerFailure.INCOMPLETE,
    ServerFailure.FAILED -> stringResource(R.string.servers_error_failed)
}
