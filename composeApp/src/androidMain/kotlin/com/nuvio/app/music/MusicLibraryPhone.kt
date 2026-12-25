package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private enum class LibPage { PLAYLISTS, ALBUMS, ARTISTS, LIKED, SONGS, DOWNLOADS, CACHED }

private data class LibView(val page: LibPage, val importedOpen: Boolean)

private enum class TileKind { NORMAL, LIKED, NEW, ROUND, LOADING }

private data class LibGridItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String? = null,
    val kind: TileKind = TileKind.NORMAL,
    val onClick: () -> Unit,
    /** Press and hold; a playlist you made uses it to offer deleting. */
    val onLongClick: (() -> Unit)? = null,
)

private val SongLetters: List<Char> = ('A'..'Z').toList() + '#'

private fun letterOf(song: Song): Char =
    song.title.trim().firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

/** The card corner used for covers and tiles across the Library page. */
private val LibCoverCorner = 24.dp

/**
 * The phone Library: five labelled pages (Playlists, Albums, Artists, Songs, Downloads) under one
 * row of pills, with the Liked tile always first in Playlists and a New playlist tile last.
 * TVs and tablets keep the side-rail layout in [MusicLibraryScreen].
 */
@Composable
internal fun MusicLibraryPhone(
    liked: List<Song>,
    recents: List<Song>,
    playlists: List<StoredPlaylist>,
    accountName: String?,
    accountLiked: List<Song>,
    accountPlaylists: List<MusicAccountPlaylist>,
    accountLoading: Boolean,
    onRefreshAccount: () -> Unit,
    onAddMusic: () -> Unit,
    onOpenPlaylist: (StoredPlaylist) -> Unit,
    onOpenAccountPlaylist: (MusicAccountPlaylist) -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onOpenBrowse: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    modifier: Modifier = Modifier,
    /** Home's Liked tile asks the Library to open on the Liked page; [onStartConsumed] clears the request. */
    startOnLiked: Boolean = false,
    onStartConsumed: () -> Unit = {},
    onReviewLikes: () -> Unit = {},
) {
    val playback by MusicPlayer.state.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val cachedSongs by MusicCachedSongs.songs.collectAsState()
    var page by rememberSaveable { mutableStateOf(LibPage.PLAYLISTS) }
    var importedOpen by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<StoredPlaylist?>(null) }
    androidx.compose.runtime.LaunchedEffect(startOnLiked) {
        if (startOnLiked) {
            page = LibPage.LIKED
            importedOpen = false
            onStartConsumed()
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { MusicCachedSongs.refresh() }
    val downloaded = remember(downloads.completed) { downloads.completed.map { it.song } }
    // likes made as music videos on another device are listed as their songs
    val songVersions by MusicLikedVersions.songs.collectAsState()
    val preferSongs by MusicSettings.preferSongVersions.collectAsState()
    val allLiked = remember(liked, accountLiked, songVersions, preferSongs, downloaded) {
        val versions = if (preferSongs) songVersions else emptyMap()
        MusicLikedVersions.shown(accountLiked + liked, versions, keep = downloaded.mapTo(HashSet()) { it.videoId })
    }
    val inPlaylists = remember(playlists) { playlists.flatMap { p -> p.songs.map { it.toSong() } } }
    // Songs, Albums and Artists in the Library come from the songs you liked, not from what you played
    val everySong = allLiked
    val importedPlaylists = remember(playlists) { playlists.filter { it.imported } }
    // Imports that are matching songs right now; they have no playlist yet, so they come from here.
    val runningImports by MusicImportTracker.running.collectAsState()

    BackHandler(enabled = importedOpen) {
        importedOpen = false
    }
    // Albums, Artists, Songs and the other tabs go back to Playlists before Back leaves the Library
    BackHandler(enabled = page != LibPage.PLAYLISTS && !importedOpen) {
        page = LibPage.PLAYLISTS
    }
    deleteTarget?.let { target ->
        DeletePlaylistDialog(
            name = target.name,
            onConfirm = {
                MusicLibrary.deletePlaylist(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }

    val fade = motionTween<Float>(180)

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val pills = listOf(
                    LibPage.PLAYLISTS to stringResource(Res.string.yt_tab_playlists),
                    LibPage.ALBUMS to stringResource(Res.string.music_lib_albums),
                    LibPage.ARTISTS to stringResource(Res.string.music_lib_artists),
                    LibPage.LIKED to stringResource(Res.string.music_lib_liked_tab),
                    LibPage.SONGS to stringResource(Res.string.music_lib_songs),
                    LibPage.DOWNLOADS to stringResource(Res.string.music_lib_downloads),
                    LibPage.CACHED to stringResource(Res.string.music_lib_cached),
                )
                pills.forEach { (target, label) ->
                    LibPill(
                        label = label,
                        selected = page == target,
                        onClick = {
                            page = target
                            importedOpen = false
                        }
                    )
                }
            }
            if (accountName != null) {
                // Fixed at the end of the row so it never scrolls out of reach.
                val refreshLabel = if (accountLoading) {
                    stringResource(Res.string.music_ui_refreshing)
                } else {
                    stringResource(Res.string.music_ui_refresh_youtube_music)
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .semantics {
                            role = Role.Button
                            contentDescription = refreshLabel
                        }
                        .clickable(onClick = onRefreshAccount),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        tint = if (accountLoading) MusicPalette.textMuted else MusicPalette.text,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Crossfade(
            targetState = LibView(page, importedOpen),
            animationSpec = fade,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "libraryPage"
        ) { view ->
            when {
                view.importedOpen -> ImportedPage(
                    playlists = importedPlaylists,
                    running = runningImports,
                    onCancelImport = { id -> MusicImportTracker.cancel(id) },
                    onBack = { importedOpen = false },
                    onOpen = onOpenPlaylist,
                    onDelete = { deleteTarget = it },
                    onAddMusic = onAddMusic
                )
                view.page == LibPage.LIKED -> LikedPage(
                    songs = allLiked,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    onPlay = onPlay,
                    onReview = onReviewLikes
                )
                view.page == LibPage.PLAYLISTS -> {
                    val likedCount = allLiked.size
                    val items = buildList {
                        add(
                            LibGridItem(
                                key = "liked",
                                title = stringResource(Res.string.music_lib_liked),
                                subtitle = songCount(likedCount),
                                kind = TileKind.LIKED,
                                onClick = { page = LibPage.LIKED }
                            )
                        )
                        // your YouTube Music playlists are still coming: four quiet placeholders where they will be
                        if (accountLoading && accountPlaylists.isEmpty()) {
                            repeat(4) { i ->
                                add(LibGridItem(key = "loading:$i", title = "", subtitle = "", kind = TileKind.LOADING, onClick = {}))
                            }
                        }
                        accountPlaylists.filterNot { it.id == "WL" || it.title.trim().equals("Watch later", ignoreCase = true) }.forEach { p ->
                            add(
                                LibGridItem(
                                    key = "acct:${p.id}",
                                    title = p.title,
                                    subtitle = p.count?.let { songCount(it) } ?: "YouTube Music",
                                    artworkUrl = p.thumbnailUrl,
                                    onClick = { onOpenAccountPlaylist(p) }
                                )
                            )
                        }
                        if (importedPlaylists.isNotEmpty() || runningImports.isNotEmpty()) {
                            add(
                                LibGridItem(
                                    key = "imported-group",
                                    title = stringResource(Res.string.music_lib_imported),
                                    subtitle = if (runningImports.isNotEmpty()) {
                                        stringResource(Res.string.music_imported_running_label)
                                    } else {
                                        stringResource(
                                            Res.string.music_lib_imported_count,
                                            importedPlaylists.size
                                        )
                                    },
                                    artworkUrl = importedPlaylists.firstOrNull()?.songs?.firstOrNull()?.thumbnailUrl,
                                    onClick = { importedOpen = true }
                                )
                            )
                        }
                        playlists.filterNot { it.imported }.forEach { p ->
                            add(
                                LibGridItem(
                                    key = "local:${p.id}",
                                    title = p.name,
                                    subtitle = songCount(p.songs.size),
                                    artworkUrl = p.songs.firstOrNull()?.thumbnailUrl,
                                    onClick = { onOpenPlaylist(p) },
                                    onLongClick = { deleteTarget = p }
                                )
                            )
                        }
                        add(
                            LibGridItem(
                                key = "new",
                                title = stringResource(Res.string.music_ui_new_playlist),
                                subtitle = stringResource(Res.string.music_lib_start_empty),
                                kind = TileKind.NEW,
                                onClick = onAddMusic
                            )
                        )
                    }
                    LibGrid(items)
                }
                view.page == LibPage.ALBUMS -> {
                    val albums = remember(everySong) {
                        everySong
                            .filter { !it.albumId.isNullOrBlank() }
                            .groupBy { it.albumId!! }
                            .map { (id, group) -> Triple(id, group.first(), group) }
                    }
                    val savedAlbums by MusicSaved.albums.collectAsState()
                    val savedAlbumSubtitle = stringResource(Res.string.music_saved_album_subtitle)
                    val albumRows = (
                        savedAlbums
                            .filter { saved -> albums.none { it.first == saved.browseId } }
                            .map { saved ->
                                LibIndexRow(
                                    key = "saved-album:${saved.browseId}",
                                    title = saved.title,
                                    subtitle = saved.artist.ifBlank { savedAlbumSubtitle },
                                    artworkUrl = saved.thumbnailUrl,
                                    round = false,
                                    onClick = {
                                        onOpenBrowse(saved.browseId, saved.title, saved.artist, saved.thumbnailUrl, BrowseType.ALBUM)
                                    }
                                )
                            } + albums.map { (id, first, group) ->
                                val name = first.albumName ?: first.title
                                LibIndexRow(
                                    key = "album:$id",
                                    title = name,
                                    subtitle = first.artist,
                                    artworkUrl = first.thumbnailUrl,
                                    round = false,
                                    onClick = {
                                        onOpenBrowse(id, name, first.artist, first.thumbnailUrl, BrowseType.ALBUM)
                                    },
                                    songs = group
                                )
                            }
                        ).sortedBy { it.title.lowercase() }
                    if (albumRows.isEmpty()) {
                        LibEmpty(stringResource(Res.string.music_lib_empty_albums))
                    } else {
                        LibIndexList(rows = albumRows, onPlay = onPlay)
                    }
                }
                view.page == LibPage.ARTISTS -> {
                    val artists = remember(everySong) {
                        everySong
                            .filter { !it.artistId.isNullOrBlank() }
                            .groupBy { it.artistId!! }
                            .map { (id, group) -> Triple(id, group.first(), group) }
                    }
                    val followedArtists by MusicSaved.artists.collectAsState()
                    val followedSubtitle = stringResource(Res.string.music_followed_artist_subtitle)
                    val artistRows = (
                        followedArtists
                            .filter { followed -> artists.none { it.first == followed.browseId } }
                            .map { followed ->
                                LibIndexRow(
                                    key = "followed-artist:${followed.browseId}",
                                    title = followed.name,
                                    subtitle = followedSubtitle,
                                    artworkUrl = followed.thumbnailUrl,
                                    round = true,
                                    onClick = {
                                        onOpenBrowse(followed.browseId, followed.name, "", followed.thumbnailUrl, BrowseType.ARTIST)
                                    }
                                )
                            } + artists.map { (id, first, group) ->
                                LibIndexRow(
                                    key = "artist:$id",
                                    title = first.artist,
                                    subtitle = songCount(group.size),
                                    artworkUrl = first.thumbnailUrl,
                                    round = true,
                                    onClick = {
                                        onOpenBrowse(id, first.artist, "", first.thumbnailUrl, BrowseType.ARTIST)
                                    },
                                    songs = group
                                )
                            }
                        ).sortedBy { it.title.lowercase() }
                    if (artistRows.isEmpty()) {
                        LibEmpty(stringResource(Res.string.music_lib_empty_artists))
                    } else {
                        LibIndexList(rows = artistRows, onPlay = onPlay)
                    }
                }
                view.page == LibPage.CACHED -> CachedPage(
                    songs = cachedSongs,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    onPlay = onPlay
                )
                view.page == LibPage.SONGS -> SongsPage(
                    // only songs you liked: playing a song does not add it here
                    songs = allLiked,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    onPlay = onPlay
                )
                else -> DownloadsPage(onPlay = onPlay)
            }
        }
    }
}

@Composable
private fun songCount(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.music_lib_song_count_one)
    } else {
        stringResource(Res.string.music_lib_song_count, count)
    }

@Composable
private fun LibPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(if (selected) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics {
                // An action (Refresh) is a button, a page filter is a tab.
                role = if (icon == null) Role.Tab else Role.Button
                if (icon == null) this.selected = selected
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            color = if (selected) MusicPalette.background else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun LibGrid(items: List<LibGridItem>) {
    // two tiles across held upright, more as the screen gets wider
    val columns = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 170).coerceIn(2, 6)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp + LocalMusicListBottomInset.current),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(items.chunked(columns), key = { row -> row.first().key }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { item -> LibTile(item, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LibTile(item: LibGridItem, modifier: Modifier = Modifier) {
    if (item.kind == TileKind.LOADING) {
        MusicTileSkeleton(modifier)
        return
    }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(LibCoverCorner)
    Column(
        modifier
            .clip(shape)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(onClick = item.onClick, onLongClick = item.onLongClick)
            .padding(2.dp)
    ) {
        val coverModifier = Modifier.fillMaxWidth().aspectRatio(1f)
        when (item.kind) {
            TileKind.LIKED -> Box(
                coverModifier
                    .clip(shape)
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF4C90F1), Color(0xFF9E6CE5)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Favorite,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
            TileKind.NEW -> Box(
                coverModifier
                    .clip(shape)
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(36.dp)
                )
            }
            TileKind.ROUND -> MusicArtwork(
                url = item.artworkUrl,
                modifier = coverModifier,
                cornerRadius = 500.dp,
                iconSize = 36.dp,
                artworkPx = 480
            )
            TileKind.NORMAL -> MusicArtwork(
                url = item.artworkUrl,
                modifier = coverModifier,
                cornerRadius = LibCoverCorner,
                iconSize = 36.dp,
                artworkPx = 480
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.title,
            color = MusicPalette.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.375).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (item.kind == TileKind.ROUND) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
        Text(
            text = item.subtitle,
            color = MusicPalette.textMuted,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (item.kind == TileKind.ROUND) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
    }
}

/** The empty-state card: a flat charcoal card with a bold line and one plain sentence. */
@Composable
private fun LibEmpty(text: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_lib_empty_title),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = text,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
    }
}

@Composable
private fun ActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (primary) MusicPalette.text else MusicPalette.surfaceRaised)
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (primary) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = if (primary) MusicPalette.background else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** One song in a list: a rounded cover, bold title, muted artist and a wave while it plays. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LibSongRow(
    song: Song,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(14.dp))
    var menuOpen by remember { mutableStateOf(false) }
    // swipe right to like, left to add to the queue, like every other song list
    SongSwipeRow(song = song, inset = 18.dp, cornerRadius = 14.dp) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
            .padding(start = 18.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(50.dp),
            cornerRadius = 12.dp,
            iconSize = 22.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) MusicPalette.accent else MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist.withoutChannelHandles(),
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isCurrent) {
            Icon(
                Icons.Default.GraphicEq,
                contentDescription = null,
                tint = if (isPlaying) MusicPalette.accent else MusicPalette.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
        // how long the song is
        song.durationText?.takeIf { it.isNotBlank() }?.let { duration ->
            Text(text = duration, color = MusicPalette.textMuted, fontSize = 12.sp)
        }
        // the song's menu: the same sheet a long press opens
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { menuOpen = true },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(Res.string.music_shell_more),
                tint = MusicPalette.textMuted,
                modifier = Modifier.size(22.dp)
            )
        }
    }
    }
    if (menuOpen) SongActionsSheet(song = song, onDismiss = { menuOpen = false })
}

@Composable
private fun LikedPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onReview: () -> Unit,
) {
    val toReview = rememberLikesToReview()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp + LocalMusicListBottomInset.current)
    ) {
        item(key = "liked-head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                if (songs.isNotEmpty()) {
                    Text(text = songCount(songs.size), color = MusicPalette.textSecondary, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        ActionPill(
                            label = stringResource(Res.string.action_play),
                            icon = Icons.Default.PlayArrow,
                            primary = true,
                            onClick = { onPlay(songs, 0) }
                        )
                        ActionPill(
                            label = stringResource(Res.string.music_lib_shuffle),
                            icon = Icons.Default.Shuffle,
                            primary = false,
                            onClick = { onPlay(songs.shuffled(), 0) }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (toReview > 0) {
                    LinkRow(
                        icon = Icons.Default.Checklist,
                        title = stringResource(Res.string.music_likes_review_title),
                        summary = stringResource(Res.string.music_likes_review_entry, toReview),
                        onClick = onReview
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        if (songs.isEmpty()) {
            item(key = "liked-empty") {
                Text(
                    text = stringResource(Res.string.music_lib_empty_liked),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)
                )
            }
        } else {
            items(songs.size, key = { "liked:${songs[it].videoId}#$it" }) { index ->
                val song = songs[index]
                LibSongRow(
                    song = song,
                    isCurrent = currentId == song.videoId,
                    isPlaying = isPlaying && currentId == song.videoId,
                    onClick = { onPlay(songs, index) }
                )
            }
        }
    }
}

@Composable
private fun SongsPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
) {
    if (songs.isEmpty()) {
        LibEmpty(stringResource(Res.string.music_lib_empty_songs))
        return
    }
    val sortKey by MusicSettings.librarySongSort.collectAsState()
    val descending by MusicSettings.librarySongSortDesc.collectAsState()
    val sort = LibrarySongSort.fromKey(sortKey)
    var sortOpen by remember { mutableStateOf(false) }
    val sorted = remember(songs, sort, descending) { sortLibrarySongs(songs, sort, descending) }
    val letterSort = sort.groupsByLetter
    val flat: List<Any> = remember(sorted, sort, descending) {
        if (!letterSort) {
            sorted
        } else {
            val grouped = sorted.groupBy { librarySongLetter(it, sort) }
            buildList {
                (if (descending) SongLetters.reversed() else SongLetters).forEach { letter ->
                    val group = grouped[letter] ?: return@forEach
                    add(letter)
                    addAll(group)
                }
            }
        }
    }
    val headerIndex = remember(flat) {
        buildMap { flat.forEachIndexed { i, item -> if (item is Char) put(item, i) } }
    }
    val sortedIndex = remember(sorted) { sorted.withIndex().associate { it.value.videoId to it.index } }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val jumpLabel = stringResource(Res.string.music_lib_jump_to_letter)

    fun jumpToLetter(letter: Char) {
        val slot = SongLetters.indexOf(letter).coerceAtLeast(0)
        val target = SongLetters.drop(slot).firstOrNull { headerIndex.containsKey(it) }
            ?: SongLetters.take(slot + 1).lastOrNull { headerIndex.containsKey(it) }
            ?: return
        scope.launch { listState.scrollToItem(headerIndex.getValue(target)) }
    }

    Box(Modifier.fillMaxSize()) {
        if (sortOpen) {
            SongSortSheet(
                sort = sort,
                descending = descending,
                onPick = { picked, desc -> MusicSettings.setLibrarySongSort(picked.key, desc) },
                onDismiss = { sortOpen = false },
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(end = if (letterSort) 30.dp else 0.dp, bottom = 12.dp + LocalMusicListBottomInset.current)
        ) {
            item(key = "songs-actions") {
                Row(
                    Modifier.padding(start = 18.dp, top = 4.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    ActionPill(
                        label = stringResource(Res.string.music_lib_shuffle_all),
                        icon = Icons.Default.Shuffle,
                        primary = true,
                        onClick = { onPlay(sorted.shuffled(), 0) }
                    )
                    ActionPill(
                        label = stringResource(Res.string.music_lib_sort_label, stringResource(sort.labelRes)),
                        icon = Icons.Default.SwapVert,
                        primary = false,
                        onClick = { sortOpen = true }
                    )
                }
            }
            items(
                flat,
                key = { item -> if (item is Char) "h$item" else "s${(item as Song).videoId}" }
            ) { item ->
                if (item is Char) {
                    Text(
                        text = item.toString(),
                        color = MusicPalette.textMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp,
                        modifier = Modifier.padding(start = 18.dp, top = 16.dp, bottom = 6.dp)
                    )
                } else {
                    val song = item as Song
                    LibSongRow(
                        song = song,
                        isCurrent = currentId == song.videoId,
                        isPlaying = isPlaying && currentId == song.videoId,
                        onClick = { onPlay(sorted, sortedIndex[song.videoId] ?: 0) }
                    )
                }
            }
        }
        if (letterSort) {
            LibLetterRail(
                letters = SongLetters,
                present = headerIndex.keys,
                onPick = ::jumpToLetter,
                description = jumpLabel,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(0.82f)
            )
        }
    }
}

@Composable
private fun CachedPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
) {
    if (songs.isEmpty()) {
        LibEmpty(stringResource(Res.string.music_lib_empty_cached))
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp + LocalMusicListBottomInset.current)
    ) {
        items(songs.size, key = { "cached:${songs[it].videoId}#$it" }) { index ->
            val song = songs[index]
            LibSongRow(
                song = song,
                isCurrent = currentId == song.videoId,
                isPlaying = isPlaying && currentId == song.videoId,
                onClick = { onPlay(songs, index) }
            )
        }
    }
}

/** The Downloads page: the whole downloads manager, in the Library, with no page of its own to open. */
@Composable
private fun DownloadsPage(onPlay: (List<Song>, Int) -> Unit) {
    MusicDownloadsScreen(onClose = {}, onPlay = onPlay, embedded = true)
}

/** Mockup tokens for the Imported page that the shared palette has no name for. */
private val ImportChipFill = Color(0xFF26262A)
private val ImportWarn = Color(0xFFFFCF9A)

/**
 * The Imported page: a card for each import that is matching songs now (with progress and a Cancel
 * pill), then one flat card per imported playlist with its source chip and how many songs matched,
 * and an Add another pill at the end.
 */
@Composable
private fun ImportedPage(
    playlists: List<StoredPlaylist>,
    running: List<RunningImport>,
    onCancelImport: (String) -> Unit,
    onBack: () -> Unit,
    onOpen: (StoredPlaylist) -> Unit,
    onDelete: (StoredPlaylist) -> Unit,
    onAddMusic: () -> Unit,
) {
    // Cards slide and fade as imports start and finish, at the chosen Music animation speed.
    val fadeSpec = motionTween<Float>(220)
    val placeSpec = motionSpring<IntOffset>(dampingRatio = 1f, stiffness = 400f)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp + LocalMusicListBottomInset.current)
    ) {
        item(key = "imported-head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                SubPageHeader(
                    title = stringResource(Res.string.music_lib_imported),
                    subtitle = stringResource(Res.string.music_lib_imported_count, playlists.size),
                    onBack = onBack
                )
            }
        }
        items(running, key = { r -> "imported-running:${r.id}" }) { item ->
            RunningImportCard(
                item = item,
                onCancel = { onCancelImport(item.id) },
                modifier = Modifier
                    .animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec)
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            )
        }
        items(playlists, key = { p -> "imported-row:${p.id}" }) { playlist ->
            ImportedPlaylistCard(
                playlist = playlist,
                onClick = { onOpen(playlist) },
                onLongClick = { onDelete(playlist) },
                modifier = Modifier
                    .animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec)
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            )
        }
        item(key = "imported-add") {
            Box(Modifier.padding(start = 18.dp, top = 18.dp)) {
                ActionPill(
                    label = stringResource(Res.string.music_lib_add_another),
                    icon = Icons.Default.Add,
                    primary = true,
                    onClick = onAddMusic
                )
            }
        }
    }
}

/** An import that is matching songs now: how far it has got, and a Cancel pill. */
@Composable
private fun RunningImportCard(
    item: RunningImport,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = item.name.ifBlank { stringResource(Res.string.music_imported_unnamed) }
    val fraction by animateFloatAsState(
        targetValue = item.fraction,
        animationSpec = motionTween(240),
        label = "importProgress"
    )
    val status = if (item.total > 0) {
        stringResource(Res.string.music_imported_matching_progress, item.done, item.total)
    } else {
        stringResource(Res.string.music_imported_reading)
    }
    val percentText = stringResource(
        Res.string.music_imported_progress_desc,
        (item.fraction * 100f).roundToInt()
    )
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_imported_running_label).uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.84.sp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.music_imported_running_title, name, item.source),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = status,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            Modifier
                .padding(top = 14.dp, bottom = 12.dp)
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.18f))
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(item.fraction, 0f..1f)
                    stateDescription = percentText
                }
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .background(MusicPalette.accent)
            )
        }
        var focused by remember { mutableStateOf(false) }
        val cancelDescription = stringResource(Res.string.music_imported_cancel_desc, name)
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (item.cancelling) 0.07f else 0.14f))
                .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    role = Role.Button
                    contentDescription = cancelDescription
                }
                .clickable(enabled = !item.cancelling, onClick = onCancel)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (item.cancelling) {
                    stringResource(Res.string.music_imported_stopping)
                } else {
                    stringResource(Res.string.music_imported_cancel)
                },
                color = if (item.cancelling) MusicPalette.textMuted else MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** A source chip, the playlist name, and how many songs matched and how many were not found. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ImportedPlaylistCard(
    playlist: StoredPlaylist,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(26.dp))
    val chip = playlist.sourceChipLabel(stringResource(Res.string.music_imported_source_fallback))
    val summary = playlist.importSummary()?.takeIf { it.total > 0 }
    val meta: String
    val needsLook: Boolean
    if (summary != null) {
        val parts = buildList {
            add(stringResource(Res.string.music_imported_matched, summary.matched, summary.total))
            if (summary.hasMisses) add(stringResource(Res.string.music_imported_not_found, summary.notFound))
            if (summary.stopped) add(stringResource(Res.string.music_imported_stopped_early))
        }
        meta = parts.joinToString(" \u00B7 ")
        needsLook = summary.hasMisses || summary.stopped
    } else {
        // Saved before counts were recorded: all that is known is how many songs it holds.
        meta = songCount(playlist.songs.size)
        needsLook = false
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MusicArtwork(
            url = playlist.songs.firstOrNull()?.thumbnailUrl,
            modifier = Modifier.size(64.dp),
            cornerRadius = 16.dp,
            iconSize = 26.dp
        )
        Column(Modifier.weight(1f)) {
            Box(
                Modifier
                    .padding(bottom = 4.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(ImportChipFill)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = chip,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = playlist.name,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = meta,
                color = if (needsLook) ImportWarn else MusicPalette.textSecondary,
                fontSize = 13.sp,
                fontWeight = if (needsLook) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** A back button with a big title and a line under it, shared by the pages opened from a tile. */
@Composable
private fun SubPageHeader(title: String, subtitle: String, onBack: () -> Unit) {
    val backLabel = stringResource(Res.string.action_back)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MusicPalette.surfaceRaised)
                .semantics {
                    role = Role.Button
                    contentDescription = backLabel
                }
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.44).sp
            )
            Text(text = subtitle, color = MusicPalette.textSecondary, fontSize = 14.sp)
        }
    }
}
