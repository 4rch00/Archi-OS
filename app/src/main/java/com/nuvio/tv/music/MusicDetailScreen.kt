package com.nuvio.tv.music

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
                following = state.subscription?.subscribed == true,
                onToggleFollow = onToggleFollow,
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
                                if (percent > 0) "Downloading $percent%" else stringResource(R.string.music_p2_preparing)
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
