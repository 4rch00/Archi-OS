package com.nuvio.app.music

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.app.livetv.LiveTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What the Sync page shows, whichever way this device syncs: the Nuvio account, or else Google Drive. */
internal class MusicSyncStatus(
    val on: Boolean,
    /** A Nuvio account is there and only has to be switched on. */
    val canTurnOn: Boolean,
    val busy: Boolean,
    val lastSyncMs: Long,
    val message: String?,
)

@Composable
internal fun rememberMusicSyncStatus(): MusicSyncStatus {
    val context = LocalContext.current
    val live = remember(context) { LiveTv.get(context) }
    val cloud by live.cloudSync.state.collectAsState()
    val drive by live.driveSync.state.collectAsState()
    val account = cloud.signedIn && cloud.enabled
    return MusicSyncStatus(
        on = account || drive.connected,
        canTurnOn = cloud.available && cloud.signedIn && !cloud.enabled,
        busy = cloud.busy || drive.busy,
        lastSyncMs = if (account) cloud.lastSyncMs else drive.lastSyncMs,
        message = if (account) cloud.message else drive.message
    )
}

/** One line for the settings overview. */
@Composable
internal fun musicSyncSummary(status: MusicSyncStatus = rememberMusicSyncStatus()): String = when {
    !status.on -> stringResource(Res.string.music_sync_off_sub)
    status.busy -> stringResource(Res.string.music_sync_busy)
    status.lastSyncMs <= 0L -> stringResource(Res.string.music_sync_sub_never)
    else -> stringResource(
        Res.string.music_sync_sub_last,
        DateUtils.getRelativeTimeSpanString(status.lastSyncMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    )
}

/** Settings, Sync: when the music was last synced, a button for doing it now, and the offer to take over earlier music. */
@Composable
internal fun MusicSyncSettingsPage() {
    val context = LocalContext.current
    val live = remember(context) { LiveTv.get(context) }
    val scope = rememberCoroutineScope()
    val status = rememberMusicSyncStatus()
    val cloud by live.cloudSync.state.collectAsState()
    val copyable by MusicLibrarySync.copyOffer.collectAsState()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (status.on) {
            SettingsCard {
                LinkRow(
                    icon = Icons.Default.Sync,
                    title = stringResource(Res.string.music_sync_now),
                    summary = musicSyncSummary(status),
                    onClick = {
                        if (!status.busy) scope.launch(Dispatchers.IO) {
                            MusicLibrarySync.sendPlaysNow()
                            if (cloud.signedIn && cloud.enabled) live.cloudSync.syncNow() else live.driveSync.backUpNow()
                        }
                    },
                    flat = true
                )
            }
            status.message?.takeIf { it.isNotBlank() && !status.busy }?.let { SettingsNote(it) }
            SettingsNote(stringResource(Res.string.music_sync_now_detail))
        } else if (status.canTurnOn) {
            SettingsCard {
                LinkRow(
                    icon = Icons.Default.Sync,
                    title = stringResource(Res.string.music_sync_turn_on),
                    summary = stringResource(if (status.busy) Res.string.music_sync_busy else Res.string.music_sync_turn_on_detail),
                    onClick = { if (!status.busy) live.cloudSync.turnOn() },
                    flat = true
                )
            }
            cloud.message?.takeIf { it.isNotBlank() }?.let { SettingsNote(it) }
        } else {
            MusicStateCard(
                icon = Icons.Default.CloudOff,
                title = stringResource(Res.string.music_sync_signin_title),
                body = stringResource(Res.string.music_sync_signin_body)
            )
        }
        if (copyable > 0) {
            MusicStateCard(
                icon = Icons.Default.LibraryAdd,
                title = stringResource(Res.string.music_sync_copy_title),
                body = stringResource(Res.string.music_sync_copy_body, copyable)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MusicStatePill(
                        label = stringResource(Res.string.music_sync_copy_yes),
                        primary = true,
                        onClick = { scope.launch(Dispatchers.IO) { MusicLibrarySync.copySignedOut(context) } }
                    )
                    MusicStatePill(
                        label = stringResource(Res.string.music_sync_copy_no),
                        onClick = { scope.launch(Dispatchers.IO) { MusicLibrarySync.declineCopy(context) } }
                    )
                }
            }
        }
        SettingsNote(stringResource(Res.string.music_sync_about))
    }
}
