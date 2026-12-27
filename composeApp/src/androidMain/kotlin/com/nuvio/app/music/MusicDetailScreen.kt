package com.nuvio.app.music

import com.nuvio.app.core.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** How a playlist's songs are ordered on the page. The page's own order is the default. */
internal enum class DetailSort { DEFAULT, TITLE, ARTIST, LONGEST, DATE_ADDED }

private fun DetailSort.labelRes() = when (this) {
    DetailSort.DEFAULT -> Res.string.music_detail_sort_default
    DetailSort.TITLE -> Res.string.music_detail_sort_title
    DetailSort.ARTIST -> Res.string.music_detail_sort_artist
    DetailSort.LONGEST -> Res.string.music_detail_sort_longest
    DetailSort.DATE_ADDED -> Res.string.music_detail_sort_date_added
}

/** The sort options a page offers: Date added only where add times exist (local playlists). */
internal fun availableDetailSorts(hasAddTimes: Boolean): List<DetailSort> =
    DetailSort.values().filter { it != DetailSort.DATE_ADDED || hasAddTimes }

/**
 * [entries] (songs with their position on the page) in the order [sort] asks for. Sorting is stable,
 * so equal keys keep the page's order. DATE_ADDED is newest first and needs [addedAt] (video id to
 * epoch milliseconds); without it the order is left alone. Songs with no known time (missing or 0)
 * go after the dated ones in page order. Among songs with the same time the one lower on the page
 * counts as newer, since songs are appended.
 */
internal fun orderDetailSongs(
    entries: List<IndexedValue<Song>>,
    sort: DetailSort,
    addedAt: Map<String, Long> = emptyMap()
): List<IndexedValue<Song>> = when (sort) {
    DetailSort.DEFAULT -> entries
    DetailSort.TITLE -> entries.sortedBy { it.value.title.lowercase() }
    DetailSort.ARTIST -> entries.sortedBy { it.value.artist.lowercase() }
    DetailSort.LONGEST -> entries.sortedByDescending { durationSeconds(it.value.durationText) ?: 0 }
    DetailSort.DATE_ADDED -> {
        if (addedAt.isEmpty()) {
            entries
        } else {
            val (dated, undated) = entries.partition { (addedAt[it.value.videoId] ?: 0L) > 0L }
            dated.sortedWith(
                compareByDescending<IndexedValue<Song>> { addedAt[it.value.videoId] ?: 0L }
                    .thenByDescending { it.index }
            ) + undated
        }
    }
}

/** The id of the local playlist a page shows, from the optional id or from a "local:playlist:" browse id. */
internal fun localPlaylistIdFor(explicitId: String?, browseId: String): String? =
    explicitId?.takeIf { it.isNotBlank() }
        ?: browseId.takeIf { it.startsWith("local:playlist:") }
            ?.removePrefix("local:playlist:")
            ?.takeIf { it.isNotBlank() }

/**
 * An album, playlist or artist page.
 *
 * Everything the page can do on its own it does itself: shuffle, radio, queueing, playlists and
 * downloads call the player, the library and the download manager directly. Two things need the
 * screen above it, so they are optional and the control that needs one is left plain without it:
 *
 * [onArtistClick] opens an artist page from a name and, when known, a browse id. It turns the album
 * artist's name into a link, and adds "Go to artist" to the More sheets.
 *
 * [onPlaySongs] plays an exact list from a position and opens the player. Without it, a filtered or
 * re-sorted playlist plays from its own order through [onPlay].
 *
 * [onOpenNowPlaying] opens the player. Radio calls it once the radio's first song is playing; without
 * it Radio only starts the music and shows a short line.
 *
 * [localPlaylistId] is the id of the local playlist this page shows, when it shows one (a
 * "local:playlist:<id>" browse id works too). Only then does the sort menu offer Date added, since
 * online playlists and albums have no add dates.
 */
@Composable
internal fun MusicDetailScreen(
    state: MusicDetailState,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onRetry: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: ((name: String, artistId: String?) -> Unit)? = null,
    onPlaySongs: ((songs: List<Song>, startIndex: Int) -> Unit)? = null,
    onOpenNowPlaying: (() -> Unit)? = null,
    localPlaylistId: String? = null,
    /** True when the page is drawn up behind the status bar, so its header makes room for it. */
    edgeToEdge: Boolean = false
) {
    val playback by MusicPlayer.state.collectAsState()
    val isArtist = state.type == BrowseType.ARTIST
    var allSongsOpen by remember { mutableStateOf(false) }
    val statusInset = if (edgeToEdge && true) {
        androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    } else {
        0.dp
    }
    val playlists by MusicLibrary.playlists.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.songs.size) {
        // an artist page shows only the top songs, so the rest is fetched when the full list is opened
        if (nearEnd && !isArtist) onLoadMore()
    }
    val playFocus = remember { FocusRequester() }
    val firstTrackFocus = remember { FocusRequester() }
    val dl = rememberDetailDownloads(state.songs)
    val downloads = dl.state
    val downloadable = dl.downloadable
    val downloadedCount = dl.downloadedCount
    val downloadActive = dl.active
    val allDownloaded = dl.allDownloaded
    val downloadProgress = dl.progress
    LaunchedEffect(state.browseId, state.loading) {
        if (!state.loading && state.songs.isNotEmpty()) {
            runCatching { playFocus.requestFocus() }
        }
    }

    // Page-level controls: search and sort (playlists), the More sheets, the playlist picker, and a
    // short line that says what a tap just did.
    val isPlaylist = state.type == BrowseType.PLAYLIST
    val meta = rememberMusicDetailMeta(state)
    var searchOpen by remember { mutableStateOf(false) }
    var searchFocusPending by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(DetailSort.DEFAULT) }
    var pageMoreOpen by remember { mutableStateOf(false) }
    var rowMoreSong by remember { mutableStateOf<Song?>(null) }
    var pickerSongs by remember { mutableStateOf<List<Song>?>(null) }
    var notice by rememberDetailNotice()

    // Add times exist only for a local playlist the library holds; every other page hides Date added.
    val localId = localPlaylistIdFor(localPlaylistId, state.browseId)
    val addedAt = remember(playlists, localId) {
        localId?.let { id -> playlists.firstOrNull { it.id == id }?.addedAtByVideoId() }.orEmpty()
    }
    val canSortByDate = isPlaylist && addedAt.isNotEmpty()
    val activeSort = when {
        !isPlaylist -> DetailSort.DEFAULT
        sort == DetailSort.DATE_ADDED && !canSortByDate -> DetailSort.DEFAULT
        else -> sort
    }

    val visible = remember(state.songs, query, activeSort, isPlaylist, addedAt) {
        val indexed = state.songs.withIndex().toList()
        val needle = query.trim()
        val filtered = if (isPlaylist && needle.isNotEmpty()) {
            indexed.filter { (_, song) ->
                song.title.contains(needle, ignoreCase = true) ||
                    song.artist.contains(needle, ignoreCase = true) ||
                    song.albumName?.contains(needle, ignoreCase = true) == true
            }
        } else {
            indexed
        }
        orderDetailSongs(filtered, activeSort, addedAt)
    }
    val reordered = isPlaylist && (query.isNotBlank() || activeSort != DetailSort.DEFAULT)

    val playVisible: (Int) -> Unit = { position ->
        val entry = visible.getOrNull(position)
        if (entry != null) {
            if (reordered && onPlaySongs != null) {
                onPlaySongs(visible.map { it.value }, position)
            } else {
                onPlay(entry.index)
            }
        }
    }
    val shuffle: () -> Unit = {
        if (visible.isNotEmpty()) {
            MusicPlayer.setShuffle(true)
            playVisible(Random.nextInt(visible.size))
        }
    }
    val startRadio = rememberDetailRadio(onOpenNowPlaying) { notice = it }
    val songActions = rememberDetailSongActions(dl) { notice = it }
    val addToQueue = songActions.addToQueue
    val downloadAll = songActions.downloadAll
    val downloadOne = songActions.downloadOne
    val accentName = meta.accentName
    val openArtist: (() -> Unit)? = if (onArtistClick != null && accentName != null) {
        { onArtistClick(accentName, meta.accentArtistId) }
    } else {
        null
    }
    val toggleSearch: () -> Unit = {
        if (searchOpen) {
            searchOpen = false
            query = ""
        } else {
            searchOpen = true
            searchFocusPending = true
        }
    }
    val actions = DetailActions(
        onShuffle = shuffle,
        onRadio = { startRadio(state.songs.firstOrNull { it.videoId.isNotBlank() }) },
        onAddToPlaylist = { pickerSongs = downloadable },
        onMore = { pageMoreOpen = true },
        onSearch = if (isPlaylist) toggleSearch else null,
        searchActive = searchOpen,
        onArtistClick = openArtist,
    )

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            // The song colour washes behind the page and glides when the song changes.
            modifier = Modifier.fillMaxSize().songWash(state.thumbnailUrl),
            contentPadding = PaddingValues(
                top = if (true) 0.dp else 20.dp,
                bottom = 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "detail-header") {
                MusicDetailHeader(
                    state = state,
                    meta = meta,
                    actions = actions,
                    playFocus = playFocus,
                    firstTrackFocus = firstTrackFocus,
                    downloadedCount = downloadedCount,
                    downloadActive = downloadActive,
                    downloadProgress = downloadProgress,
                    allDownloaded = allDownloaded,
                    onBack = onBack,
                    onPlay = { playVisible(0) },
                    onDownload = downloadAll,
                    statusInset = statusInset
                )
            }
            val listReady = !state.loading && state.error == null && state.songs.isNotEmpty()
            if (isPlaylist && listReady) {
                if (searchOpen) {
                    item(key = "detail-search") {
                        DetailSearchField(
                            query = query,
                            onQueryChange = { query = it },
                            onClose = {
                                searchOpen = false
                                query = ""
                            },
                            focusPending = searchFocusPending,
                            onFocusHandled = { searchFocusPending = false },
                            // The TV and tablet header is inset 26 dp; the phone's is 20 dp.
                            modifier = Modifier.padding(
                                horizontal = if (true) 20.dp else 26.dp
                            )
                        )
                    }
                }
                item(key = "detail-sort") {
                    DetailSortRow(
                        activeSort = activeSort,
                        options = availableDetailSorts(canSortByDate),
                        onSelect = { sort = it },
                        matchText = if (query.isNotBlank()) {
                            stringResource(
                                Res.string.music_detail_matches,
                                visible.size,
                                state.songs.size
                            )
                        } else {
                            null
                        }
                    )
                }
            }
            when {
                state.loading -> item(key = "detail-loading") {
                    MusicLoading(Modifier.fillMaxWidth().height(240.dp))
                }
                state.error != null -> item(key = "detail-error") {
                    MusicErrorState(
                        message = state.error,
                        onRetry = onRetry,
                        modifier = Modifier.fillMaxWidth().height(260.dp)
                    )
                }
                state.songs.isEmpty() -> item(key = "detail-empty") {
                    MusicEmptyState(
                        title = stringResource(Res.string.music_ui_nothing_to_play),
                        message = stringResource(Res.string.music_ui_this_page_didn_t_list_any_tracks),
                        modifier = Modifier.fillMaxWidth().height(300.dp)
                    )
                }
                visible.isEmpty() -> item(key = "detail-no-matches") {
                    Text(
                        text = stringResource(Res.string.music_detail_no_matches, query.trim()),
                        color = MusicPalette.textSecondary,
                        fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp)
                    )
                }
                else -> {
                    if (isArtist) {
                        item(key = "detail-top-title") {
                            Text(
                                text = stringResource(Res.string.music_detail_top_songs),
                                color = MusicPalette.text,
                                fontFamily = MusicDisplay,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp)
                            )
                        }
                    }
                    itemsIndexed(
                        items = if (isArtist) visible.take(TopSongsCount) else visible,
                        key = { _, entry -> "${entry.value.videoId}#${entry.index}" }
                    ) { position, entry ->
                        val song = entry.value
                        MusicTrackRow(
                            song = song,
                            index = position,
                            isCurrent = playback.song?.videoId == song.videoId,
                            isPlaying = playback.isPlaying && playback.song?.videoId == song.videoId,
                            onClick = { playVisible(position) },
                            // Albums list numbered tracks without artwork, as the mockup does.
                            showArtwork = state.type != BrowseType.ALBUM,
                            onMore = { rowMoreSong = song },
                            modifier = Modifier
                                .padding(horizontal = 20.dp)
                                .then(
                                    if (position == 0) Modifier.focusRequester(firstTrackFocus)
                                    else Modifier
                                )
                        )
                    }
                    if (isArtist && visible.size > TopSongsCount) {
                        item(key = "detail-show-all") {
                            Row(
                                Modifier
                                    .padding(horizontal = 20.dp)
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(25.dp))
                                    .background(Color(0x1FFFFFFF))
                                    .clickable { allSongsOpen = true }
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(Res.string.music_detail_show_all_songs),
                                    color = MusicPalette.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MusicPalette.textSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                    if (state.loadingMore && !isArtist) {
                        item(key = "detail-more") {
                            Box(
                                Modifier.fillMaxWidth().padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    color = MusicPalette.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                    if (state.sections.isNotEmpty()) {
                        item(key = "detail-sections") {
                            Spacer(Modifier.height(10.dp))
                        }
                        itemsIndexed(
                            items = state.sections,
                            key = { index, shelf -> "s:${shelf.title}#$index" }
                        ) { _, shelf ->
                            MusicShelfRow(
                                shelf = shelf,
                                onItemClick = { _, index -> onShelfItemClick(shelf, index) },
                                compact = true,
                                topPadding = 8.dp
                            )
                        }
                    }
                }
            }
        }

        if (isArtist && allSongsOpen) {
            ArtistAllSongsPage(
                title = stringResource(Res.string.music_detail_all_songs_title, state.title),
                songs = visible,
                currentId = playback.song?.videoId,
                playing = playback.isPlaying,
                loadingMore = state.loadingMore,
                statusInset = statusInset,
                onBack = { allSongsOpen = false },
                onLoadMore = onLoadMore,
                onPlay = playVisible,
                onMore = { rowMoreSong = it }
            )
        }

        notice?.let { text ->
            DetailNoticeToast(text, Modifier.align(Alignment.BottomCenter))
        }
    }

    // The page's More sheet.
    if (pageMoreOpen) {
        val subject = state.songs.firstOrNull { it.videoId.isNotBlank() }
        val items = detailPageMoreItems(
            dl = dl,
            onShuffle = shuffle,
            onRadio = { startRadio(subject) },
            onQueue = { addToQueue(visible.map { it.value }) },
            onAddToPlaylist = { pickerSongs = downloadable },
            onDownload = downloadAll,
            onSearch = if (isPlaylist) {
                {
                    searchOpen = true
                    searchFocusPending = true
                }
            } else {
                null
            }
        ) + listOfNotNull(
            if (openArtist != null && accentName != null) {
                MoreSheetItem(
                    Icons.Default.Person,
                    stringResource(Res.string.music_detail_go_artist),
                    stringResource(Res.string.music_detail_go_artist_detail, accentName),
                    openArtist
                )
            } else {
                null
            }
        )
        DetailDialog {
            MusicMoreSheet(
                title = stringResource(Res.string.music_detail_more_title),
                subtitle = state.title,
                items = items,
                onDismiss = { pageMoreOpen = false }
            )
        }
    }

    // One song's More sheet.
    rowMoreSong?.let { song ->
        val items = detailSongMoreItems(
            song = song,
            downloads = downloads,
            onRadio = { startRadio(song) },
            onQueue = { addToQueue(listOf(song)) },
            onAddToPlaylist = { pickerSongs = listOf(song) },
            onDownload = { downloadOne(song) },
            onArtist = if (onArtistClick != null && song.artist.isNotBlank()) {
                { onArtistClick(song.artist, song.artistId ?: song.artists.firstOrNull()?.browseId) }
            } else {
                null
            }
        )
        DetailDialog {
            MusicMoreSheet(
                title = song.title,
                subtitle = song.artist.withoutChannelHandles(),
                items = items,
                onDismiss = { rowMoreSong = null }
            )
        }
    }

    // Choosing a playlist for the songs in [pickerSongs].
    pickerSongs?.let { songs ->
        DetailDialog {
            DetailPlaylistSheet(
                subtitle = if (songs.size == 1) songs.first().title else state.title,
                playlists = playlists,
                onPick = { playlist ->
                    val added = songs.count { MusicLibrary.addToPlaylist(playlist.id, it) }
                    scope.launch {
                        notice = getString(
                            if (added > 0) Res.string.music_detail_notice_playlist
                            else Res.string.music_detail_notice_playlist_already,
                            playlist.name
                        )
                    }
                },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    songs.forEach { MusicLibrary.addToPlaylist(created.id, it) }
                    scope.launch {
                        notice = getString(Res.string.music_detail_notice_playlist, created.name)
                    }
                },
                onDismiss = { pickerSongs = null }
            )
        }
    }
}

/** What the player held when Radio was pressed; a different queue starting at index 0 means the radio is on. */
private class RadioWatch(val queue: List<Song>, val error: String?)

/** What a page works out about the downloads of its songs; shared by the album page and the local playlist page. */
internal class DetailDownloads(
    val state: MusicDownloadsState,
    /** The songs that can be downloaded: those with a video id. */
    val downloadable: List<Song>,
    val downloadedCount: Int,
    /** True while any of the songs is starting, queued, downloading or paused. */
    val active: Boolean,
    val allDownloaded: Boolean,
    /** 0..1 across every downloadable song. */
    val progress: Float,
)

@Composable
internal fun rememberDetailDownloads(songs: List<Song>): DetailDownloads {
    val downloads by MusicDownloads.state.collectAsState()
    val downloadable = songs.filter { it.videoId.isNotBlank() }
    val downloadedCount = downloadable.count { song ->
        downloads.entry(song.videoId)?.status == MusicDownloadStatus.COMPLETE
    }
    val active = downloadable.any { song ->
        downloads.starting.containsKey(song.videoId) ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.DOWNLOADING ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.QUEUED ||
            downloads.entry(song.videoId)?.status == MusicDownloadStatus.PAUSED
    }
    val allDownloaded = downloadable.isNotEmpty() && downloadedCount == downloadable.size
    val progress = if (downloadable.isEmpty()) {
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
    return DetailDownloads(downloads, downloadable, downloadedCount, active, allDownloaded, progress)
}

/** The short line that says what a tap just did. It clears itself after a moment. */
@Composable
internal fun rememberDetailNotice(): MutableState<String?> {
    val notice = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice.value) {
        if (notice.value != null) {
            delay(2600)
            notice.value = null
        }
    }
    return notice
}

@Composable
internal fun DetailNoticeToast(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(start = 24.dp, end = 24.dp, bottom = 150.dp)
            .clip(RoundedCornerShape(musicCorner(22.dp)))
            .background(MusicPalette.surfaceRaised)
            .border(1.dp, MusicPalette.border, RoundedCornerShape(musicCorner(22.dp)))
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Text(
            text = text,
            color = MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Starts a radio from a song and says so through [onStarted]. A radio takes a moment to load, so this
 * remembers what the player held when Radio was pressed and calls [onOpenNowPlaying] once a new queue
 * is playing from its first song. Without [onOpenNowPlaying] it only starts the music.
 */
@Composable
internal fun rememberDetailRadio(
    onOpenNowPlaying: (() -> Unit)?,
    onStarted: (String) -> Unit
): (Song?) -> Unit {
    val playback by MusicPlayer.state.collectAsState()
    val startedText = stringResource(Res.string.music_detail_notice_radio)
    var radioWatch by remember { mutableStateOf<RadioWatch?>(null) }
    LaunchedEffect(radioWatch) {
        if (radioWatch != null) {
            delay(25_000)
            radioWatch = null
        }
    }
    LaunchedEffect(radioWatch, playback.queue, playback.index, playback.isPlaying, playback.error) {
        val watch = radioWatch ?: return@LaunchedEffect
        val error = playback.error
        if (error != null && error != watch.error) {
            radioWatch = null
        } else if (playback.queue !== watch.queue && playback.index == 0 &&
            playback.isPlaying && playback.song != null
        ) {
            radioWatch = null
            onOpenNowPlaying?.invoke()
        }
    }
    return { seed ->
        if (seed != null && seed.videoId.isNotBlank()) {
            if (onOpenNowPlaying != null) {
                radioWatch = RadioWatch(queue = playback.queue, error = playback.error)
            }
            MusicPlayer.startRadio(seed)
            onStarted(startedText)
        }
    }
}

/** Queueing and downloading, with the notice line each one shows. */
internal class DetailSongActions(
    val addToQueue: (List<Song>) -> Unit,
    /** Downloads every song of the page that is not already on the device. */
    val downloadAll: () -> Unit,
    val downloadOne: (Song) -> Unit,
)

@Composable
internal fun rememberDetailSongActions(
    dl: DetailDownloads,
    notify: (String) -> Unit
): DetailSongActions {
    val scope = rememberCoroutineScope()
    val queueAddedText = stringResource(Res.string.music_detail_notice_queue)
    val queueAlreadyText = stringResource(Res.string.music_detail_notice_queue_already)
    val downloadedText = stringResource(Res.string.music_detail_notice_downloaded)
    val downloadSongText = stringResource(Res.string.music_detail_notice_download_song)
    return DetailSongActions(
        addToQueue = { songs ->
            var added = 0
            songs.forEach { song ->
                val result = MusicPlayer.enqueue(song)
                if (result == QueueAddResult.ADDED || result == QueueAddResult.STARTED) added++
            }
            notify(if (added > 0) queueAddedText else queueAlreadyText)
        },
        downloadAll = {
            val pending = dl.downloadable.filter { song ->
                dl.state.entry(song.videoId)?.status != MusicDownloadStatus.COMPLETE
            }
            if (pending.isEmpty()) {
                notify(downloadedText)
            } else {
                MusicDownloads.downloadAll(pending)
                scope.launch {
                    notify(getString(Res.string.music_detail_notice_download, pending.size))
                }
            }
        },
        downloadOne = { song ->
            if (dl.state.entry(song.videoId)?.status == MusicDownloadStatus.COMPLETE) {
                notify(downloadedText)
            } else {
                MusicDownloads.download(song)
                notify(downloadSongText)
            }
        }
    )
}

/**
 * The page More sheet's common rows: Shuffle, Radio, Add to queue, Add to playlist, Download all and,
 * when [onSearch] is given, Search. A page appends its own rows after these.
 */
@Composable
internal fun detailPageMoreItems(
    dl: DetailDownloads,
    onShuffle: () -> Unit,
    onRadio: () -> Unit,
    onQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onSearch: (() -> Unit)?,
): List<MoreSheetItem> = buildList {
    add(
        MoreSheetItem(
            Icons.Default.Shuffle,
            stringResource(Res.string.music_detail_shuffle),
            stringResource(Res.string.music_detail_shuffle_detail),
            onShuffle
        )
    )
    add(
        MoreSheetItem(
            Icons.Default.Radio,
            stringResource(Res.string.music_detail_radio),
            stringResource(Res.string.music_detail_radio_detail),
            onRadio
        )
    )
    add(
        MoreSheetItem(
            Icons.Default.QueueMusic,
            stringResource(Res.string.music_detail_queue),
            stringResource(Res.string.music_detail_queue_detail),
            onQueue
        )
    )
    add(
        MoreSheetItem(
            Icons.Default.PlaylistAdd,
            stringResource(Res.string.music_detail_add_playlist),
            stringResource(Res.string.music_detail_add_playlist_detail),
            onAddToPlaylist
        )
    )
    add(
        MoreSheetItem(
            if (dl.allDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
            stringResource(
                if (dl.allDownloaded) Res.string.music_detail_downloaded
                else Res.string.music_detail_download_all
            ),
            if (dl.allDownloaded) {
                stringResource(Res.string.music_detail_downloaded_detail)
            } else {
                stringResource(Res.string.music_detail_download_all_detail, dl.downloadable.size)
            },
            onDownload
        )
    )
    if (onSearch != null) {
        add(
            MoreSheetItem(
                Icons.Default.Search,
                stringResource(Res.string.music_detail_search_playlist),
                stringResource(Res.string.music_detail_search_playlist_detail),
                onSearch
            )
        )
    }
}

/**
 * One song's More sheet rows: Radio, Add to queue, Add to playlist, Download (only for a song not
 * yet on the device) and Go to artist (only when [onArtist] is given). [trailing] rows come last.
 */
@Composable
internal fun detailSongMoreItems(
    song: Song,
    downloads: MusicDownloadsState,
    onRadio: () -> Unit,
    onQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onArtist: (() -> Unit)?,
    trailing: List<MoreSheetItem> = emptyList(),
): List<MoreSheetItem> = buildList {
    add(
        MoreSheetItem(
            Icons.Default.Radio,
            stringResource(Res.string.music_detail_radio),
            stringResource(Res.string.music_detail_radio_song_detail),
            onRadio
        )
    )
    add(
        MoreSheetItem(
            Icons.Default.QueueMusic,
            stringResource(Res.string.music_detail_queue),
            stringResource(Res.string.music_detail_queue_detail),
            onQueue
        )
    )
    add(
        MoreSheetItem(
            Icons.Default.PlaylistAdd,
            stringResource(Res.string.music_detail_add_playlist),
            stringResource(Res.string.music_detail_add_playlist_song_detail),
            onAddToPlaylist
        )
    )
    if (song.localUri.isNullOrBlank() && song.videoId.isNotBlank() &&
        downloads.entry(song.videoId)?.status != MusicDownloadStatus.COMPLETE
    ) {
        add(
            MoreSheetItem(
                Icons.Default.Download,
                stringResource(Res.string.music_detail_download_song),
                stringResource(Res.string.music_detail_download_song_detail),
                onDownload
            )
        )
    }
    if (onArtist != null) {
        add(
            MoreSheetItem(
                Icons.Default.Person,
                stringResource(Res.string.music_detail_go_artist),
                stringResource(Res.string.music_detail_go_artist_detail, song.artist),
                onArtist
            )
        )
    }
    addAll(trailing)
}

/** The "Date added" style sort button with its menu, and (while searching) how many songs match. */
@Composable
internal fun DetailSortRow(
    activeSort: DetailSort,
    options: List<DetailSort>,
    onSelect: (DetailSort) -> Unit,
    matchText: String?,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    val sortTitle = stringResource(Res.string.music_detail_sort)
    val sortLabel = stringResource(activeSort.labelRes())
    Row(
        modifier.fillMaxWidth().padding(
            horizontal = if (true) 22.dp else 28.dp
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .semantics {
                        role = Role.Button
                        contentDescription = "$sortTitle, $sortLabel"
                    }
                    .clickable { menuOpen = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = sortLabel,
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MusicPalette.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.background(MusicPalette.surfaceRaised)
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(option.labelRes()),
                                color = if (option == activeSort) MusicPalette.accent else MusicPalette.text,
                                fontWeight = if (option == activeSort) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        onClick = {
                            onSelect(option)
                            menuOpen = false
                        }
                    )
                }
            }
        }
        if (matchText != null) {
            Spacer(Modifier.weight(1f))
            Text(text = matchText, color = MusicPalette.textMuted, fontSize = 13.sp)
        }
    }
}

/** Sheets live in their own window so they sit above the mini player, as the Music screen's overlays do. */
@Composable
internal fun DetailDialog(content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(Modifier.fillMaxSize()) { content() }
    }
}

/** The search box under a playlist's buttons. */
@Composable
internal fun DetailSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    focusPending: Boolean,
    onFocusHandled: () -> Unit,
    modifier: Modifier = Modifier
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(Res.string.music_detail_search_hint)
    val clearLabel = stringResource(Res.string.music_detail_search_clear)
    val closeLabel = stringResource(Res.string.music_detail_search_close)
    LaunchedEffect(focusPending) {
        if (focusPending) {
            runCatching { requester.requestFocus() }
            keyboard?.show()
            onFocusHandled()
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surfaceRaised)
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.Default.Search,
            contentDescription = null,
            tint = MusicPalette.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = hint,
                    color = MusicPalette.textMuted,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontFamily = MusicSans,
                    fontWeight = FontWeight.Medium
                ),
                cursorBrush = SolidColor(MusicPalette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
            )
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .semantics {
                    role = Role.Button
                    contentDescription = if (query.isEmpty()) closeLabel else clearLabel
                }
                .clickable { if (query.isEmpty()) onClose() else onQueryChange("") },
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

/**
 * A bottom sheet of the user's playlists, with "New playlist" on top. It rises on a spring, closes on
 * the dimmed area or Back, and cuts straight over with animations off. The list scrolls, which the
 * shared More sheet does not.
 */
@Composable
internal fun DetailPlaylistSheet(
    subtitle: String,
    playlists: List<StoredPlaylist>,
    onPick: (StoredPlaylist) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val scale = LocalMotionScale.current
    var shown by remember { mutableStateOf(false) }
    var sheetHeight by remember { mutableStateOf(0f) }
    val firstFocus = remember { FocusRequester() }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 380f),
        label = "detailPlaylistSheet"
    )
    LaunchedEffect(Unit) {
        shown = true
        delay(60)
        runCatching { firstFocus.requestFocus() }
    }
    fun close(afterwards: () -> Unit = {}) {
        scope.launch {
            shown = false
            delay(motionDuration(220, scale).toLong())
            afterwards()
            onDismiss()
        }
    }
    BackHandler { close() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { close() }
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { sheetHeight = it.height.toFloat() }
                .graphicsLayer { translationY = (1f - progress) * sheetHeight }
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(MusicPalette.surface)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 16.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MusicPalette.textMuted)
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(Res.string.music_detail_add_playlist),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = subtitle,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item(key = "new") {
                    DetailSheetRow(
                        icon = Icons.Default.Add,
                        title = stringResource(Res.string.music_detail_picker_new),
                        detail = stringResource(Res.string.music_detail_picker_new_detail),
                        modifier = Modifier.focusRequester(firstFocus),
                        onClick = { close { onCreate() } }
                    )
                }
                itemsIndexed(
                    items = playlists,
                    key = { _, playlist -> playlist.id }
                ) { _, playlist ->
                    DetailSheetRow(
                        icon = Icons.Default.PlaylistPlay,
                        title = playlist.name,
                        detail = stringResource(Res.string.music_detail_picker_count, playlist.songs.size),
                        onClick = { close { onPick(playlist) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailSheetRow(
    icon: ImageVector,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(16.dp))
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(shape)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(musicCorner(12.dp)))
                .background(MusicPalette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MusicPalette.text, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** What the header's extra buttons do; the screen above builds one and hands it down. */
private class DetailActions(
    val onShuffle: () -> Unit,
    val onRadio: () -> Unit,
    val onAddToPlaylist: () -> Unit,
    val onMore: () -> Unit,
    val onSearch: (() -> Unit)?,
    val searchActive: Boolean,
    val onArtistClick: (() -> Unit)?,
)

/** A pill on the TV header: an icon and a word, with the same focus look as the download pill. */
@Composable
private fun TvActionPill(
    icon: ImageVector,
    label: String,
    firstTrackFocus: FocusRequester,
    onClick: () -> Unit,
    active: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    focused -> MusicPalette.text
                    active -> MusicPalette.accentSoft
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(
                2.dp,
                when {
                    focused -> MusicPalette.text
                    active -> MusicPalette.accent.copy(alpha = 0.55f)
                    else -> MusicPalette.border
                },
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    runCatching { firstTrackFocus.requestFocus() }.isSuccess
                } else false
            }
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 22.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.accent
                else -> MusicPalette.text
            },
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = if (focused) MusicPalette.background else MusicPalette.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun MusicDetailHeader(
    state: MusicDetailState,
    meta: MusicDetailMeta,
    actions: DetailActions,
    playFocus: FocusRequester,
    firstTrackFocus: FocusRequester,
    downloadedCount: Int,
    downloadActive: Boolean,
    downloadProgress: Float,
    allDownloaded: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    statusInset: androidx.compose.ui.unit.Dp = 0.dp
) {
    var backFocused by remember { mutableStateOf(false) }
    var playFocused by remember { mutableStateOf(false) }
    var downloadFocused by remember { mutableStateOf(false) }
    val animatedDownloadProgress by animateFloatAsState(
        targetValue = downloadProgress.coerceIn(0f, 1f),
        animationSpec = tween(360),
        label = stringResource(Res.string.music_ui_musicdetaildownloadprogress)
    )

    val compact = true
    if (compact) {
        MusicDetailHeaderPhone(
            state = state,
            meta = meta,
            downloadActive = downloadActive,
            downloadProgress = animatedDownloadProgress,
            allDownloaded = allDownloaded,
            onBack = onBack,
            onPlay = onPlay,
            onDownload = onDownload,
            onShuffle = actions.onShuffle,
            onRadio = actions.onRadio,
            onAddToPlaylist = actions.onAddToPlaylist,
            onMore = actions.onMore,
            searchActive = actions.searchActive,
            onSearch = actions.onSearch,
            onArtistClick = actions.onArtistClick,
            statusInset = statusInset,
        )
        return
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (backFocused) Color.White else MusicPalette.surfaceRaised)
                    .border(
                        2.dp,
                        if (backFocused) Color.White else MusicPalette.border,
                        RoundedCornerShape(50)
                    )
                    .onFocusChanged { backFocused = it.isFocused }
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(Res.string.action_back),
                    tint = if (backFocused) MusicPalette.background else MusicPalette.text,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.size(14.dp))
            Text(
                text = when (state.type) {
                    BrowseType.ALBUM -> stringResource(Res.string.music_ui_album)
                    BrowseType.ARTIST -> stringResource(Res.string.music_ui_artist)
                    BrowseType.PLAYLIST -> stringResource(Res.string.music_ui_playlist)
                    BrowseType.OTHER -> "Music"
                }.uppercase(),
                color = MusicPalette.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(30.dp)
        ) {
            MusicArtwork(
                url = state.thumbnailUrl,
                modifier = Modifier.size(if (compact) 140.dp else 236.dp),
                cornerRadius = when {
                    state.type == BrowseType.ARTIST && compact -> 70.dp
                    state.type == BrowseType.ARTIST -> 118.dp
                    else -> 16.dp
                },
                iconSize = if (compact) 36.dp else 54.dp,
                artworkPx = 1080
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.title,
                    color = MusicPalette.text,
                    fontFamily = MusicDisplay,
                    fontSize = if (compact) 28.sp else 40.sp,
                    lineHeight = if (compact) 30.sp else 45.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val detailSubtitle = state.subtitle.withoutMusicServiceBrand()
                if (detailSubtitle.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = detailSubtitle,
                        color = MusicPalette.textSecondary,
                        fontSize = if (compact) 13.sp else 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.songs.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${state.songs.size} track" + if (state.songs.size == 1) "" else "s",
                        color = MusicPalette.textMuted,
                        fontSize = if (compact) 11.sp else 13.sp
                    )
                }
                Spacer(Modifier.height(if (compact) 12.dp else 22.dp))
                Row(
                    if (compact) {
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (playFocused) MusicPalette.text else MusicPalette.accent
                            )
                            .border(
                                2.dp,
                                if (playFocused) MusicPalette.text else Color.Transparent,
                                RoundedCornerShape(50)
                            )
                            .focusRequester(playFocus)
                            .onFocusChanged { playFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    event.key == Key.DirectionDown
                                ) {
                                    runCatching { firstTrackFocus.requestFocus() }.isSuccess
                                } else false
                            }
                            .clickable(onClick = onPlay)
                            .padding(horizontal = 24.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = if (playFocused) MusicPalette.background else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(Res.string.action_play),
                            color = if (playFocused) MusicPalette.background else Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (state.songs.isNotEmpty()) {
                        TvActionPill(
                            icon = Icons.Default.Shuffle,
                            label = stringResource(Res.string.music_detail_shuffle),
                            firstTrackFocus = firstTrackFocus,
                            onClick = actions.onShuffle
                        )
                        TvActionPill(
                            icon = Icons.Default.Radio,
                            label = stringResource(Res.string.music_detail_radio),
                            firstTrackFocus = firstTrackFocus,
                            onClick = actions.onRadio
                        )
                        TvActionPill(
                            icon = Icons.Default.PlaylistAdd,
                            label = stringResource(Res.string.music_detail_add_playlist),
                            firstTrackFocus = firstTrackFocus,
                            onClick = actions.onAddToPlaylist
                        )
                        if (actions.onSearch != null) {
                            TvActionPill(
                                icon = Icons.Default.Search,
                                label = stringResource(Res.string.music_detail_search_playlist),
                                firstTrackFocus = firstTrackFocus,
                                onClick = actions.onSearch,
                                active = actions.searchActive
                            )
                        }
                        TvActionPill(
                            icon = Icons.Default.MoreHoriz,
                            label = stringResource(Res.string.music_detail_more_title),
                            firstTrackFocus = firstTrackFocus,
                            onClick = actions.onMore
                        )
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                when {
                                    allDownloaded -> MusicPalette.accentSoft
                                    downloadFocused -> MusicPalette.text
                                    else -> MusicPalette.surfaceRaised
                                }
                            )
                            .border(
                                2.dp,
                                when {
                                    downloadFocused -> MusicPalette.text
                                    allDownloaded -> MusicPalette.accent.copy(alpha = 0.55f)
                                    else -> MusicPalette.border
                                },
                                RoundedCornerShape(50)
                            )
                            .onFocusChanged { downloadFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    event.key == Key.DirectionDown
                                ) {
                                    runCatching { firstTrackFocus.requestFocus() }.isSuccess
                                } else false
                            }
                            .clickable(onClick = onDownload)
                    ) {
                        if (downloadActive || allDownloaded) {
                            Box(Modifier.matchParentSize().clip(RoundedCornerShape(50))) {
                                Box(
                                    Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(animatedDownloadProgress)
                                        .background(
                                            when {
                                                allDownloaded ->
                                                    MusicPalette.accent.copy(alpha = 0.30f)
                                                downloadFocused ->
                                                    MusicPalette.accent.copy(alpha = 0.55f)
                                                else ->
                                                    MusicPalette.accent.copy(alpha = 0.35f)
                                            }
                                        )
                                )
                            }
                        }
                        Row(
                            Modifier.padding(horizontal = 22.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                if (allDownloaded) Icons.Default.DownloadDone
                                else Icons.Default.Download,
                                contentDescription = null,
                                tint = when {
                                    downloadFocused -> MusicPalette.background
                                    allDownloaded -> MusicPalette.accent
                                    else -> MusicPalette.text
                                },
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = when {
                                    allDownloaded -> "Downloaded"
                                    downloadActive -> {
                                        val percent = (downloadProgress * 100).roundToInt()
                                        if (percent > 0) {
                                            "Downloading $percent%"
                                        } else {
                                            stringResource(Res.string.music_ui_preparing)
                                        }
                                    }
                                    downloadedCount > 0 -> tr("Download rest")
                                    else -> tr("Download all")
                                },
                                color = when {
                                    downloadFocused -> MusicPalette.background
                                    allDownloaded -> MusicPalette.accent
                                    else -> MusicPalette.text
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
