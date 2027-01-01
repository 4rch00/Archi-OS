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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.seerr.Seerr
import com.nuvio.tv.data.seerr.SeerrException
import com.nuvio.tv.data.seerr.SeerrProblem
import com.nuvio.tv.data.seerr.SeerrProgress
import com.nuvio.tv.data.seerr.SeerrStage
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.livetv.record.LiveTvNotice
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@HiltViewModel
class SeerrViewModel @Inject constructor(val seerr: Seerr, private val servers: com.nuvio.tv.data.mediaserver.ServerRepository) : ViewModel() {
    /** With several servers: the one Seerr belongs to. */
    internal fun serverName(): String? = seerr.account.value?.let { account ->
        com.nuvio.tv.data.seerr.serverBehind(account.address, servers.enabledConnections().map { servers.sourceLabel(it) to it.address })
    }
}

@get:StringRes
private val SeerrProblem.text: Int
    get() = when (this) {
        SeerrProblem.NO_SERVER -> R.string.seerr_no_server
        SeerrProblem.WRONG_LOGIN -> R.string.seerr_wrong_login
        SeerrProblem.SIGNED_OUT -> R.string.seerr_signed_out
        SeerrProblem.NOT_ALLOWED -> R.string.seerr_not_allowed
        SeerrProblem.SERIES_LIMIT -> R.string.seerr_series_limit
        SeerrProblem.FAILED -> R.string.seerr_failed
    }

/** What a request is up to, in a few words. */
internal fun SeerrProgress.words(): String {
    val sign = when (stage) { SeerrStage.LOADING, SeerrStage.SORTING -> "↓  "; SeerrStage.READY -> "✓  "; else -> "" }
    return when (stage) {
    SeerrStage.WAITING -> sign + tr("Requested · waiting for approval")
    SeerrStage.LOOKING -> sign + tr("Requested · being looked for")
    SeerrStage.LOADING -> sign + tr("Loading · {0} %", percent ?: 0) + minutes?.let { " · " + timeLeft(it) }.orEmpty()
    SeerrStage.SORTING -> sign + tr("Ready in a moment")
    SeerrStage.READY -> sign + tr("Available now")
    SeerrStage.DECLINED -> sign + tr("Declined")
    SeerrStage.GONE -> sign + tr("No longer there")
    }
}

private fun timeLeft(minutes: Int): String = when {
    minutes >= 2880 -> tr("about {0} days left", minutes / 1440)
    minutes >= 60 -> tr("about {0} h {1} min left", minutes / 60, minutes % 60)
    else -> tr("about {0} min left", minutes)
}

private const val LOOK_EVERY_MS = 30_000L
private const val WATCH_EVERY_MS = 180_000L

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
    var asking by remember(account, type, id) { mutableStateOf(false) }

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

    // While a request is on its way and this is on the screen, its progress keeps up.
    LaunchedEffect(sent, title?.standing is SeerrStanding.Requested) {
        if (!sent && title?.standing !is SeerrStanding.Requested) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(if (sent) 3_000 else LOOK_EVERY_MS)
            runCatching { seerr.look(type, id, imdbId) }.getOrNull()?.let { title = it; if (it.standing is SeerrStanding.Requested) sent = false }
            if (sent) kotlinx.coroutines.delay(LOOK_EVERY_MS)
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
    if ((standing == null && problem == null) || standing == SeerrStanding.Available && title?.asked != true) return
    val missing = standing as? SeerrStanding.Missing
    // The button stays in place and focusable after a press, so the focus never jumps away.
    val progress = if (standing == SeerrStanding.Available) SeerrProgress(SeerrStage.READY) else (standing as? SeerrStanding.Requested)?.progress
    var listed by remember { mutableStateOf(false) }
    if (listed) SeerrWishes(seerr) { listed = false }
    SettingsDialogActionButton(
        text = if (progress != null && problem == null) progress.words() else stringResource(
            when {
                problem != null -> problem!!.text
                sent -> R.string.seerr_done
                missing == null -> R.string.seerr_requested
                missing.partly -> R.string.seerr_request_seasons
                else -> R.string.seerr_request
            }
        ) + (if (problem == null && missing != null && !sent) viewModel.serverName()?.let { " · $it" }.orEmpty() else ""),
        onClick = {
            if (progress != null) listed = true
            else if (missing != null && !sent) {
                asking = true
            }
        },
        modifier = Modifier.onFocusChanged { if (it.isFocused) onFocused() }
    )
    if (asking && missing != null) title?.let { wanted ->
        ReallyWanted(seerr, wanted, onDismiss = { asking = false }) {
            asking = false
            if (missing.seasons.size > 1) choosing = true else request(missing.seasons)
        }
    }
    if (choosing && missing != null) {
        SeasonChoice(missing.seasons, onDismiss = { choosing = false }, onRequest = { choosing = false; request(it) })
    }
}

/** Every request costs room on somebody's server: a word about that comes first. */
@Composable
private fun ReallyWanted(seerr: Seerr, title: SeerrTitle, onDismiss: () -> Unit, onYes: () -> Unit) {
    var left by remember { mutableStateOf<Int?>(null) }
    var known by remember { mutableStateOf(!title.series) }
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    LaunchedEffect(Unit) {
        try {
            left = seerr.seriesLeft(title)
            known = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            problem = (error as? SeerrException)?.problem ?: SeerrProblem.FAILED
        }
    }
    val text = when {
        problem != null -> stringResource(problem!!.text)
        left == 0 -> stringResource(SeerrProblem.SERIES_LIMIT.text)
        title.series -> tr("Please only request it when you really start this series now, not to store it for later.")
        else -> tr("Please only request it when there is no other source at all and you really want to watch this film.")
    } + left?.takeIf { it > 0 && problem == null }?.let { "\n\n" + tr("Series you can still request this month: {0}", it) }.orEmpty()
    val may = known && left != 0 && problem == null
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.seerr_request), subtitle = text, width = 640.dp) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onDismiss)
            SettingsDialogActionButton(text = tr("Yes, request it"), onClick = { if (may) onYes() }, primary = true, enabled = may)
        }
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
    var listed by remember { mutableStateOf(false) }
    if (account != null) SettingsActionRow(
        title = tr("My requests"), subtitle = tr("How far they are and how long it still takes"), onClick = { listed = true }
    )
    if (listed) SeerrWishes(viewModel.seerr) { listed = false }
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

/** All own requests and how far they are. Looks again only while it is open. */
@Composable
private fun SeerrWishes(seerr: Seerr, onDismiss: () -> Unit) {
    val wishes by seerr.wishes.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            try { seerr.refreshWishes(); problem = null } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = (error as? SeerrException)?.problem ?: SeerrProblem.FAILED }
            delay(LOOK_EVERY_MS)
        }
    }
    val list = wishes
    NuvioDialog(
        onDismiss = onDismiss, title = tr("My requests"), scrollContent = true, width = 640.dp,
        subtitle = when {
            problem != null -> stringResource(problem!!.text)
            list == null -> tr("One moment…")
            list.isEmpty() -> tr("Nothing requested yet. Missing films can be requested on their page.")
            else -> null
        }
    ) {
        list?.forEach { wish -> SettingsActionRow(title = wish.name.ifEmpty { "?" }, subtitle = wish.progress.words(), onClick = {}) }
        SettingsDialogActionRow { SettingsDialogActionButton(text = tr("Close"), onClick = onDismiss) }
    }
}

/** Says when a request is ready. Asks only while the app is on the screen and something is on its way. */
@Composable
internal fun SeerrWatch(viewModel: SeerrViewModel = hiltViewModel()) {
    val seerr = viewModel.seerr
    val account by seerr.account.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(account, owner) {
        if (account == null) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(15_000)
            while (true) {
                if (seerr.waitsForSomething()) {
                    try {
                        seerr.refreshWishes().forEach { LiveTvNotice.show(tr("{0} is ready to watch", it.name)); delay(6_000) }
                    } catch (error: CancellationException) { throw error } catch (_: Exception) { }
                }
                delay(WATCH_EVERY_MS)
            }
        }
    }
}
