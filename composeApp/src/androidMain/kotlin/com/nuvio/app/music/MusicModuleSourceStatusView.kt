package com.nuvio.app.music

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The service status of a source, lyrics or song-info module, for its details sheet: the sites it can reach (the
 * list the listener allows before the module is ever called), when it last answered, its last problem, and whether
 * it is paused with a way to try again. Draws nothing for any other kind of module.
 *
 * Embed it in the module's details, under the module's own rows:
 * `MusicModuleSourceStatusView(module)`. A source module is not called until the listener has tapped Allow here,
 * so the details must show this view for the module to work.
 */
@Composable
fun MusicModuleSourceStatusView(module: InstalledModule, modifier: Modifier = Modifier) {
    if (!MusicModuleSources.isSourceModule(module)) return
    val healthTick by MusicModuleSources.health.changes.collectAsState()
    val reviewTick by MusicModuleSources.reviewChanges.collectAsState()
    val hostTick by MusicModuleHost.revision.collectAsState()
    val status = remember(module, healthTick, reviewTick, hostTick) { MusicModuleSources.statusOf(module) } ?: return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            InfoRow(
                icon = Icons.Default.Public,
                title = stringResource(Res.string.music_modsrc_sites_title),
                detail = if (status.hosts.isEmpty()) stringResource(Res.string.music_modsrc_sites_none) else status.hosts.joinToString("\n"),
            )
            InfoRow(
                icon = if (status.state == MusicSourceState.PAUSED) Icons.Default.PauseCircle else Icons.Default.Info,
                title = stringResource(Res.string.music_modsrc_state_title),
                detail = stateText(status),
            )
            InfoRow(
                icon = Icons.Default.CheckCircle,
                title = stringResource(Res.string.music_modsrc_last_answer),
                detail = status.lastAnswerAt?.let { relativeTime(it) } ?: stringResource(Res.string.music_modsrc_last_answer_never),
            )
            InfoRow(
                icon = Icons.Default.ErrorOutline,
                title = stringResource(Res.string.music_modsrc_last_problem),
                detail = problemText(status),
            )
        }
        SettingsNote(stringResource(Res.string.music_modsrc_privacy_note))
        when (status.state) {
            MusicSourceState.NEEDS_REVIEW -> {
                SettingsNote(
                    stringResource(
                        if (status.hostsChanged) Res.string.music_modsrc_review_changed else Res.string.music_modsrc_review_body
                    )
                )
                MusicStatePill(
                    label = stringResource(Res.string.music_modsrc_allow),
                    onClick = { MusicModuleSources.approveHosts(module.id) },
                    primary = true,
                    icon = Icons.Default.CheckCircle,
                )
            }
            MusicSourceState.PAUSED -> {
                MusicStatePill(
                    label = stringResource(Res.string.music_modsrc_retry),
                    onClick = { MusicModuleSources.retryNow(module.id) },
                    primary = true,
                    icon = Icons.Default.Refresh,
                )
                SettingsNote(stringResource(Res.string.music_modsrc_limit_note))
            }
            MusicSourceState.READY -> SettingsNote(stringResource(Res.string.music_modsrc_limit_note))
            else -> Unit
        }
    }
}

/**
 * What the song-info modules know about [song], as rows: album, release date, genres, writers, producers, label and
 * a paragraph about the song, each from the first module that knew it. Draws nothing while there is nothing to show.
 * Put it on a song's details or Now Playing "about" page.
 */
@Composable
fun MusicModuleSongInfoSection(song: Song, modifier: Modifier = Modifier) {
    val hostTick by MusicModuleHost.revision.collectAsState()
    var info by remember(song.videoId, hostTick) { mutableStateOf<MusicSongInfo?>(null) }
    LaunchedEffect(song.videoId, hostTick) {
        info = withContext(Dispatchers.IO) { runCatching { MusicModuleSources.songInfo(song) }.getOrNull() }
    }
    val found = info ?: return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsNote(stringResource(Res.string.music_modsrc_info_from, found.from.joinToString(", ")))
        SettingsCard {
            found.album?.let { InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_album), it) }
            found.releaseDate?.let { InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_released), it) }
            if (found.genres.isNotEmpty()) {
                InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_genres), found.genres.joinToString(", "))
            }
            if (found.writers.isNotEmpty()) {
                InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_writers), found.writers.joinToString(", "))
            }
            if (found.producers.isNotEmpty()) {
                InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_producers), found.producers.joinToString(", "))
            }
            found.label?.let { InfoRow(Icons.Default.MusicNote, stringResource(Res.string.music_modsrc_info_label), it) }
            found.about?.let { InfoRow(Icons.Default.Info, stringResource(Res.string.music_modsrc_info_about), it) }
        }
    }
}

@Composable
private fun stateText(status: MusicSourceStatus): String = when (status.state) {
    MusicSourceState.READY -> stringResource(Res.string.music_modsrc_state_ready)
    MusicSourceState.OFF -> stringResource(Res.string.music_modsrc_state_off)
    MusicSourceState.NEEDS_REVIEW -> stringResource(Res.string.music_modsrc_state_review)
    MusicSourceState.WAITING_FOR_LOSSLESS -> stringResource(Res.string.music_modsrc_state_lossless)
    MusicSourceState.BROKEN -> stringResource(Res.string.music_modsrc_state_broken) + ": " + invalidText(status.invalid)
    MusicSourceState.PAUSED -> {
        val until = status.pausedUntil?.let {
            stringResource(
                Res.string.music_modsrc_paused_until,
                java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it)),
            )
        }.orEmpty()
        val reason = status.pauseReason?.let { failureText(it) }.orEmpty()
        listOf(until, reason).filter { it.isNotEmpty() }.joinToString(". ")
            .ifEmpty { stringResource(Res.string.music_modsrc_state_paused) }
    }
}

@Composable
private fun problemText(status: MusicSourceStatus): String {
    val failure = status.lastFailure ?: return stringResource(Res.string.music_modsrc_last_problem_none)
    val text = failureText(failure)
    val detail = status.lastDetail
    val withDetail = if (detail.isNullOrEmpty()) text else stringResource(Res.string.music_modsrc_problem_with_detail, text, detail)
    val at = status.lastFailureAt
    return if (at == null) withDetail else withDetail + " · " + relativeTime(at)
}

@Composable
private fun failureText(failure: MusicSourceFailure): String = stringResource(
    when (failure) {
        MusicSourceFailure.TIMEOUT -> Res.string.music_modsrc_fail_timeout
        MusicSourceFailure.UNREACHABLE -> Res.string.music_modsrc_fail_unreachable
        MusicSourceFailure.HTTP_ERROR -> Res.string.music_modsrc_fail_http
        MusicSourceFailure.RATE_LIMITED -> Res.string.music_modsrc_fail_rate
        MusicSourceFailure.BAD_ANSWER -> Res.string.music_modsrc_fail_bad_answer
        MusicSourceFailure.TOO_BIG -> Res.string.music_modsrc_fail_too_big
        MusicSourceFailure.BLOCKED_REQUEST -> Res.string.music_modsrc_fail_blocked
        MusicSourceFailure.REDIRECT_REFUSED -> Res.string.music_modsrc_fail_redirect
    }
)

@Composable
private fun invalidText(reason: MusicSourceInvalid?): String = stringResource(
    when (reason) {
        MusicSourceInvalid.NOT_HTTPS -> Res.string.music_modsrc_bad_not_https
        MusicSourceInvalid.NO_SERVICE_LINK -> Res.string.music_modsrc_bad_no_link
        MusicSourceInvalid.BAD_HOST -> Res.string.music_modsrc_bad_host
        MusicSourceInvalid.BAD_DOMAIN -> Res.string.music_modsrc_bad_domain
        MusicSourceInvalid.TOO_MANY_DOMAINS -> Res.string.music_modsrc_bad_many
        MusicSourceInvalid.NOT_JSON, null -> Res.string.music_modsrc_bad_json
    }
)

private fun relativeTime(at: Long): String =
    DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
