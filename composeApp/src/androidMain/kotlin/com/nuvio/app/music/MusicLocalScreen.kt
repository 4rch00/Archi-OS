package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Songs grouped under one album name, for the Albums view. */
private data class LocalAlbum(val name: String, val songs: List<Song>)

/**
 * The Files section: music found on this phone, USB drives and the network share. A permission
 * card, scan progress, a Songs and Albums view with search, and the share and Drive cards all use
 * the same flat charcoal cards, icon tiles and 44 dp pills as the rest of Music.
 */
@Composable
internal fun MusicLocalScreen(
    onPlay: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tracks by LocalMusicRepository.tracks.collectAsState()
    val scanning by LocalMusicRepository.scanning.collectAsState()
    val error by LocalMusicRepository.error.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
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

    var query by rememberSaveable { mutableStateOf("") }
    var showAlbums by rememberSaveable { mutableStateOf(false) }
    var openAlbumName by rememberSaveable { mutableStateOf<String?>(null) }

    val needle = query.trim()
    val matching = remember(tracks, needle) {
        if (needle.isEmpty()) {
            tracks
        } else {
            tracks.filter {
                it.title.contains(needle, ignoreCase = true) ||
                    it.artist.contains(needle, ignoreCase = true) ||
                    (it.albumName?.contains(needle, ignoreCase = true) == true)
            }
        }
    }
    val albums = remember(matching) {
        matching
            .filter { !it.albumName.isNullOrBlank() }
            .groupBy { it.albumName.orEmpty().trim() }
            .map { (name, songs) -> LocalAlbum(name, songs) }
            .sortedBy { it.name.lowercase() }
    }
    val openAlbum = openAlbumName?.let { name -> albums.firstOrNull { it.name == name } }

    BackHandler(enabled = openAlbum != null) { openAlbumName = null }

    val requestPermission = { permissionLauncher.launch(LocalMusicRepository.requiredPermission()) }
    val songsLabel = stringResource(Res.string.music_lib_songs)
    val albumsLabel = stringResource(Res.string.music_lib_albums)
    val viewsDescription = stringResource(Res.string.music_pg_views_description)
    val currentId = playback.song?.videoId

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp + LocalMusicListBottomInset.current),
    ) {
        item(key = "local-header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                PgTitle(stringResource(Res.string.music_section_files))
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(Res.string.music_ui_music_on_this_device_usb_drives_and_your_network_share),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PgPill(
                        label = if (scanning) {
                            stringResource(Res.string.music_ui_scanning)
                        } else {
                            stringResource(Res.string.music_ui_scan)
                        },
                        icon = Icons.Default.Refresh,
                        main = true,
                        enabled = !scanning,
                        onClick = {
                            if (hasPermission) LocalMusicRepository.scan(context) else requestPermission()
                        }
                    )
                    PgPill(
                        label = if (share.running) {
                            stringResource(Res.string.live_tv_ui_stop)
                        } else {
                            stringResource(Res.string.music_ui_share)
                        },
                        icon = if (share.running) Icons.Default.Close else Icons.Default.Share,
                        enabled = share.running || (hasPermission && tracks.isNotEmpty()),
                        onClick = {
                            if (share.running) {
                                MusicShareServerManager.stop()
                            } else if (hasPermission) {
                                MusicShareServerManager.start(context)
                            } else {
                                requestPermission()
                            }
                        }
                    )
                    PgPill(
                        label = when {
                            drive.busy -> stringResource(Res.string.live_tv_ui_working)
                            drive.signIn != null -> stringResource(Res.string.action_cancel)
                            drive.connected -> stringResource(Res.string.music_pg_upload)
                            else -> stringResource(Res.string.music_pg_drive)
                        },
                        icon = if (drive.signIn != null) Icons.Default.Close else Icons.Default.CloudUpload,
                        enabled = !drive.busy,
                        onClick = {
                            when {
                                drive.signIn != null -> MusicDriveUploader.cancelSignIn()
                                drive.connected -> {
                                    if (tracks.isNotEmpty()) MusicDriveUploader.uploadAll(context)
                                }
                                else -> MusicDriveUploader.connect(context)
                            }
                        }
                    )
                }
            }
        }

        if (share.running || share.error != null) {
            item(key = "local-share") {
                LocalSharePanel(
                    share = share,
                    trackCount = tracks.size,
                    hasPermission = hasPermission,
                    onStart = {
                        if (hasPermission) MusicShareServerManager.start(context) else requestPermission()
                    },
                    onStop = { MusicShareServerManager.stop() },
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                )
            }
        }

        if (drive.connected || drive.signIn != null || drive.busy || drive.message != null) {
            item(key = "local-drive") {
                LocalDrivePanel(
                    state = drive,
                    trackCount = tracks.size,
                    onConnect = { MusicDriveUploader.connect(context) },
                    onCancel = { MusicDriveUploader.cancelSignIn() },
                    onUpload = { MusicDriveUploader.uploadAll(context) },
                    onDisconnect = { MusicDriveUploader.disconnect() },
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                )
            }
        }

        if (!hasPermission) {
            item(key = "local-permission") {
                PgStateCard(
                    title = stringResource(Res.string.music_ui_allow_storage_access),
                    body = stringResource(Res.string.music_ui_nuvio_needs_permission_to_read_music_files_on_this_device_an),
                    icon = Icons.Default.Usb,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                ) {
                    PgPill(
                        label = stringResource(Res.string.music_ui_allow_access),
                        main = true,
                        onClick = requestPermission
                    )
                }
            }
        } else {
            if (scanning) {
                item(key = "local-scanning") {
                    PgLoadingCard(
                        title = stringResource(Res.string.music_pg_scanning_title),
                        body = stringResource(Res.string.music_ui_scanning_the_device_and_connected_drives),
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    )
                }
            }
            if (!scanning && error != null) {
                item(key = "local-error") {
                    PgStateCard(
                        title = stringResource(Res.string.music_pg_scan_failed_title),
                        body = error.orEmpty(),
                        tone = PgTone.Error,
                        live = true,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    ) {
                        PgPill(
                            label = stringResource(Res.string.whats_new_retry),
                            icon = Icons.Default.Refresh,
                            onClick = { LocalMusicRepository.scan(context) }
                        )
                    }
                }
            }
            if (!scanning && error == null && tracks.isEmpty()) {
                item(key = "local-empty") {
                    PgStateCard(
                        title = stringResource(Res.string.music_ui_no_music_found),
                        body = stringResource(Res.string.music_ui_plug_in_a_usb_drive_with_audio_files_then_press_scan),
                        icon = Icons.Default.Usb,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    ) {
                        PgPill(
                            label = stringResource(Res.string.music_ui_scan_again),
                            main = true,
                            icon = Icons.Default.Refresh,
                            onClick = { LocalMusicRepository.scan(context) }
                        )
                    }
                }
            }
        }

        if (hasPermission && tracks.isNotEmpty()) {
            item(key = "local-search") {
                PgSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(Res.string.music_pg_search_placeholder),
                    clearLabel = stringResource(Res.string.music_pg_search_clear),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                )
            }

            if (openAlbum != null) {
                item(key = "local-album-head") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PgCircleButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            label = stringResource(Res.string.music_pg_back_to_albums),
                            onClick = { openAlbumName = null }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = openAlbum.name,
                                color = MusicPalette.text,
                                fontFamily = MusicDisplay,
                                fontSize = 22.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.77).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = localSongCount(openAlbum.songs.size),
                                color = MusicPalette.textSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
                item(key = "local-album-actions") {
                    LocalPlayActions(
                        songs = openAlbum.songs,
                        onPlay = onPlay,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp)
                    )
                }
                itemsIndexed(
                    items = openAlbum.songs,
                    key = { index, song -> "album-${song.videoId}#$index" }
                ) { index, song ->
                    val current = currentId == song.videoId
                    MusicFlatSongRow(
                        song = song,
                        isCurrent = current,
                        isPlaying = playback.isPlaying && current,
                        onClick = { onPlay(openAlbum.songs, index) }
                    )
                }
            } else {
                item(key = "local-views") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            Modifier.semantics { contentDescription = viewsDescription },
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PgChip(label = songsLabel, selected = !showAlbums, onClick = { showAlbums = false })
                            PgChip(label = albumsLabel, selected = showAlbums, onClick = { showAlbums = true })
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = localSongCount(matching.size),
                            color = MusicPalette.textMuted,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }
                when {
                    matching.isEmpty() -> item(key = "local-no-match") {
                        PgStateCard(
                            title = stringResource(Res.string.music_pg_no_matches_title),
                            body = stringResource(Res.string.music_pg_no_matches_body, needle),
                            icon = Icons.Default.Search,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                        )
                    }
                    showAlbums -> {
                        if (albums.isEmpty()) {
                            item(key = "local-no-albums") {
                                PgStateCard(
                                    title = stringResource(Res.string.music_pg_no_albums_title),
                                    body = stringResource(Res.string.music_pg_no_albums_body),
                                    icon = Icons.Default.Folder,
                                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = albums,
                                key = { _, album -> "album:${album.name}" }
                            ) { index, album ->
                                val first = album.songs.first()
                                PgRow(
                                    title = album.name,
                                    subtitle = stringResource(
                                        Res.string.music_pg_album_line,
                                        first.artist.withoutMusicServiceBrand(),
                                        localSongCount(album.songs.size)
                                    ),
                                    leading = {
                                        MusicArtwork(
                                            url = first.thumbnailUrl,
                                            modifier = Modifier.size(46.dp),
                                            cornerRadius = 12.dp,
                                            iconSize = 20.dp
                                        )
                                    },
                                    divider = index > 0,
                                    dividerStart = 76.dp,
                                    shape = pgGroupShape(index, albums.size),
                                    background = MusicPalette.surface,
                                    onClick = { openAlbumName = album.name },
                                    trailing = {
                                        Icon(
                                            Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MusicPalette.textMuted,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    modifier = Modifier
                                        .padding(top = if (index == 0) 14.dp else 0.dp)
                                        .padding(horizontal = 20.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        item(key = "local-actions") {
                            LocalPlayActions(
                                songs = matching,
                                onPlay = onPlay,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp)
                            )
                        }
                        itemsIndexed(
                            items = matching,
                            key = { index, song -> "${song.videoId}#$index" }
                        ) { index, song ->
                            val current = currentId == song.videoId
                            MusicFlatSongRow(
                                song = song,
                                isCurrent = current,
                                isPlaying = playback.isPlaying && current,
                                onClick = { onPlay(matching, index) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun localSongCount(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.music_lib_song_count_one)
    } else {
        stringResource(Res.string.music_lib_song_count, count)
    }

/** Play and Shuffle for a list of songs, as at the top of Recently played. */
@Composable
private fun LocalPlayActions(
    songs: List<Song>,
    onPlay: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        PgPill(
            label = stringResource(Res.string.action_play),
            icon = Icons.Default.PlayArrow,
            main = true,
            onClick = { onPlay(songs, 0) }
        )
        PgPill(
            label = stringResource(Res.string.music_lib_shuffle),
            icon = Icons.Default.Shuffle,
            onClick = { onPlay(songs.shuffled(), 0) }
        )
    }
}

@Composable
private fun LocalSharePanel(
    share: MusicShareState,
    trackCount: Int,
    hasPermission: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    PgStateCard(
        title = stringResource(Res.string.music_ui_transfer_to_a_computer),
        body = stringResource(Res.string.music_ui_open_the_address_in_a_browser_on_the_same_wi_fi_or_ethernet_),
        icon = Icons.Default.Share,
        tone = if (share.error != null) PgTone.Error else PgTone.Normal,
        live = share.error != null,
        modifier = modifier
    ) {
        if (share.running) {
            Text(
                text = stringResource(Res.string.music_ui_on_your_computer_open),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = share.url ?: stringResource(Res.string.music_ui_finding_this_device_s_network_address),
                color = MusicPalette.accent,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.music_ui_the_page_lists_every_local_track_with_individual_download_li),
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        } else if (!hasPermission) {
            Text(
                text = stringResource(Res.string.music_ui_allow_storage_access_above_to_share_local_music),
                color = MusicPalette.textMuted,
                fontSize = 13.sp
            )
        } else if (trackCount == 0) {
            Text(
                text = stringResource(Res.string.music_ui_scan_the_device_and_any_connected_usb_drive_first),
                color = MusicPalette.textMuted,
                fontSize = 13.sp
            )
        }
        share.error?.let { message ->
            Spacer(Modifier.height(6.dp))
            Text(text = message, color = MusicPalette.error, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(12.dp))
        if (share.running) {
            PgPill(
                label = stringResource(Res.string.music_ui_stop_sharing),
                icon = Icons.Default.Close,
                onClick = onStop
            )
        } else {
            PgPill(
                label = stringResource(Res.string.music_ui_share_over_network),
                icon = Icons.Default.Share,
                main = true,
                enabled = hasPermission && trackCount > 0,
                onClick = onStart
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
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uri = LocalUriHandler.current
    PgStateCard(
        title = stringResource(Res.string.music_ui_copy_to_google_drive),
        body = stringResource(Res.string.music_ui_uploads_local_tracks_to_a_nuvio_music_folder_in_your_own_dri),
        icon = Icons.Default.CloudUpload,
        modifier = modifier
    ) {
        state.signIn?.let { prompt ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(20.dp)))
                    .background(PgTileFill)
                    .padding(16.dp)
            ) {
                Text(
                    text = stringResource(Res.string.music_ui_open_this_address_to_sign_in),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
                Text(
                    text = prompt.url,
                    color = MusicPalette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = prompt.userCode,
                    color = MusicPalette.accent,
                    fontFamily = MusicDisplay,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 3.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.compose_auth_link_waiting),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PgPill(
                    label = stringResource(Res.string.music_pg_open_signin),
                    main = true,
                    onClick = { runCatching { uri.openUri(prompt.qrUrl) } }
                )
                PgPill(
                    label = stringResource(Res.string.action_cancel),
                    icon = Icons.Default.Close,
                    onClick = onCancel
                )
            }
        }

        if (state.connected) {
            Text(
                text = state.email?.let { stringResource(Res.string.music_pg_drive_connected_as, it) }
                    ?: stringResource(Res.string.music_ui_google_drive_connected),
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (state.busy) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(Res.string.music_pg_drive_uploading, state.uploaded, state.total),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                PgProgressBar(
                    fraction = if (state.total > 0) state.uploaded.toFloat() / state.total else null,
                    description = stringResource(Res.string.music_pg_drive_uploading, state.uploaded, state.total)
                )
            }
            state.folderUrl?.let { url ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(Res.string.music_pg_drive_folder, url),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }

        state.message?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                color = if (state.connected) MusicPalette.textMuted else MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }

        if (state.signIn == null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    state.busy -> Unit
                    state.connected -> {
                        PgPill(
                            label = stringResource(Res.string.music_ui_upload_local_music),
                            icon = Icons.Default.CloudUpload,
                            main = true,
                            enabled = trackCount > 0,
                            onClick = onUpload
                        )
                        PgPill(
                            label = stringResource(Res.string.live_tv_disconnect),
                            icon = Icons.Default.Logout,
                            onClick = onDisconnect
                        )
                    }
                    else -> PgPill(
                        label = stringResource(Res.string.live_tv_ui_connect_google_drive),
                        icon = Icons.Default.CloudUpload,
                        main = true,
                        onClick = onConnect
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Page kit. The restyled Music pages (Files, Explore, Downloads, music video, Mix transition)
// share these: flat charcoal cards, icon tiles, grouped rows and 44 dp pills from the design.
// ---------------------------------------------------------------------------------------------

/** The icon tile and pill fill from the design (a step above the card). */
internal val PgTileFill = Color(0xFF26262A)
internal val PgWarnFill = Color(0xFF23190F)
internal val PgErrorFill = Color(0xFF241315)
internal val PgWarnText = Color(0xFFFFCF9A)
internal val PgGroupCorner = 26.dp

internal enum class PgTone { Normal, Warn, Error }

/** A 2 dp accent ring that shows only while the control has keyboard or remote focus. Put it before `clickable`. */
@Composable
internal fun Modifier.pgFocusRing(shape: Shape): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused }
        .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
}

/** The corners of row [index] of [count] rows that sit together as one rounded group. */
internal fun pgGroupShape(index: Int, count: Int): Shape {
    val top = if (index == 0) PgGroupCorner else 0.dp
    val bottom = if (index == count - 1) PgGroupCorner else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

/** The 32 sp page title. */
@Composable
internal fun PgTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = MusicPalette.text,
        fontFamily = MusicDisplay,
        fontSize = 32.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-1.44).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() }
    )
}

/** A back button, the page title and an optional line under it, with room for trailing controls. */
@Composable
internal fun PgTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = stringResource(Res.string.action_back),
    backModifier: Modifier = Modifier,
    onBackDown: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (onBack != null) {
            PgCircleButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                label = backLabel,
                onClick = onBack,
                modifier = backModifier,
                onDown = onBackDown
            )
        }
        Column(Modifier.weight(1f)) {
            PgTitle(title)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke(this)
    }
}

/** A round icon-only button. [label] is what a screen reader says. */
@Composable
internal fun PgCircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    fill: Color = PgTileFill,
    tint: Color = MusicPalette.text,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    onDown: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.4f)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(fill)
            .pgFocusRing(CircleShape)
            .then(
                if (onDown != null) {
                    Modifier.onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                            onDown()
                            true
                        } else {
                            false
                        }
                    }
                } else {
                    Modifier
                }
            )
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** A 44 dp pill: white for the main action, charcoal for the rest. */
@Composable
internal fun PgPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    main: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
    fill: Color? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val content = when {
        main -> Color.Black
        destructive -> MusicPalette.error
        else -> MusicPalette.text
    }
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(fill ?: if (main) Color.White else PgTileFill)
            .pgFocusRing(CircleShape)
            .semantics { role = Role.Button }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(19.dp))
        }
        Text(
            text = label,
            color = content,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A selectable filter chip: white when on, charcoal when off. */
@Composable
internal fun PgChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(if (selected) Color.White else MusicPalette.surfaceRaised)
            .pgFocusRing(CircleShape)
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** The 36 dp rounded tile that holds a row's icon. */
@Composable
internal fun PgIconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = MusicPalette.text,
    fill: Color = PgTileFill,
) {
    Box(
        modifier
            .size(36.dp)
            .clip(RoundedCornerShape(musicCorner(12.dp)))
            .background(fill),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** A small upper-case label above a group or list. */
@Composable
internal fun PgSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = MusicPalette.textSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(start = 2.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() }
    )
}

/** Rows that sit together on one rounded charcoal card. */
@Composable
internal fun PgGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PgGroupCorner))
            .background(MusicPalette.surface),
        content = content
    )
}

/**
 * One row in a group: an icon tile (or any [leading] content), a bold title, a muted line and
 * whatever sits at the end. With [onClick] the whole row is a button. In a lazy list, give each row
 * its [shape] from [pgGroupShape] and a [background] so the rows still read as one rounded group.
 */
@Composable
internal fun PgRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MusicPalette.text,
    leading: (@Composable () -> Unit)? = null,
    titleColor: Color = MusicPalette.text,
    subtitleColor: Color = Color.White.copy(alpha = 0.55f),
    subtitleLines: Int = 2,
    divider: Boolean = false,
    dividerStart: Dp = 62.dp,
    shape: Shape = RectangleShape,
    background: Color = Color.Transparent,
    onClick: (() -> Unit)? = null,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clip(shape)
            .background(background)
            .drawBehind {
                if (divider) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.07f),
                        start = Offset(dividerStart.toPx(), 0.5.dp.toPx()),
                        end = Offset(size.width, 0.5.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }
            .then(
                if (onClick != null) {
                    Modifier
                        .pgFocusRing(shape)
                        .semantics { role = Role.Button }
                        .clickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            onClick = onClick
                        )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when {
            leading != null -> leading()
            icon != null -> PgIconTile(icon, tint = iconTint)
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = subtitleColor,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = subtitleLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
            extra?.invoke(this)
        }
        trailing?.invoke(this)
    }
}

/**
 * A flat card for a state: a small label, a bold title, one plain sentence and the next step.
 * [tone] tints the card for a warning or an error.
 */
@Composable
internal fun PgStateCard(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    body: String? = null,
    tone: PgTone = PgTone.Normal,
    icon: ImageVector? = null,
    live: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val fill = when (tone) {
        PgTone.Normal -> MusicPalette.surface
        PgTone.Warn -> PgWarnFill
        PgTone.Error -> PgErrorFill
    }
    val iconTint = when (tone) {
        PgTone.Normal -> MusicPalette.text
        PgTone.Warn -> PgWarnText
        PgTone.Error -> MusicPalette.error
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(fill)
            .then(if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label.uppercase(),
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.84.sp
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (icon != null) PgIconTile(icon, tint = iconTint)
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    modifier = Modifier.padding(top = if (icon != null) 7.dp else 0.dp)
                )
                if (!body.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = body,
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }
            }
        }
        if (content != null) {
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

/** A card with a title, one line and a moving bar: the "getting it ready" state. */
@Composable
internal fun PgLoadingCard(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    PgStateCard(title = title, body = body, live = true, modifier = modifier) {
        PgProgressBar(fraction = null)
    }
}

/**
 * A 6 dp bar. A null [fraction] means "working, no end in sight": a short segment slides along
 * the bar, or sits still when Music animation is off.
 */
@Composable
internal fun PgProgressBar(
    fraction: Float?,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val scale = LocalMotionScale.current
    val track = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(3.dp))
        .background(Color.White.copy(alpha = 0.18f))
    if (fraction == null) {
        val shift = if (scale > 0f) {
            val transition = rememberInfiniteTransition(label = "pgBar")
            val value by transition.animateFloat(
                initialValue = -0.4f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(motionDuration(1100, scale), easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "pgBarShift"
            )
            value
        } else {
            0.3f
        }
        BoxWithConstraints(modifier.then(track)) {
            val segment = maxWidth * 0.4f
            val travel = (maxWidth - segment).coerceAtLeast(0.dp)
            Box(
                Modifier
                    .offset { IntOffset((shift.coerceAtLeast(0f) * travel.toPx()).toInt(), 0) }
                    .width(segment)
                    .fillMaxHeight()
                    .background(MusicPalette.accent)
            )
        }
    } else {
        val animated by animateFloatAsState(
            targetValue = fraction.coerceIn(0f, 1f),
            animationSpec = motionTween<Float>(240),
            label = "pgBarFraction"
        )
        Box(
            modifier
                .then(track)
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                    if (description != null) contentDescription = description
                }
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .background(MusicPalette.accent)
            )
        }
    }
}

/** The pill-shaped search box from the design: a search icon, the text and a clear button. */
@Composable
internal fun PgSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearLabel: String,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surfaceRaised)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            Icons.Default.Search,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.size(22.dp)
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = MusicSans
            ),
            cursorBrush = SolidColor(MusicPalette.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = placeholder },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
            }
        )
        if (value.isNotEmpty()) {
            PgCircleButton(
                icon = Icons.Default.Close,
                label = clearLabel,
                onClick = { onValueChange("") },
                fill = Color.Transparent,
                iconSize = 20.dp
            )
        }
    }
}
