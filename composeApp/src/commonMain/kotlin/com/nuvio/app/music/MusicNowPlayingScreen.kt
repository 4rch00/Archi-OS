package com.nuvio.app.music

import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlayerSpeedPopup
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.audio.MusicBitPerfectUsb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_settings_title
import org.jetbrains.compose.resources.stringResource
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

private enum class NowPlayingTab(val labelRes: StringResource) {
    LYRICS(Res.string.music_ui_lyrics),
    QUEUE(Res.string.settings_playback_page_up_next),
    INFO(Res.string.music_ui_info),
}

@Composable
internal fun MusicNowPlayingScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMusicVideo: (Song, Long) -> Unit,
    onOpenAlbum: (browseId: String?, title: String, artist: String, thumbnailUrl: String?) -> Unit,
    onOpenArtist: (browseId: String?, name: String, thumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by MusicPlayer.state.collectAsState()
    val playbackSpeed by MusicSettings.playbackSpeed.collectAsState()
    var speedPickerVisible by remember { mutableStateOf(false) }
    val liked by MusicLibrary.liked.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lyricsViewModel: MusicLyricsViewModel = viewModel { MusicLyricsViewModel() }
    val lyricsState by lyricsViewModel.state.collectAsState()
    val song = state.song
    var displayArtworkUrl by remember(song?.videoId, song?.thumbnailUrl) {
        mutableStateOf(song?.thumbnailUrl)
    }
    val albumId = song?.albumId?.takeIf { it.isNotBlank() }
    val artistId = song?.artistId?.takeIf { it.isNotBlank() }
        ?: song?.artists?.firstOrNull { !it.browseId.isNullOrBlank() }?.browseId
    val albumTitle = song?.albumName?.takeIf { it.isNotBlank() }
        ?: song?.title?.takeIf { it.isNotBlank() }
    val artistName = song?.artist?.takeIf { it.isNotBlank() }
    val openAlbum: (() -> Unit)? = albumTitle?.let { title ->
        {
            onOpenAlbum(
                albumId,
                title,
                artistName.orEmpty(),
                song?.thumbnailUrl
            )
        }
    }
    val openArtist: (() -> Unit)? = artistName?.let { name ->
        { onOpenArtist(artistId, name, song?.thumbnailUrl) }
    }
    val artOpen = openAlbum ?: openArtist
    val isLiked = song?.videoId?.let { id -> liked.any { it.videoId == id } } == true
    val isDisliked = song?.isDisliked(dislikedKeys) == true
    fun toggleDislike(target: Song) {
        val nowDisliked = MusicPlayer.toggleDislike(target)
        if (nowDisliked && isLiked) {
            // A song you dislike is not one you like.
            MusicLibrary.toggleLike(target)
            when {
                target.videoId.startsWith("navidrome:") ->
                    scope.launch(musicIoDispatcher) { MusicNavidrome.setStarred(target, false) }
                target.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(target, false)
            }
        }
    }
    val downloadEntry = song?.videoId?.let { downloads.entry(it) }
    val downloadStarting = song?.videoId?.let { downloads.starting.containsKey(it) } == true
    val downloadActive = downloadStarting ||
        downloadEntry?.status == MusicDownloadStatus.DOWNLOADING ||
        downloadEntry?.status == MusicDownloadStatus.QUEUED ||
        downloadEntry?.status == MusicDownloadStatus.PAUSED
    val downloaded = downloadEntry?.status == MusicDownloadStatus.COMPLETE
    val downloadProgress: Float? = when {
        downloaded -> 1f
        downloadStarting -> 0f
        downloadEntry?.status == MusicDownloadStatus.DOWNLOADING ||
            downloadEntry?.status == MusicDownloadStatus.QUEUED ||
            downloadEntry?.status == MusicDownloadStatus.PAUSED ->
            downloadEntry.progress
        else -> null
    }
    val playFocus = remember { FocusRequester() }
    val firstPickerFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val colors = musicAuroraColors(displayArtworkUrl ?: song?.title)
    val shareLabel = stringResource(Res.string.music_ui_share)
    val playInteraction = remember { MutableInteractionSource() }
    val playFocused by playInteraction.collectIsFocusedAsState()
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var lyricsExpanded by remember { mutableStateOf(false) }
    var activePanel by remember { mutableStateOf<NowPlayingTab?>(null) }
    var nowTab by remember { mutableStateOf(NowPlayingTab.LYRICS) }
    var showSignalPath by remember { mutableStateOf(false) }

    LaunchedEffect(song?.videoId, song?.title, song?.artist) {
        displayArtworkUrl = song?.thumbnailUrl
        if (song != null) displayArtworkUrl = MusicArtworkResolver.resolve(song)
    }

    DisposableEffect(Unit) {
        MusicPlayer.setFastProgress(true)
        onDispose { MusicPlayer.setFastProgress(false) }
    }

    LaunchedEffect(song?.videoId) {
        lyricsExpanded = false
        activePanel = null
        nowTab = NowPlayingTab.LYRICS
        lyricsViewModel.load(song)
        MusicPlayer.prepareVideoForCurrentTrack()
    }

    LaunchedEffect(showPlaylistPicker) {
        if (showPlaylistPicker) {
            withFrameNanos { }
            runCatching { firstPickerFocus.requestFocus() }
        }
    }

    PlatformBackHandler(enabled = !showPlaylistPicker && activePanel == null) {
        onClose()
    }

    PlatformBackHandler(enabled = showPlaylistPicker) {
        showPlaylistPicker = false
    }

    PlatformBackHandler(enabled = activePanel != null && !showPlaylistPicker) {
        activePanel = null
    }

    LaunchedEffect(windowInfo) {
        // A dialog's window receives focus after its content composes. Wait for that focus,
        // then hand the remote to the play button.
        snapshotFlow { windowInfo.isWindowFocused }.collect { isWindowFocused ->
            if (isWindowFocused) {
                runCatching { playFocus.requestFocus() }
            }
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(MusicPalette.background)) {
        val pageWidth = maxWidth
        val pageHeight = maxHeight
        val touchUi = true
        val compact = touchUi && pageWidth < 720.dp
        val short = touchUi && pageHeight < 560.dp
        val artworkMotion by rememberInfiniteTransition(label = "now-playing-artwork").animateFloat(
            initialValue = 1.025f,
            targetValue = if (state.isPlaying) 1.075f else 1.025f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18_000, easing = LinearEasing),
                repeatMode = AnimationRepeatMode.Reverse
            ),
            label = "artwork-motion"
        )
        MusicAuroraBackground(
            seed = song?.thumbnailUrl ?: song?.title,
            modifier = Modifier.fillMaxSize()
        )
        MusicArtwork(
            url = displayArtworkUrl,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val scale = if (state.isPlaying) artworkMotion else 1.025f
                scaleX = scale
                scaleY = scale
            },
            cornerRadius = 0.dp,
            iconSize = 96.dp,
            artworkPx = 1600,
            preferHighResolutionVideoThumbnail = true,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x8808070B),
                            Color(0x1108070B),
                            Color(0x7708070B),
                            Color(0xF208070B),
                            MusicPalette.background
                        )
                    )
                )
        )

        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(
                    horizontal = if (compact) 18.dp else 40.dp,
                    vertical = if (compact) 8.dp else 14.dp
                )
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NowHeaderButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    label = stringResource(Res.string.action_close),
                    modifier = Modifier.focusProperties { down = playFocus },
                    onClick = onClose
                )
                Spacer(Modifier.width(if (compact) 9.dp else 14.dp))
                Text(
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    text = if (compact) stringResource(Res.string.music_ui_now_playing_nuvio_one_music) else kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_now_playing) },
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = if (compact) 9.sp else 11.sp,
                    letterSpacing = if (compact) 1.6.sp else 2.4.sp,
                    fontWeight = FontWeight.Bold
                )
                if (song != null && song.localUri.isNullOrBlank()) {
                    NowHeaderButton(
                        icon = when {
                            downloaded -> Icons.Default.DownloadDone
                            downloadActive || downloadStarting -> Icons.Default.Close
                            downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                Icons.Default.Refresh
                            else -> Icons.Default.Download
                        },
                        label = when {
                            downloaded -> "Downloaded"
                            downloadActive || downloadStarting -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_cancel_download) }
                            downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                stringResource(Res.string.music_ui_retry_download)
                            else -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_download_this_track) }
                        },
                        active = downloaded,
                        progress = downloadProgress,
                        onClick = {
                            when {
                                downloaded -> Unit
                                downloadActive || downloadStarting ->
                                    MusicDownloads.cancel(song.videoId)
                                downloadEntry?.status == MusicDownloadStatus.FAILED ->
                                    MusicDownloads.retry(downloadEntry)
                                else -> MusicDownloads.download(song)
                            }
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                }
                if (song != null) {
                    NowHeaderButton(
                        icon = Icons.Default.Share,
                        label = shareLabel,
                        onClick = {
                            val publicId = song.videoId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
                            val trackText = buildString {
                                append(song.title)
                                if (song.artist.isNotBlank()) append(" — ${song.artist}")
                                publicId?.let { append("\nhttps://music.youtube.com/watch?v=$it") }
                            }
                            shareMusicText(text = trackText, chooserTitle = shareLabel)
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box {
                    NowHeaderButton(
                        icon = Icons.Default.Speed,
                        label = "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(playbackSpeed)}",
                        onClick = { speedPickerVisible = true }
                    )
                    PlayerSpeedPopup(
                        visible = speedPickerVisible,
                        currentSpeed = playbackSpeed,
                        onSpeedSelected = MusicPlayer::setPlaybackSpeed,
                        onDismiss = { speedPickerVisible = false },
                        range = PlaybackSpeedRange.Music
                    )
                }
                Spacer(Modifier.width(8.dp))
                NowHeaderButton(
                    icon = Icons.Default.Settings,
                    label = stringResource(Res.string.music_settings_title),
                    onClick = onOpenSettings
                )
            }

            Spacer(Modifier.height(10.dp))

            if (touchUi) {
                Column(
                    Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Spacer(Modifier.weight(1f))
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = state.playbackSource?.let { source ->
                                stringResource(Res.string.music_ui_playing_from_source, source.uppercase())
                            } ?: if (song?.localUri != null) {
                                stringResource(Res.string.music_ui_playing_from_device)
                            } else {
                                stringResource(Res.string.music_ui_playing_from_nuvio)
                            },
                            color = MusicPalette.accentTeal,
                            fontSize = 10.sp,
                            letterSpacing = 1.8.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = song?.title ?: stringResource(Res.string.music_ui_nothing_playing),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = if (compact) 29.sp else 38.sp,
                            lineHeight = if (compact) 34.sp else 43.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = song?.artist.orEmpty(),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier
                        )
                        if (!song?.albumName.isNullOrBlank()) {
                            Text(
                                text = song?.albumName.orEmpty(),
                                color = Color.White.copy(alpha = 0.58f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (openAlbum != null) Modifier.clickable(onClick = openAlbum) else Modifier
                            )
                        }

                        Spacer(Modifier.height(15.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlayerIconButton(
                                icon = Icons.Default.Lyrics,
                                label = stringResource(NowPlayingTab.LYRICS.labelRes),
                                active = activePanel == NowPlayingTab.LYRICS,
                            ) { activePanel = NowPlayingTab.LYRICS }
                            PlayerIconButton(
                                icon = Icons.Default.QueueMusic,
                                label = stringResource(NowPlayingTab.QUEUE.labelRes),
                                active = activePanel == NowPlayingTab.QUEUE,
                            ) { activePanel = NowPlayingTab.QUEUE }
                            PlayerIconButton(
                                icon = Icons.Default.Info,
                                label = stringResource(NowPlayingTab.INFO.labelRes),
                                active = activePanel == NowPlayingTab.INFO,
                            ) { activePanel = NowPlayingTab.INFO }
                            PlayerIconButton(
                                icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                label = if (isLiked) stringResource(Res.string.youtube_ui_liked) else stringResource(Res.string.music_ui_like),
                                active = isLiked,
                                onClick = {
                                    song?.let {
                                        val likedNow = MusicLibrary.toggleLike(it)
                                        when {
                                            it.videoId.startsWith("navidrome:") -> scope.launch(musicIoDispatcher) {
                                                MusicNavidrome.setStarred(it, likedNow)
                                            }
                                            it.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(it, likedNow)
                                        }
                                    }
                                }
                            )
                            PlayerIconButton(
                                icon = Icons.Default.ThumbDown,
                                label = if (isDisliked) stringResource(Res.string.music_np_disliked) else stringResource(Res.string.music_np_dislike),
                                active = isDisliked,
                                onClick = { song?.let { toggleDislike(it) } }
                            )
                            PlayerIconButton(
                                icon = Icons.Default.PlaylistAdd,
                                label = stringResource(Res.string.music_ui_playlist),
                                onClick = { if (song != null) showPlaylistPicker = true }
                            )
                            if (song?.localUri == null) {
                                PlayerIconButton(
                                    icon = Icons.Default.Radio,
                                    label = stringResource(Res.string.music_ui_radio),
                                    onClick = { song?.let { MusicPlayer.startRadio(it) } }
                                )
                            }
                            if (state.videoAvailable && state.videoSong != null && song?.localUri == null) {
                                PlayerIconButton(
                                    icon = Icons.Default.Videocam,
                                    label = stringResource(Res.string.music_ui_music_video),
                                    onClick = {
                                        state.videoSong?.let { video ->
                                            MusicPlayer.pause()
                                            onOpenMusicVideo(video, MusicPlayer.videoStartPositionMs())
                                        }
                                    }
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        val duration = state.durationMs.coerceAtLeast(1L)
                        NowSeekBar(
                            progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                            onSeekFraction = { fraction -> MusicPlayer.seekTo((fraction * duration).toLong()) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatMusicTime(state.positionMs), color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
                            Text(formatMusicTime(state.durationMs), color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
                        }
                        Spacer(Modifier.height(5.dp))
                        SignalPathButton(state = state, onClick = { showSignalPath = true })
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TransportButton(
                                icon = Icons.Default.Shuffle,
                                label = if (state.shuffle) stringResource(Res.string.music_ui_shuffle_on) else stringResource(Res.string.random_episode_title),
                                active = state.shuffle
                            ) { MusicPlayer.setShuffle(!state.shuffle) }
                            TransportButton(Icons.Default.SkipPrevious, stringResource(Res.string.action_previous)) {
                                MusicPlayer.previous()
                            }
                            Box(
                                Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .focusRequester(playFocus)
                                    .clickable(
                                        interactionSource = playInteraction,
                                        indication = null
                                    ) { MusicPlayer.toggle() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (state.isPlaying) stringResource(Res.string.compose_action_pause) else stringResource(Res.string.action_play),
                                    tint = Color(0xFF111116),
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            TransportButton(Icons.Default.SkipNext, stringResource(Res.string.action_next)) {
                                MusicPlayer.next()
                            }
                            TransportButton(
                                icon = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                label = when (state.repeatMode) {
                                    RepeatMode.OFF -> stringResource(Res.string.music_ui_repeat)
                                    RepeatMode.ALL -> stringResource(Res.string.music_ui_repeat_all)
                                    RepeatMode.ONE -> stringResource(Res.string.music_ui_repeat_one)
                                },
                                active = state.repeatMode != RepeatMode.OFF
                            ) { MusicPlayer.cycleRepeat() }
                        }
                        state.error?.let { error ->
                            Text(error, color = MusicPalette.error, fontSize = 12.sp)
                        }
                    }
                }
            } else if (lyricsExpanded) {
                LyricsPanel(
                    state = lyricsState,
                    positionMs = state.positionMs,
                    expanded = true,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
                val details: @Composable (Modifier) -> Unit = { detailsModifier ->
                    Column(
                        detailsModifier,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = state.playbackSource?.let { source ->
                                stringResource(
                                    Res.string.music_ui_playing_from_source,
                                    source.uppercase()
                                )
                            } ?: if (song?.localUri != null) {
                                stringResource(Res.string.music_ui_playing_from_device)
                            } else {
                                stringResource(Res.string.music_ui_playing_from_nuvio)
                            },
                            color = MusicPalette.accentTeal,
                            fontSize = 10.sp,
                            letterSpacing = 1.8.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = song?.title ?: stringResource(Res.string.music_ui_nothing_playing),
                            color = MusicPalette.text,
                            fontFamily = MusicDisplay,
                            fontSize = if (compact) 30.sp else 42.sp,
                            lineHeight = if (compact) 31.sp else 44.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = song?.artist.orEmpty(),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = if (compact) 14.sp else 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (openArtist != null) {
                                Modifier.clickable(onClick = openArtist)
                            } else {
                                Modifier
                            }
                        )
                        if (!song?.albumName.isNullOrBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = song?.albumName.orEmpty(),
                                color = Color.White.copy(alpha = 0.44f),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (openAlbum != null) {
                                    Modifier.clickable(onClick = openAlbum)
                                } else {
                                    Modifier
                                }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            if (touchUi) {
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            } else {
                                Modifier
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            MusicActionChip(
                                icon = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                label = if (isLiked) stringResource(Res.string.youtube_ui_liked) else stringResource(Res.string.music_ui_like),
                                active = isLiked,
                                onClick = {
                                    song?.let {
                                        val likedNow = MusicLibrary.toggleLike(it)
                                        when {
                                            it.videoId.startsWith("navidrome:") ->
                                                scope.launch(musicIoDispatcher) {
                                                    MusicNavidrome.setStarred(it, likedNow)
                                                }
                                            it.localUri.isNullOrBlank() ->
                                                MusicAccountRepository.syncLike(it, likedNow)
                                        }
                                    }
                                }
                            )
                            MusicActionChip(
                                icon = Icons.Default.ThumbDown,
                                label = if (isDisliked) stringResource(Res.string.music_np_disliked) else stringResource(Res.string.music_np_dislike),
                                active = isDisliked,
                                onClick = { song?.let { toggleDislike(it) } }
                            )
                            MusicActionChip(
                                icon = Icons.Default.PlaylistAdd,
                                label = stringResource(Res.string.music_ui_playlist),
                                onClick = { if (song != null) showPlaylistPicker = true }
                            )
                            if (song?.localUri == null) {
                                MusicActionChip(
                                    icon = Icons.Default.Radio,
                                    label = stringResource(Res.string.music_ui_radio),
                                    onClick = { song?.let { MusicPlayer.startRadio(it) } }
                                )
                            }
                            if (!touchUi) {
                                MusicActionChip(
                                    icon = Icons.Default.Shuffle,
                                    label = if (state.shuffle) stringResource(Res.string.music_ui_shuffle_on) else stringResource(Res.string.random_episode_title),
                                    active = state.shuffle,
                                    onClick = { MusicPlayer.setShuffle(!state.shuffle) }
                                )
                                MusicActionChip(
                                    icon = if (state.repeatMode == RepeatMode.ONE) {
                                        Icons.Default.RepeatOne
                                    } else {
                                        Icons.Default.Repeat
                                    },
                                    label = when (state.repeatMode) {
                                        RepeatMode.OFF -> "Repeat"
                                        RepeatMode.ALL -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_repeat_all) }
                                        RepeatMode.ONE -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_repeat_one) }
                                    },
                                    active = state.repeatMode != RepeatMode.OFF,
                                    onClick = { MusicPlayer.cycleRepeat() }
                                )
                            }
                            if (state.videoAvailable && state.videoSong != null && song?.localUri == null) {
                                MusicActionChip(
                                    icon = Icons.Default.Videocam,
                                    label = stringResource(Res.string.music_ui_music_video),
                                    active = false,
                                    onClick = {
                                        state.videoSong?.let { video ->
                                            MusicPlayer.pause()
                                            onOpenMusicVideo(video, MusicPlayer.videoStartPositionMs())
                                        }
                                    }
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        val duration = state.durationMs.coerceAtLeast(1L)
                        NowSeekBar(
                            progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                            onSeekFraction = { fraction ->
                                MusicPlayer.seekTo((fraction * duration).toLong())
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatMusicTime(state.positionMs),
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 10.sp
                            )
                            Text(
                                text = formatMusicTime(state.durationMs),
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 10.sp
                            )
                        }

                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (touchUi) Arrangement.Center else Arrangement.Start
                        ) {
                            if (touchUi) {
                                TransportButton(
                                    icon = Icons.Default.Shuffle,
                                    label = if (state.shuffle) stringResource(Res.string.music_ui_shuffle_on) else stringResource(Res.string.random_episode_title),
                                    active = state.shuffle
                                ) {
                                    MusicPlayer.setShuffle(!state.shuffle)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            TransportButton(Icons.Default.SkipPrevious, stringResource(Res.string.action_previous)) {
                                MusicPlayer.previous()
                            }
                            Spacer(Modifier.width(16.dp))
                            Box(
                                Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(if (playFocused) MusicPalette.accent else Color.White)
                                    .border(
                                        2.dp,
                                        if (playFocused) Color.White else Color.Transparent,
                                        CircleShape
                                    )
                                    .focusRequester(playFocus)
                                    .clickable(
                                        interactionSource = playInteraction,
                                        indication = null
                                    ) { MusicPlayer.toggle() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (state.isPlaying) stringResource(Res.string.compose_action_pause) else stringResource(Res.string.action_play),
                                    tint = if (playFocused) Color.White else MusicPalette.background,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            TransportButton(Icons.Default.SkipNext, stringResource(Res.string.action_next)) {
                                MusicPlayer.next()
                            }
                            if (touchUi) {
                                Spacer(Modifier.width(6.dp))
                                TransportButton(
                                    icon = if (state.repeatMode == RepeatMode.ONE) {
                                        Icons.Default.RepeatOne
                                    } else {
                                        Icons.Default.Repeat
                                    },
                                    label = when (state.repeatMode) {
                                        RepeatMode.OFF -> "Repeat"
                                        RepeatMode.ALL -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_repeat_all) }
                                        RepeatMode.ONE -> kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_repeat_one) }
                                    },
                                    active = state.repeatMode != RepeatMode.OFF
                                ) {
                                    MusicPlayer.cycleRepeat()
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NowPlayingTab.entries.forEach { tab ->
                                NowPlayingTabButton(
                                    label = stringResource(tab.labelRes),
                                    selected = nowTab == tab,
                                    onClick = { nowTab = tab }
                                )
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.10f))
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(
                                    when {
                                        compact -> 190.dp
                                        touchUi -> 240.dp
                                        else -> 160.dp
                                    }
                                )
                                .padding(top = 7.dp)
                        ) {
                            when (nowTab) {
                                NowPlayingTab.LYRICS -> LyricsPanel(
                                    state = lyricsState,
                                    positionMs = state.positionMs,
                                    expanded = false,
                                    modifier = Modifier.fillMaxSize()
                                )
                                NowPlayingTab.QUEUE -> QueuePanel(
                                    state = state,
                                    playFocus = playFocus
                                )
                                NowPlayingTab.INFO -> NowInfoPanel(
                                    song = song,
                                    state = state,
                                    isLiked = isLiked
                                )
                            }
                        }
                        state.error?.let { error ->
                            Text(
                                text = error,
                                color = MusicPalette.error,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                if (compact) {
                    val artSize = minOf(pageWidth - 52.dp, 340.dp).coerceAtLeast(180.dp)
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Box(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.size(artSize), contentAlignment = Alignment.Center) {
                                MusicVinyl(
                                    colors = colors,
                                    modifier = Modifier
                                        .size(artSize * 0.82f)
                                        .offset(
                                            x = artSize * 0.15f,
                                            y = artSize * 0.025f
                                        ),
                                    spinning = state.isPlaying
                                )
                                MusicArtwork(
                                    url = displayArtworkUrl,
                                    modifier = Modifier
                                        .size(artSize)
                                        .then(
                                            if (artOpen != null) {
                                                Modifier
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .clickable(onClick = artOpen)
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    cornerRadius = 20.dp,
                                    iconSize = 72.dp,
                                    artworkPx = 1200
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        details(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(24.dp))
                    }
                } else {
                    Row(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(36.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.weight(0.92f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.size(300.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                MusicVinyl(
                                    colors = colors,
                                    modifier = Modifier
                                        .size(246.dp)
                                        .offset(x = 44.dp, y = 8.dp),
                                    spinning = state.isPlaying
                                )
                                MusicArtwork(
                                    url = displayArtworkUrl,
                                    modifier = Modifier
                                        .size(300.dp)
                                        .then(
                                            if (artOpen != null) {
                                                Modifier
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .clickable(onClick = artOpen)
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    cornerRadius = 20.dp,
                                    iconSize = 72.dp,
                                    artworkPx = 1200
                                )
                            }
                        }
                        details(
                            if (short) {
                                Modifier
                                    .weight(1.08f)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                            } else {
                                Modifier.weight(1.08f).fillMaxHeight()
                            }
                        )
                    }
                }
            }
        }

        activePanel?.let { panel ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { activePanel = null },
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.82f)
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(Color(0xFF17161D))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { }
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 22.dp, vertical = 15.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(panel.labelRes),
                                color = Color.White,
                                fontFamily = MusicDisplay,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = listOfNotNull(song?.title, song?.artist).joinToString(" · "),
                                color = Color.White.copy(alpha = 0.58f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        NowHeaderButton(
                            icon = Icons.Default.Close,
                            label = stringResource(Res.string.action_close),
                            onClick = { activePanel = null }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (panel) {
                            NowPlayingTab.LYRICS -> LyricsPanel(
                                state = lyricsState,
                                positionMs = state.positionMs,
                                expanded = true,
                                modifier = Modifier.fillMaxSize()
                            )
                            NowPlayingTab.QUEUE -> QueuePanel(state = state, playFocus = playFocus)
                            NowPlayingTab.INFO -> NowInfoPanel(song = song, state = state, isLiked = isLiked)
                        }
                    }
                }
            }
        }

        if (showPlaylistPicker) {
            PlaylistPickerOverlay(
                playlists = playlists,
                firstFocus = firstPickerFocus,
                onDismiss = { showPlaylistPicker = false },
                onPick = { playlist ->
                    song?.let { MusicLibrary.addToPlaylist(playlist.id, it) }
                    showPlaylistPicker = false
                },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    song?.let { MusicLibrary.addToPlaylist(created.id, it) }
                    showPlaylistPicker = false
                }
            )
        }
        if (showSignalPath) {
            SignalPathDialog(
                state = state,
                onCheckPath = MusicPlayer::refreshSignalPath,
                onDismiss = { showSignalPath = false },
            )
        }
    }
}

@Composable
private fun SignalPathButton(state: MusicPlaybackState, onClick: () -> Unit) {
    val codec = state.audioCodec?.uppercase()
    val sampleRate = state.audioSampleRateHz?.let(::formatSignalSampleRate)
    val summary = listOfNotNull(codec, sampleRate).joinToString(" · ")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.34f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White.copy(alpha = 0.8f))
            Text(
                text = summary.ifBlank { stringResource(Res.string.music_signal_path_title) },
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text("›", color = Color.White.copy(alpha = 0.74f), fontSize = 17.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun SignalPathDialog(
    state: MusicPlaybackState,
    onCheckPath: () -> Unit,
    onDismiss: () -> Unit,
) {
    val equalizerPreset by MusicSettings.equalizerPreset.collectAsState()
    val equalizerAvailable by MusicEqualizer.available.collectAsState()
    val usbOutput by MusicBitPerfectUsb.state.collectAsState()
    val channelCount = state.audioChannelCount?.let { channels ->
        when (channels) {
            1 -> stringResource(Res.string.music_signal_path_channels_mono)
            2 -> stringResource(Res.string.music_signal_path_channels_stereo)
            else -> stringResource(Res.string.music_signal_path_channels, channels)
        }
    }
    val streamFormat = listOfNotNull(
        state.audioCodec?.uppercase(),
        state.audioSampleRateHz?.let(::formatSignalSampleRate),
        channelCount,
        state.audioBitrate?.let { "${it / 1000} kbps" },
    ).joinToString(" · ")
    val equalizerText = when {
        usbOutput.active -> stringResource(Res.string.music_signal_path_equalizer_bypassed_usb)
        equalizerPreset == MusicEqualizerPreset.OFF -> stringResource(Res.string.music_signal_path_equalizer_off)
        equalizerAvailable -> stringResource(Res.string.music_signal_path_equalizer_on, stringResource(equalizerPreset.labelRes))
        else -> stringResource(Res.string.music_signal_path_equalizer_unavailable, stringResource(equalizerPreset.labelRes))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = 760.dp)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xFF211F22))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 17.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(Res.string.music_signal_path_title),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            stringResource(Res.string.music_signal_path_subtitle),
                            color = Color.White.copy(alpha = 0.64f),
                            fontSize = 11.sp,
                        )
                    }
                    TextButton(onClick = onCheckPath) {
                        Text(stringResource(Res.string.music_signal_path_refresh), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    NowHeaderButton(
                        icon = Icons.Default.Close,
                        label = stringResource(Res.string.music_signal_path_close),
                        onClick = onDismiss,
                    )
                }
                Spacer(Modifier.height(18.dp))
                SignalPathSection(
                    title = stringResource(Res.string.music_signal_path_source),
                    value = state.playbackSource?.uppercase() ?: stringResource(Res.string.music_ui_playing_from_nuvio),
                    detail = streamFormat.ifBlank { stringResource(Res.string.music_signal_path_waiting) },
                )
                SignalPathSection(
                    title = stringResource(Res.string.music_signal_path_dsp),
                    value = equalizerText,
                    detail = stringResource(Res.string.music_signal_path_dsp_detail),
                )
                SignalPathSection(
                    title = stringResource(Res.string.music_signal_path_output),
                    value = when {
                        usbOutput.bitPerfect -> stringResource(Res.string.music_signal_path_usb_bitperfect)
                        usbOutput.active -> stringResource(Res.string.music_signal_path_usb_direct_not_bitperfect)
                        usbOutput.enabled && !usbOutput.message.isNullOrBlank() -> usbOutput.message.orEmpty()
                        else -> stringResource(Res.string.music_signal_path_system_output)
                    },
                    detail = if (usbOutput.active) {
                        stringResource(Res.string.music_signal_path_usb_detail)
                    } else if (usbOutput.enabled && !usbOutput.message.isNullOrBlank()) {
                        usbOutput.deviceName?.let { "USB DAC · $it" } ?: stringResource(Res.string.music_signal_path_system_output_detail)
                    } else {
                        stringResource(Res.string.music_signal_path_system_output_detail)
                    },
                )
            }
        }
    }
}

@Composable
private fun SignalPathSection(title: String, value: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(bottom = 17.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(5.dp))
        Text(value, color = Color.White.copy(alpha = 0.91f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(3.dp))
        Text(detail, color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp, lineHeight = 15.sp)
    }
}

private fun formatSignalSampleRate(sampleRateHz: Int): String {
    val text = if (sampleRateHz % 1000 == 0) {
        (sampleRateHz / 1000).toString()
    } else {
        val tenths = (sampleRateHz + 50) / 100
        "${tenths / 10}.${tenths % 10}"
    }
    return "$text kHz"
}

@Composable
private fun NowHeaderButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    progress: Float? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> Color.White
                    active -> MusicPalette.accent
                    else -> Color.White.copy(alpha = 0.09f)
                }
            )
            .border(
                1.dp,
                if (focused) Color.White else Color.White.copy(alpha = 0.14f),
                CircleShape
            )
            .drawBehind {
                if (progress != null) {
                    val stroke = 2.4.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = Color.White.copy(alpha = 0.22f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke)
                    )
                    drawArc(
                        color = MusicPalette.accentTeal,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.background
                else -> Color.White.copy(alpha = 0.82f)
            },
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun NowPlayingTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    focused -> MusicPalette.surfaceRaised
                    selected -> MusicPalette.surface
                    else -> Color.Transparent
                }
            )
            .border(
                1.dp,
                when {
                    focused -> Color.White
                    selected -> MusicPalette.accent.copy(alpha = 0.35f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(8.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label.uppercase(),
            color = if (selected) Color.White else Color.White.copy(alpha = 0.44f),
            fontSize = 9.sp,
            letterSpacing = 1.2.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .width(24.dp)
                .height(2.dp)
                .background(if (selected) MusicPalette.accent else Color.Transparent)
        )
    }
}

@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> Color.White
                    active -> Color.White.copy(alpha = 0.22f)
                    else -> Color.Transparent
                }
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (focused) MusicPalette.background else Color.White,
            modifier = Modifier.fillMaxSize().padding(12.dp)
        )
    }
}

@Composable
private fun QueuePanel(
    state: MusicPlaybackState,
    playFocus: FocusRequester
) {
    if (state.upNext.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
            Text(
                text = if (state.repeatMode == RepeatMode.ALL) {
                    stringResource(Res.string.music_ui_the_queue_starts_over_when_this_ends)
                } else {
                    stringResource(Res.string.music_ui_this_is_the_last_track_in_the_queue)
                },
                color = MusicPalette.textMuted,
                fontSize = 12.sp
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        itemsIndexed(
            items = state.upNext,
            key = { index, item -> "${item.videoId}#$index" }
        ) { index, item ->
            UpNextRow(
                song = item,
                index = index,
                onDown = if (index == state.upNext.lastIndex) {
                    { runCatching { playFocus.requestFocus() }.isSuccess }
                } else {
                    null
                },
                onClick = { MusicPlayer.jumpTo(state.index + 1 + index) }
            )
        }
    }
}

@Composable
private fun NowSeekBar(
    progress: Float,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSeekFraction((progress - 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight -> {
                        onSeekFraction((progress + 0.015f).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        onSeekFraction((offset.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
            .focusable()
    ) {
        val centerY = size.height / 2f
        val clamped = progress.coerceIn(0f, 1f)
        val knobX = (size.width * clamped).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx())
        drawLine(
            color = Color.White.copy(alpha = 0.16f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color.White.copy(alpha = if (focused) 1f else 0.92f),
            start = Offset(0f, centerY),
            end = Offset(knobX, centerY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        if (focused) {
            drawCircle(
                color = MusicPalette.accent.copy(alpha = 0.28f),
                radius = 12.dp.toPx(),
                center = Offset(knobX, centerY)
            )
        }
        drawCircle(
            color = Color.White,
            radius = 6.dp.toPx(),
            center = Offset(knobX, centerY)
        )
    }
}

@Composable
private fun NowInfoPanel(song: Song?, state: MusicPlaybackState, isLiked: Boolean) {
    val duration = if (state.durationMs > 0L) {
        formatMusicTime(state.durationMs)
    } else {
        song?.durationText.orEmpty()
    }
    val fields = listOf(
        stringResource(Res.string.music_ui_album) to (song?.albumName ?: stringResource(Res.string.music_ui_single)),
        stringResource(Res.string.music_ui_artist) to (song?.artist ?: kotlinx.coroutines.runBlocking { getString(Res.string.music_ui_unknown_artist) }),
        stringResource(Res.string.music_ui_duration) to duration.ifBlank { "—" },
        stringResource(Res.string.stream_info_source) to if (song?.localUri != null) stringResource(Res.string.live_tv_ui_this_device) else stringResource(Res.string.music_ui_streaming),
        stringResource(Res.string.music_ui_format) to if (song?.isVideo == true) stringResource(Res.string.music_ui_video_upload) else stringResource(Res.string.music_ui_catalogue_track),
        stringResource(Res.string.profile_insights_stat_library) to if (isLiked) stringResource(Res.string.youtube_ui_liked) else stringResource(Res.string.music_ui_not_liked)
    )
    Column(
        Modifier.fillMaxSize().padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        fields.chunked(2).forEach { pair ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = label.uppercase(),
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 10.sp,
                            letterSpacing = 1.1.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = value,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LyricsPanel(
    state: MusicLyricsViewModel.State,
    positionMs: Long,
    expanded: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxHeight()) {
        when (state) {
            MusicLyricsViewModel.State.Idle -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopStart
            ) {
                Text(
                    text = stringResource(Res.string.music_ui_play_a_track_to_see_its_lyrics),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp
                )
            }
            MusicLyricsViewModel.State.Loading -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = MusicPalette.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(26.dp)
                )
            }
            is MusicLyricsViewModel.State.Unavailable -> Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.TopStart
            ) {
                Text(
                    text = state.message,
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp
                )
            }
            is MusicLyricsViewModel.State.Ready -> {
                val lyrics = state.lyrics
                val listState = rememberLazyListState()
                val timed = lyrics.hasTiming
                val current = if (timed) {
                    lyrics.lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
                } else {
                    -1
                }
                LaunchedEffect(current, lyrics.lines.size, expanded) {
                    if (timed && current >= 0) {
                        runCatching {
                            val viewport = listState.layoutInfo.viewportSize.height
                            val centerOffset = if (expanded && viewport > 0) {
                                -(viewport / 2 - 60)
                            } else {
                                0
                            }
                            listState.animateScrollToItem(
                                current.coerceIn(0, lyrics.lines.lastIndex.coerceAtLeast(0)),
                                scrollOffset = centerOffset
                            )
                        }
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    if (!timed) {
                        item(key = "lyrics-untimed") {
                            Text(
                                text = stringResource(Res.string.music_ui_lyrics_aren_t_time_synced_for_this_track),
                                color = MusicPalette.textMuted,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                    itemsIndexed(
                        items = lyrics.lines,
                        key = { index, line -> "$index:${line.timeMs}" }
                    ) { index, line ->
                        if (line.isGap) {
                            Spacer(Modifier.height(if (expanded) 16.dp else 10.dp))
                        } else {
                            val isCurrent = index == current
                            val nextLineTime = lyrics.lines.getOrNull(index + 1)?.timeMs
                            val baseColor = when {
                                !timed -> Color.White.copy(alpha = 0.62f)
                                line.timeMs < positionMs -> Color.White.copy(alpha = 0.20f)
                                else -> Color.White.copy(alpha = 0.36f)
                            }
                            // A left-to-right wipe instead of a whole-line fill. Word timings
                            // drive it where the provider has them; line-synced lyrics sweep
                            // across their own slot up to the next stamp.
                            val sweepTarget = if (isCurrent) {
                                if (line.isWordSynced) {
                                    line.revealedChars(positionMs) /
                                        line.text.length.coerceAtLeast(1)
                                } else {
                                    val start = line.timeMs
                                    val end = line.sungUntilMs ?: nextLineTime ?: (start + 4_000L)
                                    (positionMs - start).toFloat() /
                                        (end - start).coerceAtLeast(1L)
                                }.coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            // The player reports position twice a second; tween between
                            // those updates so the wipe travels instead of stepping.
                            val sweep by animateFloatAsState(
                                targetValue = sweepTarget,
                                animationSpec = tween(durationMillis = 200, easing = LinearEasing),
                                label = stringResource(Res.string.music_ui_lyric_sweep)
                            )
                            val fontSize = when {
                                isCurrent && expanded -> 38.sp
                                isCurrent -> 22.sp
                                expanded -> 24.sp
                                else -> 16.sp
                            }
                            val lineHeight = if (expanded) 44.sp else 24.sp
                            val weight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                            var textLayout by remember(line.text, fontSize, expanded) {
                                mutableStateOf<TextLayoutResult?>(null)
                            }
                            Box(Modifier.fillMaxWidth()) {
                                Text(
                                    text = line.text,
                                    color = if (isCurrent) {
                                        Color.White.copy(alpha = 0.38f)
                                    } else {
                                        baseColor
                                    },
                                    fontFamily = if (expanded) MusicDisplay else null,
                                    fontSize = fontSize,
                                    fontWeight = weight,
                                    lineHeight = lineHeight,
                                    onTextLayout = { textLayout = it },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val layout = textLayout
                                if (isCurrent && layout != null) {
                                    Canvas(Modifier.matchParentSize()) {
                                        val totalChars = line.text.length.coerceAtLeast(1)
                                        val revealed = sweep * totalChars
                                        for (lineIndex in 0 until layout.lineCount) {
                                            val start = layout.getLineStart(lineIndex)
                                            val end = layout.getLineEnd(lineIndex, visibleEnd = true)
                                            if (end <= start) continue
                                            val lineFraction = (
                                                (revealed - start) / (end - start).toFloat()
                                                ).coerceIn(0f, 1f)
                                            if (lineFraction <= 0f) continue
                                            val left = layout.getLineLeft(lineIndex)
                                            val right = layout.getLineRight(lineIndex)
                                            clipRect(
                                                left = left,
                                                top = layout.getLineTop(lineIndex),
                                                right = left + (right - left) * lineFraction,
                                                bottom = layout.getLineBottom(lineIndex)
                                            ) {
                                                drawText(
                                                    layout,
                                                    color = MusicPalette.accentTeal,
                                                    topLeft = Offset.Zero
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    focused -> Color.White
                    active -> MusicPalette.accentSoft
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(
                2.dp,
                when {
                    focused -> Color.White
                    active -> MusicPalette.accent
                    else -> MusicPalette.border
                },
                RoundedCornerShape(50)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.accent
                else -> MusicPalette.textSecondary
            },
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = when {
                focused -> MusicPalette.background
                active -> MusicPalette.accent
                else -> MusicPalette.textSecondary
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun PlaylistPickerOverlay(
    playlists: List<StoredPlaylist>,
    firstFocus: FocusRequester,
    onDismiss: () -> Unit,
    onPick: (StoredPlaylist) -> Unit,
    onCreate: () -> Unit
) {
    Box(
        Modifier.fillMaxSize().background(Color(0xD9000000)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MusicPalette.surface)
                .padding(24.dp)
        ) {
            Text(
                text = stringResource(Res.string.music_ui_add_to_playlist),
                color = MusicPalette.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item(key = "new-playlist") {
                    PickerRow(
                        icon = Icons.Default.Add,
                        label = stringResource(Res.string.music_ui_new_playlist),
                        modifier = Modifier.focusRequester(firstFocus),
                        onClick = onCreate
                    )
                }
                itemsIndexed(
                    items = playlists,
                    key = { _, playlist -> playlist.id }
                ) { _, playlist ->
                    PickerRow(
                        icon = Icons.Default.PlaylistPlay,
                        label = playlist.name,
                        onClick = { onPick(playlist) }
                    )
                }
                item(key = "cancel") {
                    PickerRow(
                        icon = Icons.Default.Close,
                        label = stringResource(Res.string.action_cancel),
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(
                2.dp,
                if (focused) Color.White else Color.Transparent,
                RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (focused) Color.White else MusicPalette.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = MusicPalette.text,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UpNextRow(
    song: com.nuvio.app.music.engine.data.model.Song,
    index: Int,
    modifier: Modifier = Modifier,
    onDown: (() -> Boolean)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .height(58.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(9.dp))
            .background(if (focused) MusicPalette.accent else Color.Transparent)
            .border(
                width = 2.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(9.dp)
            )
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown &&
                    onDown != null
                ) {
                    if (onDown.invoke()) true else false
                } else false
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = (index + 1).toString(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.width(18.dp)
        )
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(40.dp),
            cornerRadius = 6.dp,
            iconSize = 16.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist,
                color = MusicPalette.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        song.durationText?.let {
            Text(text = it, color = MusicPalette.textMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun TransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(if (focused) Color(0x44FFFFFF) else Color.Transparent)
            .border(
                2.dp,
                if (focused) Color.White else Color.Transparent,
                CircleShape
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (active) MusicPalette.accent else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}


