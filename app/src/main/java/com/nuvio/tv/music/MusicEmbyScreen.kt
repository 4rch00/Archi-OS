package com.nuvio.tv.music

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Browse an Emby or Jellyfin server's music as folders and files.
 *
 * Each level lists the server's subfolders and audio files; folders open in place and audio files
 * go through the ordinary Music queue. This works for libraries organised by folders as well as
 * artist/album libraries, and never asks for video items.
 */
@Composable
internal fun MusicEmbyScreen(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    playbackSongId: String? = null,
) {
    StageWashEffect("emby") { "emby" }
    val context = LocalContext.current
    val config by MusicEmby.config.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    var folderPath by remember { mutableStateOf<List<EmbyFolder>>(emptyList()) }
    var entries by remember { mutableStateOf<List<EmbyEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var showSetup by remember { mutableStateOf(false) }
    val visibleEntries = remember(entries, dislikedKeys) {
        entries.filter { entry -> entry.isFolder || entry.song?.isDisliked(dislikedKeys) != true }
    }
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        MusicEmby.init(context)
        if (!MusicEmby.config.value.configured) showSetup = true
        androidx.compose.runtime.withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
    }

    LaunchedEffect(config, folderPath, reload) {
        if (!config.configured) {
            entries = emptyList()
            loading = false
            error = null
            return@LaunchedEffect
        }
        loading = true
        error = null
        entries = emptyList()
        withContext(Dispatchers.IO) { MusicEmby.list(folderPath.lastOrNull()?.id) }.fold(
            onSuccess = { entries = it },
            onFailure = { error = it.message ?: tr("Couldn't read this folder.") },
        )
        loading = false
    }

    LaunchedEffect(config.configured) {
        if (!config.configured) {
            folderPath = emptyList()
            showSetup = true
        }
    }

    androidx.activity.compose.BackHandler {
        when {
            folderPath.isNotEmpty() -> folderPath = folderPath.dropLast(1)
            showSetup && config.configured -> showSetup = false
            else -> onClose()
        }
    }

    Box(Modifier.fillMaxSize().background(MusicPalette.background)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MusicPalette.surfaceRaised)
                        .focusRequester(closeFocus)
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = tr("Close"),
                        tint = MusicPalette.text,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = folderPath.lastOrNull()?.name ?: tr("Emby music"),
                        color = MusicPalette.text,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            config.configured ->
                                tr("Connected to {0}", config.server) + if (config.isJellyfin) " (Jellyfin)" else " (Emby)"
                            else -> tr("Not connected")
                        },
                        color = MusicPalette.textMuted,
                        fontSize = 12.sp,
                    )
                }
                if (!config.configured) {
                    PillButton(tr("Connect")) { showSetup = true }
                } else if (folderPath.isEmpty()) {
                    PillButton(tr("Disconnect")) {
                        MusicEmby.disconnect(context)
                        entries = emptyList()
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            when {
                !config.configured && !showSetup -> Unit
                loading -> CenteredMessage(tr("Reading this folder…"))
                error != null -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(error.orEmpty(), color = MusicPalette.error, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    PillButton(tr("Try again")) { reload++ }
                }
                visibleEntries.isEmpty() -> CenteredMessage(
                    if (folderPath.isEmpty()) tr("No folders shared with this user.") else tr("This folder is empty.")
                )
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(visibleEntries, key = { _, entry -> entry.id }) { _, entry ->
                        EmbyEntryRow(
                            entry = entry,
                            playing = entry.song?.videoId == playbackSongId,
                            onClick = {
                                if (entry.isFolder) {
                                    folderPath = folderPath + EmbyFolder(entry.id, entry.name)
                                } else {
                                    val songs = visibleEntries.mapNotNull { it.song }
                                    val index = songs.indexOfFirst { it.videoId == entry.song?.videoId }
                                    if (index >= 0) onPlay(songs, index)
                                }
                            },
                        )
                    }
                }
            }
        }

        if (showSetup) {
            EmbyMusicSetupDialog(initial = config, onDismiss = { showSetup = false })
        }
    }
}

@Composable
private fun EmbyEntryRow(
    entry: EmbyEntry,
    playing: Boolean,
    onClick: () -> Unit,
) {
    StageTrackRow(
        title = entry.name,
        artist = if (entry.isFolder) entry.detail ?: "Folder" else entry.detail.orEmpty(),
        artUrl = entry.imageUrl,
        right = if (entry.isFolder) "Open" else entry.durationText ?: "Play",
        playing = playing,
        onClick = onClick,
    )
}

@Composable
private fun CenteredMessage(text: String, isError: Boolean = false) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = if (isError) MusicPalette.error else MusicPalette.textMuted,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit) {
    StagePill(icon = Icons.Default.Refresh, label = label, onClick = onClick)
}
