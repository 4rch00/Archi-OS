package com.nuvio.app.features.seerr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsNavigationRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val SeerrProblem.text: StringResource
    get() = when (this) {
        SeerrProblem.NO_SERVER -> Res.string.seerr_no_server
        SeerrProblem.WRONG_LOGIN -> Res.string.seerr_wrong_login
        SeerrProblem.SIGNED_OUT -> Res.string.seerr_signed_out
        SeerrProblem.NOT_ALLOWED -> Res.string.seerr_not_allowed
        SeerrProblem.FAILED -> Res.string.seerr_failed
    }

/** Offers to request a title, only where a Seerr is connected and the server really does not have it. */
@Composable
internal fun SeerrRequest(type: String, id: String, modifier: Modifier = Modifier, imdbId: String? = null) {
    val account by Seerr.account.collectAsStateWithLifecycle()
    if (account == null || ServerItemRef.isServerId(id)) return
    val scope = rememberCoroutineScope()
    var title by remember(account, type, id) { mutableStateOf<SeerrTitle?>(null) }
    var sent by remember(account, type, id) { mutableStateOf(false) }
    var busy by remember(account, type, id) { mutableStateOf(false) }
    var problem by remember(account, type, id) { mutableStateOf<SeerrProblem?>(null) }
    var choosing by remember(account, type, id) { mutableStateOf(false) }

    LaunchedEffect(account, type, id) {
        try {
            title = Seerr.look(type, id, imdbId)
        } catch (error: SeerrException) {
            // A server that is out of reach is no reason to disturb; a lost sign-in is.
            problem = error.problem.takeIf { it == SeerrProblem.SIGNED_OUT }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
        }
    }

    fun request(seasons: List<Int>) {
        val wanted = title ?: return
        busy = true
        problem = null
        scope.launch {
            try {
                Seerr.request(wanted, seasons)
                sent = true
            } catch (error: SeerrException) {
                problem = error.problem
            } finally {
                busy = false
            }
        }
    }

    val standing = title?.standing
    if (standing == null && problem == null || standing == SeerrStanding.Available) return
    val missing = standing as? SeerrStanding.Missing
    Row(
        modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val text = when {
            problem != null -> problem!!.text
            sent -> Res.string.seerr_done
            missing == null -> Res.string.seerr_requested
            missing.partly -> Res.string.seerr_missing_seasons
            else -> Res.string.seerr_missing
        }
        Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (missing != null && !sent) {
            Button(enabled = !busy, onClick = { if (missing.seasons.size > 1) choosing = true else request(missing.seasons) }) { Text(stringResource(Res.string.seerr_request), fontWeight = FontWeight.SemiBold) }
        }
    }
    if (choosing && missing != null) SeasonChoice(missing.seasons, { choosing = false }) { choosing = false; request(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeasonChoice(seasons: List<Int>, onDismiss: () -> Unit, onRequest: (List<Int>) -> Unit) {
    var chosen by remember { mutableStateOf(emptySet<Int>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.seerr_which_seasons)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(chosen.size == seasons.size, { chosen = if (chosen.size == seasons.size) emptySet() else seasons.toSet() }, { Text(stringResource(Res.string.seerr_all_seasons)) })
                seasons.forEach { season -> FilterChip(season in chosen, { chosen = if (season in chosen) chosen - season else chosen + season }, { Text(stringResource(Res.string.seerr_season, season)) }) }
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onRequest(chosen.sorted()) }) { Text(stringResource(Res.string.seerr_request)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** The row among the media servers: signs in, or shows who is signed in. */
@Composable
internal fun SeerrSettingsRow(isTablet: Boolean) {
    val account by Seerr.account.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    SettingsGroup(isTablet = isTablet) {
        SettingsNavigationRow(
            title = stringResource(Res.string.seerr_title),
            description = account?.let { stringResource(Res.string.seerr_connected, it.user) } ?: stringResource(Res.string.seerr_hint),
            isTablet = isTablet, onClick = { open = true },
        )
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(account?.address.orEmpty()) }
    var user by remember { mutableStateOf(account?.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(stringResource(Res.string.seerr_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(problem?.text ?: Res.string.seerr_sign_in_hint), style = MaterialTheme.typography.bodySmall, color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.seerr_address)) })
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.seerr_user)) })
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.seerr_password)) }, visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && address.isNotBlank() && user.isNotBlank(),
                onClick = {
                    busy = true
                    problem = null
                    scope.launch {
                        try {
                            Seerr.signIn(address, user.trim(), password)
                            open = false
                        } catch (error: SeerrException) {
                            problem = error.problem
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(if (busy) Res.string.seerr_connecting else Res.string.seerr_connect)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { if (account != null) Seerr.signOut(); open = false }) {
                Text(stringResource(if (account != null) Res.string.seerr_sign_out else Res.string.action_cancel))
            }
        },
    )
}
