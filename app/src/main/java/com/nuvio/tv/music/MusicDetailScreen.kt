package com.nuvio.tv.music

import com.nuvio.tv.core.i18n.tr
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.nuvio.tv.R
import kotlin.math.roundToInt

/**
 * An artist, album or playlist page in the Stage look: the cover and name with Play, Shuffle,
 * Pin and Download, then the songs (two to a line for an artist's popular songs, one column for
 * an album) and the artist's releases as cards.
 */
@Composable
internal fun MusicDetailScreen(
    state: MusicDetailState,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onRetry: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onLoadMore: () -> Unit,
    canFollow: Boolean = false,
    onToggleFollow: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // A playlist of the signed-in account can be changed here; an album can be kept in the Library.
    val accountPlaylistId = state.browseId.takeIf { it.startsWith(ACCOUNT_PLAYLIST) }?.removePrefix(ACCOUNT_PLAYLIST)
    val savedAlbums by MusicSaved.albums.collectAsState()
    val canSaveAlbum = state.type == BrowseType.ALBUM && state.browseId.startsWith("MPRE")
    val albumSaved = canSaveAlbum && savedAlbums.any { it.browseId == state.browseId }
    val removeSong = stringResource(R.string.music_lib_remove_song)
    var editing by remember(state.browseId) { mutableStateOf(false) }
    if (editing && accountPlaylistId != null) {
        AccountPlaylistEditor(accountPlaylistId, state.title, onDone = { editing = false })
    }
    val playback by MusicPlayer.stableState.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val pins by MusicPins.items.collectAsState()
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.songs.size) {
        if (nearEnd) onLoadMore()
    }
    val playFocus = remember { FocusRequester() }
    val firstTrackFocus = remember { FocusRequester() }
    val labels = rememberStageLabels()

    val downloadable = state.songs.filter { it.videoId.isNotBlank() }
    val downloadedCount = downloadable.count { song ->
        downloads.entry(song.videoId)?.status == MusicDownloadStatus.COMPLETE
    }
    val downloadActive = downloadable.any { song ->
        downloads.starting.containsKey(song.videoId) ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.DOWNLOADING ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.QUEUED ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.PAUSED
    }
    val allDownloaded = downloadable.isNotEmpty() && downloadedCount == downloadable.size
    val downloadProgress = if (downloadable.isEmpty()) {
        0f
    } else {
        downloadable.sumOf { song ->
            val entry = downloads.entry(song.videoId)
            when (entry?.status) {
                MusicDownloadStatus.COMPLETE -> 1.0
                MusicDownloadStatus.DOWNLOADING,
                MusicDownloadStatus.PAUSED -> entry.progress.toDouble()
                else -> 0.0
            }
        }.div(downloadable.size).toFloat()
    }
    LaunchedEffect(state.browseId, state.loading) {
        if (!state.loading && state.songs.isNotEmpty()) {
            runCatching { playFocus.requestFocus() }
        }
    }
    // A song taken out had the focus, which would be lost with its row.
    var knownSize by remember(state.browseId) { mutableStateOf(0) }
    LaunchedEffect(state.browseId, state.songs.size) {
        if (accountPlaylistId != null && state.songs.size < knownSize) {
            listState.scrollToItem(0)
            runCatching { playFocus.requestFocus() }
        }
        knownSize = state.songs.size
    }
    // The page takes its colour from the cover, like the rest of the Stage pages.
    StageWashEffect(state.browseId) { state.thumbnailUrl ?: state.title }

    val pinTarget = remember(state.browseId, state.title, state.subtitle, state.thumbnailUrl) {
        state.browseId.takeIf { it.isNotBlank() }?.let {
            ShelfItem(
                title = state.title,
                subtitle = state.subtitle,
                thumbnailUrl = state.thumbnailUrl,
                videoId = null,
                browseId = it
            )
        }
    }
    val pinned = pinTarget?.let { target -> pins.any { MusicPins.keyOf(it) == MusicPins.keyOf(target) } } == true

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().stageFadeMask(),
        contentPadding = PaddingValues(top = 4.mpx, bottom = 300.mpx)
    ) {
        item(key = "detail-header") {
            DetailHeader(
                state = state,
                playFocus = playFocus,
                firstTrackFocus = firstTrackFocus,
                downloadedCount = downloadedCount,
                downloadActive = downloadActive,
                downloadProgress = downloadProgress,
                allDownloaded = allDownloaded,
                pinned = pinned,
                canPin = pinTarget != null,
                canFollow = canFollow && state.type == BrowseType.ARTIST,
                following = state.followed,
                onToggleFollow = onToggleFollow,
                canSaveAlbum = canSaveAlbum,
                albumSaved = albumSaved,
                onSaveAlbum = { MusicSaved.toggle(state.browseId, state.title, state.subtitle, state.thumbnailUrl) },
                canEdit = accountPlaylistId != null,
                onEdit = { editing = true },
                onBack = onBack,
                onPlay = { onPlay(0) },
                onShuffle = {
                    // Shuffle mode first, so the whole list is mixed, not just where it starts.
                    MusicPlayer.setShuffle(true)
                    onPlay((0 until state.songs.size).random())
                },
                onPin = { pinTarget?.let { MusicPins.toggle(it) } },
                onDownload = {
                    if (!allDownloaded) {
                        MusicDownloads.downloadAll(downloadable.filter { song ->
                            downloads.entry(song.videoId)?.status != MusicDownloadStatus.COMPLETE
                        })
                    }
                }
            )
        }
        when {
            state.loading -> item(key = "detail-loading") {
                MusicLoading(Modifier.fillMaxWidth().height(240.mpx * 2))
            }
            state.error != null -> item(key = "detail-error") {
                MusicErrorState(
                    message = state.error,
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxWidth().height(260.mpx * 2)
                )
            }
            state.songs.isEmpty() && state.sections.isEmpty() -> item(key = "detail-empty") {
                StageEmpty(
                    icon = Icons.Default.PlayArrow,
                    title = stringResource(R.string.music_p2_nothing_to_play),
                    message = stringResource(R.string.music_p2_this_page_didn_t_list)
                )
            }
            state.songs.isEmpty() -> Unit
            state.type == BrowseType.ARTIST -> {
                item(key = "detail-popular") {
                    StageRowLabel(
                        title = stringResource(R.string.music_p2_popular),
                        subtitle = state.songs.size.toString()
                    )
                }
                stageTwoColumnItems("popular", state.songs, inset = StageFrameX) { index, song ->
                    StageTrackRow(
                        title = song.title,
                        artist = song.artist,
                        artUrl = song.thumbnailUrl,
                        right = song.durationText,
                        playing = playback.song?.videoId == song.videoId,
                        menuSong = song,
                        modifier = if (index == 0) Modifier.focusRequester(firstTrackFocus) else Modifier,
                        onClick = { onPlay(index) }
                    )
                }
            }
            else -> itemsIndexed(
                items = state.songs,
                key = { index, song -> "${song.videoId}#$index" }
            ) { index, song ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = StageFrameX)
                ) {
                    StageTrackRow(
                        title = song.title,
                        artist = song.artist,
                        artUrl = song.thumbnailUrl,
                        right = song.durationText,
                        playing = playback.song?.videoId == song.videoId,
                        menuSong = song,
                        menuExtras = if (accountPlaylistId == null) emptyList() else listOf(
                            MusicChoice(removeSong, Icons.Default.Delete, danger = true) {
                                MusicAccountPlaylists.removeSong(context, accountPlaylistId, song)
                            }
                        ),
                        modifier = Modifier
                            .widthIn(max = 1180.mpx)
                            .then(if (index == 0) Modifier.focusRequester(firstTrackFocus) else Modifier),
                        onClick = { onPlay(index) }
                    )
                }
            }
        }
        if (state.loadingMore && state.songs.isNotEmpty()) {
            item(key = "detail-more") {
                Box(Modifier.fillMaxWidth().padding(20.mpx), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = MusicPalette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
        // An artist can have no top songs but still list releases and playlists.
        if (!state.loading && state.error == null && state.sections.isNotEmpty()) {
            item(key = "detail-sections-gap") { Spacer(Modifier.height(20.mpx)) }
            itemsIndexed(
                items = state.sections,
                key = { index, shelf -> "s:${shelf.title}#$index" }
            ) { _, shelf ->
                StageRow(shelf.title, shelf.subtitle.withoutMusicServiceBrand().ifBlank { null }) {
                    itemsIndexed(
                        items = shelf.items,
                        key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                    ) { index, item ->
                        StageCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artUrl = item.thumbnailUrl,
                            wide = item.isVideo,
                            // Artist ids start with UC: those cards are circles, like the rest of Music.
                            round = item.browseId?.startsWith("UC") == true,
                            menuItem = item,
                            onClick = { onShelfItemClick(shelf, index) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailHeader(
    state: MusicDetailState,
    playFocus: FocusRequester,
    firstTrackFocus: FocusRequester,
    downloadedCount: Int,
    downloadActive: Boolean,
    downloadProgress: Float,
    allDownloaded: Boolean,
    pinned: Boolean,
    canPin: Boolean,
    canFollow: Boolean,
    following: Boolean,
    onToggleFollow: () -> Unit,
    canSaveAlbum: Boolean,
    albumSaved: Boolean,
    onSaveAlbum: () -> Unit,
    canEdit: Boolean,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onPin: () -> Unit,
    onDownload: () -> Unit
) {
    val isArtist = state.type == BrowseType.ARTIST
    val down = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
            runCatching { firstTrackFocus.requestFocus() }.isSuccess
        } else {
            false
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = StageFrameX, end = StageFrameX, top = 6.mpx, bottom = 10.mpx),
        horizontalArrangement = Arrangement.spacedBy(50.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicArtwork(
            url = state.thumbnailUrl,
            modifier = Modifier.size(340.mpx),
            cornerRadius = if (isArtist) 170.mpx else 24.mpx,
            iconSize = 80.mpx,
            artworkPx = 1080
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.mpx)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.mpx)) {
                StageCloseButton(onClick = onBack)
                Text(
                    text = when (state.type) {
                        BrowseType.ALBUM -> stringResource(R.string.music_p2_album)
                        BrowseType.ARTIST -> stringResource(R.string.music_p2_artist)
                        BrowseType.PLAYLIST -> "Playlist"
                        BrowseType.OTHER -> "Music"
                    }.uppercase(),
                    color = StageInk3,
                    fontSize = 24.msp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp)
                )
            }
            Text(
                text = state.title,
                color = StageInk,
                fontFamily = MusicDisplay,
                fontSize = 72.msp,
                lineHeight = 78.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = state.subtitle.withoutMusicServiceBrand()
            val count = if (state.songs.isNotEmpty()) {
                "${state.songs.size} track" + if (state.songs.size == 1) "" else "s"
            } else {
                null
            }
            val line = listOfNotNull(subtitle.takeIf { it.isNotBlank() }, count).joinToString(" · ")
            if (line.isNotBlank()) {
                Text(
                    text = line,
                    color = StageInk2,
                    fontSize = 30.msp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if ((isArtist || state.type == BrowseType.ALBUM) && state.description.isNotBlank()) {
                Text(
                    text = state.description,
                    color = StageInk3,
                    fontSize = 24.msp,
                    lineHeight = 33.msp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 1000.mpx)
                )
            }
            Spacer(Modifier.height(8.mpx))
            Row(horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                StageButton(
                    label = stringResource(R.string.music_action_play),
                    icon = Icons.Default.PlayArrow,
                    primary = true,
                    modifier = Modifier.focusRequester(playFocus).then(down),
                    onClick = onPlay
                )
                if (state.songs.size > 1) {
                    StageButton(
                        label = stringResource(R.string.music_p2_shuffle),
                        icon = Icons.Default.Shuffle,
                        modifier = down,
                        onClick = onShuffle
                    )
                }
                if (canFollow) {
                    StageButton(
                        label = stringResource(if (following) R.string.music_following else R.string.music_follow),
                        icon = if (following) Icons.Default.Check else Icons.Default.PersonAdd,
                        primary = following,
                        modifier = down,
                        onClick = onToggleFollow
                    )
                }
                if (canSaveAlbum) {
                    StageButton(
                        label = stringResource(if (albumSaved) R.string.music_lib_saved else R.string.music_lib_save),
                        icon = if (albumSaved) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd,
                        primary = albumSaved,
                        modifier = down,
                        onClick = onSaveAlbum
                    )
                }
                if (canEdit) {
                    StageButton(
                        label = stringResource(R.string.music_lib_edit),
                        icon = Icons.Default.Edit,
                        modifier = down,
                        onClick = onEdit
                    )
                }
                if (canPin) {
                    StageButton(
                        label = stringResource(if (pinned) R.string.music_menu_unpin else R.string.music_menu_pin),
                        icon = Icons.Default.PushPin,
                        modifier = down,
                        onClick = onPin
                    )
                }
                if (state.songs.isNotEmpty()) {
                    StageButton(
                        label = when {
                            allDownloaded -> stringResource(R.string.music_p2_downloaded)
                            downloadActive -> {
                                val percent = (downloadProgress * 100).roundToInt()
                                if (percent > 0) tr("Downloading {0}%", percent) else stringResource(R.string.music_p2_preparing)
                            }
                            downloadedCount > 0 -> stringResource(R.string.music_p2_download_rest)
                            else -> stringResource(R.string.music_p2_download_all)
                        },
                        icon = if (allDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                        modifier = down,
                        onClick = onDownload
                    )
                }
            }
        }
    }
}

private const val ACCOUNT_PLAYLIST = "account:playlist:"

/** Rename or delete a playlist of the signed-in account. A saved album in that feed can only be taken out. */
@Composable
private fun AccountPlaylistEditor(playlistId: String, title: String, onDone: () -> Unit) {
    val context = LocalContext.current
    var step by remember { mutableStateOf(0) }
    val isAlbum = playlistId.startsWith(MusicSaved.ALBUM_PREFIX)
    val rename = stringResource(R.string.music_lib_rename)
    val delete = stringResource(if (isAlbum) R.string.music_lib_unsave else R.string.music_lib_delete_action)
    val save = stringResource(R.string.music_lib_save_name)
    when (step) {
        0 -> MusicOverlayDialog(onDismiss = onDone) {
            MusicChoiceOverlay(
                title = title,
                subtitle = stringResource(R.string.music_lib_on_youtube),
                choices = buildList {
                    if (!isAlbum) add(MusicChoice(rename, Icons.Default.Edit) { step = 1 })
                    add(MusicChoice(delete, Icons.Default.Delete, danger = true) {
                        if (isAlbum) {
                            MusicAccountPlaylists.delete(context, playlistId)
                            onDone()
                        } else {
                            step = 2
                        }
                    })
                },
                onDismiss = onDone
            )
        }
        1 -> MusicNameSheet(
            title = stringResource(R.string.music_lib_rename_title),
            subtitle = null,
            initial = title,
            actions = listOf(save to { name: String ->
                if (name.isNotBlank() && name != title) MusicAccountPlaylists.rename(context, playlistId, name)
                onDone()
            }),
            onDismiss = onDone
        )
        else -> MusicDeletePlaylistDialog(
            onYouTube = true,
            onDelete = {
                MusicAccountPlaylists.delete(context, playlistId)
                onDone()
            },
            onDismiss = onDone
        )
    }
}
