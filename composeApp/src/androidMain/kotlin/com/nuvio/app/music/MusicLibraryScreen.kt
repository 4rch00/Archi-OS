package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private enum class WidePage { PLAYLISTS, ALBUMS, ARTISTS, SONGS, DOWNLOADS, CACHED }

private data class WideView(val page: WidePage, val likedOpen: Boolean, val importedOpen: Boolean)

/**
 * The Library on a wide window: tablets, phones held sideways and TVs. It has the phone Library's
 * six pages (Playlists, Albums, Artists, Songs, Downloads, Cached) under one row of pills, with the
 * Liked tile first in Playlists, the Imported page and the New playlist tile, in the same flat cards
 * and pills, arranged for width:
 *
 *  - the pills sit in one scrolling row on top at every width, with the account at its end, so the
 *    page never needs tall space (a landscape phone is only about 400 dp high);
 *  - Playlists, Albums and Artists are a scrolling grid of tiles at least 150 dp wide, as many
 *    columns as fit; a playlist you made is deleted by a press and hold, as on the phone;
 *  - Songs are two columns A to Z with the letter strip, and the single-column pages (Liked, Cached,
 *    Downloads, Imported) stay at most 720 dp wide, centred.
 *
 * Every control takes focus and shows a ring, so a remote works through the whole page: the pill
 * row and the page are separate focus groups, a sub-page puts focus on its Back button as it
 * opens, and closing it returns focus to the selected pill.
 *
 * [onPlay] and [onOpenBrowse] are optional. Without [onPlay] a played list goes through
 * [onPlayDownloaded], which plays any list. Without [onOpenBrowse] the Albums and Artists pages are
 * left out, as there is nothing to open them with.
 */
@Composable
internal fun MusicLibraryScreen(
    liked: List<Song>,
    recents: List<Song>,
    playlists: List<StoredPlaylist>,
    accountName: String?,
    accountLiked: List<Song>,
    accountPlaylists: List<MusicAccountPlaylist>,
    accountLoading: Boolean,
    onRefreshAccount: () -> Unit,
    onSignIn: () -> Unit,
    onManageAccount: () -> Unit,
    onPlayAccountLiked: (Int) -> Unit,
    onOpenAccountPlaylist: (MusicAccountPlaylist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onPlayLiked: (Int) -> Unit,
    onPlayRecents: (Int) -> Unit,
    onOpenPlaylist: (StoredPlaylist) -> Unit,
    onPlayDownloaded: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((List<Song>, Int) -> Unit)? = null,
    onOpenBrowse: ((browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit)? = null,
    /** Home's Liked tile asks the Library to open on the Liked page; [onStartConsumed] clears the request. */
    startOnLiked: Boolean = false,
    onStartConsumed: () -> Unit = {},
) {
    val playback by MusicPlayer.state.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    // Imports that are matching songs right now; they have no playlist yet, so they come from here.
    val runningImports by MusicImportTracker.running.collectAsState()
    val cachedSongs by MusicCachedSongs.songs.collectAsState()
    var deleteTarget by remember { mutableStateOf<StoredPlaylist?>(null) }
    var page by rememberSaveable { mutableStateOf(WidePage.PLAYLISTS) }
    var likedOpen by rememberSaveable { mutableStateOf(false) }
    var importedOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { MusicCachedSongs.refresh() }
    LaunchedEffect(startOnLiked) {
        if (startOnLiked) {
            page = WidePage.PLAYLISTS
            likedOpen = true
            onStartConsumed()
        }
    }

    val canBrowse = onOpenBrowse != null
    val shownPage = if (!canBrowse && (page == WidePage.ALBUMS || page == WidePage.ARTISTS)) {
        WidePage.PLAYLISTS
    } else {
        page
    }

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
    val albums = remember(everySong) {
        everySong
            .filter { !it.albumId.isNullOrBlank() }
            .groupBy { it.albumId!! }
            .map { (id, group) -> Triple(id, group.first(), group.size) }
            .sortedBy { (_, first, _) -> (first.albumName ?: first.title).lowercase() }
    }
    val artists = remember(everySong) {
        everySong
            .filter { !it.artistId.isNullOrBlank() }
            .groupBy { it.artistId!! }
            .map { (id, group) -> Triple(id, group.first(), group.size) }
            .sortedBy { (_, first, _) -> first.artist.lowercase() }
    }

    // Any list of songs plays through the one callback that can play a list.
    val playAny: (List<Song>, Int) -> Unit = onPlay ?: onPlayDownloaded
    // The Liked page lists local and account likes together; when only one of them is behind the
    // list, its own callback plays it, otherwise the generic one does.
    val playLikedAt: (Int) -> Unit = { index ->
        when {
            onPlay == null && accountLiked.isEmpty() && allLiked.size == liked.size -> onPlayLiked(index)
            onPlay == null && liked.isEmpty() && allLiked.size == accountLiked.size -> onPlayAccountLiked(index)
            else -> playAny(allLiked, index)
        }
    }

    BackHandler(enabled = likedOpen || importedOpen) {
        likedOpen = false
        importedOpen = false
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

    val pillFocus = remember { WidePage.values().associateWith { FocusRequester() } }
    val backFocus = remember { FocusRequester() }
    val remote = rememberMusicWideRemoteInput()
    // Closing a sub-page hands focus back to the selected pill, so a remote is not left on nothing.
    var wasSubPage by remember { mutableStateOf(false) }
    val inSubPage = likedOpen || importedOpen
    LaunchedEffect(inSubPage) {
        if (wasSubPage && !inSubPage && remote) {
            withFrameNanos { }
            runCatching { pillFocus.getValue(shownPage).requestFocus() }
        }
        wasSubPage = inSubPage
    }

    val sectionsDescription = stringResource(Res.string.music_wide_library_sections)
    val entries = buildList {
        add(Triple(WidePage.PLAYLISTS, stringResource(Res.string.yt_tab_playlists), playlists.size + accountPlaylists.size))
        if (canBrowse) {
            add(Triple(WidePage.ALBUMS, stringResource(Res.string.music_lib_albums), albums.size))
            add(Triple(WidePage.ARTISTS, stringResource(Res.string.music_lib_artists), artists.size))
        }
        add(Triple(WidePage.SONGS, stringResource(Res.string.music_lib_songs), allLiked.size))
        add(Triple(WidePage.DOWNLOADS, stringResource(Res.string.music_lib_downloads), downloaded.size))
        add(Triple(WidePage.CACHED, stringResource(Res.string.music_lib_cached), cachedSongs.size))
    }
    val selectPage: (WidePage) -> Unit = { target ->
        page = target
        likedOpen = false
        importedOpen = false
    }
    val refreshLabel = if (accountLoading) {
        stringResource(Res.string.music_ui_refreshing)
    } else {
        stringResource(Res.string.music_ui_refresh_youtube_music)
    }
    val fade = motionTween<Float>(180)

    val content: @Composable () -> Unit = {
        Crossfade(
            targetState = WideView(shownPage, likedOpen, importedOpen),
            animationSpec = fade,
            modifier = Modifier.fillMaxSize(),
            label = "wideLibraryPage"
        ) { view ->
            when {
                view.importedOpen -> MusicWideImportedPage(
                    playlists = importedPlaylists,
                    running = runningImports,
                    backFocus = backFocus,
                    onCancelImport = { id -> MusicImportTracker.cancel(id) },
                    onBack = { importedOpen = false },
                    onOpen = onOpenPlaylist,
                    onDelete = { deleteTarget = it },
                    onAddMusic = onCreatePlaylist
                )
                view.likedOpen -> MusicWideLikedPage(
                    songs = allLiked,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    backFocus = backFocus,
                    onBack = { likedOpen = false },
                    onPlayAt = playLikedAt,
                    onShuffle = { playAny(allLiked.shuffled(), 0) }
                )
                view.page == WidePage.PLAYLISTS -> {
                    val tiles = buildList {
                        add(
                            WideGridItem(
                                key = "liked",
                                title = stringResource(Res.string.music_lib_liked),
                                subtitle = musicWideSongCount(allLiked.size),
                                kind = WideTileKind.LIKED,
                                onClick = { likedOpen = true }
                            )
                        )
                        // your YouTube Music playlists are still coming: four quiet placeholders where they will be
                        if (accountLoading && accountPlaylists.isEmpty()) {
                            repeat(4) { i ->
                                add(
                                    WideGridItem(
                                        key = "loading:$i",
                                        title = "",
                                        subtitle = "",
                                        kind = WideTileKind.LOADING,
                                        onClick = {}
                                    )
                                )
                            }
                        }
                        // Watch later is YouTube's own list, not one of the person's playlists
                        accountPlaylists.filterNot { it.id == "WL" || it.title.trim().equals("Watch later", ignoreCase = true) }.forEach { p ->
                            add(
                                WideGridItem(
                                    key = "acct:${p.id}",
                                    title = p.title,
                                    subtitle = p.count?.let { musicWideSongCount(it) }
                                        ?: stringResource(Res.string.music_ui_music_playlist),
                                    artworkUrl = p.thumbnailUrl,
                                    onClick = { onOpenAccountPlaylist(p) }
                                )
                            )
                        }
                        if (importedPlaylists.isNotEmpty() || runningImports.isNotEmpty()) {
                            add(
                                WideGridItem(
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
                                WideGridItem(
                                    key = "local:${p.id}",
                                    title = p.name,
                                    subtitle = musicWideSongCount(p.songs.size),
                                    artworkUrl = p.songs.firstOrNull()?.thumbnailUrl,
                                    onClick = { onOpenPlaylist(p) },
                                    onLongClick = { deleteTarget = p }
                                )
                            )
                        }
                        add(
                            WideGridItem(
                                key = "new",
                                title = stringResource(Res.string.music_ui_new_playlist),
                                subtitle = stringResource(Res.string.music_lib_start_empty),
                                kind = WideTileKind.NEW,
                                onClick = onCreatePlaylist
                            )
                        )
                    }
                    MusicWideGrid(tiles)
                }
                view.page == WidePage.ALBUMS -> {
                    if (albums.isEmpty()) {
                        MusicWideCentered(MusicWideListMaxWidth) {
                            MusicWideEmpty(stringResource(Res.string.music_lib_empty_albums))
                        }
                    } else {
                        MusicWideGrid(
                            albums.map { (id, first, count) ->
                                val name = first.albumName ?: first.title
                                WideGridItem(
                                    key = "album:$id",
                                    title = name,
                                    subtitle = "${first.artist} · ${musicWideSongCount(count)}",
                                    artworkUrl = first.thumbnailUrl,
                                    onClick = {
                                        onOpenBrowse?.invoke(id, name, first.artist, first.thumbnailUrl, BrowseType.ALBUM)
                                    }
                                )
                            }
                        )
                    }
                }
                view.page == WidePage.ARTISTS -> {
                    if (artists.isEmpty()) {
                        MusicWideCentered(MusicWideListMaxWidth) {
                            MusicWideEmpty(stringResource(Res.string.music_lib_empty_artists))
                        }
                    } else {
                        MusicWideGrid(
                            artists.map { (id, first, count) ->
                                WideGridItem(
                                    key = "artist:$id",
                                    title = first.artist,
                                    subtitle = musicWideSongCount(count),
                                    artworkUrl = first.thumbnailUrl,
                                    kind = WideTileKind.ROUND,
                                    onClick = {
                                        onOpenBrowse?.invoke(id, first.artist, "", first.thumbnailUrl, BrowseType.ARTIST)
                                    }
                                )
                            }
                        )
                    }
                }
                view.page == WidePage.CACHED -> MusicWideCachedPage(
                    songs = cachedSongs,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    onPlay = playAny
                )
                view.page == WidePage.SONGS -> MusicWideSongsPage(
                    songs = allLiked,
                    currentId = playback.song?.videoId,
                    isPlaying = playback.isPlaying,
                    onPlay = playAny
                )
                else -> MusicWideDownloadsPage(onPlay = playAny)
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .focusGroup()
                    .semantics { contentDescription = sectionsDescription },
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                entries.forEach { (target, label, _) ->
                    MusicWideNavPill(
                        label = label,
                        selected = shownPage == target,
                        modifier = Modifier.focusRequester(pillFocus.getValue(target)),
                        onClick = { selectPage(target) }
                    )
                }
            }
            if (accountName != null) {
                // Fixed at the end of the row so it never scrolls out of reach.
                MusicWideIconButton(
                    icon = Icons.Default.Refresh,
                    description = refreshLabel,
                    tint = if (accountLoading) MusicPalette.textMuted else MusicPalette.text,
                    onClick = onRefreshAccount
                )
            }
            MusicWideIconButton(
                icon = Icons.Default.AccountCircle,
                description = accountName ?: stringResource(Res.string.music_ui_sign_in_to_youtube_music),
                tint = if (accountName != null) MusicPalette.accent else MusicPalette.textSecondary,
                onClick = { if (accountName == null) onSignIn() else onManageAccount() }
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** A pill button with an icon and a label; it lights up white while it has focus. */
@Composable
internal fun LibraryActionButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (focused) Color.White else MusicPalette.surfaceRaised)
            .border(
                2.dp,
                if (focused) Color.White else MusicPalette.border,
                RoundedCornerShape(50)
            )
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

/**
 * A local playlist on a wide window: the phone playlist page ([MusicLocalPlaylistPhone]) in a
 * centred column no wider than 640 dp, with its colour wash faded at the column's edges. A remote
 * lands on the page's first control as it opens.
 *
 * [onPlay] plays a position of the playlist as saved. The phone page plays the list as it is shown
 * (searched or sorted), so [onPlaySongs] should be wired to play any list; without it the page
 * plays the playlist in its own order from the song chosen. [onOpenNowPlaying] opens the player once
 * a radio has started, and [onArtistClick] adds the "Go to artist" row.
 */
@Composable
internal fun MusicLocalPlaylistScreen(
    playlist: StoredPlaylist,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onPlaySongs: ((songs: List<Song>, startIndex: Int) -> Unit)? = null,
    onOpenNowPlaying: () -> Unit = {},
    onArtistClick: ((name: String, artistId: String?) -> Unit)? = null,
) {
    val entry = remember { FocusRequester() }
    MusicWideInitialFocus(entry, key = playlist.id)
    MusicWideCentered(MusicWidePlaylistMaxWidth, modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .musicWideEdgeFade()
                .focusRequester(entry)
                .focusGroup()
        ) {
            MusicLocalPlaylistPhone(
                playlist = playlist,
                onBack = onBack,
                onPlay = { songs, startIndex ->
                    if (onPlaySongs != null) {
                        onPlaySongs(songs, startIndex)
                    } else {
                        val target = songs.getOrNull(startIndex)?.videoId
                        onPlay(playlist.songs.indexOfFirst { it.videoId == target }.coerceAtLeast(0))
                    }
                },
                onDelete = onDelete,
                onOpenNowPlaying = onOpenNowPlaying,
                onArtistClick = onArtistClick
            )
        }
    }
}
