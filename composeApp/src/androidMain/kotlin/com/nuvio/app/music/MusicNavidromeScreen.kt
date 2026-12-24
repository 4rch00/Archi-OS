package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private enum class NavidromeSection { ALBUMS, PLAYLISTS }

/**
 * Navidrome (and any Subsonic-style server). A first-time visit shows the sign-in form; once
 * connected the page lists albums and playlists, and each one opens to its songs.
 */
@Composable
internal fun MusicNavidromeScreen(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    /**
     * Opens an album in the app's normal detail page instead of this screen's own album view. Called
     * with the "navidrome:album:<id>" browse id, title, artist, cover URL and type; when it is null the
     * album opens here as before.
     */
    onOpenPage: ((browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit)? = null
) {
    val context = LocalContext.current
    val config by MusicNavidrome.config.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val scope = rememberCoroutineScope()

    var showServerSetup by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(NavidromeSection.ALBUMS) }
    var albums by remember { mutableStateOf<List<NavidromeAlbum>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<NavidromePlaylist>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var albumDetail by remember { mutableStateOf<NavidromeAlbumDetail?>(null) }
    var playlistDetail by remember { mutableStateOf<NavidromePlaylistDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var detailReload by remember { mutableIntStateOf(0) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val couldntLoadAlbum = stringResource(Res.string.music_ui_couldn_t_load_that_album)
    val couldntLoadPlaylist = stringResource(Res.string.music_ui_couldn_t_load_that_playlist)
    val couldntConnect = stringResource(Res.string.music_ui_couldn_t_connect)
    val navidromePlaylistLabel = stringResource(Res.string.music_ui_navidrome_playlist)

    LaunchedEffect(Unit) {
        MusicNavidrome.init(context)
    }

    LaunchedEffect(config.configured) {
        showServerSetup = !config.configured
    }

    LaunchedEffect(config.configured, reload) {
        if (!config.configured) return@LaunchedEffect
        loading = true
        error = null
        val albumsResult = withContext(Dispatchers.IO) { MusicNavidrome.albums() }
        val playlistsResult = withContext(Dispatchers.IO) { MusicNavidrome.playlists() }
        albumsResult.onSuccess { albums = it }
        playlistsResult.onSuccess { playlists = it }
        error = albumsResult.exceptionOrNull()?.message
            ?: playlistsResult.exceptionOrNull()?.message
        loading = false
    }

    LaunchedEffect(albumDetail?.album?.id, detailReload) {
        val album = albumDetail?.album ?: return@LaunchedEffect
        if (albumDetail?.songs?.isNotEmpty() == true) return@LaunchedEffect
        detailLoading = true
        detailError = null
        withContext(Dispatchers.IO) { MusicNavidrome.album(album.id) }.fold(
            onSuccess = { albumDetail = it },
            onFailure = { detailError = it.message ?: couldntLoadAlbum }
        )
        detailLoading = false
    }

    LaunchedEffect(playlistDetail?.playlist?.id, detailReload) {
        val playlist = playlistDetail?.playlist ?: return@LaunchedEffect
        if (playlistDetail?.songs?.isNotEmpty() == true) return@LaunchedEffect
        detailLoading = true
        detailError = null
        withContext(Dispatchers.IO) { MusicNavidrome.playlist(playlist.id) }.fold(
            onSuccess = { playlistDetail = it },
            onFailure = { detailError = it.message ?: couldntLoadPlaylist }
        )
        detailLoading = false
    }

    val goBack: () -> Unit = {
        when {
            albumDetail != null -> albumDetail = null
            playlistDetail != null -> playlistDetail = null
            showServerSetup && config.configured -> showServerSetup = false
            else -> onClose()
        }
    }
    BackHandler(onBack = goBack)

    val album = albumDetail
    val playlist = playlistDetail
    val setup = showServerSetup || !config.configured
    val inLibrary = !setup && album == null && playlist == null

    SrcPage(
        title = when {
            setup -> stringResource(Res.string.music_src_navidrome_title)
            album != null -> album.album.name
            playlist != null -> playlist.playlist.name
            else -> stringResource(Res.string.music_src_navidrome_title)
        },
        subtitle = when {
            setup && config.configured -> srcHost(config.url)
            setup -> stringResource(Res.string.music_src_navidrome_setup_sub)
            album != null -> album.album.artist
            playlist != null -> playlist.playlist.owner ?: navidromePlaylistLabel
            else -> srcHost(config.url)
        },
        onBack = goBack,
        scrollable = setup,
        trailing = {
            if (inLibrary) {
                SrcIconButton(
                    icon = Icons.Default.Refresh,
                    label = stringResource(Res.string.profile_insights_refresh),
                    onClick = { reload++ }
                )
                SrcIconButton(
                    icon = Icons.Default.Settings,
                    label = stringResource(Res.string.music_src_server_settings),
                    onClick = { showServerSetup = true }
                )
            }
        },
        overlay = {
            if (showRemove) {
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_src_navidrome_remove_title),
                    body = stringResource(Res.string.music_src_server_remove_body),
                    confirmLabel = stringResource(Res.string.action_remove),
                    onConfirm = {
                        showRemove = false
                        albums = emptyList()
                        playlists = emptyList()
                        MusicNavidrome.disconnect(context)
                    },
                    onDismiss = { showRemove = false }
                )
            }
        }
    ) {
        when {
            setup -> NavidromeSetupForm(
                config = config,
                onCancel = if (config.configured) {
                    { showServerSetup = false }
                } else {
                    null
                },
                onRemove = if (config.configured) {
                    { showRemove = true }
                } else {
                    null
                },
                onConnect = { url, user, password, done, failed ->
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            MusicNavidrome.connect(context, url, user, password)
                        }
                        result.fold(
                            onSuccess = {
                                showServerSetup = false
                                done()
                            },
                            onFailure = { failed(it.message ?: couldntConnect) }
                        )
                    }
                }
            )

            album != null -> NavidromeSongsPage(
                coverUrl = album.album.coverArt?.let { MusicNavidrome.coverUrl(MusicNavidrome.config.value, it) },
                songs = album.songs,
                loading = detailLoading,
                error = detailError,
                playback = playback,
                playLabel = stringResource(Res.string.music_ui_play_album),
                savedMessage = null,
                onSave = null,
                onRetry = {
                    detailError = null
                    detailReload++
                },
                onPlay = onPlay
            )

            playlist != null -> NavidromeSongsPage(
                coverUrl = playlist.playlist.coverArt?.let {
                    MusicNavidrome.coverUrl(MusicNavidrome.config.value, it)
                },
                songs = playlist.songs,
                loading = detailLoading,
                error = detailError,
                playback = playback,
                playLabel = stringResource(Res.string.action_play),
                savedMessage = savedMessage,
                onSave = {
                    if (playlist.songs.isNotEmpty()) {
                        MusicLibrary.importPlaylist(playlist.playlist.name, playlist.songs)
                        scope.launch {
                            savedMessage = getString(Res.string.music_src_saved_to_library, playlist.playlist.name)
                        }
                    }
                },
                onRetry = {
                    detailError = null
                    detailReload++
                },
                onPlay = onPlay
            )

            else -> NavidromeLibrary(
                section = section,
                onSection = { section = it },
                albums = albums,
                playlists = playlists,
                loading = loading,
                error = error,
                playlistFallback = navidromePlaylistLabel,
                onRetry = { reload++ },
                onServer = { showServerSetup = true },
                onAlbum = { picked ->
                    val openPage = onOpenPage
                    if (openPage != null) {
                        openPage(
                            MusicNavidromeIds.albumBrowseId(picked.id),
                            picked.name,
                            picked.artist,
                            MusicNavidrome.coverUrl(MusicNavidrome.config.value, picked.coverArt),
                            BrowseType.ALBUM
                        )
                    } else {
                        albumDetail = NavidromeAlbumDetail(picked, emptyList())
                    }
                },
                onPlaylist = { picked ->
                    savedMessage = null
                    playlistDetail = NavidromePlaylistDetail(picked, emptyList())
                }
            )
        }
    }
}

@Composable
private fun NavidromeSetupForm(
    config: NavidromeConfig,
    onCancel: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onConnect: (String, String, String, () -> Unit, (String) -> Unit) -> Unit
) {
    var url by remember(config.url) { mutableStateOf(config.url) }
    var username by remember(config.username) { mutableStateOf(config.username) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val ready = url.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    val connect: () -> Unit = {
        if (!busy && ready) {
            busy = true
            error = null
            onConnect(url, username, password, { busy = false }, {
                busy = false
                error = it
            })
        }
    }

    SrcPanel(
        icon = Icons.Default.Cloud,
        title = stringResource(Res.string.music_ui_connect_your_server),
        summary = stringResource(Res.string.music_src_navidrome_form_sub)
    ) {
        SrcField(
            label = stringResource(Res.string.music_src_server_address),
            value = url,
            onValueChange = {
                url = it
                error = null
            },
            placeholder = stringResource(Res.string.music_ui_https_music_example_com),
            helper = stringResource(Res.string.music_src_server_address_helper),
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next,
            enabled = !busy
        )
        SrcField(
            label = stringResource(Res.string.live_tv_username),
            value = username,
            onValueChange = {
                username = it
                error = null
            },
            placeholder = stringResource(Res.string.music_ui_your_navidrome_user),
            imeAction = ImeAction.Next,
            enabled = !busy
        )
        SrcField(
            label = stringResource(Res.string.compose_auth_password),
            value = password,
            onValueChange = {
                password = it
                error = null
            },
            placeholder = stringResource(Res.string.music_ui_your_navidrome_password),
            password = true,
            imeAction = ImeAction.Done,
            enabled = !busy,
            onImeAction = connect
        )
        error?.let { raw ->
            SrcStateCard(
                tone = SrcTone.Error,
                title = stringResource(Res.string.music_src_connect_failed_title),
                body = stringResource(Res.string.music_src_connect_failed_body)
            ) {
                if (raw.isNotBlank()) SrcDetails(text = raw)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = if (busy) {
                    stringResource(Res.string.servers_connecting)
                } else {
                    stringResource(Res.string.live_tv_connect)
                },
                onClick = connect,
                icon = Icons.Default.Cloud,
                style = SrcPillStyle.Main,
                enabled = ready,
                busy = busy
            )
            if (onCancel != null) {
                SrcPill(
                    label = stringResource(Res.string.action_cancel),
                    onClick = onCancel,
                    enabled = !busy
                )
            }
        }
        SrcDetails(text = stringResource(Res.string.music_src_navidrome_security))
    }
    if (onRemove != null) {
        SrcPill(
            label = stringResource(Res.string.music_src_remove_server),
            onClick = onRemove,
            icon = Icons.Default.Delete,
            style = SrcPillStyle.Danger,
            enabled = !busy
        )
    }
}

@Composable
private fun ColumnScope.NavidromeLibrary(
    section: NavidromeSection,
    onSection: (NavidromeSection) -> Unit,
    albums: List<NavidromeAlbum>,
    playlists: List<NavidromePlaylist>,
    loading: Boolean,
    error: String?,
    playlistFallback: String,
    onRetry: () -> Unit,
    onServer: () -> Unit,
    onAlbum: (NavidromeAlbum) -> Unit,
    onPlaylist: (NavidromePlaylist) -> Unit
) {
    SrcSegmented(
        options = listOf(
            stringResource(Res.string.music_src_tab_with_count, stringResource(Res.string.music_ui_albums), albums.size),
            stringResource(Res.string.music_src_tab_with_count, stringResource(Res.string.yt_tab_playlists), playlists.size)
        ),
        selectedIndex = if (section == NavidromeSection.ALBUMS) 0 else 1,
        onSelect = { onSection(if (it == 0) NavidromeSection.ALBUMS else NavidromeSection.PLAYLISTS) }
    )
    when {
        loading -> SrcLoadingCard(stringResource(Res.string.music_src_library_loading))
        error != null -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_library_failed_title),
            body = stringResource(Res.string.music_src_library_failed_body)
        ) {
            if (error.isNotBlank()) SrcDetails(text = error)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SrcPill(
                    label = stringResource(Res.string.music_src_try_again),
                    onClick = onRetry,
                    icon = Icons.Default.Refresh,
                    style = SrcPillStyle.Main
                )
                SrcPill(
                    label = stringResource(Res.string.music_src_server_settings),
                    onClick = onServer,
                    icon = Icons.Default.Settings
                )
            }
        }
        section == NavidromeSection.ALBUMS && albums.isEmpty() -> SrcStateCard(
            title = stringResource(Res.string.music_src_no_albums_title),
            body = stringResource(Res.string.music_src_no_albums_body)
        )
        section == NavidromeSection.PLAYLISTS && playlists.isEmpty() -> SrcStateCard(
            title = stringResource(Res.string.music_src_no_playlists_title),
            body = stringResource(Res.string.music_src_no_playlists_body)
        )
        section == NavidromeSection.ALBUMS -> LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 28.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(albums, key = { it.id }) { album ->
                SrcListRow(
                    title = album.name,
                    subtitle = album.artist,
                    onClick = { onAlbum(album) },
                    leading = {
                        MusicArtwork(
                            url = MusicNavidrome.coverUrl(MusicNavidrome.config.value, album.coverArt),
                            modifier = Modifier.size(52.dp),
                            cornerRadius = 12.dp,
                            iconSize = 22.dp,
                            artworkPx = 480
                        )
                    },
                    trailing = { SongCountText(album.songCount) }
                )
            }
        }
        else -> LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 28.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(playlists, key = { it.id }) { playlist ->
                SrcListRow(
                    title = playlist.name,
                    subtitle = playlist.owner ?: playlistFallback,
                    onClick = { onPlaylist(playlist) },
                    leading = {
                        MusicArtwork(
                            url = MusicNavidrome.coverUrl(MusicNavidrome.config.value, playlist.coverArt),
                            modifier = Modifier.size(52.dp),
                            cornerRadius = 12.dp,
                            iconSize = 22.dp,
                            artworkPx = 480
                        )
                    },
                    trailing = { SongCountText(playlist.songCount) }
                )
            }
        }
    }
}

@Composable
private fun SongCountText(count: Int) {
    Text(
        text = if (count == 1) {
            stringResource(Res.string.music_src_one_song)
        } else {
            stringResource(Res.string.music_src_n_songs, count)
        },
        color = MusicPalette.textMuted,
        fontSize = 13.sp
    )
}

@Composable
private fun ColumnScope.NavidromeSongsPage(
    coverUrl: String?,
    songs: List<Song>,
    loading: Boolean,
    error: String?,
    playback: MusicPlayer.State,
    playLabel: String,
    savedMessage: String?,
    onSave: (() -> Unit)?,
    onRetry: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        MusicArtwork(
            url = coverUrl,
            modifier = Modifier.size(96.dp),
            cornerRadius = 20.dp,
            iconSize = 32.dp,
            artworkPx = 480
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SrcPill(
                label = playLabel,
                onClick = { if (songs.isNotEmpty()) onPlay(songs, 0) },
                icon = Icons.Default.PlayArrow,
                style = SrcPillStyle.Main,
                enabled = songs.isNotEmpty()
            )
            if (onSave != null) {
                SrcPill(
                    label = stringResource(Res.string.music_ui_save_to_library),
                    onClick = onSave,
                    icon = Icons.Default.Save,
                    enabled = songs.isNotEmpty()
                )
            }
        }
    }
    if (onSave != null) ImportLikesToggle()
    savedMessage?.let { SrcStateCard(tone = SrcTone.Good, title = it) }
    when {
        loading -> SrcLoadingCard(stringResource(Res.string.music_src_songs_loading))
        error != null -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_songs_failed_title),
            body = stringResource(Res.string.music_src_library_failed_body)
        ) {
            if (error.isNotBlank()) SrcDetails(text = error)
            SrcPill(
                label = stringResource(Res.string.music_src_try_again),
                onClick = onRetry,
                icon = Icons.Default.Refresh,
                style = SrcPillStyle.Main
            )
        }
        songs.isEmpty() -> SrcStateCard(
            title = stringResource(Res.string.music_src_songs_empty_title),
            body = stringResource(Res.string.music_ui_this_collection_is_empty)
        )
        else -> LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 28.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(songs.size, key = { index -> "${songs[index].videoId}#$index" }) { index ->
                val song = songs[index]
                MusicTrackRow(
                    song = song,
                    index = index,
                    isCurrent = playback.song?.videoId == song.videoId,
                    isPlaying = playback.isPlaying && playback.song?.videoId == song.videoId,
                    onClick = { onPlay(songs, index) },
                    modifier = Modifier.padding(horizontal = 0.dp)
                )
            }
        }
    }
}
