package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.semantics.role
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * The player (2 Player): artwork across the top that fades into a wash of its own colour, the title
 * with a like button, the format chips, a 5 dp bar, three big transport buttons, four actions and a
 * card showing the line being sung. Everything the old player showed beyond that lives in the More
 * sheet.
 */

/** The title and the artist (`.pl-t`). Tapping them opens the artist. */
@Composable
internal fun NpTitleBlock(
    song: Song?,
    onOpenArtist: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleSize: Float = 28f,
) {
    val openArtist = stringResource(Res.string.music_np_open_artist)
    Column(
        modifier.then(
            if (onOpenArtist != null) {
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = openArtist, role = Role.Button, onClick = onOpenArtist)
            } else {
                Modifier
            }
        )
    ) {
        Text(
            text = song?.title ?: stringResource(Res.string.music_ui_nothing_playing),
            color = Color.White,
            fontFamily = MusicDisplay,
            fontSize = titleSize.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (titleSize * -0.045f).sp,
            lineHeight = (titleSize * 1.05f).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = song?.artist.orEmpty().withoutChannelHandles(),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.32).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The quality chips with the Stream info link at the right (`.pl-q`): the codec lit in the song's colour,
 * then the bit depth and sample rate ("24-BIT · 96 KHZ") or just the rate when the depth is not known. The
 * link is a 44 dp target.
 */
@Composable
internal fun NpQualityRow(
    state: MusicPlayer.State,
    tone: NowPlayingTone,
    onSignalPath: () -> Unit,
    onPickSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codec = state.audioCodec?.uppercase()
    val depthText = state.audioBitDepth?.takeIf { it > 0 }?.let { stringResource(Res.string.music_np_quality_bits, it) }
    val detail = npQualityDetail(depthText, state.audioSampleRateHz?.let(::formatSignalSampleRate))
    val showBadge by MusicSettings.showQualityBadge.collectAsState()
    val badge = if (showBadge) {
        musicQualityBadge(
            codec = state.audioCodec,
            bitrateKbps = state.audioBitrate?.let { it / 1000 },
            sampleRateHz = state.audioSampleRateHz,
            bitDepth = state.audioBitDepth,
            isLossless = state.playbackSource.equals(MusicProviderIds.MONOCHROME_LABEL, ignoreCase = true),
        )
    } else {
        null
    }
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        codec?.let { NpQualityChip(text = it, highlighted = true, tone = tone) }
        detail?.let { NpQualityChip(text = it, highlighted = false, tone = tone) }
        Spacer(Modifier.weight(1f))
        badge?.let { shown ->
            // a tap on the badge opens the card to pick the source; the box around it is a 44 dp target
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .clickable(
                        onClickLabel = stringResource(Res.string.music_source_sheet_title),
                        role = Role.Button,
                        onClick = onPickSource
                    )
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                NpQualityChip(
                    text = stringResource(
                        when (shown) {
                            MusicQualityBadge.LOSSLESS -> Res.string.music_quality_badge_lossless
                            MusicQualityBadge.HI_RES -> Res.string.music_quality_badge_hi_res
                            MusicQualityBadge.HIGH -> Res.string.music_quality_badge_high
                            MusicQualityBadge.STANDARD -> Res.string.music_quality_badge_standard
                        }
                    ),
                    highlighted = true,
                    tone = tone
                )
            }
        }
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(musicCorner(12.dp)))
                .clickable(role = Role.Button, onClick = onSignalPath)
                .padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = stringResource(Res.string.music_stream_info_title),
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                NpIcons.Chevron,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Radio, Add and Queue on the left, More on the right (`.tools`): 40 dp ghost pills. [onQueue] null drops
 * the Queue pill, for the wide layout where the queue is a tab.
 */
@Composable
internal fun NpToolsRow(
    showRadio: Boolean,
    onRadio: () -> Unit,
    onAdd: () -> Unit,
    onQueue: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Something small at the end of the row, such as [NpNextSongChip]. */
    trailing: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // a 360 dp phone has 316 dp to spend: trim the padding a little so the four pills fit
        val tight = maxWidth < 336.dp
        val pad = if (tight) 8.dp else 12.dp
        val gap = if (tight) 4.dp else 5.dp
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showRadio) {
                NpPill(
                    label = stringResource(Res.string.music_ui_radio),
                    icon = NpIcons.Radio,
                    height = 40.dp,
                    horizontalPadding = pad,
                    gap = gap,
                    fontSize = 13.sp,
                    background = NpColors.PillGhost,
                    onClick = onRadio
                )
            }
            NpPill(
                label = stringResource(Res.string.music_more_add),
                icon = NpIcons.Plus,
                height = 40.dp,
                horizontalPadding = pad,
                gap = gap,
                fontSize = 13.sp,
                background = NpColors.PillGhost,
                onClick = onAdd
            )
            if (onQueue != null) {
                NpPill(
                    label = stringResource(Res.string.music_np_queue),
                    icon = NpIcons.Queue,
                    height = 40.dp,
                    horizontalPadding = pad,
                    gap = gap,
                    fontSize = 13.sp,
                    background = NpColors.PillGhost,
                    onClick = onQueue
                )
            }
            Spacer(Modifier.weight(1f))
            trailing?.invoke()
            if (onMore != null) {
                NpPill(
                    label = stringResource(Res.string.music_shell_more),
                    height = 40.dp,
                    horizontalPadding = pad,
                    gap = gap,
                    fontSize = 13.sp,
                    background = NpColors.PillGhost,
                    onClick = onMore
                )
            }
        }
    }
}

/**
 * The song that plays next, small: its cover, "Next song" and its name and artist. It sits at the end of the tools row,
 * and a tap opens the queue.
 */
@Composable
internal fun NpNextSongChip(song: Song, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .widthIn(max = 220.dp)
            .clip(RoundedCornerShape(musicCorner(16.dp)))
            .background(NpColors.PillGhost)
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(32.dp),
            cornerRadius = 7.dp,
            iconSize = 14.dp,
            artworkPx = 120
        )
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = stringResource(Res.string.music_np_next_song),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = "${song.title} - ${song.artist.withoutChannelHandles()}",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

/** The line being sung, as the card's text: the sung words white, the ones still to come dimmed. */
internal fun npPreviewText(lyricsState: MusicLyricsViewModel.State, positionMs: Long): AnnotatedString? {
    val ready = lyricsState as? MusicLyricsViewModel.State.Ready ?: return null
    val lines = ready.lyrics.lines
    val timed = ready.lyrics.hasTiming
    val index = if (timed) lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0) else 0
    var at = index
    while (at < lines.size && lines[at].isGap) at++
    val line = lines.getOrNull(at) ?: return null
    val sung = if (timed) {
        previewSungLength(line.text, lineRevealFraction(line, lines.getOrNull(at + 1)?.timeMs, positionMs))
    } else {
        line.text.length
    }
    return buildAnnotatedString {
        append(line.text.substring(0, sung))
        withStyle(SpanStyle(color = Color.White.copy(alpha = 0.4f))) {
            append(line.text.substring(sung))
        }
    }
}

/**
 * The card at the bottom of the player (`.lyc`): a grabber and the line being sung in 22 sp heavy type,
 * with the words still to come dimmed. Tapping it opens the lyrics, growing out of the card.
 * [onBounds] reports where the card is, for that.
 */
@Composable
internal fun NpLyricPreviewCard(
    lyricsState: MusicLyricsViewModel.State,
    positionMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onBounds: ((Rect) -> Unit)? = null,
) {
    val label = stringResource(Res.string.music_np_open_lyrics)
    val text = npPreviewText(lyricsState, positionMs)
    val fallback = when (lyricsState) {
        is MusicLyricsViewModel.State.Unavailable -> lyricsState.message
        else -> stringResource(Res.string.music_ui_lyrics)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (onBounds != null) {
                    Modifier.onGloballyPositioned { onBounds(it.boundsInRoot()) }
                } else {
                    Modifier
                }
            )
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(NpColors.LyricCard)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 18.dp, end = 18.dp, top = npGap(10.dp), bottom = npGap(18.dp))
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.3f))
        )
        Spacer(Modifier.height(npGap(10.dp)))
        when {
            lyricsState == MusicLyricsViewModel.State.Loading -> NpShimmer(
                Modifier
                    .fillMaxWidth(0.7f)
                    .height(22.dp)
            )
            text != null -> Text(
                text = text,
                color = Color.White,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.77).sp,
                lineHeight = 25.3.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            else -> Text(
                text = fallback,
                color = Color.White.copy(alpha = 0.5f),
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.77).sp,
                lineHeight = 25.3.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * The phone player. The artwork takes the top 560 dp (less on a short screen) and fades into the
 * song's colour; the controls sit on a dark, colour-tinted surface below. Its parts rise into place
 * one after another when it opens.
 */
@Composable
internal fun NowPlayingPlayerPage(
    song: Song?,
    state: MusicPlayer.State,
    artworkUrl: String?,
    tone: NowPlayingTone,
    liked: Boolean,
    lyricsState: MusicLyricsViewModel.State,
    lyricsPositionMs: Long,
    showRadio: Boolean,
    onClose: () -> Unit,
    onMore: () -> Unit,
    onFullVideo: (Song) -> Unit,
    onToggleLike: () -> Unit,
    onOpenArtist: (() -> Unit)?,
    onOpenArt: (() -> Unit)?,
    onRadio: () -> Unit,
    onAdd: () -> Unit,
    onQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onSignalPath: () -> Unit,
    onPickSource: () -> Unit,
    onLyricsBounds: (Rect) -> Unit,
    playFocus: FocusRequester,
    modifier: Modifier = Modifier,
    /** 0 is the player, 1 is the queue open inside it: the cover folds up into a small header and the list rises in. */
    queueProgress: Float = 0f,
    onCloseQueue: () -> Unit = {},
    onQueueRowMenu: (index: Int, song: Song) -> Unit = { _, _ -> },
    /** A wide screen held sideways: the cover fills the left pane and everything else sits in the right one. */
    split: Boolean = false,
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val likeLabel = if (liked) {
        stringResource(Res.string.youtube_ui_liked)
    } else {
        stringResource(Res.string.music_ui_like)
    }
    val playerStyle by MusicLook.playerStyle.collectAsState()
    // the art runs into the page through its own reflection when the device can blur; otherwise the song's colour does
    val mirrorOn = playerStyle != MusicPlayerStyle.TURNTABLE && android.os.Build.VERSION.SDK_INT >= 31
    var quickOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var chevronBounds by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Rect?>(null) }
    var sleepOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val heroVideoShowingNow by MusicHeroVideo.showing.collectAsState()
    val heroVideoRequested by MusicHeroVideo.requested.collectAsState()
    // while the music video is on, the cover under it fades out, so the video's soft top and bottom edges
    // show the page and the reflection and not the picture
    val coverAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (heroVideoShowingNow && state.videoAvailable) 0f else 1f,
        animationSpec = motionTween(280),
        label = "npCoverUnderVideo"
    )
    val spacing = LocalPlayerSpacing.current
    val carouselScope = androidx.compose.runtime.rememberCoroutineScope()
    val carousel = remember { NpCarousel(carouselScope) }
    val skipHaptics = rememberMusicHaptics()
    val index = state.index
    val previousSong = state.queue.getOrNull(index - 1)
    val nextSong = state.queue.getOrNull(index + 1)
    val playingSong = song ?: state.queue.getOrNull(index)
    carousel.noteIndex(index)
    androidx.compose.runtime.LaunchedEffect(index) { carousel.glide() }
    val queueP = queueProgress.coerceIn(0f, 1f)
    val tiltContext = androidx.compose.ui.platform.LocalContext.current
    val tiltSetting by MusicSettings.tiltEffect.collectAsState()
    val tiltOn = (tiltSetting ?: MusicTilt.capableByDefault(tiltContext)) &&
        LocalMotionScale.current > 0f && !MusicTilt.powerSaving(tiltContext)
    val tilt = rememberTilt(tiltOn)
    var seekTopPx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var rootTopPx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val queueListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val queueScope = androidx.compose.runtime.rememberCoroutineScope()
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .onGloballyPositioned { rootTopPx = it.positionInWindow().y }
    ) {
        // on a taller screen than the mockup's the art grows with it (up to 1.4 x the width) and the fade reaches
        // up to where the art ends, so no black band opens between them
        val artHeight = if (split) {
            maxHeight
        } else {
            minOf(nowPlayingArtHeightDp(maxHeight.value, spacing, uncapped = true).dp, maxWidth * 1.4f * spacing.coerceIn(0.5f, 1f))
        }
        val fadeHeight = maxOf(minOf(430.dp, maxHeight * 0.52f), maxHeight - artHeight * 0.713f)
        val screenHeight = maxHeight

        if (mirrorOn && !split) {
            NpArtMirror(
                url = artworkUrl ?: song?.thumbnailUrl,
                artHeight = artHeight,
                totalHeight = maxHeight,
                fadeHeight = NpArtBottomFade,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer {
                        alpha = 1f - 0.45f * queueP
                        if (queueP > 0.01f && android.os.Build.VERSION.SDK_INT >= 31) {
                            val blur = 24.dp.toPx() * queueP
                            renderEffect = androidx.compose.ui.graphics.BlurEffect(
                                blur, blur, androidx.compose.ui.graphics.TileMode.Clamp
                            )
                        }
                        if (tiltOn) {
                            // the reflection behind the cover moves the other way and further, which is what gives depth
                            val t = tilt.value
                            translationX = -t.x * 30.dp.toPx()
                            translationY = -t.y * 16.dp.toPx()
                            scaleX = 1.17f
                            scaleY = 1.17f
                        }
                    }
            )
        }

        // the top of the player: the artwork across it, or the cover on a record. Swipe it for the next or previous song.
        Box(
            Modifier
                .align(if (split) Alignment.TopStart else Alignment.TopCenter)
                .then(if (split) Modifier.fillMaxWidth(0.46f).fillMaxHeight() else Modifier.fillMaxWidth().height(artHeight))
                // opening the queue folds the cover away: it fades and sinks a little as the small header comes in
                .graphicsLayer {
                    // the cover stays behind the queue, washed out and out of focus, so the screen keeps the song's colours
                    alpha = 1f - 0.7f * queueP
                    if (queueP > 0.01f && android.os.Build.VERSION.SDK_INT >= 31) {
                        val blur = 26.dp.toPx() * queueP
                        renderEffect = androidx.compose.ui.graphics.BlurEffect(
                            blur, blur, androidx.compose.ui.graphics.TileMode.Clamp
                        )
                    }
                    var shrink = 1f - 0.06f * queueP
                    if (tiltOn) {
                        // the cover leans and slides a little as the phone tilts; the zoom keeps its edges off screen
                        val t = tilt.value
                        translationX = t.x * 18.dp.toPx()
                        translationY = t.y * 10.dp.toPx()
                        rotationY = t.x * 7f
                        rotationX = -t.y * 4f
                        cameraDistance = 16f * density
                        shrink *= 1.09f
                    }
                    scaleX = shrink
                    scaleY = shrink
                }
                .then(
                    if (playerStyle == MusicPlayerStyle.TURNTABLE) {
                        Modifier.npSwipeToSkip(
                            enabled = song != null,
                            onPrevious = { MusicPlayer.previous() },
                            onNext = { MusicPlayer.next() },
                        )
                    } else {
                        // the songs sit in a row: the swipe slides it, and the next song's picture comes in from off screen
                        Modifier.npCarouselDrag(
                            carousel = carousel,
                            enabled = song != null,
                            hasPrevious = previousSong != null,
                            hasNext = nextSong != null,
                            songId = { MusicPlayer.state.value.song?.videoId },
                            backStartsOver = MusicPlayer::backStartsOver,
                            onStartOver = {
                                skipHaptics.play(MusicHapticCue.SKIP)
                                MusicPlayer.startOver()
                            },
                            onSkip = { forward ->
                                skipHaptics.play(MusicHapticCue.SKIP)
                                if (forward) MusicPlayer.next() else MusicPlayer.previousSong()
                            }
                        )
                    }
                )
                .npDragToClose()
        ) {
            if (playerStyle == MusicPlayerStyle.TURNTABLE) {
                // the record sits between the buttons at the top and the place where the fade starts to cover
                val clearBottom = minOf(screenHeight - fadeHeight + fadeHeight * 0.08f, artHeight * 0.95f)
                NpTurntable(
                    artworkUrl = artworkUrl,
                    playing = state.isPlaying,
                    tone = tone,
                    modifier = Modifier.fillMaxSize(),
                    topInset = statusTop + 60.dp,
                    bottomInset = (artHeight - clearBottom).coerceAtLeast(0.dp),
                    onOpenArt = onOpenArt
                )
            } else {
                // The picture sits a little lower than the top of the screen and fades into the page at its top edge,
                // as well as at its bottom, so no line shows where it starts.
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(top = if (mirrorOn || split) 0.dp else statusTop + 30.dp)
                        .musicEdgeFade(
                            top = if (mirrorOn || split) 0.dp else 72.dp,
                            bottom = if (mirrorOn && !split) NpArtBottomFade else 0.dp
                        )
                ) {
                    // artwork, with a dark top and a shade of the song's colour where it meets the fade.
                    // The songs sit in a row, each in a layer of its own that stays with it while it is near the
                    // playing one: the next song waits off to the right, the one before off to the left. A swipe slides
                    // the next picture in over the playing one, fading it in as it comes. A song changed some other
                    // way (a button, the end of a song) glides in the same way.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .npMeasureSpacing(carousel)
                    ) {
                        val layers = listOfNotNull(
                            playingSong?.let { Triple(it, 0, artworkUrl ?: it.thumbnailUrl) },
                            previousSong?.let { Triple(it, -1, it.thumbnailUrl) },
                            nextSong?.let { Triple(it, 1, it.thumbnailUrl) },
                        )
                        for ((layerSong, step, url) in layers) {
                            androidx.compose.runtime.key(index + step) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .zIndex(if (step == 0) 0f else 2f)
                                        .npCarouselSlot(carousel, step, index)
                                        .then(
                                            if (step == 0) {
                                                Modifier.graphicsLayer { alpha = coverAlpha }
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    // the picture, when a better one is found for the same song, blends over the first
                                    androidx.compose.animation.Crossfade(
                                        targetState = url,
                                        animationSpec = motionTween(560),
                                        modifier = Modifier.fillMaxSize(),
                                        label = "npArtworkCrossfade"
                                    ) { shown ->
                                        NpCarouselArt(shown, onOpenArt = if (step == 0) onOpenArt else null)
                                    }
                                }
                            }
                        }
                        // the album's looping animated cover, when it has one; the music video, once asked for, goes over it.
                        // They belong to the playing song and move with it.
                        Box(Modifier.fillMaxSize().zIndex(1f).npCarouselSlot(carousel, 0, index)) {
                            val animatedArt by MusicSettings.animatedArt.collectAsState()
                            val heroVideoOn by MusicHeroVideo.requested.collectAsState()
                            MusicMotionArtBackdrop(
                                song = song,
                                enabled = animatedArt && heroVideoOn != state.videoSong?.videoId,
                                modifier = Modifier.fillMaxSize()
                            )
                            // the song's music video, muted and kept in step with the song, over the cover once it has a picture
                            if (state.videoAvailable && song?.localUri.isNullOrBlank()) {
                                MusicVideoBackdrop(
                                    video = state.videoSong,
                                    isPlaying = state.isPlaying,
                                    modifier = Modifier.fillMaxSize(),
                                    onShowingChange = MusicHeroVideo::setShowing,
                                    publishFrames = mirrorOn,
                                    // the picture dissolves into the reflection at both edges, so no line shows
                                    fadeTop = if (mirrorOn && !split) 96.dp else 0.dp,
                                    fadeBottom = if (mirrorOn && !split) NpArtBottomFade else 0.dp,
                                )
                            }
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color(if (mirrorOn) 0x73000000 else 0x59000000),
                                    0.22f to Color.Black.copy(alpha = 0f),
                                    0.52f to (if (mirrorOn) Color.Transparent else tone.artShade).copy(alpha = 0f),
                                    0.90f to (if (mirrorOn) Color.Transparent else tone.artShade),
                                    1f to (if (mirrorOn) Color.Transparent else tone.artShade)
                                )
                            )
                    )
                }
            }
        }

        // sideways: the cover melts into the page on its right edge
        if (split) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth(0.46f)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.55f to Color.Transparent,
                            0.8f to Color.Black.copy(alpha = 0.6f),
                            1f to Color.Black
                        )
                    )
            )
        }

        // the fade: transparent at the top, the song's colour, then near-black
        if (!mirrorOn && !split) Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(fadeHeight)
                .npRise(1, blur = false)
                .background(
                    Brush.verticalGradient(
                        0f to tone.fadeMid.copy(alpha = 0f),
                        0.055f to tone.fadeMid.copy(alpha = 0.054f),
                        0.11f to tone.fadeMid.copy(alpha = 0.215f),
                        0.22f to tone.fadeMid.copy(alpha = 0.86f),
                        0.24f to tone.fadeMid.copy(alpha = 0.94f),
                        1f to NpColors.PlayerBase
                    )
                )
        )

        // the swipe bar: drag it down, or tap it, to close
        NpSwipeBar(
            onClose = onClose,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = statusTop + 2.dp)
                .npRise(0)
        )

        // a soft shade over the washed-out cover, so the rows read; it sits under the bar and the buttons
        if (queueP > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.30f * queueP),
                            0.55f to Color.Black.copy(alpha = 0.38f * queueP),
                            1f to Color.Black.copy(alpha = 0.20f * queueP)
                        )
                    )
            )
        }

        // the music video stays on from one song to the next: when the playing song has a video, it comes up on its own
        androidx.compose.runtime.LaunchedEffect(state.videoSong?.videoId, state.videoAvailable, song?.videoId) {
            val next = state.videoSong
            if (MusicHeroVideo.following && state.videoAvailable && next != null && song?.localUri.isNullOrBlank() &&
                MusicHeroVideo.requested.value != next.videoId
            ) {
                MusicHeroVideo.request(next.videoId)
            }
        }

        Column(
            Modifier
                .align(if (split) Alignment.CenterEnd else Alignment.BottomCenter)
                // a wide screen keeps the title, bar and buttons in a column about 640 dp across, centred; sideways
                // they fill the right pane
                .then(if (split) Modifier.fillMaxWidth(0.54f) else Modifier.widthIn(max = 684.dp).fillMaxWidth())
                .verticalScroll(rememberScrollState())
                // room above the title for the "Mixing" label, which sits just over it and would be cut off at the top
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = maxOf(npGap(20.dp), navBottom))
        ) {
            val duration = state.durationMs.coerceAtLeast(1L)
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = 1f - queueP }
                    .npRise(2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // the titles ride the same row as the pictures
                Box(Modifier.weight(1f)) {
                    NpMixingLabel(Modifier.align(Alignment.TopStart).offset(y = (-18).dp))
                    val titles = listOfNotNull(
                        playingSong?.let { Pair(it, 0) },
                        previousSong?.let { Pair(it, -1) },
                        nextSong?.let { Pair(it, 1) },
                    )
                    for ((titleSong, step) in titles) {
                        androidx.compose.runtime.key(index + step) {
                            NpTitleBlock(
                                song = titleSong,
                                onOpenArtist = if (step == 0) onOpenArtist else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .npCarouselSlot(carousel, step, index, text = true)
                            )
                        }
                    }
                }
                NpLikeButton(liked = liked, label = likeLabel, onClick = onToggleLike)
                NpQuickChevron(
                    open = quickOpen,
                    label = stringResource(Res.string.music_np_quick_menu),
                    onClick = { quickOpen = !quickOpen },
                    onBounds = { chevronBounds = it }
                )
            }
            NpQualityRow(
                state = state,
                tone = tone,
                onSignalPath = onSignalPath,
                onPickSource = onPickSource,
                modifier = Modifier
                    .padding(top = npGap(10.dp))
                    .graphicsLayer { alpha = 1f - queueP }
                    .npRise(3)
            )
            NpSeekBar(
                progress = (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                onSeekFraction = { fraction -> MusicPlayer.seekTo((fraction * duration).toLong()) },
                modifier = Modifier
                    .npRise(4)
                    .onGloballyPositioned { seekTopPx = it.positionInWindow().y }
            )
            NpTimeRow(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                modifier = Modifier
                    .npNegativeTop(5.dp)
                    .npRise(5)
            )
            NpTransport(
                playing = state.isPlaying,
                onPrevious = { MusicPlayer.previous() },
                onPlayPause = { MusicPlayer.toggle() },
                onNext = { MusicPlayer.next() },
                modifier = Modifier
                    .padding(start = 26.dp, end = 26.dp, top = npGap(4.dp))
                    .npRise(6),
                playFocus = playFocus
            )
            state.error?.let { error ->
                Text(
                    text = error,
                    color = MusicPalette.error,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = npGap(4.dp))
                )
            }
            NpToolsRow(
                showRadio = showRadio,
                onRadio = { if (queueP < 0.5f) onRadio() },
                onAdd = { if (queueP < 0.5f) onAdd() },
                onQueue = { if (queueP < 0.5f) onQueue() },
                onMore = null,
                modifier = Modifier
                    .padding(top = npGap(6.dp))
                    .graphicsLayer { alpha = 1f - queueP }
                    .npRise(7),
                // the song that plays next, small, at the end of the row
                trailing = if (nextSong != null) {
                    { NpNextSongChip(song = nextSong, onClick = { if (queueP < 0.5f) onQueue() }) }
                } else {
                    null
                }
            )
            NpLyricPreviewCard(
                lyricsState = lyricsState,
                positionMs = lyricsPositionMs,
                onClick = onOpenLyrics,
                onBounds = onLyricsBounds,
                modifier = Modifier
                    .padding(top = npGap(14.dp))
                    .npRise(8, blur = false)
            )
        }

        // the queue, inside the player: the song in a small header at the top, the list under it, and the bar and the
        // buttons stay where they were
        if (queueP > 0.001f) {
            Row(
                Modifier
                    .align(if (split) Alignment.TopEnd else Alignment.TopCenter)
                    .then(if (split) Modifier.fillMaxWidth(0.54f) else Modifier.fillMaxWidth())
                    .padding(top = statusTop + 40.dp, start = 24.dp, end = 24.dp)
                    .graphicsLayer {
                        alpha = queueP
                        translationY = (1f - queueP) * 36.dp.toPx()
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MusicArtwork(
                    url = artworkUrl ?: song?.thumbnailUrl,
                    modifier = Modifier
                        .size(56.dp)
                        .clickable(onClick = onCloseQueue),
                    cornerRadius = 14.dp,
                    iconSize = 20.dp,
                    artworkPx = 240
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song?.title.orEmpty(),
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Text(
                        text = song?.artist.orEmpty().withoutChannelHandles(),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                NpLikeButton(liked = liked, label = likeLabel, onClick = onToggleLike)
            }
            val queueDensity = androidx.compose.ui.platform.LocalDensity.current
            val seekTopDp = with(queueDensity) { (seekTopPx - rootTopPx).toDp() }
            val listBottom = (maxHeight - seekTopDp).coerceAtLeast(0.dp)
            Box(
                Modifier
                    .align(if (split) Alignment.TopEnd else Alignment.TopStart)
                    .then(if (split) Modifier.fillMaxWidth(0.54f).fillMaxHeight() else Modifier.fillMaxSize())
                    .padding(top = statusTop + 112.dp, bottom = listBottom)
                    .graphicsLayer {
                        alpha = queueP
                        translationY = (1f - queueP) * 60.dp.toPx()
                    }
                    .musicEdgeFade(top = 0.dp, bottom = 44.dp)
            ) {
                NpQueueList(
                    state = state,
                    tone = tone,
                    onRowMenu = onQueueRowMenu,
                    listState = queueListState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 56.dp)
                )
                NpQueueSideButtons(
                    state = state,
                    onTop = { queueScope.launch { queueListState.animateScrollToItem(0) } },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 12.dp)
                )
            }
        }

        // the quick menu and the sleep timer card sit over the whole player
        val canVideo = state.videoAvailable && state.videoSong != null && song?.localUri.isNullOrBlank()
        val videoOn = canVideo && (heroVideoShowingNow || (heroVideoRequested != null && heroVideoRequested == state.videoSong?.videoId))
        val moreLabel = stringResource(Res.string.music_shell_more)
        val sleepLabel = stringResource(Res.string.music_settings_sleep_timer)
        val videoLabel = stringResource(Res.string.music_ui_music_video)
        val fullLabel = stringResource(Res.string.music_np_full_video)
        val repeatLabel = stringResource(Res.string.music_ui_repeat)
        val quickItems = buildList {
            add(NpQuickItem("more", moreLabel, Icons.Default.MoreHoriz) { onMore() })
            add(NpQuickItem("sleep", sleepLabel, Icons.Default.Timer, on = state.sleepTimerMinutes != null) { sleepOpen = true })
            // press it to see the video in the picture, press it again to put the cover back
            add(
                NpQuickItem("video", videoLabel, Icons.Default.Videocam, on = videoOn, enabled = canVideo, closeOnTap = false) {
                    if (videoOn) MusicHeroVideo.clear() else state.videoSong?.let { MusicHeroVideo.request(it.videoId) }
                }
            )
            if (videoOn) {
                add(NpQuickItem("full", fullLabel, Icons.Default.Fullscreen) { state.videoSong?.let(onFullVideo) })
            }
            add(
                NpQuickItem(
                    "repeat", repeatLabel,
                    if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    on = state.repeatMode != RepeatMode.OFF, closeOnTap = false
                ) { MusicPlayer.cycleRepeat() }
            )
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        NpQuickMenuOverlay(
            open = quickOpen,
            anchor = chevronBounds,
            rootWidthPx = with(density) { maxWidth.toPx() },
            rootHeightPx = with(density) { maxHeight.toPx() },
            items = quickItems,
            onDismiss = { quickOpen = false }
        )
        if (sleepOpen) NpSleepSheet(onDismiss = { sleepOpen = false })
    }
}
