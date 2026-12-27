@file:OptIn(ExperimentalTvMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.seerr

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.seerr.Seerr
import com.nuvio.tv.data.seerr.SeerrException
import com.nuvio.tv.data.seerr.SeerrProblem
import com.nuvio.tv.data.seerr.SeerrStanding
import com.nuvio.tv.data.seerr.SeerrTitle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
class SeerrViewModel @Inject constructor(val seerr: Seerr) : ViewModel()

@get:StringRes
private val SeerrProblem.text: Int
    get() = when (this) {
        SeerrProblem.NO_SERVER -> R.string.seerr_no_server
        SeerrProblem.WRONG_LOGIN -> R.string.seerr_wrong_login
        SeerrProblem.SIGNED_OUT -> R.string.seerr_signed_out
        SeerrProblem.NOT_ALLOWED -> R.string.seerr_not_allowed
        SeerrProblem.FAILED -> R.string.seerr_failed
    }

/** Offers to request a title, only where a Seerr is connected and the server really does not have it. */
@Composable
internal fun SeerrRequestButton(
    type: String,
    id: String,
    imdbId: String? = null,
    onFocused: () -> Unit = {},
    viewModel: SeerrViewModel = hiltViewModel()
) {
    val seerr = viewModel.seerr
    val account by seerr.account.collectAsStateWithLifecycle()
    if (account == null || id.isBlank() || ServerItemRef.isServerId(id)) return
    val scope = rememberCoroutineScope()
    var title by remember(account, type, id) { mutableStateOf<SeerrTitle?>(null) }
    var sent by remember(account, type, id) { mutableStateOf(false) }
    var busy by remember(account, type, id) { mutableStateOf(false) }
    var problem by remember(account, type, id) { mutableStateOf<SeerrProblem?>(null) }
    var choosing by remember(account, type, id) { mutableStateOf(false) }

    LaunchedEffect(account, type, id, imdbId) {
        try {
            title = seerr.look(type, id, imdbId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Out of reach is no reason to disturb; a lost sign-in is.
            problem = (error as? SeerrException)?.problem?.takeIf { it == SeerrProblem.SIGNED_OUT }
        }
    }

    fun request(seasons: List<Int>) {
        val wanted = title ?: return
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                seerr.request(wanted, seasons)
                sent = true
            } catch (error: SeerrException) {
                problem = error.problem
            } finally {
                busy = false
            }
        }
    }

    val standing = title?.standing
    if ((standing == null && problem == null) || standing == SeerrStanding.Available) return
    val missing = standing as? SeerrStanding.Missing
    // The button stays in place and focusable after a press, so the focus never jumps away.
    SettingsDialogActionButton(
        text = stringResource(
            when {
                problem != null -> problem!!.text
                sent -> R.string.seerr_done
                missing == null -> R.string.seerr_requested
                missing.partly -> R.string.seerr_request_seasons
                else -> R.string.seerr_request
            }
        ),
        onClick = {
            if (missing != null && !sent) {
                if (missing.seasons.size > 1) choosing = true else request(missing.seasons)
            }
        },
        modifier = Modifier.onFocusChanged { if (it.isFocused) onFocused() }
    )
    if (choosing && missing != null) {
        SeasonChoice(missing.seasons, onDismiss = { choosing = false }, onRequest = { choosing = false; request(it) })
    }
}

@Composable
private fun SeasonChoice(seasons: List<Int>, onDismiss: () -> Unit, onRequest: (List<Int>) -> Unit) {
    var chosen by remember { mutableStateOf(emptySet<Int>()) }
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.seerr_which_seasons), scrollContent = true) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            seasons.forEach { season ->
                val on = season in chosen
                SettingsDialogActionButton(
                    text = (if (on) "✓ " else "") + stringResource(R.string.seerr_season, season),
                    onClick = { chosen = if (on) chosen - season else chosen + season },
                    primary = on
                )
            }
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.seerr_all_seasons), onClick = { onRequest(seasons) })
            SettingsDialogActionButton(
                text = stringResource(R.string.seerr_request),
                onClick = { onRequest(chosen.sorted()) },
                primary = true,
                enabled = chosen.isNotEmpty()
            )
        }
    }
}

/** The row among the media servers: signs in, or shows who is signed in. */
@Composable
internal fun SeerrSettingsRow(viewModel: SeerrViewModel = hiltViewModel()) {
    val account by viewModel.seerr.account.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.seerr_title),
        subtitle = account?.let { stringResource(R.string.seerr_connected, it.user) } ?: stringResource(R.string.seerr_hint),
        onClick = { open = true },
        leadingIcon = Icons.Default.AddCircleOutline
    )
    if (open) SeerrSignIn(viewModel.seerr, onDismiss = { open = false })
}

@Composable
private fun SeerrSignIn(seerr: Seerr, onDismiss: () -> Unit) {
    val account by seerr.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(account?.address.orEmpty()) }
    var user by remember { mutableStateOf(account?.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    val ready = !busy && address.isNotBlank() && user.isNotBlank()
    val connect: () -> Unit = {
        if (ready) {
            busy = true
            problem = null
            scope.launch {
                try {
                    seerr.signIn(address, user.trim(), password)
                    onDismiss()
                } catch (error: SeerrException) {
                    problem = error.problem
                } finally {
                    busy = false
                }
            }
        }
    }
    NuvioDialog(
        onDismiss = { if (!busy) onDismiss() },
        title = stringResource(R.string.seerr_title),
        subtitle = stringResource(R.string.seerr_sign_in_hint),
        width = 640.dp
    ) {
        InputField(
            value = address, onValueChange = { address = it }, placeholder = stringResource(R.string.seerr_address),
            keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, modifier = Modifier.fillMaxWidth()
        )
        InputField(
            value = user, onValueChange = { user = it }, placeholder = stringResource(R.string.seerr_user),
            imeAction = ImeAction.Next, modifier = Modifier.fillMaxWidth()
        )
        InputField(
            value = password, onValueChange = { password = it }, placeholder = stringResource(R.string.seerr_password),
            keyboardType = KeyboardType.Password, isPassword = true, imeAction = ImeAction.Done, onImeAction = connect,
            modifier = Modifier.fillMaxWidth()
        )
        problem?.let { Text(text = stringResource(it.text), style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.Error) }
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(if (account != null) R.string.seerr_sign_out else R.string.action_cancel),
                onClick = { if (account != null) seerr.signOut(); onDismiss() },
                enabled = !busy
            )
            SettingsDialogActionButton(
                text = stringResource(if (busy) R.string.seerr_connecting else R.string.seerr_connect),
                onClick = connect, primary = true, enabled = ready
            )
        }
    }
}
