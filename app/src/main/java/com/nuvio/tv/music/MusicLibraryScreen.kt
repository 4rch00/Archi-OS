package com.nuvio.tv.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song

private enum class LibraryFilter(@androidx.annotation.StringRes val labelRes: Int) {
    LIKED(R.string.music_p2_liked_songs),
    PLAYLISTS(R.string.music_section_playlists),
    ALBUMS(R.string.music_lib_saved_albums),
    ARTISTS(R.string.music_library_followed_artists),
    RECENTS(R.string.music_section_recently_played),
    DOWNLOADS(R.string.music_downloads_title)
}

/**
 * Library as the mockup draws it: a list of what you keep on the left (liked songs, playlists,
 * followed artists, recent plays, downloads), and the chosen one filling the right.
 */
@Composable
internal fun MusicLibraryScreen(
    liked: List<Song>,
    recents: List<Song>,
    playlists: List<StoredPlaylist>,
    accountName: String?,
    accountLiked: List<Song>,
    accountLists: List<MusicAccountPlaylist>,
    accountArtists: List<MusicAccountArtist>,
    accountLoading: Boolean,
    onRefreshAccount: () -> Unit,
    onSignIn: () -> Unit,
    onManageAccount: () -> Unit,
    onPlayAccountLiked: (Int) -> Unit,
    onOpenAccountPlaylist: (MusicAccountPlaylist) -> Unit,
    onOpenAccountArtist: (MusicAccountArtist) -> Unit,
    onOpenSavedAlbum: (SavedAlbum) -> Unit,
    onCreatePlaylist: () -> Unit,
    onPlayLiked: (Int) -> Unit,
    onPlayRecents: (Int) -> Unit,
    onOpenPlaylist: (StoredPlaylist) -> Unit,
    onOpenDownloads: () -> Unit,
    onPlayDownloaded: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val playback by MusicPlayer.stableState.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    var filter by remember { mutableStateOf(LibraryFilter.LIKED) }
    var showStats by remember { mutableStateOf(false) }
    if (showStats) {
        val known = remember(recents, liked, accountLiked) {
            knownHomeSongs(recents, liked, accountLiked)
        }
        MusicStatsPage(
            known = known,
            onPlay = { songs, index -> MusicPlayer.playQueue(songs, index) },
            onClose = { showStats = false }
        )
    }
    val contentState = rememberLazyListState()
    var washSeed by remember { mutableStateOf<String?>(null) }
    StageWashEffect(filter) { washSeed }

    val completedDownloads = remember(downloads.completed, dislikedKeys) {
        downloads.completed.filterNot { it.song.isDisliked(dislikedKeys) }
    }
    val activeDownloads = remember(downloads.active, dislikedKeys) {
        downloads.active.filterNot { it.song.isDisliked(dislikedKeys) }
    }
    val startingDownloads = remember(downloads.starting, dislikedKeys) {
        downloads.starting.values.count { !it.isDisliked(dislikedKeys) }
    }
    val downloadedSongs = remember(completedDownloads) { completedDownloads.map { it.song } }
    val downloadedBytes = remember(completedDownloads) { completedDownloads.sumOf { it.totalBytes } }
    val savedAlbums by MusicSaved.albums.collectAsState()
    // The account's albums come in the same feed as its playlists.
    val (accountAlbumLists, accountPlaylists) = remember(accountLists) {
        accountLists.partition { it.id.startsWith(MusicSaved.ALBUM_PREFIX) }
    }
    val accountAlbums = remember(accountAlbumLists, savedAlbums) {
        val ids = savedAlbums.mapNotNullTo(HashSet()) { it.playlistId }
        val titles = savedAlbums.mapTo(HashSet()) { it.title.lowercase() }
        accountAlbumLists.filterNot { it.id in ids || it.title.lowercase() in titles }
    }
    val likedCount = liked.size + accountLiked.size
    val playlistCount = playlists.size + accountPlaylists.size
    val signedIn = accountName != null
    val currentId = playback.song?.videoId
    val onWash: (String?) -> Unit = { washSeed = it }

    LaunchedEffect(filter) {
        washSeed = null
        runCatching { contentState.scrollToItem(0) }
    }

    Row(
        modifier
            .fillMaxSize()
            .padding(start = StageFrameX, end = StageFrameX, top = 20.mpx),
        horizontalArrangement = Arrangement.spacedBy(40.mpx)
    ) {
        Column(
            Modifier
                .width(420.mpx)
                .fillMaxHeight()
                .padding(top = 6.mpx),
            verticalArrangement = Arrangement.spacedBy(6.mpx)
        ) {
            LibraryFilter.entries.forEach { entry ->
                StageSideItem(
                    label = stringResource(entry.labelRes),
                    count = when (entry) {
                        LibraryFilter.LIKED -> likedCount
                        LibraryFilter.PLAYLISTS -> playlistCount
                        LibraryFilter.ALBUMS -> savedAlbums.size + accountAlbums.size
                        LibraryFilter.ARTISTS -> accountArtists.size
                        LibraryFilter.RECENTS -> recents.size
                        LibraryFilter.DOWNLOADS -> completedDownloads.size
                    },
                    selected = filter == entry,
                    onClick = { filter = entry }
                )
            }
            Spacer(Modifier.height(14.mpx))
            StageButton(
                label = stringResource(R.string.music_action_new_playlist),
                icon = Icons.Default.Add,
                onClick = onCreatePlaylist
            )
            StageButton(
                label = stringResource(R.string.music_stats_button),
                icon = Icons.Default.BarChart,
                onClick = { showStats = true }
            )
        }

        Column(Modifier.weight(1f).fillMaxHeight()) {
            val hasBar = signedIn || filter == LibraryFilter.DOWNLOADS ||
                (filter == LibraryFilter.LIKED && likedCount > 0) ||
                (filter == LibraryFilter.RECENTS && recents.isNotEmpty())
            if (hasBar) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 4.mpx, bottom = 16.mpx),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.mpx)
                ) {
                    when (filter) {
                        LibraryFilter.LIKED -> if (likedCount > 0) {
                            val useAccount = accountLiked.isNotEmpty()
                            val size = if (useAccount) accountLiked.size else liked.size
                            val play: (Int) -> Unit = if (useAccount) onPlayAccountLiked else onPlayLiked
                            StageButton(
                                label = stringResource(R.string.music_action_play_all),
                                icon = Icons.Default.PlayArrow,
                                primary = true,
                                onClick = { play(0) }
                            )
                            if (size > 1) {
                                StageButton(
                                    label = stringResource(R.string.music_p2_shuffle),
                                    icon = Icons.Default.Shuffle,
                                    onClick = {
                                        // Shuffle mode first, so the whole list is mixed, not just where it starts.
                                        MusicPlayer.setShuffle(true)
                                        play((0 until size).random())
                                    }
                                )
                            }
                        }
                        LibraryFilter.RECENTS -> if (recents.isNotEmpty()) {
                            StageButton(
                                label = stringResource(R.string.music_action_play_all),
                                icon = Icons.Default.PlayArrow,
                                primary = true,
                                onClick = { onPlayRecents(0) }
                            )
                            if (recents.size > 1) {
                                StageButton(
                                    label = stringResource(R.string.music_p2_shuffle),
                                    icon = Icons.Default.Shuffle,
                                    onClick = {
                                        MusicPlayer.setShuffle(true)
                                        onPlayRecents(recents.indices.random())
                                    }
                                )
                            }
                        }
                        LibraryFilter.DOWNLOADS -> {
                            StageButton(
                                label = stringResource(R.string.music_action_open_downloads),
                                icon = Icons.Default.Download,
                                primary = true,
                                onClick = onOpenDownloads
                            )
                            if (downloadedSongs.isNotEmpty()) {
                                StageButton(
                                    label = stringResource(R.string.music_action_play_all),
                                    icon = Icons.Default.PlayArrow,
                                    onClick = { onPlayDownloaded(downloadedSongs, 0) }
                                )
                            }
                        }
                        else -> Unit
                    }
                    if (signedIn) {
                        StageButton(
                            label = stringResource(
                                if (accountLoading) R.string.music_stage_syncing else R.string.music_stage_sync
                            ),
                            icon = Icons.Default.Refresh,
                            onClick = onRefreshAccount
                        )
                    }
                    val note = when {
                        filter == LibraryFilter.DOWNLOADS && downloadedSongs.isNotEmpty() ->
                            stringResource(R.string.music_stage_songs_count, downloadedSongs.size) +
                                " · " + formatDownloadBytes(downloadedBytes)
                        filter == LibraryFilter.DOWNLOADS &&
                            activeDownloads.size + startingDownloads > 0 ->
                            "${activeDownloads.size + startingDownloads} downloading"
                        signedIn -> accountName
                        else -> null
                    }
                    if (note != null) {
                        Text(
                            text = note,
                            color = StageInk2,
                            fontSize = 24.msp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.mpx)
                        )
                    }
                }
            }

            LazyColumn(
                state = contentState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .stageFadeMask(top = 14.mpx),
                contentPadding = PaddingValues(start = 20.mpx, end = 20.mpx, top = 4.mpx, bottom = 80.mpx)
            ) {
                when (filter) {
                    LibraryFilter.LIKED -> when {
                        likedCount == 0 && signedIn && accountLoading -> item(key = "liked-loading") {
                            LibraryNote(stringResource(R.string.music_p2_loading_your_youtube_music_likes))
                        }
                        likedCount == 0 -> item(key = "liked-empty") {
                            StageEmpty(
                                icon = Icons.Default.Favorite,
                                title = stringResource(R.string.music_stage_empty_liked_title),
                                message = stringResource(R.string.music_p2_songs_you_like_heart)
                            ) {
                                if (!signedIn) {
                                    StageButton(
                                        label = stringResource(R.string.music_account_sign_in),
                                        icon = Icons.Default.AccountCircle,
                                        primary = true,
                                        onClick = onSignIn
                                    )
                                }
                            }
                        }
                        else -> {
                            if (accountLiked.isNotEmpty()) {
                                if (liked.isNotEmpty()) {
                                    item(key = "liked-account-label") {
                                        StageRowLabel(
                                            title = stringResource(R.string.music_section_liked_youtube),
                                            subtitle = accountLiked.size.toString(),
                                            inset = 0.dp
                                        )
                                    }
                                }
                                stageTwoColumnItems("liked-account", accountLiked) { index, song ->
                                    LibrarySong(song, song.videoId == currentId, onWash) { onPlayAccountLiked(index) }
                                }
                            }
                            if (liked.isNotEmpty()) {
                                if (accountLiked.isNotEmpty()) {
                                    item(key = "liked-local-label") {
                                        StageRowLabel(
                                            title = stringResource(R.string.music_p2_liked_on_this_device),
                                            subtitle = liked.size.toString(),
                                            inset = 0.dp
                                        )
                                    }
                                }
                                stageTwoColumnItems("liked-local", liked) { index, song ->
                                    LibrarySong(song, song.videoId == currentId, onWash) { onPlayLiked(index) }
                                }
                            }
                        }
                    }

                    LibraryFilter.PLAYLISTS -> if (playlistCount == 0) {
                        item(key = "playlists-empty") {
                            StageEmpty(
                                icon = Icons.Default.PlaylistPlay,
                                title = stringResource(R.string.music_stage_empty_playlists_title),
                                message = stringResource(R.string.music_p2_create_a_playlist_then_add)
                            ) {
                                StageButton(
                                    label = stringResource(R.string.music_action_new_playlist),
                                    icon = Icons.Default.Add,
                                    primary = true,
                                    onClick = onCreatePlaylist
                                )
                            }
                        }
                    } else {
                        if (accountPlaylists.isNotEmpty()) {
                            if (playlists.isNotEmpty()) {
                                item(key = "playlists-account-label") {
                                    StageRowLabel(
                                        title = stringResource(R.string.music_section_from_youtube),
                                        subtitle = accountPlaylists.size.toString(),
                                        inset = 0.dp
                                    )
                                }
                            }
                            stageGridItems("playlists-account", accountPlaylists) { _, playlist ->
                                StageCard(
                                    title = playlist.title,
                                    subtitle = playlist.count?.let {
                                        stringResource(R.string.music_stage_songs_count, it)
                                    } ?: stringResource(R.string.music_p2_music_playlist),
                                    artUrl = playlist.thumbnailUrl,
                                    menuItem = playlist.toShelfItem(),
                                    onFocus = { washSeed = playlist.thumbnailUrl },
                                    onClick = { onOpenAccountPlaylist(playlist) }
                                )
                            }
                        }
                        if (playlists.isNotEmpty()) {
                            if (accountPlaylists.isNotEmpty()) {
                                item(key = "playlists-local-label") {
                                    StageRowLabel(
                                        title = stringResource(R.string.music_section_on_this_device),
                                        subtitle = playlists.size.toString(),
                                        inset = 0.dp
                                    )
                                }
                            }
                            stageGridItems("playlists-local", playlists) { _, playlist ->
                                val art = playlist.songs.firstOrNull()?.thumbnailUrl
                                StageCard(
                                    title = playlist.name,
                                    subtitle = pluralStringResource(
                                        R.plurals.music_track_count,
                                        playlist.songs.size,
                                        playlist.songs.size
                                    ),
                                    artUrl = art,
                                    menuSongs = playlist.songs.map { it.toSong() },
                                    menuOpensPage = true,
                                    onFocus = { washSeed = art },
                                    onClick = { onOpenPlaylist(playlist) }
                                )
                            }
                        }
                    }

                    LibraryFilter.ALBUMS -> if (savedAlbums.isEmpty() && accountAlbums.isEmpty()) {
                        item(key = "albums-empty") {
                            StageEmpty(
                                icon = Icons.Default.Album,
                                title = stringResource(R.string.music_lib_albums_empty_title),
                                message = stringResource(R.string.music_lib_albums_empty)
                            )
                        }
                    } else {
                        stageGridItems("albums-saved", savedAlbums) { _, album ->
                            StageCard(
                                title = album.title,
                                subtitle = album.artist,
                                artUrl = album.thumbnailUrl,
                                menuItem = album.toShelfItem(),
                                onFocus = { washSeed = album.thumbnailUrl },
                                onClick = { onOpenSavedAlbum(album) }
                            )
                        }
                        stageGridItems("albums-account", accountAlbums) { _, album ->
                            StageCard(
                                title = album.title,
                                subtitle = stringResource(R.string.music_p2_album),
                                artUrl = album.thumbnailUrl,
                                menuItem = album.toShelfItem(),
                                onFocus = { washSeed = album.thumbnailUrl },
                                onClick = { onOpenAccountPlaylist(album) }
                            )
                        }
                    }

                    LibraryFilter.ARTISTS -> when {
                        !signedIn -> item(key = "artists-signin") {
                            StageEmpty(
                                icon = Icons.Default.AccountCircle,
                                title = stringResource(R.string.music_stage_empty_artists_signin_title),
                                message = stringResource(R.string.music_p2_sign_in_to_youtube_music)
                            ) {
                                StageButton(
                                    label = stringResource(R.string.music_account_sign_in),
                                    icon = Icons.Default.AccountCircle,
                                    primary = true,
                                    onClick = onSignIn
                                )
                            }
                        }
                        accountArtists.isEmpty() -> item(key = "artists-empty") {
                            if (accountLoading) {
                                LibraryNote(stringResource(R.string.music_stage_syncing))
                            } else {
                                StageEmpty(
                                    icon = Icons.Default.Person,
                                    title = stringResource(R.string.music_stage_empty_artists_title),
                                    message = stringResource(R.string.music_library_followed_artists_empty)
                                )
                            }
                        }
                        else -> stageGridItems("artists", accountArtists) { _, artist ->
                            StageCard(
                                title = artist.name,
                                subtitle = stringResource(R.string.music_p2_artist),
                                artUrl = artist.thumbnailUrl,
                                round = true,
                                menuItem = artist.toShelfItem(),
                                onFocus = { washSeed = artist.thumbnailUrl },
                                onClick = { onOpenAccountArtist(artist) }
                            )
                        }
                    }

                    LibraryFilter.RECENTS -> if (recents.isEmpty()) {
                        item(key = "recents-empty") {
                            StageEmpty(
                                icon = Icons.Default.Schedule,
                                title = stringResource(R.string.music_stage_empty_recents_title),
                                message = stringResource(R.string.music_p2_tracks_you_play_will_appear)
                            )
                        }
                    } else {
                        stageTwoColumnItems("recents", recents) { index, song ->
                            LibrarySong(song, song.videoId == currentId, onWash) { onPlayRecents(index) }
                        }
                    }

                    LibraryFilter.DOWNLOADS -> if (downloadedSongs.isEmpty()) {
                        item(key = "downloads-empty") {
                            StageEmpty(
                                icon = Icons.Default.Download,
                                title = stringResource(R.string.music_stage_empty_downloads_title),
                                message = stringResource(R.string.music_p2_save_albums_and_playlists_for)
                            )
                        }
                    } else {
                        stageTwoColumnItems("downloads", downloadedSongs) { index, song ->
                            LibrarySong(song, song.videoId == currentId, onWash) {
                                onPlayDownloaded(downloadedSongs, index)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrarySong(
    song: Song,
    playing: Boolean,
    onWash: (String?) -> Unit,
    onClick: () -> Unit
) {
    StageTrackRow(
        title = song.title,
        artist = song.artist,
        artUrl = song.thumbnailUrl,
        right = song.durationText,
        playing = playing,
        menuSong = song,
        onFocus = { onWash(song.thumbnailUrl) },
        onClick = onClick
    )
}

@Composable
private fun LibraryNote(text: String) {
    Text(
        text = text,
        color = StageInk3,
        fontSize = 26.msp,
        modifier = Modifier.padding(horizontal = 4.mpx, vertical = 24.mpx)
    )
}

/** One entry of the left-hand list: tinted when it is the open one, white when focused. */
@Composable
internal fun StageSideItem(
    label: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, tween(140), label = "stageSideScale")
    Row(
        modifier
            .fillMaxWidth()
            .height(76.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(18.mpx))
            .background(
                when {
                    focused -> Color.White
                    selected -> StageCur
                    else -> Color.Transparent
                }
            )
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 29.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = !focused,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).stageMarquee(focused)
        )
        if (count > 0) {
            Text(
                text = count.toString(),
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk2,
                fontSize = 25.msp,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun LibraryActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .stageRaised(focused, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = if (focused) MusicPalette.background else MusicPalette.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun MusicLocalPlaylistScreen(
    playlist: StoredPlaylist,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var renaming by remember(playlist.id) { mutableStateOf(false) }
    var deleting by remember(playlist.id) { mutableStateOf(false) }
    if (renaming) {
        val save = stringResource(R.string.music_lib_save_name)
        MusicNameSheet(
            title = stringResource(R.string.music_lib_rename_title),
            subtitle = null,
            initial = playlist.name,
            actions = listOf(save to { name: String ->
                MusicLibrary.renamePlaylist(playlist.id, name)
                renaming = false
            }),
            onDismiss = { renaming = false }
        )
    }
    if (deleting) {
        MusicDeletePlaylistDialog(
            onYouTube = false,
            onDelete = {
                deleting = false
                onDelete()
            },
            onDismiss = { deleting = false }
        )
    }
    val playback by MusicPlayer.stableState.collectAsState()
    val songs = remember(playlist.songs) { playlist.songs.map { it.toSong() } }
    val firstFocus = remember { FocusRequester() }
    val cover = songs.firstOrNull()?.thumbnailUrl
    var washSeed by remember(playlist.id) { mutableStateOf<String?>(cover ?: playlist.name) }
    StageWashEffect(playlist.id) { washSeed }

    // Again when a song is taken out, because the row that had the focus is gone.
    var knownSize by remember(playlist.id) { mutableStateOf(-1) }
    LaunchedEffect(playlist.id, songs.size) {
        val first = knownSize < 0
        val shrunk = songs.size < knownSize
        knownSize = songs.size
        if (first || shrunk) {
            withFrameNanos { }
            if (shrunk) withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }

    Row(
        modifier
            .fillMaxSize()
            .padding(start = StageFrameX, end = StageFrameX, top = 26.mpx),
        horizontalArrangement = Arrangement.spacedBy(56.mpx)
    ) {
        Column(
            Modifier
                .width(430.mpx)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(14.mpx)
        ) {
            MusicArtwork(
                url = cover,
                modifier = Modifier
                    .size(400.mpx)
                    .clip(RoundedCornerShape(24.mpx)),
                cornerRadius = 24.mpx,
                iconSize = 96.mpx,
                artworkPx = 600
            )
            Text(
                text = playlist.name,
                color = StageInk,
                fontFamily = MusicDisplay,
                fontSize = 52.msp,
                lineHeight = 56.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.mpx)
            )
            Text(
                text = stringResource(R.string.music_library_playlist_label) + " · " +
                    pluralStringResource(R.plurals.music_track_count, songs.size, songs.size),
                color = StageInk2,
                fontSize = 26.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                Modifier.padding(top = 12.mpx),
                horizontalArrangement = Arrangement.spacedBy(14.mpx)
            ) {
                StageButton(
                    label = stringResource(R.string.music_action_play),
                    icon = Icons.Default.PlayArrow,
                    primary = true,
                    modifier = Modifier.focusRequester(firstFocus),
                    onClick = { if (songs.isNotEmpty()) onPlay(0) }
                )
                StageButton(
                    label = stringResource(R.string.music_p2_back),
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    onClick = onBack
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                StageButton(
                    label = stringResource(R.string.music_lib_rename),
                    icon = Icons.Default.Edit,
                    onClick = { renaming = true }
                )
                StageButton(
                    label = stringResource(R.string.action_delete),
                    icon = Icons.Default.Delete,
                    onClick = { deleting = true }
                )
            }
        }

        if (songs.isEmpty()) {
            StageEmpty(
                icon = Icons.Default.PlayArrow,
                title = stringResource(R.string.music_p2_no_songs_yet),
                message = stringResource(R.string.music_p2_add_songs_from_now_playing),
                modifier = Modifier.weight(1f)
            )
        } else {
            // A row keeps its key when it moves, so the focus moves with it.
            val keys = remember(songs) {
                val seen = HashMap<String, Int>()
                songs.map { song -> "${song.videoId}#${seen.merge(song.videoId, 1, Int::plus)}" }
            }
            val songList = rememberLazyListState()
            val scope = rememberCoroutineScope()
            val moveTop = stringResource(R.string.music_lib_move_top)
            val moveUp = stringResource(R.string.music_np_move_up)
            val moveDown = stringResource(R.string.music_np_move_down)
            val removeSong = stringResource(R.string.music_lib_remove_song)
            LazyColumn(
                state = songList,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .stageFadeMask(top = 10.mpx),
                contentPadding = PaddingValues(bottom = 80.mpx),
                verticalArrangement = Arrangement.spacedBy(2.mpx)
            ) {
                itemsIndexed(
                    items = songs,
                    key = { index, _ -> keys[index] }
                ) { index, song ->
                    fun moveTo(place: Int) = MusicLibrary.moveInPlaylist(playlist.id, song.videoId, songs[place].videoId)
                    StageTrackRow(
                        title = song.title,
                        artist = song.artist,
                        artUrl = song.thumbnailUrl,
                        right = song.durationText,
                        playing = playback.song?.videoId == song.videoId,
                        menuSong = song,
                        menuExtras = buildList {
                            if (index > 1) add(MusicChoice(moveTop, Icons.Default.VerticalAlignTop) {
                                moveTo(0)
                                // Its row may now be off screen, so the list and the focus go up with it.
                                scope.launch {
                                    songList.scrollToItem(0)
                                    repeat(3) { withFrameNanos { } }
                                    runCatching { firstFocus.requestFocus() }
                                }
                            })
                            if (index > 0) add(MusicChoice(moveUp, Icons.Default.ArrowUpward) { moveTo(index - 1) })
                            if (index < songs.lastIndex) {
                                add(MusicChoice(moveDown, Icons.Default.ArrowDownward) { moveTo(index + 1) })
                            }
                            add(MusicChoice(removeSong, Icons.Default.Delete, danger = true) {
                                MusicLibrary.removeFromPlaylist(playlist.id, song.videoId)
                            })
                        },
                        onFocus = { washSeed = song.thumbnailUrl ?: playlist.name },
                        onClick = { onPlay(index) }
                    )
                }
            }
        }
    }
}
