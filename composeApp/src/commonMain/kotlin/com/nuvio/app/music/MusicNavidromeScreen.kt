package com.nuvio.app.music

import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.getString

private enum class NavidromeSection { ALBUMS, PLAYLISTS }

/**
 * Navidrome / Subsonic browser. Server details are typed directly into the on-screen form,
 * so no phone or TV remote is needed.
 */
@Composable
internal fun MusicNavidromeScreen(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    val config by MusicNavidrome.config.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val scope = rememberCoroutineScope()

    var showServerSetup by remember { mutableStateOf(false) }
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
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val closeFocus = remember { FocusRequester() }
    val visibleAlbumDetail = remember(albumDetail, dislikedKeys) {
        albumDetail?.withoutDisliked(dislikedKeys)
    }
    val visiblePlaylistDetail = remember(playlistDetail, dislikedKeys) {
        playlistDetail?.withoutDisliked(dislikedKeys)
    }

    LaunchedEffect(Unit) {
        MusicNavidrome.init()
        withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
    }

    LaunchedEffect(config.configured) {
        showServerSetup = !config.configured
    }

    LaunchedEffect(config.configured, reload) {
        if (!config.configured) return@LaunchedEffect
        loading = true
        error = null
        val albumsResult = withContext(musicIoDispatcher) { MusicNavidrome.albums() }
        val playlistsResult = withContext(musicIoDispatcher) { MusicNavidrome.playlists() }
        albumsResult.onSuccess { albums = it }
        playlistsResult.onSuccess { playlists = it }
        error = albumsResult.exceptionOrNull()?.message
            ?: playlistsResult.exceptionOrNull()?.message
        loading = false
    }

    LaunchedEffect(albumDetail?.album?.id) {
        val album = albumDetail?.album ?: return@LaunchedEffect
        if (albumDetail?.songs?.isNotEmpty() == true) return@LaunchedEffect
        detailLoading = true
        detailError = null
        withContext(musicIoDispatcher) { MusicNavidrome.album(album.id) }.fold(
            onSuccess = { albumDetail = it },
            onFailure = { detailError = it.message ?: kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_couldn_t_load_that_album) } }
        )
        detailLoading = false
    }

    LaunchedEffect(playlistDetail?.playlist?.id) {
        val playlist = playlistDetail?.playlist ?: return@LaunchedEffect
        if (playlistDetail?.songs?.isNotEmpty() == true) return@LaunchedEffect
        detailLoading = true
        detailError = null
        withContext(musicIoDispatcher) { MusicNavidrome.playlist(playlist.id) }.fold(
            onSuccess = { playlistDetail = it },
            onFailure = { detailError = it.message ?: kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_couldn_t_load_that_playlist) } }
        )
        detailLoading = false
    }

    PlatformBackHandler(enabled = true) {
        when {
            albumDetail != null -> albumDetail = null
            playlistDetail != null -> playlistDetail = null
            showServerSetup && config.configured -> showServerSetup = false
            else -> onClose()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 20.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                NavidromeCloseButton(
                    modifier = Modifier.focusRequester(closeFocus),
                    onClick = {
                        if (albumDetail != null) albumDetail = null
                        else if (playlistDetail != null) playlistDetail = null
                        else if (showServerSetup && config.configured) showServerSetup = false
                        else onClose()
                    }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Navidrome",
                        color = MusicPalette.text,
                        fontFamily = MusicDisplay,
                        fontSize = 34.sp,
                        lineHeight = 37.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            !config.configured -> "Link your Subsonic-compatible music server."
                            config.configured -> config.url
                            else -> "Link your server."
                        },
                        color = MusicPalette.textMuted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (config.configured && albumDetail == null && playlistDetail == null) {
                    NavidromePill(
                        icon = Icons.Default.Refresh,
                        label = stringResource(Res.string.profile_insights_refresh),
                        onClick = { reload++ }
                    )
                    NavidromePill(
                        icon = Icons.Default.Settings,
                        label = stringResource(Res.string.stream_info_server),
                        onClick = { showServerSetup = true }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            when {
                showServerSetup || !config.configured -> NavidromeSetupContent(
                    config = config,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onCancel = if (config.configured) {
                        { showServerSetup = false }
                    } else {
                        null
                    },
                    onConnect = { url, user, password, done, failed ->
                        scope.launch {
                            val result = withContext(musicIoDispatcher) {
                                MusicNavidrome.connect(url, user, password)
                            }
                            result.fold(
                                onSuccess = {
                                    showServerSetup = false
                                    done()
                                },
                                onFailure = { failed(it.message ?: kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_couldn_t_connect) }) }
                            )
                        }
                    }
                )

                visibleAlbumDetail != null -> AlbumDetailContent(
                    detail = visibleAlbumDetail,
                    loading = detailLoading,
                    error = detailError,
                    playback = playback,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onBack = { albumDetail = null },
                    onPlay = onPlay
                )

                visiblePlaylistDetail != null -> PlaylistDetailContent(
                    detail = visiblePlaylistDetail,
                    loading = detailLoading,
                    error = detailError,
                    playback = playback,
                    savedMessage = savedMessage,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onBack = { playlistDetail = null },
                    onPlay = onPlay,
                    onSave = {
                        val detail = visiblePlaylistDetail
                        if (detail != null && detail.songs.isNotEmpty()) {
                            MusicLibrary.importPlaylist(detail.playlist.name, detail.songs)
                            savedMessage = "Saved “${detail.playlist.name}” to Library."
                        }
                    }
                )

                else -> MusicLibraryContent(
                    section = section,
                    onSection = { section = it },
                    albums = albums,
                    playlists = playlists,
                    loading = loading,
                    error = error,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onRetry = { reload++ },
                    onAlbum = { albumDetail = NavidromeAlbumDetail(it, emptyList()) },
                    onPlaylist = { playlist ->
                        savedMessage = null
                        playlistDetail = NavidromePlaylistDetail(playlist, emptyList())
                    }
                )
            }
        }
    }
}

@Composable
private fun NavidromeSetupContent(
    config: NavidromeConfig,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)?,
    onConnect: (String, String, String, () -> Unit, (String) -> Unit) -> Unit
) {
    // Mobile users type the server details directly.
    NavidromeManualCard(
        config = config,
        modifier = modifier,
        onCancel = onCancel,
        onConnect = onConnect
    )
}

@Composable
private fun NavidromeManualCard(
    config: NavidromeConfig,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)?,
    onConnect: (String, String, String, () -> Unit, (String) -> Unit) -> Unit
) {
    var url by remember(config.url) { mutableStateOf(config.url) }
    var username by remember(config.username) { mutableStateOf(config.username) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(MusicPalette.surface)
            .border(1.dp, MusicPalette.border, RoundedCornerShape(20.dp))
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Cloud,
                contentDescription = null,
                tint = MusicPalette.accentTeal,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = stringResource(Res.string.music_ui_or_type_it_here),
                color = MusicPalette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(Res.string.music_ui_use_the_on_screen_keyboard_if_you_prefer_only_a_token_derive),
            color = MusicPalette.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Spacer(Modifier.height(14.dp))
        NavidromeField(
            label = stringResource(Res.string.live_tv_xtream_server),
            value = url,
            placeholder = stringResource(Res.string.music_ui_https_music_example_com),
            onValueChange = { url = it }
        )
        Spacer(Modifier.height(10.dp))
        NavidromeField(
            label = stringResource(Res.string.live_tv_username),
            value = username,
            placeholder = stringResource(Res.string.music_ui_your_navidrome_user),
            onValueChange = { username = it }
        )
        Spacer(Modifier.height(10.dp))
        NavidromeField(
            label = stringResource(Res.string.compose_auth_password),
            value = password,
            placeholder = stringResource(Res.string.music_ui_your_navidrome_password),
            onValueChange = { password = it },
            password = true
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(text = it, color = MusicPalette.error, fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            NavidromePill(
                icon = Icons.Default.CloudDone,
                label = if (busy) stringResource(Res.string.servers_connecting) else stringResource(Res.string.live_tv_connect),
                primary = true,
                enabled = !busy,
                onClick = {
                    busy = true
                    error = null
                    onConnect(url, username, password, {
                        busy = false
                    }, {
                        busy = false
                        error = it
                    })
                }
            )
            if (onCancel != null) {
                NavidromePill(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = stringResource(Res.string.action_cancel),
                    onClick = onCancel
                )
            }
        }
    }
}

@Composable
private fun MusicLibraryContent(
    section: NavidromeSection,
    onSection: (NavidromeSection) -> Unit,
    albums: List<NavidromeAlbum>,
    playlists: List<NavidromePlaylist>,
    loading: Boolean,
    error: String?,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
    onAlbum: (NavidromeAlbum) -> Unit,
    onPlaylist: (NavidromePlaylist) -> Unit
) {
    Column(modifier) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        NavidromeSectionPill(
            icon = Icons.Default.Album,
            label = stringResource(Res.string.music_ui_albums),
            selected = section == NavidromeSection.ALBUMS,
            count = albums.size,
            onClick = { onSection(NavidromeSection.ALBUMS) }
        )
        NavidromeSectionPill(
            icon = Icons.Default.PlaylistPlay,
            label = stringResource(Res.string.yt_tab_playlists),
            selected = section == NavidromeSection.PLAYLISTS,
            count = playlists.size,
            onClick = { onSection(NavidromeSection.PLAYLISTS) }
        )
    }
    Spacer(Modifier.height(12.dp))
    when {
        loading -> MusicLoading(Modifier.fillMaxWidth().height(240.dp))
        error != null -> MusicErrorState(
            message = error,
            onRetry = onRetry,
            modifier = Modifier.fillMaxWidth().height(260.dp)
        )
        section == NavidromeSection.ALBUMS && albums.isEmpty() -> NavidromeEmpty(
            stringResource(Res.string.music_ui_no_albums_on_this_server_yet)
        )
        section == NavidromeSection.PLAYLISTS && playlists.isEmpty() -> NavidromeEmpty(
            stringResource(Res.string.music_ui_no_playlists_on_this_server_yet)
        )
        section == NavidromeSection.ALBUMS -> LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(albums, key = { _, album -> album.id }) { _, album ->
                NavidromeBrowseRow(
                    title = album.name,
                    subtitle = album.artist,
                    coverArt = MusicNavidrome.coverUrl(
                        MusicNavidrome.config.value,
                        album.coverArt
                    ),
                    trailing = "${album.songCount} tracks",
                    onClick = { onAlbum(album) }
                )
            }
        }
        else -> LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(playlists, key = { _, playlist -> playlist.id }) { _, playlist ->
                NavidromeBrowseRow(
                    title = playlist.name,
                    subtitle = playlist.owner ?: stringResource(Res.string.music_ui_navidrome_playlist),
                    coverArt = MusicNavidrome.coverUrl(
                        MusicNavidrome.config.value,
                        playlist.coverArt
                    ),
                    trailing = "${playlist.songCount} tracks",
                    onClick = { onPlaylist(playlist) }
                )
            }
        }
    }
    }
}

@Composable
private fun AlbumDetailContent(
    detail: NavidromeAlbumDetail,
    loading: Boolean,
    error: String?,
    playback: MusicPlaybackState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavidromeBackButton(onBack)
        Spacer(Modifier.width(14.dp))
        MusicArtwork(
            url = detail.album.coverArt?.let { MusicNavidrome.coverUrl(MusicNavidrome.config.value, it) },
            modifier = Modifier.size(84.dp),
            cornerRadius = 12.dp,
            iconSize = 28.dp,
            artworkPx = 480
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = detail.album.name,
                color = MusicPalette.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail.album.artist,
                color = MusicPalette.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${detail.songs.size} tracks",
                color = MusicPalette.textMuted,
                fontSize = 10.sp
            )
        }
        NavidromePill(
            icon = Icons.Default.PlayArrow,
            label = stringResource(Res.string.music_ui_play_album),
            primary = true,
            onClick = { if (detail.songs.isNotEmpty()) onPlay(detail.songs, 0) }
        )
    }
    Spacer(Modifier.height(10.dp))
    NavidromeSongList(
        songs = detail.songs,
        loading = loading,
        error = error,
        playback = playback,
        modifier = Modifier.weight(1f),
        onPlay = onPlay
    )
    }
}

@Composable
private fun PlaylistDetailContent(
    detail: NavidromePlaylistDetail,
    loading: Boolean,
    error: String?,
    playback: MusicPlaybackState,
    savedMessage: String?,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onSave: () -> Unit
) {
    Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavidromeBackButton(onBack)
        Spacer(Modifier.width(14.dp))
        MusicArtwork(
            url = detail.playlist.coverArt?.let {
                MusicNavidrome.coverUrl(MusicNavidrome.config.value, it)
            },
            modifier = Modifier.size(84.dp),
            cornerRadius = 12.dp,
            iconSize = 28.dp,
            artworkPx = 480
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = detail.playlist.name,
                color = MusicPalette.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail.playlist.owner ?: stringResource(Res.string.music_ui_navidrome_playlist),
                color = MusicPalette.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${detail.songs.size} tracks",
                color = MusicPalette.textMuted,
                fontSize = 10.sp
            )
            savedMessage?.let {
                Text(text = it, color = MusicPalette.accentTeal, fontSize = 10.sp)
            }
        }
        NavidromePill(
            icon = Icons.Default.PlayArrow,
            label = stringResource(Res.string.action_play),
            primary = true,
            onClick = { if (detail.songs.isNotEmpty()) onPlay(detail.songs, 0) }
        )
        Spacer(Modifier.width(8.dp))
        NavidromePill(
            icon = Icons.Default.Save,
            label = stringResource(Res.string.music_ui_save_to_library),
            onClick = onSave
        )
    }
    Spacer(Modifier.height(10.dp))
    NavidromeSongList(
        songs = detail.songs,
        loading = loading,
        error = error,
        playback = playback,
        modifier = Modifier.weight(1f),
        onPlay = onPlay
    )
    }
}

@Composable
private fun NavidromeSongList(
    songs: List<Song>,
    loading: Boolean,
    error: String?,
    playback: MusicPlaybackState,
    modifier: Modifier = Modifier,
    onPlay: (List<Song>, Int) -> Unit
) {
    when {
        loading -> MusicLoading(modifier)
        error != null -> MusicErrorState(
            message = error,
            onRetry = {},
            modifier = modifier
        )
        songs.isEmpty() -> Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(Res.string.music_ui_this_collection_is_empty),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp
            )
        }
        else -> LazyColumn(
            modifier,
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(songs, key = { index, song -> "${song.videoId}#$index" }) { index, song ->
                MusicTrackRow(
                    song = song,
                    index = index,
                    isCurrent = playback.song?.videoId == song.videoId,
                    isPlaying = playback.isPlaying && playback.song?.videoId == song.videoId,
                    onClick = { onPlay(songs, index) },
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun NavidromeBrowseRow(
    title: String,
    subtitle: String,
    coverArt: String?,
    trailing: String,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(
                2.dp,
                if (focused) Color.White else Color.Transparent,
                RoundedCornerShape(11.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MusicArtwork(
            url = coverArt,
            modifier = Modifier.size(48.dp),
            cornerRadius = 8.dp,
            iconSize = 20.dp,
            artworkPx = 480
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = MusicPalette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(text = trailing, color = MusicPalette.textMuted, fontSize = 10.sp)
    }
}

@Composable
private fun NavidromeSectionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    count: Int,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    focused -> MusicPalette.text
                    selected -> MusicPalette.accentSoft
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(
                2.dp,
                if (focused) MusicPalette.text else Color.Transparent,
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused) MusicPalette.background else MusicPalette.accent,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = if (focused) MusicPalette.background else MusicPalette.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = count.toString(),
            color = if (focused) MusicPalette.textMuted else MusicPalette.textMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun NavidromePill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    !enabled -> MusicPalette.surfaceRaised
                    focused -> MusicPalette.text
                    primary -> MusicPalette.accent
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(
                2.dp,
                if (focused) MusicPalette.text else MusicPalette.border,
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                !enabled -> MusicPalette.textMuted
                focused -> MusicPalette.background
                primary -> MusicPalette.background
                else -> MusicPalette.text
            },
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = when {
                !enabled -> MusicPalette.textMuted
                focused -> MusicPalette.background
                primary -> MusicPalette.background
                else -> MusicPalette.text
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun NavidromeField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    password: Boolean = false
) {
    MusicTextField(
        label = label,
        value = value,
        placeholder = placeholder,
        onValueChange = onValueChange,
        password = password,
        fontSize = 13.sp
    )
}

@Composable
private fun NavidromeBackButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused) Color.White else MusicPalette.border, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(Res.string.action_back),
            tint = if (focused) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun NavidromeCloseButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused) Color.White else MusicPalette.border, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(Res.string.music_ui_close_navidrome),
            tint = if (focused) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun NavidromeEmpty(text: String) {
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        Text(text = text, color = MusicPalette.textSecondary, fontSize = 13.sp)
    }
}
