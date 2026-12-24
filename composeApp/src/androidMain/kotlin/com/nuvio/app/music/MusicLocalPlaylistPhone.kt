package com.nuvio.app.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import kotlin.random.Random
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The phone page of one of the user's own playlists. It is the album/playlist page of
 * [MusicDetailScreen] (cover, title, round actions, search, sort, song rows with a More button) with
 * what only a local playlist can do added: rename, delete (after a confirmation), take a song out, move
 * a song up or down, and sort by the time songs were added.
 *
 * The page reads the playlist live from [MusicLibrary], so a rename, a move or a removal shows at once;
 * [playlist] is only the one to open (and the fallback if the library no longer holds it).
 *
 * [onPlay] plays an exact list from a position and opens the player. The page passes the songs as the
 * person sees them (searched or sorted), so what plays matches the list on screen.
 * [onOpenNowPlaying] opens the player once a radio has started.
 * [onArtistClick] opens an artist page from a name and, when known, a browse id; without it the
 * "Go to artist" row is left out.
 */
@Composable
internal fun MusicLocalPlaylistPhone(
    playlist: StoredPlaylist,
    onBack: () -> Unit,
    onPlay: (songs: List<Song>, startIndex: Int) -> Unit,
    onDelete: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: ((name: String, artistId: String?) -> Unit)? = null,
) {
    val playback by MusicPlayer.state.collectAsState()
    val library by MusicLibrary.playlists.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val live = library.firstOrNull { it.id == playlist.id } ?: playlist
    val songs = remember(live.songs) { live.songs.map { it.toSong() } }
    val state = remember(live.id, live.name, songs) {
        MusicDetailState(
            open = true,
            browseId = "local:playlist:${live.id}",
            title = live.name,
            thumbnailUrl = songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
            type = BrowseType.PLAYLIST,
            songs = songs
        )
    }
    val meta = rememberMusicDetailMeta(state)
    val dl = rememberDetailDownloads(songs)
    val downloadProgress by animateFloatAsState(
        targetValue = dl.progress.coerceIn(0f, 1f),
        animationSpec = motionTween(360),
        label = "localPlaylistDownload"
    )

    var searchOpen by remember { mutableStateOf(false) }
    var searchFocusPending by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(DetailSort.DEFAULT) }
    var pageMoreOpen by remember { mutableStateOf(false) }
    var rowMore by remember { mutableStateOf<IndexedValue<Song>?>(null) }
    var pickerSongs by remember { mutableStateOf<List<Song>?>(null) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var notice by rememberDetailNotice()

    // Date added needs at least one song with a known add time.
    val addedAt = remember(live.songs) { live.addedAtByVideoId() }
    val canSortByDate = addedAt.isNotEmpty()
    val activeSort = if (sort == DetailSort.DATE_ADDED && !canSortByDate) DetailSort.DEFAULT else sort

    val visible = remember(songs, query, activeSort, addedAt) {
        val needle = query.trim()
        val indexed = songs.withIndex().toList()
        val filtered = if (needle.isEmpty()) {
            indexed
        } else {
            indexed.filter { (_, song) ->
                song.title.contains(needle, ignoreCase = true) ||
                    song.artist.contains(needle, ignoreCase = true) ||
                    song.albumName?.contains(needle, ignoreCase = true) == true
            }
        }
        orderDetailSongs(filtered, activeSort, addedAt)
    }
    // Moving a song only makes sense while the list shows the playlist's own order.
    val canReorder = query.isBlank() && activeSort == DetailSort.DEFAULT

    val playVisible: (Int) -> Unit = { position ->
        if (position in visible.indices) onPlay(visible.map { it.value }, position)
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
    val removedText = stringResource(Res.string.music_local_notice_removed, live.name)

    val toggleSearch: () -> Unit = {
        if (searchOpen) {
            searchOpen = false
            query = ""
        } else {
            searchOpen = true
            searchFocusPending = true
        }
    }
    val moveSong: (Int, Int) -> Unit = { from, to ->
        if (MusicLibrary.moveInPlaylist(live.id, from, to)) {
            scope.launch { notice = getString(Res.string.music_local_notice_moved, to + 1) }
        }
    }
    val radioSeed = songs.firstOrNull { it.videoId.isNotBlank() }
    val phone = isPhoneScreen()

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            // The cover's colour washes behind the page, as on the album and playlist pages.
            modifier = Modifier.fillMaxSize().songWash(state.thumbnailUrl),
            contentPadding = PaddingValues(top = 0.dp, bottom = 24.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "local-header") {
                MusicDetailHeaderPhone(
                    state = state,
                    meta = meta,
                    downloadActive = dl.active,
                    downloadProgress = downloadProgress,
                    allDownloaded = dl.allDownloaded,
                    onBack = onBack,
                    onPlay = { playVisible(0) },
                    onDownload = downloadAll,
                    onShuffle = shuffle,
                    onRadio = { startRadio(radioSeed) },
                    onAddToPlaylist = { pickerSongs = dl.downloadable },
                    onMore = { pageMoreOpen = true },
                    searchActive = searchOpen,
                    onSearch = toggleSearch,
                    moreWhenEmpty = true,
                )
            }
            if (songs.isEmpty()) {
                item(key = "local-empty") {
                    MusicEmptyState(
                        title = stringResource(Res.string.music_ui_no_songs_yet),
                        message = stringResource(Res.string.music_ui_add_songs_from_now_playing_playlist),
                        modifier = Modifier.fillMaxWidth().height(280.dp)
                    )
                }
            } else {
                if (searchOpen) {
                    item(key = "local-search") {
                        DetailSearchField(
                            query = query,
                            onQueryChange = { query = it },
                            onClose = {
                                searchOpen = false
                                query = ""
                            },
                            focusPending = searchFocusPending,
                            onFocusHandled = { searchFocusPending = false },
                            modifier = Modifier.padding(horizontal = if (phone) 20.dp else 26.dp)
                        )
                    }
                }
                item(key = "local-sort") {
                    DetailSortRow(
                        activeSort = activeSort,
                        options = availableDetailSorts(canSortByDate),
                        onSelect = { sort = it },
                        matchText = if (query.isNotBlank()) {
                            stringResource(Res.string.music_detail_matches, visible.size, songs.size)
                        } else {
                            null
                        }
                    )
                }
                if (visible.isEmpty()) {
                    item(key = "local-no-matches") {
                        Text(
                            text = stringResource(Res.string.music_detail_no_matches, query.trim()),
                            color = MusicPalette.textSecondary,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp)
                        )
                    }
                } else {
                    itemsIndexed(
                        items = visible,
                        key = { _, entry -> "${entry.value.videoId}#${entry.index}" }
                    ) { position, entry ->
                        val song = entry.value
                        MusicTrackRow(
                            song = song,
                            index = position,
                            isCurrent = playback.song?.videoId == song.videoId,
                            isPlaying = playback.isPlaying && playback.song?.videoId == song.videoId,
                            onClick = { playVisible(position) },
                            onMore = { rowMore = entry },
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }
            }
        }

        notice?.let { text ->
            DetailNoticeToast(text, Modifier.align(Alignment.BottomCenter))
        }
    }

    // The page's More sheet: the shared rows, then Rename and Delete.
    if (pageMoreOpen) {
        val items = detailPageMoreItems(
            dl = dl,
            onShuffle = shuffle,
            onRadio = { startRadio(radioSeed) },
            onQueue = { addToQueue(visible.map { it.value }) },
            onAddToPlaylist = { pickerSongs = dl.downloadable },
            onDownload = downloadAll,
            onSearch = {
                searchOpen = true
                searchFocusPending = true
            }
        ) + listOf(
            MoreSheetItem(
                Icons.Default.Edit,
                stringResource(Res.string.music_local_rename),
                stringResource(Res.string.music_local_rename_detail)
            ) { renameOpen = true },
            MoreSheetItem(
                Icons.Default.Delete,
                stringResource(Res.string.music_ui_delete_playlist),
                stringResource(Res.string.music_local_delete_detail)
            ) { deleteOpen = true }
        )
        DetailDialog {
            MusicMoreSheet(
                title = stringResource(Res.string.music_detail_more_title),
                subtitle = live.name,
                items = items,
                onDismiss = { pageMoreOpen = false }
            )
        }
    }

    // One song's More sheet: the shared rows, then Move up, Move down and Remove from playlist.
    rowMore?.let { entry ->
        val song = entry.value
        val at = entry.index
        val trailing = buildList {
            if (canReorder && at > 0) {
                add(
                    MoreSheetItem(
                        Icons.Default.KeyboardArrowUp,
                        stringResource(Res.string.music_local_move_up),
                        stringResource(Res.string.music_local_move_up_detail)
                    ) { moveSong(at, at - 1) }
                )
            }
            if (canReorder && at < songs.lastIndex) {
                add(
                    MoreSheetItem(
                        Icons.Default.KeyboardArrowDown,
                        stringResource(Res.string.music_local_move_down),
                        stringResource(Res.string.music_local_move_down_detail)
                    ) { moveSong(at, at + 1) }
                )
            }
            add(
                MoreSheetItem(
                    Icons.Default.Delete,
                    stringResource(Res.string.music_local_remove),
                    stringResource(Res.string.music_local_remove_detail)
                ) {
                    MusicLibrary.removeFromPlaylist(live.id, song.videoId)
                    notice = removedText
                }
            )
        }
        val items = detailSongMoreItems(
            song = song,
            downloads = dl.state,
            onRadio = { startRadio(song) },
            onQueue = { addToQueue(listOf(song)) },
            onAddToPlaylist = { pickerSongs = listOf(song) },
            onDownload = { downloadOne(song) },
            onArtist = if (onArtistClick != null && song.artist.isNotBlank()) {
                { onArtistClick(song.artist, song.artistId ?: song.artists.firstOrNull()?.browseId) }
            } else {
                null
            },
            trailing = trailing
        )
        DetailDialog {
            MusicMoreSheet(
                title = song.title,
                subtitle = song.artist.withoutChannelHandles(),
                items = items,
                onDismiss = { rowMore = null }
            )
        }
    }

    // Choosing another playlist for the songs in [pickerSongs].
    pickerSongs?.let { picked ->
        DetailDialog {
            DetailPlaylistSheet(
                subtitle = if (picked.size == 1) picked.first().title else live.name,
                playlists = library.filter { it.id != live.id },
                onPick = { target ->
                    val added = picked.count { MusicLibrary.addToPlaylist(target.id, it) }
                    scope.launch {
                        notice = getString(
                            if (added > 0) Res.string.music_detail_notice_playlist
                            else Res.string.music_detail_notice_playlist_already,
                            target.name
                        )
                    }
                },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    picked.forEach { MusicLibrary.addToPlaylist(created.id, it) }
                    scope.launch {
                        notice = getString(Res.string.music_detail_notice_playlist, created.name)
                    }
                },
                onDismiss = { pickerSongs = null }
            )
        }
    }

    if (renameOpen) {
        RenamePlaylistDialog(
            currentName = live.name,
            onSave = { name ->
                renameOpen = false
                MusicLibrary.renamePlaylist(live.id, name)
                scope.launch {
                    notice = getString(Res.string.music_local_notice_renamed, name.trim())
                }
            },
            onDismiss = { renameOpen = false }
        )
    }

    if (deleteOpen) {
        DeletePlaylistDialog(
            name = live.name,
            onConfirm = {
                deleteOpen = false
                onDelete()
            },
            onDismiss = { deleteOpen = false }
        )
    }
}

/** Asks for a new name. Save stays off while the name is blank. */
@Composable
private fun RenamePlaylistDialog(
    currentName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var field by remember { mutableStateOf(TextFieldValue(currentName, TextRange(0, currentName.length))) }
    val requester = remember { FocusRequester() }
    val canSave = field.text.isNotBlank()
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MusicPalette.surface,
        titleContentColor = MusicPalette.text,
        textContentColor = MusicPalette.textSecondary,
        title = {
            Text(
                text = stringResource(Res.string.music_local_rename),
                fontFamily = MusicDisplay,
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .focusRequester(requester),
                placeholder = { Text(stringResource(Res.string.music_local_rename_hint)) },
                textStyle = TextStyle(color = MusicPalette.text, fontSize = 16.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = MusicPalette.text,
                    unfocusedTextColor = MusicPalette.text,
                    focusedBorderColor = MusicPalette.accent,
                    unfocusedBorderColor = MusicPalette.border,
                    cursorColor = MusicPalette.accent,
                    focusedPlaceholderColor = MusicPalette.textMuted,
                    unfocusedPlaceholderColor = MusicPalette.textMuted,
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(field.text) })
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(field.text) },
                enabled = canSave,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MusicPalette.accent)
            ) { Text(stringResource(Res.string.action_save), fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MusicPalette.textSecondary)
            ) { Text(stringResource(Res.string.action_cancel)) }
        }
    )
}

/** Confirms deleting the playlist; nothing is deleted until the person taps Delete. */
@Composable
internal fun DeletePlaylistDialog(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MusicPalette.surface,
        titleContentColor = MusicPalette.text,
        textContentColor = MusicPalette.textSecondary,
        title = {
            Text(
                text = stringResource(Res.string.music_local_delete_title, name),
                fontFamily = MusicDisplay,
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = { Text(stringResource(Res.string.music_local_delete_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MusicPalette.error)
            ) { Text(stringResource(Res.string.action_delete), fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MusicPalette.textSecondary)
            ) { Text(stringResource(Res.string.action_cancel)) }
        }
    )
}
