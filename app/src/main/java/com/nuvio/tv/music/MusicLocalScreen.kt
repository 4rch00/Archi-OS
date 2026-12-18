package com.nuvio.tv.music

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.music.bitchord.data.model.Song
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R

@Composable
internal fun MusicLocalScreen(
    onPlay: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tracks by LocalMusicRepository.tracks.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val visibleTracks = remember(tracks, dislikedKeys) { tracks.withoutDislikedSongs(dislikedKeys) }
    val scanning by LocalMusicRepository.scanning.collectAsState()
    val error by LocalMusicRepository.error.collectAsState()
    val playback by MusicPlayer.stableState.collectAsState()
    val share by MusicShareServerManager.state.collectAsState()
    val drive by MusicDriveUploader.state.collectAsState()
    LaunchedEffect(Unit) {
        MusicDriveUploader.init(context)
    }
    var permissionRevision by remember { mutableIntStateOf(0) }
    val hasPermission = remember(permissionRevision) {
        LocalMusicRepository.hasPermission(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionRevision++
        if (granted) LocalMusicRepository.scan(context)
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission && tracks.isEmpty() && !scanning) {
            LocalMusicRepository.scan(context)
        }
    }

    var washSeed by remember { mutableStateOf<String?>("local") }
    StageWashEffect("local") { washSeed }
    val panelInset = StageFrameX - 26.dp
    val emptyInset = StageFrameX - 16.mpx

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .stageFadeMask(top = 14.mpx),
        contentPadding = PaddingValues(top = 26.mpx, bottom = 80.mpx)
    ) {
        item(key = "local-header") {
            StagePageHeader(
                title = stringResource(R.string.music_p2_local_music),
                subtitle = stringResource(R.string.music_p2_music_on_this_tv_usb)
            )
        }

        item(key = "local-actions") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = StageFrameX + 4.mpx, end = StageFrameX, bottom = 26.mpx),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.mpx)
            ) {
                StageButton(
                    label = if (scanning) stringResource(R.string.music_p2_scanning) else stringResource(R.string.music_p2_scan),
                    icon = Icons.Default.Refresh,
                    primary = true,
                    onClick = {
                        if (!hasPermission) {
                            permissionLauncher.launch(LocalMusicRepository.requiredPermission())
                        } else if (!scanning) {
                            LocalMusicRepository.scan(context)
                        }
                    }
                )
                StageButton(
                    label = if (share.running) stringResource(R.string.music_p2_stop) else stringResource(R.string.music_p2_share),
                    icon = if (share.running) Icons.Default.Close else Icons.Default.Share,
                    onClick = {
                        if (share.running) {
                            MusicShareServerManager.stop()
                        } else if (hasPermission) {
                            if (visibleTracks.isNotEmpty()) MusicShareServerManager.start(context)
                        } else {
                            permissionLauncher.launch(LocalMusicRepository.requiredPermission())
                        }
                    }
                )
                StageButton(
                    label = when {
                        drive.busy -> stringResource(R.string.music_p2_working)
                        drive.signIn != null -> stringResource(R.string.music_p2_cancel)
                        drive.connected -> stringResource(R.string.music_p2_upload)
                        else -> stringResource(R.string.music_p2_drive)
                    },
                    icon = Icons.Default.CloudUpload,
                    onClick = {
                        when {
                            drive.busy -> Unit
                            drive.signIn != null -> MusicDriveUploader.cancelSignIn()
                            drive.connected -> {
                                if (visibleTracks.isNotEmpty()) MusicDriveUploader.uploadAll(context)
                            }
                            else -> MusicDriveUploader.connect(context)
                        }
                    }
                )
                if (hasPermission && visibleTracks.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.music_stage_local_count, visibleTracks.size),
                        color = StageInk3,
                        fontSize = 26.msp,
                        maxLines = 1
                    )
                }
            }
        }

        if (share.running || share.error != null) {
            item(key = "local-share") {
                Box(Modifier.padding(horizontal = panelInset).padding(bottom = 16.dp)) {
                    LocalSharePanel(
                        share = share,
                        trackCount = visibleTracks.size,
                        hasPermission = hasPermission,
                        onStart = {
                            if (hasPermission) {
                                MusicShareServerManager.start(context)
                            } else {
                                permissionLauncher.launch(LocalMusicRepository.requiredPermission())
                            }
                        },
                        onStop = { MusicShareServerManager.stop() }
                    )
                }
            }
        }

        if (drive.connected || drive.signIn != null || drive.busy || drive.message != null) {
            item(key = "local-drive") {
                Box(Modifier.padding(horizontal = panelInset).padding(bottom = 16.dp)) {
                    LocalDrivePanel(
                        state = drive,
                        trackCount = visibleTracks.size,
                        onConnect = { MusicDriveUploader.connect(context) },
                        onCancel = { MusicDriveUploader.cancelSignIn() },
                        onUpload = { MusicDriveUploader.uploadAll(context) },
                        onDisconnect = { MusicDriveUploader.disconnect() }
                    )
                }
            }
        }

        if (!hasPermission) {
            item(key = "local-permission") {
                StageEmpty(
                    icon = Icons.Default.Usb,
                    title = stringResource(R.string.music_p2_allow_storage_access),
                    message = stringResource(R.string.music_p2_nuvio_needs_permission_to_read),
                    modifier = Modifier.padding(start = emptyInset),
                    actions = {
                        StageButton(
                            label = stringResource(R.string.music_p2_allow_access),
                            primary = true,
                            onClick = {
                                permissionLauncher.launch(LocalMusicRepository.requiredPermission())
                            }
                        )
                    }
                )
            }
        } else if (scanning) {
            item(key = "local-scanning") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = StageFrameX + 4.mpx, top = 24.mpx),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.mpx)
                ) {
                    CircularProgressIndicator(
                        color = MusicPalette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(32.mpx)
                    )
                    Text(
                        text = stringResource(R.string.music_p2_scanning_the_device_and_connected),
                        color = StageInk2,
                        fontSize = 26.msp
                    )
                }
            }
        } else if (error != null) {
            item(key = "local-error") {
                StageEmpty(
                    icon = Icons.Default.Refresh,
                    title = stringResource(R.string.music_error_something),
                    message = error.orEmpty(),
                    modifier = Modifier.padding(start = emptyInset),
                    actions = {
                        StageButton(
                            label = stringResource(R.string.music_p2_scan_again),
                            primary = true,
                            onClick = { LocalMusicRepository.scan(context) }
                        )
                    }
                )
            }
        } else if (visibleTracks.isEmpty()) {
            item(key = "local-empty") {
                StageEmpty(
                    icon = Icons.Default.Usb,
                    title = stringResource(R.string.music_p2_no_music_found),
                    message = stringResource(R.string.music_p2_plug_in_a_usb_drive),
                    modifier = Modifier.padding(start = emptyInset),
                    actions = {
                        StageButton(
                            label = stringResource(R.string.music_p2_scan_again),
                            primary = true,
                            onClick = { LocalMusicRepository.scan(context) }
                        )
                    }
                )
            }
        } else {
            stageTwoColumnItems("local-song", visibleTracks, inset = StageFrameX) { index, song ->
                StageTrackRow(
                    title = song.title,
                    artist = song.artist,
                    artUrl = song.thumbnailUrl,
                    right = song.durationText,
                    playing = playback.song?.videoId == song.videoId,
                    menuSong = song,
                    onFocus = { washSeed = song.thumbnailUrl ?: "local" },
                    onClick = { onPlay(visibleTracks, index) }
                )
            }
        }
    }
}

@Composable
private fun LocalSharePanel(
    share: MusicShareState,
    trackCount: Int,
    hasPermission: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val qrBitmap = rememberQrBitmap(share.url)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 26.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MusicPalette.surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.music_p2_transfer_to_a_computer),
                    color = MusicPalette.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.music_p2_open_the_address_in_a),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
            if (share.running) {
                LocalActionButton(
                    icon = Icons.Default.Close,
                    label = stringResource(R.string.music_p2_stop_sharing),
                    onClick = onStop
                )
            } else {
                LocalActionButton(
                    icon = Icons.Default.Share,
                    label = stringResource(R.string.music_p2_share_over_network),
                    enabled = hasPermission && trackCount > 0,
                    onClick = onStart
                )
            }
        }

        if (share.running) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.music_p2_share_page_qr_code),
                        modifier = Modifier
                            .size(160.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.music_p2_on_your_computer_open),
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp
                    )
                    Text(
                        text = share.url ?: stringResource(R.string.music_p2_finding_the_tv_s_network),
                        color = MusicPalette.accent,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.music_p2_the_page_lists_every_local),
                        color = MusicPalette.textMuted,
                        fontSize = 12.sp
                    )
                }
            }
            share.error?.let { error ->
                Text(
                    text = error,
                    color = MusicPalette.error,
                    fontSize = 13.sp
                )
            }
        } else if (!hasPermission) {
            Text(
                text = stringResource(R.string.music_p2_allow_storage_access_above_to),
                color = MusicPalette.textMuted,
                fontSize = 12.sp
            )
        } else if (trackCount == 0) {
            Text(
                text = stringResource(R.string.music_p2_scan_the_device_and_any),
                color = MusicPalette.textMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun LocalDrivePanel(
    state: MusicDriveState,
    trackCount: Int,
    onConnect: () -> Unit,
    onCancel: () -> Unit,
    onUpload: () -> Unit,
    onDisconnect: () -> Unit
) {
    val signInQr = rememberQrBitmap(state.signIn?.qrUrl)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 26.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MusicPalette.surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.music_p2_copy_to_google_drive),
                    color = MusicPalette.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.music_p2_uploads_local_tracks_to_a),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
            when {
                state.busy -> {
                    CircularProgressIndicator(
                        color = MusicPalette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
                state.connected -> {
                    LocalActionButton(
                        icon = Icons.Default.CloudUpload,
                        label = stringResource(R.string.music_p2_upload_local_music),
                        enabled = trackCount > 0,
                        onClick = onUpload
                    )
                }
                else -> {
                    LocalActionButton(
                        icon = Icons.Default.CloudUpload,
                        label = stringResource(R.string.music_p2_connect_google_drive),
                        onClick = onConnect
                    )
                }
            }
        }

        state.signIn?.let { prompt ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                if (signInQr != null) {
                    Image(
                        bitmap = signInQr.asImageBitmap(),
                        contentDescription = stringResource(R.string.music_p2_google_sign_in_qr_code),
                        modifier = Modifier
                            .size(140.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.music_local_open_phone, prompt.url),
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp
                    )
                    Text(
                        text = prompt.userCode,
                        color = MusicPalette.accent,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.music_p2_waiting_for_approval),
                        color = MusicPalette.textMuted,
                        fontSize = 12.sp
                    )
                }
                LocalActionButton(
                    icon = Icons.Default.Close,
                    label = stringResource(R.string.music_p2_cancel),
                    onClick = onCancel
                )
            }
        }

        if (state.connected) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.email?.let { stringResource(R.string.music_p2_connected_as, it) }
                            ?: stringResource(R.string.music_p2_google_drive_connected),
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp
                    )
                    if (state.busy) {
                        Text(
                            text = stringResource(R.string.music_local_uploading, state.uploaded, state.total),
                            color = MusicPalette.text,
                            fontSize = 13.sp
                        )
                    }
                    state.folderUrl?.let { url ->
                        Text(
                            text = stringResource(R.string.music_local_drive_folder, url),
                            color = MusicPalette.textMuted,
                            fontSize = 11.sp
                        )
                    }
                }
                LocalActionButton(
                    icon = Icons.Default.Logout,
                    label = stringResource(R.string.music_p2_disconnect),
                    onClick = onDisconnect
                )
            }
        }

        state.message?.let { message ->
            Text(
                text = message,
                color = if (state.connected) MusicPalette.textMuted else MusicPalette.textSecondary,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun rememberQrBitmap(content: String?): Bitmap? = remember(content) {
    content?.let { value ->
        runCatching {
            val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 320, 320)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height) { index ->
                if (matrix.get(index % width, index / width)) {
                    0xFF000000.toInt()
                } else {
                    0xFFFFFFFF.toInt()
                }
            }
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
}

@Composable
private fun LocalActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    focused && enabled -> Color.White
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(
                2.dp,
                if (focused && enabled) Color.White else MusicPalette.border,
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused && enabled) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = if (focused && enabled) MusicPalette.background else MusicPalette.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun LocalNotice(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    message: String,
    actionLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MusicPalette.surface)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MusicPalette.textSecondary,
                modifier = Modifier.size(26.dp)
            )
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = message,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp
        )
        Row(
            Modifier
                .stageRaised(focused, RoundedCornerShape(50), strong = true)
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 9.dp)
        ) {
            Text(
                text = actionLabel,
                color = if (focused) MusicPalette.background else Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
