package com.nuvio.app.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * A streaming service you sign in to on its own page (Apple Music, Tidal): sign in, choose which playlists to bring in,
 * and each song is matched to a YouTube Music track. While it runs, the card shows how far it has got and opens the
 * import's own page. A link import for the same service sits beside it.
 */
@Composable
internal fun ServiceAccountPanel(
    service: MusicService,
    icon: ImageVector,
    tint: Color,
    onSignIn: () -> Unit,
    onChoose: () -> Unit,
    onOpenProgress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessions by MusicServiceSession.state.collectAsState()
    val syncs by MusicServiceSync.states.collectAsState()
    val session = sessions[service.id] ?: ServiceSessionState()
    val sync = syncs[service.id] ?: ServiceSyncState()
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { MusicServicePush.init(context) }
    val pushOn by MusicServicePush.on.collectAsState()
    val disconnectedText = stringResource(Res.string.music_svc_disconnected, service.label)

    IntegrationPanel(
        modifier = modifier,
        icon = icon,
        tint = tint,
        title = stringResource(Res.string.music_svc_account_title, service.label),
        summary = if (session.connected) {
            stringResource(Res.string.settings_trakt_connected_as, session.accountName ?: service.label)
        } else {
            stringResource(Res.string.music_svc_account_subtitle)
        },
        status = if (session.connected) {
            stringResource(Res.string.music_int_status_connected)
        } else {
            stringResource(Res.string.music_int_status_not_connected)
        },
        tone = if (session.connected) IntegrationTone.Ok else IntegrationTone.Neutral
    ) {
        IntegrationBody {
            ImportLastTag(service.label)
            when {
                sync.busy -> {
                    ServiceProgressCard(service, sync, onOpenProgress)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SrcPill(
                            label = stringResource(Res.string.music_svc_see_progress),
                            onClick = onOpenProgress,
                            style = SrcPillStyle.Main
                        )
                        SrcPill(
                            label = stringResource(Res.string.music_imported_cancel),
                            onClick = { MusicServiceSync.cancel(service) },
                            icon = Icons.Default.Close,
                            style = SrcPillStyle.Ghost
                        )
                    }
                }
                session.connected -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_svc_choose),
                        onClick = {
                            message = null
                            onChoose()
                        },
                        style = SrcPillStyle.Main
                    )
                    SrcPill(
                        label = stringResource(Res.string.settings_debrid_disconnect),
                        onClick = {
                            MusicServiceSession.clear(context, service)
                            MusicServiceSync.reset(service)
                            message = disconnectedText
                        }
                    )
                }
                else -> SrcPill(
                    label = stringResource(Res.string.music_svc_sign_in, service.label),
                    onClick = onSignIn,
                    style = SrcPillStyle.Main
                )
            }
            if (!sync.busy) {
                sync.result?.let {
                    SrcStateCard(tone = SrcTone.Good, kicker = stringResource(Res.string.music_svc_last_sync), title = it.resolve()) {
                        if (sync.unmatched.isNotEmpty()) {
                            SrcPill(label = stringResource(Res.string.music_svc_see_results), onClick = onOpenProgress)
                        }
                    }
                }
                sync.error?.let {
                    SrcStateCard(
                        tone = SrcTone.Error,
                        title = stringResource(Res.string.music_svc_sync_failed),
                        body = it.resolve()
                    ) {
                        SrcPill(
                            label = stringResource(Res.string.music_src_try_again),
                            onClick = if (session.connected) onChoose else onSignIn,
                            icon = Icons.Default.Refresh
                        )
                    }
                }
            }
            if (session.connected && !sync.busy) {
                SrcDetails(text = stringResource(Res.string.music_svc_push_head, service.label))
                YtSyncToggle(
                    title = stringResource(Res.string.music_svc_push_likes),
                    detail = stringResource(Res.string.music_svc_push_likes_detail, service.label),
                    checked = "${service.id}_${PushKind.LIKES.key}" in pushOn,
                    onChange = { MusicServicePush.set(context, service, PushKind.LIKES, it) }
                )
                YtSyncToggle(
                    title = stringResource(Res.string.music_svc_push_playlists),
                    detail = stringResource(Res.string.music_svc_push_playlists_detail, service.label),
                    checked = "${service.id}_${PushKind.PLAYLISTS.key}" in pushOn,
                    onChange = { MusicServicePush.set(context, service, PushKind.PLAYLISTS, it) }
                )
            }
            message?.let { SrcStateCard(tone = SrcTone.Good, title = it) }
            if (session.connected) SrcDetails(text = stringResource(Res.string.music_svc_session_note))
        }
    }
}
