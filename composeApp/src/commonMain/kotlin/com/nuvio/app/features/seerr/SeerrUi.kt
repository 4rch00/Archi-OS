package com.nuvio.app.features.seerr

import org.jetbrains.compose.resources.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.delay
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
        SeerrProblem.SERIES_LIMIT -> Res.string.seerr_series_limit
        SeerrProblem.FAILED -> Res.string.seerr_failed
    }

/** What a request is up to, in a few words. */
internal fun SeerrProgress.words(): String = when (stage) {
    SeerrStage.WAITING -> tr("Requested · waiting for approval")
    SeerrStage.LOOKING -> tr("Requested · being looked for")
    SeerrStage.LOADING -> tr("Loading · {0} %", percent ?: 0) + minutes?.let { " · " + timeLeft(it) }.orEmpty()
    SeerrStage.SORTING -> tr("Ready in a moment")
    SeerrStage.READY -> tr("Available now")
    SeerrStage.DECLINED -> tr("Declined")
    SeerrStage.GONE -> tr("No longer there")
}

private val SeerrStage.sign: Pair<androidx.compose.ui.graphics.vector.ImageVector, Color>
    get() = when (this) {
        SeerrStage.WAITING -> Icons.Rounded.Schedule to Color(0xFFE8B04A)
        SeerrStage.LOOKING -> Icons.Rounded.Search to Color(0xFF8FB4FF)
        SeerrStage.LOADING, SeerrStage.SORTING -> Icons.Rounded.Download to Color(0xFF8FB4FF)
        SeerrStage.READY -> Icons.Rounded.CheckCircle to Color(0xFF4CC38A)
        SeerrStage.DECLINED, SeerrStage.GONE -> Icons.Rounded.Close to Color(0xFF9A9AA3)
    }

/** A sign and a few words; how far it is only where the server really says so. */
@Composable
internal fun SeerrBadge(progress: SeerrProgress, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val (icon, color) = progress.stage.sign
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.clip(shape).background(color.copy(alpha = 0.13f)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Text(progress.words(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
        val percent = progress.percent
        if (progress.stage == SeerrStage.LOADING && percent != null) Box(Modifier.width(220.dp).height(4.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxWidth(percent / 100f).fillMaxHeight().background(color))
        }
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
internal fun SeerrRequest(type: String, id: String, modifier: Modifier = Modifier, imdbId: String? = null) {
    val account by Seerr.account.collectAsStateWithLifecycle()
    if (account == null || ServerItemRef.isServerId(id)) return
    val scope = rememberCoroutineScope()
    var title by remember(account, type, id) { mutableStateOf<SeerrTitle?>(null) }
    var sent by remember(account, type, id) { mutableStateOf(false) }
    var busy by remember(account, type, id) { mutableStateOf(false) }
    var problem by remember(account, type, id) { mutableStateOf<SeerrProblem?>(null) }
    var asking by remember(account, type, id) { mutableStateOf(false) }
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

    // While a request is on its way and this is on the screen, its progress keeps up.
    LaunchedEffect(sent, title?.standing is SeerrStanding.Requested) {
        if (!sent && title?.standing !is SeerrStanding.Requested) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(if (sent) 3_000 else LOOK_EVERY_MS)
            runCatching { Seerr.look(type, id, imdbId) }.getOrNull()?.let { title = it; if (it.standing is SeerrStanding.Requested) sent = false }
            if (sent) kotlinx.coroutines.delay(LOOK_EVERY_MS)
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
    if (standing == null && problem == null || standing == SeerrStanding.Available && title?.asked != true) return
    val missing = standing as? SeerrStanding.Missing
    var listed by remember { mutableStateOf(false) }
    if (listed) SeerrWishes { listed = false }
    val progress = if (standing == SeerrStanding.Available) SeerrProgress(SeerrStage.READY) else (standing as? SeerrStanding.Requested)?.progress
    if (progress != null && problem == null) {
        // A press shows all requests.
        SeerrBadge(progress, modifier) { listed = true }
        return
    }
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
        androidx.compose.foundation.Image(com.nuvio.app.core.ui.sharpPainter(Res.drawable.seerr_logo), contentDescription = null, modifier = Modifier.size(22.dp))
        // With several servers it says which one is meant.
        val server = if (problem == null) seerrServerName() else null
        Text(stringResource(text) + server?.let { " · $it" }.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (missing != null && !sent) {
            Button(enabled = !busy, onClick = { asking = true }) { Text(stringResource(Res.string.seerr_request), fontWeight = FontWeight.SemiBold) }
        }
    }
    if (asking && missing != null) title?.let { wanted ->
        ReallyWanted(wanted, { asking = false }) { asking = false; if (missing.seasons.size > 1) choosing = true else request(missing.seasons) }
    }
    if (choosing && missing != null) SeasonChoice(missing.seasons, { choosing = false }) { choosing = false; request(it) }
}

/** Every request costs room on somebody's server: a word about that comes first. */
@Composable
private fun ReallyWanted(title: SeerrTitle, onDismiss: () -> Unit, onYes: () -> Unit) {
    var left by remember { mutableStateOf<Int?>(null) }
    var known by remember { mutableStateOf(!title.series) }
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    LaunchedEffect(Unit) {
        try {
            left = Seerr.seriesLeft(title)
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.seerr_request)) },
        text = { Text(text) },
        confirmButton = { TextButton(enabled = may, onClick = onYes) { Text(tr("Yes, request it")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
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
    var listed by remember { mutableStateOf(false) }
    if (listed) SeerrWishes { listed = false }
    SettingsGroup(isTablet = isTablet) {
        SettingsNavigationRow(
            title = stringResource(Res.string.seerr_title),
            description = account?.let { stringResource(Res.string.seerr_connected, it.user) } ?: stringResource(Res.string.seerr_hint),
            iconPainter = com.nuvio.app.core.ui.sharpPainter(Res.drawable.seerr_logo), isTablet = isTablet, onClick = { open = true },
        )
        if (account != null) SettingsNavigationRow(
            title = tr("My requests"), description = tr("How far they are and how long it still takes"),
            isTablet = isTablet, onClick = { listed = true },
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
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.Image(com.nuvio.app.core.ui.sharpPainter(Res.drawable.seerr_logo), contentDescription = null, modifier = Modifier.size(30.dp))
                Text(stringResource(Res.string.seerr_title))
            }
        },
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

/** All own requests and how far they are. Looks again only while it is open. */
@Composable
internal fun SeerrWishes(onDismiss: () -> Unit) {
    val wishes by Seerr.wishes.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<SeerrProblem?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            try { Seerr.refreshWishes(); problem = null } catch (error: CancellationException) { throw error } catch (error: Exception) { problem = (error as? SeerrException)?.problem ?: SeerrProblem.FAILED }
            delay(LOOK_EVERY_MS)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("My requests")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val list = wishes
                when {
                    problem != null -> Text(stringResource(problem!!.text), color = MaterialTheme.colorScheme.error)
                    list == null -> Text(tr("One moment…"))
                    list.isEmpty() -> Text(tr("Nothing requested yet. Missing films can be requested on their page."))
                }
                list?.forEach { wish ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(wish.name.ifEmpty { "?" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        SeerrBadge(wish.progress)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
    )
}

/** Says when a request is ready. Asks only while the app is on the screen and something is on its way. */
@Composable
internal fun SeerrWatch() {
    val account by Seerr.account.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(account, owner) {
        if (account == null) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(10_000)
            while (true) {
                if (Seerr.waitsForSomething()) {
                    try {
                        Seerr.refreshWishes().forEach { NuvioToastController.show(tr("{0} is ready to watch", it.name)); delay(4_000) }
                    } catch (error: CancellationException) { throw error } catch (_: Exception) { }
                }
                delay(WATCH_EVERY_MS)
            }
        }
    }
}
