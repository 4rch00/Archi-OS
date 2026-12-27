package com.nuvio.app.music

import com.nuvio.app.core.i18n.tr
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Choose which of the account's playlists to import. Everything is chosen at first except the whole saved library. */
@Composable
internal fun MusicServicePickerSheet(
    service: MusicService,
    onImport: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var attempt by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var playlists by remember { mutableStateOf<List<ServicePlaylist>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(service, attempt) {
        loading = true
        error = null
        val result = MusicServiceSync.loadPlaylists(context, service)
        result.onSuccess { list ->
            playlists = list
            selected = list.filter { !it.library }.mapTo(HashSet()) { it.id }
        }.onFailure { error = it.message ?: tr("Couldn't read the library.") }
        loading = false
    }

    SrcSheet(
        title = stringResource(Res.string.music_svc_choose_title),
        subtitle = service.label,
        onDismiss = onDismiss
    ) {
        when {
            loading -> SrcLoadingCard(stringResource(Res.string.music_svc_loading, service.label))
            error != null -> SrcStateCard(tone = SrcTone.Error, title = stringResource(Res.string.music_svc_failed), body = error) {
                SrcPill(
                    label = stringResource(Res.string.music_src_try_again),
                    onClick = { attempt++ },
                    icon = Icons.Default.Refresh
                )
            }
            playlists.isEmpty() -> SrcStateCard(title = stringResource(Res.string.music_svc_no_playlists))
            else -> {
                ImportLikesToggle()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_svc_select_all),
                        onClick = { selected = playlists.mapTo(HashSet()) { it.id } },
                        modifier = Modifier.weight(1f)
                    )
                    SrcPill(
                        label = stringResource(Res.string.music_svc_select_none),
                        onClick = { selected = emptySet() },
                        modifier = Modifier.weight(1f)
                    )
                }
                playlists.forEach { playlist ->
                    val on = playlist.id in selected
                    val detail = when {
                        playlist.library -> stringResource(Res.string.music_svc_library_kind)
                        playlist.liked -> stringResource(Res.string.music_svc_liked_kind)
                        playlist.count != null -> stringResource(Res.string.music_svc_songs, playlist.count)
                        else -> null
                    }
                    PickerRow(
                        title = playlist.name,
                        detail = detail,
                        checked = on,
                        onToggle = { selected = if (on) selected - playlist.id else selected + playlist.id }
                    )
                }
                SrcPill(
                    label = stringResource(Res.string.music_svc_import_n, selected.size),
                    onClick = { onImport(selected) },
                    enabled = selected.isNotEmpty(),
                    style = SrcPillStyle.Main,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** Whether the songs of an imported playlist are liked too. The same choice is shown wherever an import starts. */
@Composable
internal fun ImportLikesToggle() {
    val on by MusicSettings.importsLiked.collectAsState()
    ToggleRow(
        icon = Icons.Default.Favorite,
        title = stringResource(Res.string.music_import_like_title),
        detail = stringResource(Res.string.music_import_like_detail),
        checked = on,
        onChange = MusicSettings::setImportsLiked
    )
}

@Composable
private fun PickerRow(title: String, detail: String?, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (checked) Color.White else Color(0xFF2E2E31)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(text = title, color = MusicPalette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) {
                Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A thin determinate bar: white on a dark track. */
@Composable
internal fun ServiceProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = motionTween(250),
        label = "serviceProgress"
    )
    Box(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color(0xFF2A2A2D))) {
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().clip(CircleShape).background(Color.White))
    }
}

/** The small status card in the service's panel while an import runs. */
@Composable
internal fun ServiceProgressCard(service: MusicService, state: ServiceSyncState, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .clickable(onClick = onOpen)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ServiceProgressBar(if (state.total > 0) state.done.toFloat() / state.total else 0f)
        Text(
            text = if (state.total > 0) {
                stringResource(Res.string.music_svc_progress_adding, state.done, state.total, service.label)
            } else {
                stringResource(Res.string.music_svc_reading_library, service.label)
            },
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** The import's own page: how far it has got, what was found and not found, Stop, and a list of what was missed. */
@Composable
internal fun MusicServiceProgressPage(service: MusicService, onClose: () -> Unit) {
    val states by MusicServiceSync.states.collectAsState()
    val state = states[service.id] ?: ServiceSyncState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copiedText = stringResource(Res.string.music_svc_copied_toast, state.unmatched.size)
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf<UnmatchedSong?>(null) }
    val addedText = stringResource(Res.string.music_pick_added)
    val title = when {
        state.busy -> stringResource(Res.string.music_svc_page_importing)
        else -> stringResource(Res.string.music_svc_page_title)
    }

    SrcPage(
        title = title,
        subtitle = null,
        onBack = onClose,
        overlay = {
            picking?.let { miss ->
                MusicVersionPickerSheet(
                    title = miss.title,
                    artist = miss.artist,
                    onPick = { song ->
                        picking = null
                        scope.launch {
                            MusicServiceSync.resolveMissed(context, service, miss, song)
                            Toast.makeText(context, String.format(addedText, song.title), Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDismiss = { picking = null }
                )
            }
        }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(26.dp)))
                .background(MusicPalette.surface)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = when {
                    state.busy && state.total == 0 -> stringResource(Res.string.music_svc_starting)
                    state.busy -> stringResource(Res.string.music_svc_page_count, state.done, state.total)
                    state.cancelled -> stringResource(Res.string.music_svc_page_stopped)
                    state.error != null -> stringResource(Res.string.music_svc_failed)
                    state.finished -> stringResource(Res.string.music_svc_page_done)
                    else -> stringResource(Res.string.music_svc_page_none)
                },
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.8).sp
            )
            if (state.busy) {
                ServiceProgressBar(if (state.total > 0) state.done.toFloat() / state.total else 0f)
                Text(
                    text = if (state.waitSeconds > 0) {
                        stringResource(Res.string.music_svc_waiting, state.waitSeconds)
                    } else {
                        state.label.ifBlank { stringResource(Res.string.music_svc_starting) }
                    },
                    color = MusicPalette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(Res.string.music_svc_page_background),
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp
                )
            }
            if (state.finished || state.done > 0) {
                SummaryLine(
                    stringResource(Res.string.music_svc_page_found),
                    stringResource(Res.string.music_svc_page_fraction, state.matched, state.total)
                )
                if (state.playlistsMade > 0) {
                    SummaryLine(stringResource(Res.string.music_svc_page_playlists), state.playlistsMade.toString())
                }
                if (state.likedAdded > 0) {
                    SummaryLine(stringResource(Res.string.music_svc_page_liked), state.likedAdded.toString())
                }
                if (state.missed > 0) {
                    SummaryLine(stringResource(Res.string.music_svc_page_not_found), state.missed.toString())
                }
            }
            state.error?.let {
                Text(text = it.resolve(), color = MusicPalette.error, fontSize = 14.sp)
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(musicCorner(26.dp)))
                .background(MusicPalette.surface)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            if (state.busy) {
                ActionRow(
                    icon = Icons.Default.Close,
                    label = stringResource(Res.string.music_svc_page_stop),
                    onClick = { MusicServiceSync.cancel(service) }
                )
            } else {
                ActionRow(
                    icon = Icons.Default.Check,
                    label = stringResource(Res.string.music_svc_page_done_button),
                    onClick = {
                        MusicServiceSync.reset(service)
                        onClose()
                    }
                )
            }
            if (state.unmatched.isNotEmpty()) {
                ActionRow(
                    icon = Icons.Default.Share,
                    label = stringResource(Res.string.music_svc_page_copy),
                    onClick = {
                        val text = state.unmatched.joinToString("\n") { miss ->
                            buildString {
                                append(miss.title)
                                if (miss.artist.isNotBlank()) append(" - ").append(miss.artist)
                                miss.playlist?.let { append("  [").append(it).append(']') }
                            }
                        }
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        // listed once finished: laying out hundreds of rows on every tick is wasted work
        if (state.unmatched.isNotEmpty() && !state.busy) {
            Head(stringResource(Res.string.music_svc_page_not_found))
            Text(
                text = stringResource(Res.string.music_pick_hint),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(26.dp)))
                    .background(MusicPalette.surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                state.unmatched.take(200).forEach { miss ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(musicCorner(14.dp)))
                            .clickable { picking = miss }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(text = miss.title, color = MusicPalette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = listOfNotNull(miss.artist.takeIf { it.isNotBlank() }, miss.playlist).joinToString(" · "),
                            color = MusicPalette.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (state.unmatched.size > 200) {
                    Text(
                        text = stringResource(Res.string.music_svc_page_more, state.unmatched.size - 200),
                        color = MusicPalette.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(text = label, color = MusicPalette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(text = value, color = MusicPalette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFE8E8EC)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
        }
        Text(text = label, color = MusicPalette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
