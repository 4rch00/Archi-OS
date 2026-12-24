package com.nuvio.app.music

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The host side of listening together: start a party, share the code, and keep the say over what
 * guests add. The page is one list so it scrolls the same on a phone and a tablet.
 */
@Composable
internal fun MusicPartyScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val party by MusicPartyManager.state.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val startFocus = remember { FocusRequester() }
    val controlsFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val compact = isPhoneScreen()
    var showQr by remember { mutableStateOf(false) }
    var showEnd by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)

    // For a remote or keyboard on a big screen: the overlay window takes focus after its content
    // composes, so wait for that and then hand focus to the main action. Phones skip this.
    LaunchedEffect(party.running, windowInfo, compact) {
        if (compact) return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.collect { focused ->
            if (focused) {
                withFrameNanos { }
                runCatching {
                    if (party.running) controlsFocus.requestFocus()
                    else startFocus.requestFocus()
                }
            }
        }
    }

    SrcPage(
        title = stringResource(Res.string.music_tab_party),
        subtitle = stringResource(Res.string.music_ui_everyone_on_this_wi_fi_can_add_songs),
        onBack = onClose,
        autoFocusBack = false,
        scrollable = false,
        trailing = { if (party.running) PartyLiveChip(locked = party.locked) },
        overlay = {
            if (showQr) {
                SrcSheet(
                    title = stringResource(Res.string.music_src_party_invite_title),
                    subtitle = stringResource(Res.string.music_src_party_qr_sub),
                    onDismiss = { showQr = false }
                ) {
                    PartyQrBlock(url = party.url)
                    SrcPill(
                        label = stringResource(Res.string.action_close),
                        onClick = { showQr = false },
                        icon = Icons.Default.Close,
                        style = SrcPillStyle.Main,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (showEnd) {
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_src_party_end_title),
                    body = stringResource(Res.string.music_src_party_end_body),
                    confirmLabel = stringResource(Res.string.music_ui_end_party),
                    onConfirm = {
                        showEnd = false
                        MusicPartyManager.stop()
                    },
                    onDismiss = { showEnd = false }
                )
            }
        }
    ) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 28.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!party.running) {
                partyStartItems(
                    error = party.error,
                    startFocus = startFocus,
                    onStart = { MusicPartyManager.start(context) }
                )
            } else {
                partyRunningItems(
                    party = party,
                    playback = playback,
                    compact = compact,
                    controlsFocus = controlsFocus,
                    onShowQr = { showQr = true },
                    onLock = { MusicPartyManager.setLocked(!party.locked) },
                    onToggleApproval = { MusicPartyManager.setRequireApproval(!party.requireApproval) },
                    onApprove = { MusicPartyManager.approvePending(it) },
                    onReject = { MusicPartyManager.rejectPending(it) },
                    onSkip = { MusicPlayer.next() },
                    onClearUpNext = {
                        MusicPlayer.clearUpcoming()
                        MusicPartyManager.clearAdditions()
                    },
                    onEnd = { showEnd = true }
                )
            }
        }
    }
}

private fun LazyListScope.partyStartItems(
    error: String?,
    startFocus: FocusRequester,
    onStart: () -> Unit
) {
    item(key = "start-hero") {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PartyHeroCard()
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(Res.string.music_ui_start_a_listening_party),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 26.sp,
                lineHeight = 28.sp,
                letterSpacing = (-1).sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.music_src_party_intro),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
        }
    }
    item(key = "start-steps") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PartyStepRow("1", stringResource(Res.string.music_ui_scan), stringResource(Res.string.music_src_party_step1))
            PartyStepRow("2", stringResource(Res.string.collections_editor_tmdb_search), stringResource(Res.string.music_src_party_step2))
            PartyStepRow("3", stringResource(Res.string.youtube_settings_add), stringResource(Res.string.music_src_party_step3))
        }
    }
    item(key = "start-button") {
        SrcPill(
            label = stringResource(Res.string.music_ui_start_party),
            onClick = onStart,
            icon = Icons.Default.Groups,
            style = SrcPillStyle.Main,
            modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(startFocus)
        )
    }
    if (error != null) {
        item(key = "start-error") {
            SrcStateCard(
                tone = SrcTone.Error,
                title = stringResource(Res.string.music_src_party_start_failed_title),
                body = stringResource(Res.string.music_src_party_start_failed_body)
            ) {
                if (error.isNotBlank()) SrcDetails(text = error)
                SrcPill(
                    label = stringResource(Res.string.music_src_try_again),
                    onClick = onStart,
                    style = SrcPillStyle.Quiet
                )
            }
        }
    }
}

private fun LazyListScope.partyRunningItems(
    party: MusicPartyState,
    playback: MusicPlayer.State,
    compact: Boolean,
    controlsFocus: FocusRequester,
    onShowQr: () -> Unit,
    onLock: () -> Unit,
    onToggleApproval: () -> Unit,
    onApprove: (String) -> Unit,
    onReject: (String) -> Unit,
    onSkip: () -> Unit,
    onClearUpNext: () -> Unit,
    onEnd: () -> Unit
) {
    val now = playback.queue.getOrNull(playback.index) ?: playback.song
    val upNext = if (playback.queue.isEmpty() || playback.index < 0) {
        emptyList()
    } else {
        playback.queue.drop(playback.index + 1)
    }

    item(key = "now") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PartyNowPlayingCard(
                song = now,
                isPlaying = playback.isPlaying,
                positionMs = playback.positionMs,
                durationMs = playback.durationMs,
                addedBy = now?.videoId?.let { MusicPartyManager.addedBy(it) }
            )
            SrcPill(
                label = stringResource(Res.string.player_skip),
                onClick = onSkip,
                icon = Icons.Default.SkipNext,
                modifier = Modifier.fillMaxWidth().focusRequester(controlsFocus)
            )
        }
    }

    item(key = "invite") {
        PartyJoinCard(url = party.url, compact = compact, onShowQr = onShowQr)
    }

    item(key = "status") {
        when {
            party.url == null -> SrcStateCard(
                tone = SrcTone.Error,
                title = stringResource(Res.string.music_ui_no_network_address),
                body = stringResource(Res.string.music_ui_connect_this_device_to_wi_fi_or_ethernet)
            )
            party.locked -> SrcStateCard(
                tone = SrcTone.Warn,
                title = stringResource(Res.string.music_ui_additions_locked),
                body = stringResource(Res.string.music_src_party_locked_body, party.additions)
            )
            else -> SrcStateCard(
                tone = SrcTone.Good,
                title = stringResource(Res.string.music_ui_open_to_guests),
                body = stringResource(Res.string.music_src_party_open_body, party.additions)
            )
        }
    }

    item(key = "switches") {
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.Lock,
                title = stringResource(Res.string.music_src_party_lock_title),
                detail = stringResource(Res.string.music_src_party_lock_detail),
                checked = party.locked,
                onChange = { onLock() },
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.FactCheck,
                title = stringResource(Res.string.music_src_party_approval_title),
                detail = stringResource(Res.string.music_src_party_approval_detail),
                checked = party.requireApproval,
                onChange = { onToggleApproval() },
                flat = true
            )
        }
    }

    if (party.pending.isNotEmpty()) {
        item(key = "requests-head") {
            PartySectionHead(
                title = stringResource(Res.string.music_ui_requests),
                count = party.pending.size,
                hint = stringResource(Res.string.music_ui_approve_or_decline)
            )
        }
        items(party.pending, key = { "pending-${it.id}" }) { request ->
            PartyPendingRow(
                request = request,
                onApprove = { onApprove(request.id) },
                onReject = { onReject(request.id) }
            )
        }
    }

    item(key = "queue-head") {
        PartySectionHead(
            title = stringResource(Res.string.settings_playback_page_up_next),
            count = upNext.size,
            hint = if (upNext.isNotEmpty()) stringResource(Res.string.music_src_party_queue_hint) else null,
            clearLabel = if (upNext.isNotEmpty()) stringResource(Res.string.music_ui_clear_up_next) else null,
            onClear = onClearUpNext
        )
    }
    if (upNext.isEmpty()) {
        item(key = "queue-empty") {
            SrcStateCard(
                title = if (now == null) {
                    stringResource(Res.string.music_ui_waiting_for_the_first_song)
                } else {
                    stringResource(Res.string.music_src_party_queue_empty_title)
                },
                body = if (now == null) {
                    stringResource(Res.string.music_ui_the_queue_starts_when_a_guest_adds_something)
                } else {
                    stringResource(Res.string.music_ui_nothing_queued_guests_can_add_the_next_one)
                }
            )
        }
    } else {
        itemsIndexed(
            items = upNext,
            key = { index, song -> "${song.videoId}#$index" }
        ) { index, song ->
            PartyQueueRow(
                song = song,
                onPlay = { MusicPlayer.jumpTo(playback.index + 1 + index) },
                onRemove = {
                    if (MusicPlayer.removeUpcoming(song.videoId)) {
                        MusicPartyManager.forgetAddition(song.videoId)
                    }
                }
            )
        }
    }

    item(key = "end") {
        SrcPill(
            label = stringResource(Res.string.music_ui_end_party),
            onClick = onEnd,
            icon = Icons.Default.StopCircle,
            style = SrcPillStyle.Danger,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * The join block while the party runs. On a phone: the QR beside the invite address, a status tag
 * and a full-width button that opens the full QR sheet. On a tablet the QR sits in the card at full size.
 */
@Composable
private fun PartyJoinCard(url: String?, compact: Boolean, onShowQr: () -> Unit) {
    val cardModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(musicCorner(28.dp)))
        .background(MusicPalette.surface)
        .padding(16.dp)
    if (!compact) {
        Column(cardModifier, horizontalAlignment = Alignment.CenterHorizontally) {
            PartyQrBlock(url = url)
        }
        return
    }
    Column(cardModifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            PartyQrImage(url = url, size = 124.dp, padding = 8.dp, iconSize = 48.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(Res.string.music_src_party_invite_title).uppercase(),
                    color = MusicPalette.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
                PartyTag(
                    label = if (url == null) {
                        stringResource(Res.string.party_status_offline)
                    } else {
                        stringResource(Res.string.music_src_party_chip_live)
                    },
                    live = url != null
                )
                PartyAddressChip(text = url ?: stringResource(Res.string.music_ui_no_network_address))
            }
        }
        SrcPill(
            label = stringResource(Res.string.music_src_party_show_qr),
            onClick = onShowQr,
            style = SrcPillStyle.Ghost,
            enabled = url != null,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PartySectionHead(
    title: String,
    count: Int,
    hint: String?,
    clearLabel: String? = null,
    onClear: (() -> Unit)? = null
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.8).sp
            )
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(MusicPalette.surfaceRaised)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = count.toString(),
                    color = MusicPalette.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.weight(1f))
            if (clearLabel != null && onClear != null) {
                SrcPill(label = clearLabel, onClick = onClear, style = SrcPillStyle.Quiet)
            }
        }
        if (hint != null) {
            Text(
                text = hint,
                color = MusicPalette.textMuted,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun PartyStepRow(number: String, title: String, detail: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MusicPalette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            )
            Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PartyLiveChip(locked: Boolean) {
    Row(
        Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(if (locked) SrcWarnFill else MusicPalette.accentSoft)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (locked) SrcWarnText else MusicPalette.accentTeal)
        )
        Text(
            text = if (locked) {
                stringResource(Res.string.music_src_party_chip_locked)
            } else {
                stringResource(Res.string.music_src_party_chip_live)
            },
            color = if (locked) SrcWarnText else MusicPalette.accentTeal,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** The white QR tile on its own, sized by the caller. */
@Composable
private fun PartyQrImage(url: String?, size: Dp, padding: Dp, iconSize: Dp) {
    val bitmap = rememberQrBitmap(url)
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(Color.White)
            .padding(padding),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(Res.string.music_ui_party_join_qr_code),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Default.QrCode2,
                contentDescription = null,
                tint = MusicPalette.background,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun PartyQrBlock(url: String?) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PartyQrImage(url = url, size = 220.dp, padding = 14.dp, iconSize = 92.dp)
        Text(
            text = stringResource(Res.string.music_ui_scan_to_join),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = url ?: stringResource(Res.string.music_ui_connect_this_device_to_wi_fi_or_ethernet),
            color = if (url == null) MusicPalette.error else MusicPalette.textSecondary,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun PartyPendingRow(
    request: PartyPendingRequest,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val approveNamed = stringResource(Res.string.music_ui_approve_named, request.song.title)
    val declineNamed = stringResource(Res.string.music_ui_decline_named, request.song.title)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MusicArtwork(
                url = request.song.thumbnailUrl,
                modifier = Modifier.size(48.dp),
                cornerRadius = 12.dp,
                iconSize = 18.dp,
                artworkPx = 160
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = request.song.title,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(request.song.artist)
                        if (request.guestName.isNotBlank()) append(" · ${request.guestName}")
                    },
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SrcPill(
                label = stringResource(Res.string.music_party_approve),
                onClick = onApprove,
                icon = Icons.Default.Check,
                style = SrcPillStyle.Main,
                modifier = Modifier.weight(1f).semantics { contentDescription = approveNamed }
            )
            SrcPill(
                label = stringResource(Res.string.music_party_decline),
                onClick = onReject,
                style = SrcPillStyle.Ghost,
                modifier = Modifier.weight(1f).semantics { contentDescription = declineNamed }
            )
        }
    }
}

@Composable
private fun PartyQueueRow(
    song: Song,
    onPlay: () -> Unit,
    onRemove: () -> Unit
) {
    val addedBy = MusicPartyManager.addedBy(song.videoId)
    val removeLabel = stringResource(Res.string.music_ui_remove_from_queue)
    val addedLabel = if (!addedBy.isNullOrBlank()) {
        stringResource(Res.string.music_src_party_added_by_short, addedBy)
    } else {
        null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.surface)
            .clickable(onClick = onPlay)
            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(48.dp),
            cornerRadius = 12.dp,
            iconSize = 18.dp,
            artworkPx = 160
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = MusicPalette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (addedLabel != null) "${song.artist} · $addedLabel" else song.artist,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        song.durationText?.takeIf { it.isNotBlank() }?.let {
            Text(text = it, color = MusicPalette.textMuted, fontSize = 13.sp)
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MusicPalette.surfaceRaised)
                .semantics {
                    role = Role.Button
                    contentDescription = removeLabel
                }
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = MusicPalette.textSecondary,
                modifier = Modifier.size(20.dp)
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
