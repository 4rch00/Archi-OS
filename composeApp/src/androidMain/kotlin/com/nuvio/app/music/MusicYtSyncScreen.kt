package com.nuvio.app.music

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * What stays in step with the signed-in YouTube Music account: when it last synced, a button to sync now, to copy the
 * account's play history here and to put playlists that exist only here on the account, and a switch for each thing
 * that can be kept in step.
 */
@Composable
internal fun MusicYtSyncScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicYtSync.init(context) }

    val registry by MusicAccountRepository.accounts.collectAsState()
    val status by MusicYtSync.status.collectAsState()
    val lastSynced by MusicYtSyncSettings.lastSyncedAt.collectAsState()
    val onLaunch by MusicYtSyncSettings.onLaunch.collectAsState()
    val likes by MusicYtSyncSettings.likes.collectAsState()
    val playlists by MusicYtSyncSettings.playlists.collectAsState()
    val newPlaylists by MusicYtSyncSettings.newPlaylists.collectAsState()
    val historyIn by MusicYtSyncSettings.historyIn.collectAsState()
    val historyOut by MusicYtSyncSettings.historyOut.collectAsState()
    val savedAlbums by MusicYtSyncSettings.savedAlbums.collectAsState()
    val followedArtists by MusicYtSyncSettings.followedArtists.collectAsState()
    var confirmUpload by remember { mutableStateOf(false) }
    val signedIn = registry.activeId != null

    SrcPage(
        title = stringResource(Res.string.music_ytsync_title),
        subtitle = registry.active?.label,
        onBack = onClose,
        overlay = {
            if (confirmUpload) {
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_ytsync_upload_title),
                    body = stringResource(Res.string.music_ytsync_upload_body),
                    confirmLabel = stringResource(Res.string.music_ytsync_upload_confirm),
                    onConfirm = {
                        confirmUpload = false
                        MusicYtSync.uploadLocal(context)
                    },
                    onDismiss = { confirmUpload = false }
                )
            }
        }
    ) {
        if (!signedIn) {
            SrcStateCard(title = stringResource(Res.string.music_ytsync_signed_out))
            return@SrcPage
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (lastSynced > 0L) {
                    stringResource(
                        Res.string.music_ytsync_last_synced,
                        DateUtils.getRelativeTimeSpanString(
                            lastSynced, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                        ).toString()
                    )
                } else {
                    stringResource(Res.string.music_ytsync_never_synced)
                },
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 4.dp)
            )
            SrcPill(
                label = stringResource(Res.string.music_ytsync_sync_now),
                onClick = { MusicYtSync.syncNow(context) },
                enabled = !status.running,
                busy = status.running
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = stringResource(Res.string.music_ytsync_sync_history),
                onClick = { MusicYtSync.pullHistory(context) },
                icon = Icons.Default.History,
                enabled = !status.running,
                modifier = Modifier.weight(1f)
            )
            SrcPill(
                label = stringResource(Res.string.music_ytsync_upload_local),
                onClick = { confirmUpload = true },
                icon = Icons.Default.CloudUpload,
                enabled = !status.running,
                modifier = Modifier.weight(1f)
            )
        }

        YtSyncStatusLine(status)

        Head(stringResource(Res.string.music_ytsync_head_what))
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_on_launch),
            detail = stringResource(Res.string.music_ytsync_on_launch_detail),
            checked = onLaunch,
            onChange = MusicYtSyncSettings::setOnLaunch
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_likes),
            detail = stringResource(Res.string.music_ytsync_likes_detail),
            checked = likes,
            onChange = MusicYtSyncSettings::setLikes
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_playlists),
            detail = stringResource(Res.string.music_ytsync_playlists_detail),
            checked = playlists,
            onChange = MusicYtSyncSettings::setPlaylists
        )
        val feedLiked by MusicSettings.playlistsFeedLiked.collectAsState()
        YtSyncToggle(
            title = stringResource(Res.string.music_settings_playlists_feed_liked),
            detail = stringResource(Res.string.music_settings_playlists_feed_liked_detail),
            checked = feedLiked,
            onChange = MusicSettings::setPlaylistsFeedLiked
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_new_playlists),
            detail = stringResource(Res.string.music_ytsync_new_playlists_detail),
            checked = newPlaylists,
            onChange = MusicYtSyncSettings::setNewPlaylists
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_albums),
            detail = stringResource(Res.string.music_ytsync_albums_detail),
            checked = savedAlbums,
            onChange = MusicYtSyncSettings::setSavedAlbums
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_artists),
            detail = stringResource(Res.string.music_ytsync_artists_detail),
            checked = followedArtists,
            onChange = MusicYtSyncSettings::setFollowedArtists
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_history_in),
            detail = stringResource(Res.string.music_ytsync_history_in_detail),
            checked = historyIn,
            onChange = MusicYtSyncSettings::setHistoryIn
        )
        YtSyncToggle(
            title = stringResource(Res.string.music_ytsync_history_out),
            detail = stringResource(Res.string.music_ytsync_history_out_detail),
            checked = historyOut,
            onChange = MusicYtSyncSettings::setHistoryOut
        )
        Text(
            text = stringResource(Res.string.music_ytsync_note),
            color = MusicPalette.textMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
        )
    }
}

/** What the sync is doing now, or what the last one did. */
@Composable
private fun YtSyncStatusLine(status: YtSyncStatus) {
    when {
        status.running -> {
            val text = when (status.stage) {
                YtSyncStage.LIKES -> stringResource(Res.string.music_ytsync_running_likes)
                YtSyncStage.PLAYLISTS -> if (status.total > 0) {
                    stringResource(Res.string.music_ytsync_running_playlists_count, status.done, status.total)
                } else {
                    stringResource(Res.string.music_ytsync_running_playlists)
                }
                YtSyncStage.ALBUMS -> stringResource(Res.string.music_ytsync_running_albums)
                YtSyncStage.ARTISTS -> stringResource(Res.string.music_ytsync_running_artists)
                YtSyncStage.HISTORY -> stringResource(Res.string.music_ytsync_running_history)
                YtSyncStage.UPLOAD -> stringResource(Res.string.music_ytsync_running_upload)
                null -> stringResource(Res.string.music_ytsync_running)
            }
            SrcLoadingCard(text)
        }
        status.failed -> SrcStateCard(tone = SrcTone.Error, title = stringResource(Res.string.music_ytsync_failed))
        status.result != null -> {
            val r = status.result
            val parts = buildList {
                if (r.likesAdded > 0) add(stringResource(Res.string.music_ytsync_done_likes_added, r.likesAdded))
                if (r.likesRemoved > 0) add(stringResource(Res.string.music_ytsync_done_likes_removed, r.likesRemoved))
                if (r.playlistsCopiedHere > 0) add(stringResource(Res.string.music_ytsync_done_playlists_copied, r.playlistsCopiedHere))
                if (r.playlistsSent > 0) add(stringResource(Res.string.music_ytsync_done_playlists_sent, r.playlistsSent))
                if (r.songsSent > 0) add(stringResource(Res.string.music_ytsync_done_songs_sent, r.songsSent))
                if (r.playlistsDeleted > 0) add(stringResource(Res.string.music_ytsync_done_playlists_deleted, r.playlistsDeleted))
                if (r.albumsAdded > 0) add(stringResource(Res.string.music_ytsync_done_albums_added, r.albumsAdded))
                if (r.albumsRemoved > 0) add(stringResource(Res.string.music_ytsync_done_albums_removed, r.albumsRemoved))
                if (r.albumsSent > 0) add(stringResource(Res.string.music_ytsync_done_albums_sent, r.albumsSent))
                if (r.artistsSent > 0) add(stringResource(Res.string.music_ytsync_done_artists_sent, r.artistsSent))
                if (r.artistsRemoved > 0) add(stringResource(Res.string.music_ytsync_done_artists_removed, r.artistsRemoved))
                if (r.historyAdded > 0) add(stringResource(Res.string.music_ytsync_done_history, r.historyAdded))
                if (r.failed > 0) add(stringResource(Res.string.music_ytsync_done_failed, r.failed))
                if (r.skippedDeletes > 0) add(stringResource(Res.string.music_ytsync_done_held_back, r.skippedDeletes))
            }
            SrcStateCard(
                tone = if (r.failed > 0 || r.skippedDeletes > 0) SrcTone.Warn else SrcTone.Good,
                title = if (parts.isEmpty()) {
                    stringResource(Res.string.music_ytsync_up_to_date)
                } else {
                    parts.joinToString(" · ")
                }
            )
        }
    }
}

/** One switch on the page: a flat card with the name, a line under it, and the switch on the right. */
@Composable
internal fun YtSyncToggle(
    title: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .semantics { role = Role.Switch }
            .clickable { onChange(!checked) }
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp)
        }
        SrcSwitch(checked = checked, onChange = onChange, label = title)
    }
}
