package com.nuvio.tv.music

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.nuvio.tv.R

/**
 * The TV half of Party Mode, as a side sheet: hosts the phone page, shows the QR code, and gives
 * the host the final say over additions and the queue.
 */
@Composable
internal fun MusicPartyScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val party by MusicPartyManager.state.collectAsState()
    val firstFocus = remember { FocusRequester() }

    // Starting or ending a party swaps what is on the sheet; hand the remote back to its top.
    LaunchedEffect(party.running) {
        withFrameNanos { }
        runCatching { firstFocus.requestFocus() }
    }

    StageSheet(
        title = stringResource(R.string.music_sidebar_party),
        subtitle = stringResource(R.string.music_sheet_party_sub),
        onClose = onClose,
        initialFocus = firstFocus
    ) {
        if (!party.running) {
            StageSheetRow(
                title = stringResource(R.string.music_sheet_party_approve),
                detail = stringResource(R.string.music_sheet_party_approve_detail),
                switch = party.requireApproval,
                modifier = Modifier.focusRequester(firstFocus),
                onClick = { MusicPartyManager.setRequireApproval(!party.requireApproval) }
            )
            StageSheetRow(
                title = stringResource(R.string.music_sheet_party_lock),
                detail = stringResource(R.string.music_sheet_party_lock_detail),
                switch = party.locked,
                onClick = { MusicPartyManager.setLocked(!party.locked) }
            )
            party.error?.let {
                Text(
                    text = it,
                    color = MusicPalette.error,
                    fontSize = 24.msp,
                    modifier = Modifier.padding(top = 8.mpx)
                )
            }
            Spacer(Modifier.height(14.mpx))
            StageButton(
                label = stringResource(R.string.music_sheet_party_start),
                icon = Icons.Default.Groups,
                primary = true,
                onClick = { MusicPartyManager.start(context) }
            )
        } else {
            PartyJoinBlock(url = party.url, locked = party.locked)
            val requests = party.pending.take(3)
            requests.forEachIndexed { index, request ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.mpx))
                        .background(StageCur)
                        .padding(horizontal = 26.mpx, vertical = 18.mpx),
                    verticalArrangement = Arrangement.spacedBy(6.mpx)
                ) {
                    Text(
                        text = stringResource(
                            R.string.music_sheet_party_request,
                            request.guestName.ifBlank { stringResource(R.string.music_sheet_party_guest) },
                            request.song.title
                        ),
                        color = StageInk,
                        fontSize = 27.msp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = request.song.artist.withoutChannelHandles(),
                        color = StageInk3,
                        fontSize = 23.msp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        Modifier.padding(top = 8.mpx),
                        horizontalArrangement = Arrangement.spacedBy(12.mpx)
                    ) {
                        StageButton(
                            label = stringResource(R.string.music_sheet_approve),
                            icon = Icons.Default.Check,
                            primary = true,
                            modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            onClick = { MusicPartyManager.approvePending(request.id) }
                        )
                        StageButton(
                            label = stringResource(R.string.music_sheet_decline),
                            icon = Icons.Default.Close,
                            onClick = { MusicPartyManager.rejectPending(request.id) }
                        )
                    }
                }
            }
            if (party.pending.size > requests.size) {
                Text(
                    text = stringResource(R.string.music_party_more_waiting, party.pending.size - requests.size),
                    color = StageInk3,
                    fontSize = 23.msp
                )
            }
            StageSheetRow(
                title = stringResource(R.string.music_sheet_party_approve),
                detail = stringResource(R.string.music_sheet_party_approve_detail),
                switch = party.requireApproval,
                modifier = if (requests.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
                onClick = { MusicPartyManager.setRequireApproval(!party.requireApproval) }
            )
            StageSheetRow(
                title = stringResource(R.string.music_sheet_party_lock),
                detail = stringResource(R.string.music_sheet_party_lock_detail),
                switch = party.locked,
                onClick = { MusicPartyManager.setLocked(!party.locked) }
            )
            StageSheetRow(
                title = stringResource(R.string.music_party_skip),
                detail = null,
                icon = Icons.Default.SkipNext,
                chevron = true,
                onClick = { MusicPlayer.next() }
            )
            StageSheetRow(
                title = stringResource(R.string.music_party_clear_up_next),
                detail = null,
                icon = Icons.Default.DeleteSweep,
                chevron = true,
                onClick = {
                    MusicPlayer.clearUpcoming()
                    MusicPartyManager.clearAdditions()
                }
            )
            val playback by MusicPlayer.state.collectAsState()
            val coming = playback.upNext.take(6)
            if (coming.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.music_p2_up_next),
                    color = StageInk,
                    fontSize = 28.msp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 14.mpx, start = 4.mpx)
                )
                coming.forEachIndexed { index, song ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.mpx, vertical = 4.mpx),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.mpx)
                    ) {
                        Text(
                            text = "${index + 1}",
                            color = StageInk3,
                            fontSize = 24.msp,
                            modifier = Modifier.width(32.mpx)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                color = StageInk,
                                fontSize = 25.msp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist.withoutChannelHandles(),
                                color = StageInk3,
                                fontSize = 22.msp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.mpx))
            StageButton(
                label = stringResource(R.string.music_sheet_party_end),
                icon = Icons.Default.StopCircle,
                onClick = { MusicPartyManager.stop() }
            )
        }
    }
}

/** The QR code guests scan, the address under it, and whether the party is live or locked. */
@Composable
private fun PartyJoinBlock(url: String?, locked: Boolean) {
    val bitmap = rememberQrBitmap(url)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(30.mpx)
    ) {
        Box(
            Modifier
                .size(250.mpx)
                .clip(RoundedCornerShape(20.mpx))
                .background(Color.White)
                .padding(14.mpx),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.music_party_qr),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    Icons.Default.QrCode2,
                    contentDescription = null,
                    tint = MusicPalette.background,
                    modifier = Modifier.size(110.mpx)
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.mpx)) {
            Text(
                text = if (locked) stringResource(R.string.music_party_locked_upper)
                else stringResource(R.string.music_party_live_upper),
                color = if (locked) MusicPalette.accentCoral else MusicPalette.accentTeal,
                fontSize = 22.msp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.music_party_scan_join),
                color = StageInk,
                fontSize = 28.msp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = url ?: stringResource(R.string.music_party_connect_wifi),
                color = if (url == null) MusicPalette.error else StageInk2,
                fontSize = 24.msp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun rememberQrBitmap(content: String?): Bitmap? = remember(content) {
    content?.let { value ->
        runCatching {
            val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 640, 640)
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
