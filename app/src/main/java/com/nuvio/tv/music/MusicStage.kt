package com.nuvio.tv.music

import androidx.compose.animation.Crossfade
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.composed
import kotlinx.coroutines.launch
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The Stage look for Music (Home, Discover and the shell around them), taken from the mockup.
 * The mockup is a 1920x1080 canvas. Music runs at an 88% interface size by default on a 960dp
 * wide screen, so one mockup pixel is 0.568dp here (0.5 / 0.88). Sizes below are written in
 * mockup pixels, so they can be checked against style.css line for line.
 */
internal const val StageUnit = 0.568f

/** A mockup pixel length as dp. */
internal val Int.mpx: Dp get() = (this * StageUnit).dp

/** A mockup pixel font size as sp. */
internal val Int.msp: TextUnit get() = (this * StageUnit).sp

/** The mockup's app frame is inset 96px from the sides and 54px from the top and bottom. */
internal val StageFrameX = 96.mpx
internal val StageFrameY = 54.mpx

/** Hero height on Home: the mockup's 350px plus its 6px top margin. */
internal val StageHeroHeight = 350.mpx

internal val StageInk = Color(0xFFF5F5F5)
internal val StageInk2 = Color(0xB8F5F5F5)
internal val StageInk3 = Color(0x8FF5F5F5)
internal val StageSoft = Color(0x1AFFFFFF)
internal val StageCur = Color(0x29FFFFFF)
internal val StageFocusInk = Color(0xFF0D0D0D)

private val StageHeroTextShadow = TextStyle(
    shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 3f), 18f)
)

/** What the Home hero shows for the focused item. */
internal data class StageInfo(
    val title: String,
    val meta: String,
    val desc: String = "",
    val art: String? = null,
    /** Set for songs, so the hero can say Playing now, Liked or Downloaded. */
    val videoId: String? = null
)

/** What the Home hero shows, held apart so only the hero and the wash recompose on focus. */
@Stable
internal class StageFocusState {
    var info by mutableStateOf<StageInfo?>(null)
}

/**
 * The page behind the shell asks for a wash by setting [seed]; the shell draws it behind the top
 * bar, the page and the player bar alike. Null means no wash.
 */
@Stable
internal class StageWashState {
    var seed by mutableStateOf<String?>(null)
}

internal val LocalStageWash = androidx.compose.runtime.compositionLocalOf<StageWashState?> { null }

/** Keeps the shell's wash following [seedProvider] while the page is on screen. */
@Composable
internal fun StageWashEffect(key: Any?, seedProvider: () -> String?) {
    val wash = LocalStageWash.current
    LaunchedEffect(wash, key) {
        snapshotFlow(seedProvider).collect { wash?.seed = it }
    }
    androidx.compose.runtime.DisposableEffect(wash) {
        onDispose { wash?.seed = null }
    }
}

/**
 * A soft wash from the focused cover's colours, drawn behind the whole shell. The seed is read
 * in an effect and the colours are animated and read only while drawing, so a focus change
 * redraws the background and recomposes nothing.
 */
internal fun Modifier.stageWashBehind(state: StageWashState): Modifier = composed {
    val a = remember { Animatable(Color.Transparent) }
    val b = remember { Animatable(Color.Transparent) }
    LaunchedEffect(state) {
        snapshotFlow { state.seed }.collect { seed ->
            val (first, second) = musicAuroraColors(seed)
            val on = seed != null
            launch { a.animateTo(first.copy(alpha = if (on) 0.42f else 0f), tween(420)) }
            launch { b.animateTo(second.copy(alpha = if (on) 0.26f else 0f), tween(420)) }
        }
    }
    drawBehind {
        // The mockup: a wide glow at 80% / 6% and a smaller one at 6% / 96%.
        drawRect(
            Brush.radialGradient(
                0f to a.value,
                0.72f to Color.Transparent,
                center = Offset(size.width * 0.80f, size.height * 0.06f),
                radius = size.width * 0.57f
            )
        )
        drawRect(
            Brush.radialGradient(
                0f to b.value,
                0.74f to Color.Transparent,
                center = Offset(size.width * 0.06f, size.height * 0.96f),
                radius = size.width * 0.47f
            )
        )
    }
}

/** The translucent panel the hero text sits on. */
internal fun Modifier.stagePanel(radius: Dp): Modifier = this
    .clip(RoundedCornerShape(radius))
    .background(Color.Black.copy(alpha = 0.30f))
    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(radius))

/** The hero: a translucent panel with the title, and the cover on the right. */
@Composable
internal fun StageHero(infoProvider: () -> StageInfo?, modifier: Modifier = Modifier) {
    val info = infoProvider()
    val playback by MusicPlayer.stableState.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = 6.mpx)
            .height(StageHeroHeight)
            .padding(horizontal = StageFrameX)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = (-4).mpx)
                .width(900.mpx)
                .stagePanel(26.mpx)
                .padding(start = 44.mpx, end = 44.mpx, top = 28.mpx, bottom = 30.mpx)
        ) {
            Crossfade(targetState = info, animationSpec = tween(220), label = "stageHeroText") { target ->
                if (target != null) {
                    Column {
                        Text(
                            text = target.title,
                            color = StageInk,
                            fontFamily = MusicDisplay,
                            fontSize = 72.msp,
                            lineHeight = 74.msp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = StageHeroTextShadow
                        )
                        if (target.meta.isNotBlank()) {
                            Spacer(Modifier.height(14.mpx))
                            Text(
                                text = target.meta,
                                color = StageInk2,
                                fontSize = 28.msp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (target.desc.isNotBlank()) {
                            Spacer(Modifier.height(10.mpx))
                            Text(
                                text = target.desc,
                                color = StageInk2,
                                fontSize = 26.msp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(780.mpx)
                            )
                        }
                        Spacer(Modifier.height(16.mpx))
                        Box(Modifier.heightIn(min = 30.mpx)) {
                            StageStatusLine(
                                videoId = target.videoId,
                                playingId = playback.song?.videoId,
                                liked = target.videoId?.let { MusicLibrary.isLiked(it, liked) } == true
                            )
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 30.mpx, top = 4.mpx)
                .size(336.mpx)
        ) {
            Crossfade(targetState = info?.art, animationSpec = tween(260), label = "stageHeroArt") { url ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (MusicLowMemoryGraphics) Modifier else Modifier.shadow(24.mpx, RoundedCornerShape(22.mpx), clip = false))
                ) {
                    MusicArtwork(
                        url = url,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 22.mpx,
                        iconSize = 96.mpx,
                        artworkPx = if (MusicLowMemoryGraphics) MusicLowArtPx else 720
                    )
                }
            }
        }
    }
}

@Composable
private fun StageStatusLine(videoId: String?, playingId: String?, liked: Boolean) {
    if (videoId == null) return
    val downloaded by produceState(false, videoId) {
        value = withContext(Dispatchers.IO) { runCatching { MusicDownloads.isDownloaded(videoId) }.getOrDefault(false) }
    }
    val text = when {
        videoId == playingId -> stringResource(R.string.music_stage_playing_now)
        liked -> stringResource(R.string.music_stage_in_liked)
        downloaded -> stringResource(R.string.music_stage_downloaded)
        else -> null
    } ?: return
    Text(
        text = text,
        color = MusicPalette.accent,
        fontSize = 25.msp,
        fontWeight = FontWeight.Bold,
        maxLines = 1
    )
}

/** A row label: the name, then a quieter line on the same baseline. */
@Composable
internal fun StageRowLabel(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    inset: Dp = StageFrameX
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = inset + 4.mpx, end = inset)
            .height(56.mpx),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(18.mpx)
    ) {
        Text(
            text = title,
            color = StageInk,
            fontFamily = MusicDisplay,
            fontSize = 32.msp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .alignByBaseline()
                .padding(bottom = 4.mpx)
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = StageInk3,
                fontSize = 24.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alignByBaseline()
                    .padding(bottom = 4.mpx)
            )
        }
    }
}

/** Long text slides sideways while its card has focus, then repeats. At rest it ends in an ellipsis. */
internal fun Modifier.stageMarquee(active: Boolean): Modifier =
    if (active) this.basicMarquee(iterations = Int.MAX_VALUE) else this

/** The focus ring a Stage cover wears: a dark gap, then a white ring, as in the mockup. */
internal fun Modifier.stageFocusRing(focused: Boolean, corner: Dp): Modifier =
    if (!focused) this else drawWithContent {
        drawContent()
        val gap = 4.mpx.toPx()
        val ring = 8.mpx.toPx()
        val r = corner.toPx()
        // Strokes are centred on their path, so each sits half its width outside the one before.
        drawRoundRect(
            color = MusicPalette.background,
            topLeft = Offset(-gap / 2f, -gap / 2f),
            size = Size(size.width + gap, size.height + gap),
            cornerRadius = CornerRadius(r + gap / 2f),
            style = Stroke(gap)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(-gap - ring / 2f, -gap - ring / 2f),
            size = Size(size.width + 2 * gap + ring, size.height + 2 * gap + ring),
            cornerRadius = CornerRadius(r + gap + ring / 2f),
            style = Stroke(ring)
        )
    }

/** A cover card: square art (or a circle for artists), title and subtitle under it. */
@Composable
internal fun StageCard(
    title: String,
    subtitle: String,
    artUrl: String?,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    wide: Boolean = false,
    badge: String? = null,
    focusRequester: FocusRequester? = null,
    /** Set one of these and holding OK opens the card menu (open, queue, radio, Pin to Home). */
    menuItem: com.music.bitchord.data.model.ShelfItem? = null,
    menuSong: com.music.bitchord.data.model.Song? = null,
    /** A collection card (a mix, a playlist): its songs, and whether OK opens a page. */
    menuSongs: List<com.music.bitchord.data.model.Song> = emptyList(),
    menuOpensPage: Boolean = false,
    onFocus: () -> Unit = {},
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val self = focusRequester ?: remember { FocusRequester() }
    val menuHost = LocalStageCardMenu.current
    val onHold: (() -> Unit)? = if (menuHost != null && (menuItem != null || menuSong != null || menuSongs.isNotEmpty())) {
        {
            menuHost(
                StageCardMenuRequest(
                    title = title,
                    subtitle = subtitle.withoutChannelHandles(),
                    shelfItem = menuItem,
                    song = menuSong,
                    onOpen = onClick,
                    restoreFocus = { runCatching { self.requestFocus() } },
                    songs = menuSongs,
                    opensPage = menuOpensPage
                )
            )
        }
    } else {
        null
    }
    StageSongWarmUp(focused, menuSong)
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "stageCardScale")
    val width = if (wide) 520.mpx else 232.mpx
    val corner = if (round) width / 2 else 16.mpx
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(corner)
    Column(
        modifier
            .width(width)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .focusRequester(self)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .musicHoldOk(onHold, onClick = onClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (wide) Modifier.height(262.mpx) else Modifier.aspectRatio(1f))
                .stageFocusRing(focused, corner)
                .clip(shape)
        ) {
            MusicArtwork(
                url = artUrl,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = corner
            )
            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 20.msp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.mpx)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 14.mpx, vertical = 4.mpx)
                )
            }
        }
        Spacer(Modifier.height(14.mpx))
        Text(
            text = title,
            color = StageInk,
            fontSize = 27.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = !focused,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = Modifier.stageMarquee(focused)
        )
        val sub = remember(subtitle) { subtitle.withoutMusicServiceBrand().withoutChannelHandles() }
        if (sub.isNotBlank()) {
            Text(
                text = sub,
                color = StageInk2,
                fontSize = 24.msp,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
        }
    }
}

/** Looks a song's stream up while its row or card is rested on, so pressing OK starts it without that wait. */
@Composable
private fun StageSongWarmUp(focused: Boolean, song: com.music.bitchord.data.model.Song?) {
    if (!focused || song == null) return
    androidx.compose.runtime.LaunchedEffect(song.videoId) {
        kotlinx.coroutines.delay(600L)
        MusicPlayer.warm(song)
    }
}

/** One line of the two-column song list: white with dark text when focused. */
@Composable
internal fun StageTrackRow(
    title: String,
    artist: String,
    artUrl: String?,
    right: String?,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    menuSong: com.music.bitchord.data.model.Song? = null,
    /** A row that is a page rather than a song (an album or artist in search results). */
    menuItem: com.music.bitchord.data.model.ShelfItem? = null,
    /** Actions of the list this row is in, such as taking the song out of the playlist. */
    menuExtras: List<MusicChoice> = emptyList(),
    onFocus: () -> Unit = {},
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val self = remember { FocusRequester() }
    val menuHost = LocalStageCardMenu.current
    val onHold: (() -> Unit)? = if (menuHost != null && (menuSong != null || menuItem != null)) {
        {
            menuHost(
                StageCardMenuRequest(
                    title = title,
                    subtitle = artist.withoutChannelHandles(),
                    shelfItem = menuItem,
                    song = menuSong,
                    onOpen = onClick,
                    restoreFocus = { runCatching { self.requestFocus() } },
                    extras = menuExtras
                )
            )
        }
    } else {
        null
    }
    StageSongWarmUp(focused, menuSong)
    val shownArtist = remember(artist) { artist.withoutChannelHandles() }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, tween(140), label = "stageTrackScale")
    Row(
        modifier
            .fillMaxWidth()
            .height(84.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(16.mpx))
            .background(if (focused) Color.White else Color.Transparent)
            .focusRequester(self)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .musicHoldOk(onHold, onClick = onClick)
            .padding(start = 12.mpx, end = 20.mpx, top = 10.mpx, bottom = 10.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        MusicArtwork(
            url = artUrl,
            modifier = Modifier.size(64.mpx),
            cornerRadius = 10.mpx,
            iconSize = 28.mpx,
            artworkPx = 160
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (focused) StageFocusInk else if (playing) MusicPalette.accent else StageInk,
                fontSize = 27.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
            Text(
                text = shownArtist,
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk2,
                fontSize = 24.msp,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
        }
        if (!right.isNullOrBlank()) {
            Text(
                text = right,
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk2,
                fontSize = 24.msp,
                maxLines = 1
            )
        }
    }
}

/** Lays song rows out two to a line, left to right, as the mockup's Quick picks does. */
@Composable
internal fun <T> StageTwoColumn(
    items: List<T>,
    modifier: Modifier = Modifier,
    content: @Composable (Int, T) -> Unit
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = StageFrameX),
        verticalArrangement = Arrangement.spacedBy(2.mpx)
    ) {
        items.chunked(2).forEachIndexed { line, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(30.mpx)) {
                pair.forEachIndexed { column, item ->
                    Box(Modifier.weight(1f)) { content(line * 2 + column, item) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** The big gradient card on Discover: title and blurb on the left, a tilted cover on the right. */
@Composable
internal fun StageMixCard(
    title: String,
    blurb: String,
    artUrl: String?,
    modifier: Modifier = Modifier,
    seed: String? = artUrl ?: title,
    menuSongs: List<com.music.bitchord.data.model.Song> = emptyList(),
    onFocus: () -> Unit = {},
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val menuHost = LocalStageCardMenu.current
    val self = remember { FocusRequester() }
    val onHold: (() -> Unit)? = if (menuHost != null && menuSongs.isNotEmpty()) {
        {
            menuHost(
                StageCardMenuRequest(
                    title = title,
                    subtitle = blurb,
                    shelfItem = null,
                    song = null,
                    onOpen = onClick,
                    restoreFocus = { runCatching { self.requestFocus() } },
                    songs = menuSongs
                )
            )
        }
    } else {
        null
    }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "stageMixScale")
    val (first, second) = musicAuroraColors(seed)
    val shape = RoundedCornerShape(22.mpx)
    Box(
        modifier
            .width(640.mpx)
            .height(290.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(onClick = onClick)
            .stageFocusRing(focused, 22.mpx)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(first.copy(alpha = 0.92f), second.copy(alpha = 0.78f))
                )
            )
    ) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 30.mpx, y = (-30).mpx)
                .size(330.mpx)
                .graphicsLayer { rotationZ = 8f; alpha = 0.95f }
        ) {
            MusicArtwork(
                url = artUrl,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 24.mpx,
                iconSize = 96.mpx,
                artworkPx = 480
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 32.mpx, bottom = 28.mpx, end = 260.mpx)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontFamily = MusicDisplay,
                fontSize = 44.msp,
                lineHeight = 46.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.mpx))
            Text(
                text = blurb,
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 25.msp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** The big page title with its quieter line on the same baseline (Discover, Explore, Servers). */
@Composable
internal fun StagePageHeader(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = StageFrameX + 4.mpx, end = StageFrameX, top = 6.mpx, bottom = 20.mpx),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        Text(
            text = title,
            color = StageInk,
            fontFamily = MusicDisplay,
            fontSize = 52.msp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.alignByBaseline()
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = StageInk2,
                fontSize = 26.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline()
            )
        }
    }
}

/** The mockup's pill button: soft white, solid white with dark text when focused. */
@Composable
internal fun StageButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "stageButtonScale")
    Row(
        modifier
            .height(64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(50), strong = primary)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 30.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.mpx)
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (focused) StageFocusInk else StageInk,
                modifier = Modifier.size(30.mpx)
            )
        }
        Text(
            text = label,
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 26.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** An empty page: an icon tile, a title, a sentence of help and the actions that fix it. */
@Composable
internal fun StageEmpty(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    Column(
        modifier
            .widthIn(max = 940.mpx)
            .padding(horizontal = 20.mpx, vertical = 60.mpx),
        verticalArrangement = Arrangement.spacedBy(12.mpx)
    ) {
        Box(
            Modifier
                .size(96.mpx)
                .clip(RoundedCornerShape(26.mpx))
                .background(StageSoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = StageInk2, modifier = Modifier.size(48.mpx))
        }
        Spacer(Modifier.height(2.mpx))
        Text(
            text = title,
            color = StageInk,
            fontFamily = MusicDisplay,
            fontSize = 46.msp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = message,
            color = StageInk2,
            fontSize = 28.msp,
            modifier = Modifier.widthIn(max = 760.mpx)
        )
        if (actions != null) {
            Row(
                Modifier.padding(top = 20.mpx),
                horizontalArrangement = Arrangement.spacedBy(16.mpx),
                content = actions
            )
        }
    }
}

/** Song rows two to a line inside a lazy list, so a long list is only built as it scrolls in. */
internal fun <T> LazyListScope.stageTwoColumnItems(
    keyPrefix: String,
    items: List<T>,
    inset: Dp = 0.dp,
    content: @Composable (Int, T) -> Unit
) {
    val lines = items.chunked(2)
    itemsIndexed(lines, key = { line, _ -> "$keyPrefix#$line" }) { line, pair ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = inset, end = inset, bottom = 2.mpx),
            horizontalArrangement = Arrangement.spacedBy(30.mpx)
        ) {
            pair.forEachIndexed { column, item ->
                Box(Modifier.weight(1f)) { content(line * 2 + column, item) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** Cover cards in a grid of [columns], one lazy item per line. */
internal fun <T> LazyListScope.stageGridItems(
    keyPrefix: String,
    items: List<T>,
    columns: Int = 4,
    content: @Composable (Int, T) -> Unit
) {
    val lines = items.chunked(columns)
    itemsIndexed(lines, key = { line, _ -> "$keyPrefix#$line" }) { line, group ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 28.mpx, bottom = 18.mpx),
            horizontalArrangement = Arrangement.spacedBy(30.mpx)
        ) {
            group.forEachIndexed { column, item -> content(line * columns + column, item) }
        }
    }
}

/** Fades the bottom (and a sliver of the top) of a scrolling list, so rows slide under the edge. */
internal fun Modifier.stageFadeMask(top: Dp = 0.dp, bottom: Dp = 44.mpx): Modifier {
    if (MusicLowMemoryGraphics) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val t = (top.toPx() / size.height).coerceIn(0f, 0.2f)
            val b = (bottom.toPx() / size.height).coerceIn(0f, 0.4f)
            drawRect(
                Brush.verticalGradient(
                    0f to (if (t > 0f) Color.Transparent else Color.Black),
                    t.coerceAtLeast(0.0001f) to Color.Black,
                    (1f - b) to Color.Black,
                    1f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
        }
}


/** The soft tile every settings-style row sits on: faint at rest, solid white when focused. */
internal fun Modifier.stageRowSurface(focused: Boolean, radius: Dp = 18.mpx): Modifier = this
    .clip(RoundedCornerShape(radius))
    .background(if (focused) Color.White else Color(0x0FFFFFFF))

/** The round Back / Close button the full-screen pages carry in their top-left corner. */
@Composable
internal fun StageCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDown: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, tween(140), label = "stageCloseScale")
    Box(
        modifier
            .size(64.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (onDown != null && event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    onDown()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.action_close),
            tint = if (focused) StageFocusInk else StageInk,
            modifier = Modifier.size(34.mpx)
        )
    }
}

/**
 * A full-screen Stage page for the overlays (Settings, Integrations, Watch party, Account): the
 * cover-colour wash behind it, a round close button, the title and a quieter line under it.
 * Pages inside it can steer the wash with [StageWashEffect].
 */
@Composable
internal fun StageOverlayPage(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    washSeed: String? = title,
    closeFocus: FocusRequester? = null,
    onCloseDown: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val wash = remember { StageWashState() }
    LaunchedEffect(washSeed) { wash.seed = washSeed }
    CompositionLocalProvider(LocalStageWash provides wash) {
        Column(
            modifier
                .fillMaxSize()
                .background(MusicPalette.background)
                .stageWashBehind(wash)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = StageFrameX, end = StageFrameX, top = 28.mpx, bottom = 14.mpx),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(26.mpx)
            ) {
                StageCloseButton(
                    onClick = onClose,
                    onDown = onCloseDown,
                    modifier = if (closeFocus != null) Modifier.focusRequester(closeFocus) else Modifier
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = StageInk,
                        fontFamily = MusicDisplay,
                        fontSize = 48.msp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            color = StageInk2,
                            fontSize = 24.msp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (trailing != null) trailing()
            }
            Box(Modifier.weight(1f).fillMaxWidth(), content = content)
        }
    }
}

/** A settings panel: an icon tile, a title and what it does, then whatever the panel holds. */
@Composable
internal fun StagePanelCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.mpx))
            .background(Color(0x14FFFFFF))
            .padding(26.mpx)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(64.mpx)
                    .clip(RoundedCornerShape(18.mpx))
                    .background(tint.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(34.mpx))
            }
            Spacer(Modifier.width(22.mpx))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = StageInk,
                    fontSize = 32.msp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = StageInk2,
                    fontSize = 23.msp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(22.mpx))
        content()
    }
}

/** A pill button inside a panel: soft white, solid white with dark text when focused. */
@Composable
internal fun StagePill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val ink = when {
        !enabled -> StageInk3
        focused -> StageFocusInk
        else -> StageInk
    }
    Row(
        modifier
            .height(60.mpx)
            .stageRaised(focused, RoundedCornerShape(50), strong = primary, enabled = enabled)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 28.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.mpx)
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(28.mpx))
        Text(
            text = label,
            color = ink,
            fontSize = 24.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}


/** An on/off switch: accent when on, a soft track when off. */
@Composable
internal fun StageSwitch(checked: Boolean, focused: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .width(84.mpx)
            .height(46.mpx)
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    checked -> MusicPalette.accent
                    focused -> Color(0x33000000)
                    else -> Color(0x33FFFFFF)
                }
            )
            .padding(5.mpx),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            Modifier
                .size(36.mpx)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/**
 * The mockup's side sheet: it slides in from the right over the page, which stays visible and
 * dimmed behind it. Party, Integrations and the account all use it. Back closes it.
 */
@Composable
internal fun StageSheet(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialFocus: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(onBack = onClose)
    val windowInfo = LocalWindowInfo.current
    if (initialFocus != null) {
        LaunchedEffect(windowInfo) {
            snapshotFlow { windowInfo.isWindowFocused }.collect { focused ->
                if (focused) {
                    withFrameNanos { }
                    runCatching { initialFocus.requestFocus() }
                }
            }
        }
    }
    // The panel takes the colour of the page behind it, as the mockup's tinted panel does: the
    // darkest muted tone of the current cover wash, at most 12% light, mostly opaque.
    val washSeed = LocalStageWash.current?.seed ?: title
    val tint = remember(washSeed) { stagePanelColor(washSeed) }
    val glow = remember(washSeed) { musicAuroraColors(washSeed).first }
    val panelShape = RoundedCornerShape(topStart = 34.mpx, bottomStart = 34.mpx)
    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.horizontalGradient(
                    0f to Color(0x33000000),
                    0.45f to Color(0x61000000),
                    1f to Color(0xB8000000)
                )
            )
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(780.mpx)
                .clip(panelShape)
                .background(tint.copy(alpha = 0.90f))
                .background(
                    Brush.verticalGradient(
                        0f to glow.copy(alpha = 0.20f),
                        0.55f to Color.Transparent
                    )
                )
                .border(1.dp, Color.White.copy(alpha = 0.12f), panelShape)
                .padding(start = 48.mpx, end = 48.mpx, top = 56.mpx, bottom = 36.mpx)
        ) {
            Text(
                text = title,
                color = StageInk,
                fontFamily = MusicDisplay,
                fontSize = 42.msp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle.orEmpty(),
                color = StageInk2,
                fontSize = 25.msp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.mpx, bottom = 22.mpx)
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.mpx),
                content = content
            )
        }
    }
}

/**
 * One line of a sheet: an icon, a name with what it is set to, then a switch or a chevron. White
 * with dark text when focused. Up and Down move explicitly, which keeps the remote working inside
 * the sheet's scroll area on Fire TV.
 */
@Composable
internal fun StageSheetRow(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    switch: Boolean? = null,
    chevron: Boolean = false,
    onClick: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 92.mpx)
            .stageRowSurface(focused)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        onClick()
                        true
                    }
                    Key.DirectionUp -> {
                        focusManager.moveFocus(FocusDirection.Up)
                        true
                    }
                    Key.DirectionDown -> {
                        focusManager.moveFocus(FocusDirection.Down)
                        true
                    }
                    else -> false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 26.mpx, vertical = 14.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.mpx)
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (focused) StageFocusInk else StageInk2,
                modifier = Modifier.size(40.mpx)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (focused) StageFocusInk else StageInk,
                fontSize = 28.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.stageMarquee(focused)
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk3,
                    fontSize = 23.msp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (switch != null) {
            StageSwitch(checked = switch, focused = focused)
        } else if (chevron) {
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = if (focused) StageFocusInk else StageInk2,
                modifier = Modifier.size(38.mpx)
            )
        }
    }
}

/** The mockup's panel colour: the hue of the wash, kept muted and dark (saturation up to 50%, 12% light). */
internal fun stagePanelColor(seed: String?): Color {
    val c = musicAuroraColors(seed).second
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    val l = (max + min) / 2f
    val d = max - min
    val hue = when {
        d == 0f -> 0f
        max == c.red -> ((c.green - c.blue) / d).let { if (it < 0f) it + 6f else it } * 60f
        max == c.green -> ((c.blue - c.red) / d + 2f) * 60f
        else -> ((c.red - c.green) / d + 4f) * 60f
    }
    val sat = if (d == 0f) 0f else d / (1f - kotlin.math.abs(2f * l - 1f))
    val s = minOf(sat, 0.5f)
    val light = 0.12f
    // HSL to HSV, then through the platform converter.
    val v = light + s * minOf(light, 1f - light)
    val sv = if (v == 0f) 0f else 2f * (1f - light / v)
    return Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sv, v)))
}

/**
 * With "Combine Discover and Explore" on, both pages live under one tab: a small switch on top picks
 * between them. With it off the content is shown as it is.
 */
@Composable
internal fun StageCombinedPages(
    enabled: Boolean,
    onExplore: Boolean,
    onPick: (explore: Boolean) -> Unit,
    showSwitch: Boolean = true,
    content: @Composable () -> Unit
) {
    if (!enabled) {
        content()
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (showSwitch) {
            Row(
                Modifier.padding(start = StageFrameX, top = 6.mpx, bottom = 4.mpx),
                horizontalArrangement = Arrangement.spacedBy(12.mpx)
            ) {
                StageButton(
                    label = stringResource(R.string.music_tab_discover),
                    primary = !onExplore,
                    onClick = { onPick(false) }
                )
                StageButton(
                    label = stringResource(R.string.music_tab_explore),
                    primary = onExplore,
                    onClick = { onPick(true) }
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}


/**
 * The raised look every Music button shares: a surface lit from above (a soft gradient), a thin lit
 * edge along the top, and a shadow that deepens when the button has focus. [strong] is the
 * selected or primary state, [tint] is a toggled-on button's accent.
 */
internal fun Modifier.stageRaised(
    focused: Boolean,
    shape: Shape,
    strong: Boolean = false,
    tint: Color? = null,
    enabled: Boolean = true
): Modifier = composed {
    val lift by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (focused && enabled) 14.dp else 3.dp,
        animationSpec = tween(140),
        label = "stageRaiseLift"
    )
    val fill = when {
        focused && enabled -> listOf(Color.White, Color(0xFFDCDEE8))
        tint != null -> listOf(tint.copy(alpha = 0.40f), tint.copy(alpha = 0.18f))
        strong -> listOf(Color(0x52FFFFFF), Color(0x26FFFFFF))
        else -> listOf(Color(0x30FFFFFF), Color(0x12FFFFFF))
    }
    val edge = when {
        focused && enabled -> listOf(Color.White, Color(0x80FFFFFF))
        tint != null -> listOf(tint.copy(alpha = 0.85f), tint.copy(alpha = 0.25f))
        strong -> listOf(Color(0x80FFFFFF), Color(0x1AFFFFFF))
        else -> listOf(Color(0x4DFFFFFF), Color(0x0FFFFFFF))
    }
    this
        .then(if (MusicLowMemoryGraphics) Modifier else Modifier.shadow(lift, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black))
        .clip(shape)
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(fill))
        .border(1.dp, androidx.compose.ui.graphics.Brush.verticalGradient(edge), shape)
}
