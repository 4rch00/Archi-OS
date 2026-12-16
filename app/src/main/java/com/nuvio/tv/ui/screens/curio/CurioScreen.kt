package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CurioFilter
import com.nuvio.tv.core.curio.CurioKind
import com.nuvio.tv.core.curio.CurioMood
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ModernHeroGradientLayer
import com.nuvio.tv.ui.screens.home.ModernHeroMediaLayer
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedGenreLabel

/** The page's base colour, also the colour the Home hero fades into. */
private val CurioBase = Color(0xFF0A0A16)

/** Home's hero size hint for the backdrop request; Coil scales the image to fit. */
private const val HERO_REQUEST_WIDTH_PX = 1280
private const val HERO_REQUEST_HEIGHT_PX = 720

/**
 * How far above the mood row the trailer starts. The trailer's own top edge is the hard line the
 * backdrop mask has to cover, so starting it higher lets the mask sit over it instead. It now starts
 * behind the mood picker, which is drawn over it.
 */
private val TRAILER_LIFT = 58.dp

/** How long a drawer waits after focus leaves it before it closes, so moving between its choices never shuts it. */
private const val CLOSE_PAUSE_MS = 150L

/** How tall the soft fade is at the trailer's bottom edge. */
private const val BOTTOM_FADE_DP = 90

/** How far the trailer runs down behind the top of the poster row. Small, so it only just tucks under. */
private val TRAILER_POSTER_OVERLAP = 48.dp

/**
 * Curio: what to watch, worked out from what you have already watched.
 *
 * The focused title's backdrop is the page background, exactly as the Home hero draws its backdrop,
 * with the same fades to the left and bottom so the text stays readable. Its trailer plays over the
 * backdrop once it resolves. On top: the type choices top left, the logo centred;
 * the mood picker; then the focused title's details on the left and one row of landscape posters along
 * the bottom edge. Moving through the posters changes the details, backdrop and trailer.
 *
 * Trailers are looked up after focus rests briefly, through the shared TrailerService.
 */
@Composable
fun CurioScreen(
    onOpenDetail: (id: String, type: String) -> Unit,
    onClose: () -> Unit,
    onOpenStats: () -> Unit,
    /** Opens the source picker for a title, the same page the details page's manual play uses. */
    onPlaySources: (MetaPreview) -> Unit,
    viewModel: CurioViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Back opens the side menu, as on the other sections. With the menu open, the activity's Back is the exit prompt.
    val openNuvioSidebar = com.nuvio.tv.LocalOpenSidebar.current
    val sidebarOpen = com.nuvio.tv.LocalSidebarExpanded.current
    androidx.activity.compose.BackHandler(enabled = !sidebarOpen) { openNuvioSidebar() }
    val firstFocus = remember { FocusRequester() }
    // The poster the focus enters the row on (see entryIndex below).
    val firstPoster = remember { FocusRequester() }
    // True when the page is coming back from a title: focus goes to the poster that was open, not to All.
    val returning = remember { viewModel.savedFocusId != null }

    LaunchedEffect(Unit) {
        viewModel.start()
        // Two frames: the poster row has to lay out before a poster can take focus.
        withFrameNanos { }
        withFrameNanos { }
        runCatching { if (returning) firstPoster.requestFocus() else firstFocus.requestFocus() }
    }

    // One flat shelf for the mood: the films, then the series, each at most fifteen titles.
    val featured = remember(state.rows) {
        state.rows.flatMap { row ->
            row.picks.map { pick ->
                Featured(item = pick.item, seedNames = pick.taste?.seeds?.map { it.name }.orEmpty())
            }
        }.distinctBy { it.item.id }
    }
    var focusedId by remember { mutableStateOf(viewModel.savedFocusId) }
    val focused = featured.firstOrNull { it.item.id == focusedId } ?: featured.firstOrNull()
    // The poster the focus enters the row on: the one that was open, or the first one.
    val entryIndex = remember(featured) {
        featured.indexOfFirst { it.item.id == viewModel.savedFocusId }.coerceAtLeast(0)
    }
    // One focus requester per poster, so focus can go back to the exact poster after its menu closes.
    // The entry poster uses firstPoster, which the chips and mood picker point Down at.
    val entryId = featured.getOrNull(entryIndex)?.item?.id
    val posterFocus = remember { HashMap<String, FocusRequester>() }
    fun requesterFor(id: String): FocusRequester =
        if (id == entryId) firstPoster else posterFocus.getOrPut(id) { FocusRequester() }
    // The poster whose menu was open. When the menu closes, focus goes back to it.
    var menuItem by remember { mutableStateOf<MetaPreview?>(null) }
    var pendingFocusId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingFocusId) {
        val id = pendingFocusId ?: return@LaunchedEffect
        pendingFocusId = null
        withFrameNanos { }
        runCatching { requesterFor(id).requestFocus() }
    }
    val trailer by viewModel.trailer.collectAsStateWithLifecycle()
    val trailersMuted by viewModel.trailersMuted.collectAsStateWithLifecycle()
    // Set when the current title's trailer finishes, so the hero goes back to its still image. It is one state
    // object for the whole page, read by the hero through a lambda it keeps for good. A per-trailer
    // `remember(key)` made a new state object each time, and the hero kept reading the old one, so it never
    // saw the trailer end. It is cleared here whenever the trailer changes.
    val trailerEnded = remember { mutableStateOf(false) }
    LaunchedEffect(trailer?.videoUrl) { trailerEnded.value = false }
    LaunchedEffect(focused?.item?.id) {
        focused?.item?.let(viewModel::focusTitle)
    }
    // The row starts scrolled to the poster that was open, so it is on screen when focus returns to it.
    val posterRow = rememberLazyListState(initialFirstVisibleItemIndex = entryIndex)
    // Down from Play, and from the action buttons, lands on the poster at the left edge of the row as it is now,
    // so it always reaches a poster on screen. Reading the scroll position here redraws it as the row moves.
    val leftmostId = featured.getOrNull(posterRow.firstVisibleItemIndex)?.item?.id ?: entryId
    val leftmostRequester = leftmostId?.let { requesterFor(it) } ?: firstPoster
    // Moving down from the type choices or the mood picker lands on the entry poster (the first, or the one that was open).
    // The type choices go down to the mood picker, and only the mood picker goes down to the Play button.
    val moodPicker = remember { FocusRequester() }
    // The action row under the title: Play, library, watched and Rate. Down from it reaches the posters.
    val playFocus = remember { FocusRequester() }
    // The shelf (mood, type and filter) the row is showing. Titles for a new shelf arrive after the
    // deck is rebuilt, so the reset waits for them: the row goes back to its first poster only once the
    // new titles are on screen, rather than being scrolled while the old ones are still there.
    val shelfKey = Triple(state.mood, state.kind, state.filter)
    // Kept on the view model, so a return from a title is not mistaken for a new shelf.
    LaunchedEffect(featured) {
        if (viewModel.shownShelf != shelfKey) {
            viewModel.shownShelf = shelfKey
            viewModel.savedFocusId = null
            focusedId = null
            posterRow.scrollToItem(0)
        }
    }

    // Still fetching or ranking, with nothing to show yet: a spinner, not the "nothing here" message.
    val waiting = state.loading && featured.isEmpty()
    val emptyText = when {
        waiting -> null
        state.emptyReason == CurioUiState.EmptyReason.NO_HISTORY -> stringResource(R.string.curio_empty_no_history)
        state.emptyReason == CurioUiState.EmptyReason.NO_MATCHES || featured.isEmpty() ->
            stringResource(R.string.curio_empty_no_matches)
        else -> null
    }

    val density = LocalDensity.current
    // Bottom edge of the mood row in root coordinates, so the hero can start just below it.
    var moodBottomPx by remember { mutableFloatStateOf(0f) }
    // Top edge of the poster row in root coordinates, so the trailer can stop just above it.
    var posterTopPx by remember { mutableFloatStateOf(0f) }
    // The trailer runs from its top (level with the mood picker) down to just behind the top of the posters.
    val heroTopPx = (moodBottomPx - with(density) { TRAILER_LIFT.toPx() }).coerceAtLeast(0f)
    // The hero box starts at the top of the page and its top padding moves the trailer down to heroTopPx,
    // so its height has to reach the poster row in page coordinates, not measured from heroTopPx.
    val heroHeight = with(density) {
        (posterTopPx + TRAILER_POSTER_OVERLAP.toPx()).coerceAtLeast(0f).toDp()
    }

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // The page's radial-gradient backdrop never moves; drawing it once and blending the image on
    // redraws (which happen every video frame while a trailer plays) is far cheaper on the TV GPU.
    val backdropBitmap = remember(rootSize) {
        if (rootSize.width > 0 && rootSize.height > 0) curioBackdropBitmap(rootSize.width, rootSize.height) else null
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { rootSize = it.size }) {
        CurioBackdrop(backdropBitmap)
        // The Home hero, drawn in the right part of the page as Home draws it, fading into the page on its left and bottom.
        // Read through a State so the hero follows focus: the Home hero reads its backdrop lazily, and a
        // plain captured value would stay on the first title it was given.
        // Anime uses the Home hero's full HD art, once it has loaded; until then, the catalogue's backdrop.
        val heroUrlState = rememberUpdatedState(
            focused?.item?.let { item ->
                state.focusedBackdrop?.takeIf { it.first == item.id }?.second ?: item.backdropUrl
            },
        )
        // Only shown while there are titles. When the page is empty the hero is removed, not left stuck on screen.
        if (emptyText == null && focused != null) Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.7f)
                .height(heroHeight)
                // Starts level with the mood row, in the space beside it, so the trailer uses that room.
                .padding(top = (with(density) { moodBottomPx.toDp() } - TRAILER_LIFT).coerceAtLeast(0.dp))
                // Fades the whole hero out at its left and top edges, so no hard cut shows against the page.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.horizontalGradient(0f to Color.Transparent, 0.12f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    drawRect(
                        brush = Brush.verticalGradient(0f to Color.Transparent, 0.25f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    // A soft fade over the trailer's bottom edge, so it melts into the page instead of cutting off.
                    // The fade ends at the top of the posters (the hero runs TRAILER_POSTER_OVERLAP behind them), so the
                    // trailer is fully transparent where the posters start and there is no hard line.
                    val boxH = size.height.coerceAtLeast(1f)
                    val posterTop = (boxH - TRAILER_POSTER_OVERLAP.toPx()).coerceAtLeast(0f)
                    val fadeTop = (posterTop - BOTTOM_FADE_DP.dp.toPx()).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            (fadeTop / boxH) to Color.Black,
                            (posterTop / boxH).coerceAtMost(1f) to Color.Transparent,
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            // The root trailer layer sits behind every screen, and this page's own backdrop covers it, so a
            // trailer routed there never shows. Turning the root layer off here makes the hero play its trailer in place.
            CompositionLocalProvider(LocalBackgroundTrailerController provides null) {
                ModernHeroMediaLayer(
                    heroBackdrop = { heroUrlState.value },
                    enrichmentActive = { false },
                    shouldPlayHeroTrailer = { trailer != null && !trailerEnded.value },
                    // The trailer is shown as soon as it is there. Gating on the first frame never opened it.
                    heroTrailerFirstFrameRendered = { true },
                    heroTrailerUrl = { trailer?.videoUrl },
                    heroTrailerAudioUrl = { trailer?.audioUrl },
                    heroTrailerPlaybackKey = { trailer?.videoUrl },
                    // Curio's own setting: trailers play muted or with sound.
                    muted = { trailersMuted },
                    isFullScreen = { false },
                    // Once the trailer has played through, the hero goes back to its still image.
                    onTrailerEnded = { trailerEnded.value = true },
                    onFirstFrameRendered = {},
                    modifier = Modifier.fillMaxSize(),
                    requestWidthPx = HERO_REQUEST_WIDTH_PX,
                    requestHeightPx = HERO_REQUEST_HEIGHT_PX,
                    // Home zooms its trailer in to fill a full-bleed hero. This box is narrower, so the zoom cut the frame
                    // off; 1f shows the whole picture, cropped only to the box's shape.
                    trailerOverscanZoom = 1f,
                )
            }
            ModernHeroGradientLayer(
                bgColor = CurioBase,
                isFullScreen = { false },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // The trailer is a video surface, which no fade on the hero can reach, so its top and bottom edges would stay
        // hard. This is the page's own backdrop drawn again over those edges, masked so it is solid at the top and
        // bottom and clear in the middle. Being the same backdrop, it blends into the page with no visible line.
        // Only the hero's rectangle needs it, not the whole screen it already covers, so its offscreen
        // layer stays the size of the hero instead of the size of the page.
        if (emptyText == null && focused != null && rootSize.width > 0 && rootSize.height > 0) Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.7f)
                .height(heroHeight)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    // Mask coordinates are the page's, because the backdrop below is drawn in page space.
                    val pageH = rootSize.height.toFloat()
                    val top = (moodBottomPx - TRAILER_LIFT.toPx()).coerceAtLeast(0f)
                    // Solid a little past the trailer's top edge, then a long soft fade, so the picture
                    // comes up out of the backdrop with no visible edge where it lands.
                    val solidTo = top + 32.dp.toPx()
                    val fadeTop = 200.dp.toPx()
                    val fadeBottom = 220.dp.toPx()
                    val a = (solidTo / pageH).coerceIn(0f, 1f)
                    val b = ((solidTo + fadeTop) / pageH).coerceIn(a, 1f)
                    val c = ((pageH - fadeBottom) / pageH).coerceIn(b, 1f)
                    val mask = Brush.linearGradient(
                        *arrayOf(
                            0f to Color.Black,
                            a to Color.Black,
                            b to Color.Transparent,
                            c to Color.Transparent,
                            1f to Color.Black,
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(0f, pageH),
                    )
                    drawRect(brush = mask, blendMode = BlendMode.DstIn)
                },
        ) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                val pageWidth = rootSize.width.toFloat()
                val pageHeight = rootSize.height.toFloat()
                translate(left = size.width - pageWidth, top = 0f) {
                    val bitmap = backdropBitmap
                    if (bitmap != null) drawImage(bitmap) else drawCurioBackdrop(pageWidth, pageHeight)
                }
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    start = NuvioTheme.spacing.sm,
                    end = NuvioTheme.spacing.sm,
                    top = NuvioTheme.spacing.sm,
                    bottom = NuvioTheme.spacing.sm,
                )
        ) {
            // With the mood row hidden (Documentary and Anime), the chips go straight down to the Play button.
            val moodShown = state.filter == null
            val chipDown = if (moodShown) moodPicker else playFocus

            // Genres top left, logo centred, type choices top right, all on one line.
            Row(
                Modifier.fillMaxWidth().offset(y = -NuvioTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChipRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                ) {
                    // The watch stats button sits just left of the type choice.
                    GlassChip(
                        label = stringResource(R.string.curio_stats_button),
                        selected = false,
                        onSelect = onOpenStats,
                        focusDown = chipDown,
                    )
                    // One choice at the start of the row, the one chosen. Focus on it opens the other four.
                    CurioTypeSelector(
                        selected = typeChoiceOf(state.kind, state.filter),
                        onChoose = { choice ->
                            when (choice) {
                                CurioTypeChoice.All -> viewModel.setKind(null)
                                CurioTypeChoice.Films -> viewModel.setKind(CurioKind.Movie)
                                CurioTypeChoice.Series -> viewModel.setKind(CurioKind.Series)
                                CurioTypeChoice.Documentary -> viewModel.setFilter(CurioFilter.Documentary)
                                CurioTypeChoice.Anime -> viewModel.setFilter(CurioFilter.Anime)
                            }
                        },
                        focusRequester = firstFocus,
                        focusDown = chipDown,
                    )
                }
                Image(
                    painter = painterResource(R.drawable.curio_logo),
                    contentDescription = stringResource(R.string.curio_title),
                    modifier = Modifier.height(56.dp).padding(horizontal = NuvioTheme.spacing.md),
                )
            }

            Spacer(Modifier.height(NuvioTheme.spacing.xs))

            if (moodShown) {
                val moodLabels = CurioMood.entries.associateWith { moodLabel(it) }
                MoodCarousel(
                    selected = state.mood,
                    labels = moodLabels,
                    onApply = { viewModel.setMood(it) },
                    modifier = Modifier
                        .focusRequester(moodPicker)
                        .focusProperties {
                            down = playFocus
                            up = firstFocus
                        }
                        .onGloballyPositioned {
                            moodBottomPx = it.positionInRoot().y + it.size.height
                        },
                )

                Spacer(Modifier.height(NuvioTheme.spacing.md))
            }

            if (waiting) {
                Loading(Modifier.weight(1f))
            } else if (emptyText != null) {
                Message(emptyText, Modifier.weight(1f))
            } else {
                // Details sit on the left, directly under the mood picker, so the posters below never cover them.
                DetailPanel(
                    featured = focused,
                    modifier = Modifier.padding(start = NuvioTheme.spacing.xxxl).fillMaxWidth(0.45f),
                    inLibrary = state.inLibrary,
                    watched = state.focusedWatched,
                    playFocus = playFocus,
                    firstPoster = leftmostRequester,
                    playUp = if (moodShown) moodPicker else firstFocus,
                    trailerAvailable = trailer != null,
                    onTrailer = { trailerEnded.value = false },
                    currentRating = state.focusedReaction,
                    fallbackLogo = state.focusedLogo
                        ?.takeIf { it.first == focused?.item?.id }
                        ?.second,
                    ratings = state.focusedRatings
                        ?.takeIf { it.first == focused?.item?.id }
                        ?.second,
                    onPlay = onPlaySources,
                    onLibrary = viewModel::toggleLibrary,
                    onWatched = viewModel::toggleWatched,
                    onRate = viewModel::rate,
                )
                // The posters are drawn over the bottom edge, so the rest of the column is left empty.
                Spacer(Modifier.weight(1f))
            }
        }

        if (emptyText == null) {
            // Starts close to the left and runs off the right edge, so posters come in from off screen.
            LazyRow(
                state = posterRow,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .onGloballyPositioned { posterTopPx = it.positionInRoot().y }
                    .padding(bottom = NuvioTheme.spacing.sm),
                // Room around the posters, so the focus glow is not cut off at the row's edges.
                contentPadding = PaddingValues(start = 20.dp, top = 20.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            ) {
                itemsIndexed(featured, key = { _, entry -> entry.item.id }) { index, entry ->
                    PosterCard(
                        item = entry.item,
                        focusRequester = requesterFor(entry.item.id),
                        focusUp = playFocus,
                        onFocus = {
                            focusedId = entry.item.id
                            viewModel.savedFocusId = entry.item.id
                        },
                        onLongPress = { menuItem = entry.item },
                        onClick = {
                            // The details page opens already showing this title's artwork, so there is no blank frame.
                            HeroBackdropState.update(entry.item.backdropUrl)
                            onOpenDetail(entry.item.id, entry.item.apiType)
                        },
                        portrait = state.filter == CurioFilter.Anime,
                    )
                }
            }
        }

        // Holding OK on a poster opens its menu. Back closes it and focus goes back to that poster.
        menuItem?.let { open ->
            fun closeMenu() {
                menuItem = null
                pendingFocusId = open.id
            }
            CurioPosterMenu(
                item = open,
                inLibrary = state.inLibrary,
                watched = state.focusedWatched,
                onDetails = {
                    menuItem = null
                    HeroBackdropState.update(open.backdropUrl)
                    onOpenDetail(open.id, open.apiType)
                },
                onLibrary = {
                    viewModel.toggleLibrary(open)
                    closeMenu()
                },
                onWatched = {
                    viewModel.toggleWatched(open)
                    closeMenu()
                },
                // Rating keeps the menu open, so its Rate button can show the rating that was chosen.
                onRate = { reaction -> viewModel.rate(open, reaction) },
                currentRating = state.focusedReaction,
                onDismiss = { closeMenu() },
            )
        }
    }
}

/** A title on the page, with the seeds it came from so its reason can be stated plainly. */
private data class Featured(
    val item: MetaPreview,
    val seedNames: List<String>,
)

@Composable
private fun DetailPanel(
    featured: Featured?,
    modifier: Modifier,
    inLibrary: Boolean,
    watched: Boolean,
    playFocus: FocusRequester,
    firstPoster: FocusRequester,
    /** Where Up from Play goes: the mood picker, or the type choice when the mood row is hidden. */
    playUp: FocusRequester,
    /** Whether the focused title has a trailer, and what the trailer button does. */
    trailerAvailable: Boolean,
    onTrailer: () -> Unit,
    /** TMDB's logo for the focused title, when the catalogue has none. */
    fallbackLogo: String?,
    /** The rating already given to the focused title, shown on its Rate button. */
    currentRating: CurioReaction?,
    /** MDBList ratings for the focused title, shown in place of the IMDb badge when set up. */
    ratings: com.nuvio.tv.domain.model.MDBListRatings?,
    onPlay: (MetaPreview) -> Unit,
    onLibrary: (MetaPreview) -> Unit,
    onWatched: (MetaPreview) -> Unit,
    onRate: (MetaPreview, CurioReaction) -> Unit,
) {
    Column(
        modifier.padding(end = NuvioTheme.spacing.xl),
        verticalArrangement = Arrangement.Center,
    ) {
        if (featured != null) {
            val item = featured.item
            // The catalogue's logo when it has one, otherwise TMDB's, otherwise the plain title.
            val logo = item.logo ?: fallbackLogo
            if (logo != null) {
                AsyncImage(
                    model = logo,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier.height(72.dp).fillMaxWidth(0.8f),
                )
            } else {
                Text(
                    text = item.name,
                    color = NuvioTheme.colors.TextPrimary,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // The rating sits between the title and the action row, as the details page's ratings do.
            if (ratings != null) {
                Spacer(Modifier.height(NuvioTheme.spacing.xs))
                MDBListRatingsRow(ratings = ratings, iconSize = 18.dp)
            } else item.imdbRating?.let { rating ->
                Spacer(Modifier.height(NuvioTheme.spacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFF5C518))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "IMDb",
                            color = Color.Black,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                    Spacer(Modifier.width(NuvioTheme.spacing.xs))
                    Text(
                        text = "%.1f".format(rating),
                        color = NuvioTheme.colors.TextPrimary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            // The action row under the title, as on the details page: Play, library, watched and Rate.
            Spacer(Modifier.height(NuvioTheme.spacing.md))
            // Unbounded, so the rating choices open in full past the panel's share of the width.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                modifier = Modifier.wrapContentWidth(unbounded = true),
            ) {
                GlassChip(
                    label = stringResource(R.string.curio_action_play),
                    selected = false,
                    onSelect = { onPlay(item) },
                    icon = Icons.Filled.PlayArrow,
                    focusRequester = playFocus,
                    focusDown = firstPoster,
                    focusUp = playUp,
                )
                GlassChip(
                    label = "",
                    selected = inLibrary,
                    onSelect = { onLibrary(item) },
                    icon = if (inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                    iconOnly = true,
                    contentDescription = stringResource(
                        if (inLibrary) R.string.hero_remove_from_library else R.string.hero_add_to_library,
                    ),
                    focusDown = firstPoster,
                )
                // Films only: the same watched toggle as the details page. Series are marked from their episodes.
                if (item.apiType.equals("movie", ignoreCase = true)) {
                    GlassChip(
                        label = "",
                        selected = watched,
                        onSelect = { onWatched(item) },
                        icon = if (watched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        iconOnly = true,
                        contentDescription = stringResource(
                            if (watched) R.string.hero_mark_unwatched else R.string.hero_mark_watched,
                        ),
                        focusDown = firstPoster,
                    )
                }
                // Replays the title's trailer in the hero. Shown only when there is a trailer to play.
                if (trailerAvailable) {
                    GlassChip(
                        label = "",
                        selected = false,
                        onSelect = onTrailer,
                        icon = Icons.Filled.PlayCircle,
                        iconOnly = true,
                        contentDescription = stringResource(R.string.hero_play_trailer),
                        focusDown = firstPoster,
                    )
                }
                // Rate is last. Its drawer opens over the buttons to its right.
                CurioRateChoices(
                    onRate = { reaction -> onRate(item, reaction) },
                    focusDown = firstPoster,
                    currentRating = currentRating,
                )
            }
            item.description?.takeIf { it.isNotBlank() }?.let { description ->
                Spacer(Modifier.height(NuvioTheme.spacing.md))
                Text(
                    text = description,
                    color = NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Type, genres, runtime and year on one line, then the rating, like the Home hero.
            val typeLabel = item.apiType.replaceFirstChar { it.uppercase() }
            // Labels are mapped here in the composable body; localizedGenreLabel cannot run inside a lambda.
            val genreLabels = item.genres.take(2).map { localizedGenreLabel(it) }
            val meta = listOfNotNull(
                typeLabel,
                genreLabels.joinToString("  •  ").takeIf { it.isNotBlank() },
                item.runtime,
                item.releaseInfo?.take(4),
            ).joinToString("  •  ")
            Spacer(Modifier.height(NuvioTheme.spacing.sm))
            Text(
                text = meta,
                color = NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Landscape (16:9) card size for the poster row. */
private val POSTER_WIDTH = 256.dp
private val POSTER_HEIGHT = 144.dp

/** Portrait card size, used only by the Anime shelf. */
private val PORTRAIT_WIDTH = 128.dp
private val PORTRAIT_HEIGHT = 192.dp

/**
 * A landscape card showing the title's artwork only. The artwork already carries the title, so no
 * logo or name is drawn over it; doing so showed the title twice.
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun PosterCard(
    item: MetaPreview,
    focusRequester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    /** Holding OK (or the menu key) on the focused poster. Opens its menu. */
    onLongPress: () -> Unit = {},
    /** Anime only: portrait cards with the poster first. Every other shelf is landscape. */
    portrait: Boolean = false,
    /** Up from a poster goes to Play. */
    focusUp: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()
    // The halo is drawn by this wrapper, outside the card's own clip, so it can spread past the edges.
    Box(
        Modifier
            .width(if (portrait) PORTRAIT_WIDTH else POSTER_WIDTH)
            .height(if (portrait) PORTRAIT_HEIGHT else POSTER_HEIGHT)
            .drawBehind { if (focused) drawFocusHalo() },
    ) {
        androidx.tv.material3.Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .then(if (focusUp != null) Modifier.focusProperties { up = focusUp } else Modifier)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .onPreviewKeyEvent { keyEvent ->
                    // Holding OK opens the menu. A short press still clicks through to the details page.
                    longPressKeyTracker.handle(keyEvent.nativeKeyEvent, ::isSelectKey) { onLongPress() }
                },
            // No zoom on focus: the halo alone marks the focused poster.
            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            // Halo plus a real outline: the glow alone vanishes over bright artwork.
            border = androidx.tv.material3.CardDefaults.border(
                focusedBorder = androidx.tv.material3.Border(
                    border = androidx.compose.foundation.BorderStroke(2.dp, Color.White),
                ),
            ),
        ) {
            Box(Modifier.fillMaxSize().background(NuvioTheme.colors.Surface)) {
                AsyncImage(
                    model = if (portrait) {
                        item.poster ?: item.landscapePoster ?: item.backdropUrl
                    } else {
                        item.landscapePoster ?: item.backdropUrl ?: item.poster
                    },
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** The shape of the poster menu: softly rounded, like the glass choices. */
private val MenuShape = RoundedCornerShape(14.dp)

/**
 * The menu for a poster held with OK: Details, the library, watched (films only) and Rate. It is a glass
 * panel over a dim scrim, in the same frosted style as the header choices. Back dismisses it.
 */
@Composable
private fun CurioPosterMenu(
    item: MetaPreview,
    inLibrary: Boolean,
    watched: Boolean,
    onDetails: () -> Unit,
    onLibrary: () -> Unit,
    onWatched: () -> Unit,
    onRate: (CurioReaction) -> Unit,
    onDismiss: () -> Unit,
    /** The rating already given to the title, shown on the menu's Rate button. */
    currentRating: CurioReaction? = null,
) {
    val firstChoice = remember { FocusRequester() }
    // The press that opened this menu is still held, so its repeats and its release must not click the first
    // choice. Only a fresh press (a DOWN that is not a repeat) and its release count.
    var freshPress by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { firstChoice.requestFocus() }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .onPreviewKeyEvent { keyEvent ->
                    val native = keyEvent.nativeKeyEvent
                    if (!isSelectKey(native.keyCode)) return@onPreviewKeyEvent false
                    when (native.action) {
                        AndroidKeyEvent.ACTION_DOWN -> {
                            if (native.repeatCount == 0) {
                                freshPress = true
                                false
                            } else {
                                true
                            }
                        }
                        AndroidKeyEvent.ACTION_UP -> {
                            val allowed = freshPress
                            freshPress = false
                            !allowed
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .width(340.dp)
                    .clip(MenuShape)
                    .background(CurioBase.copy(alpha = 0.82f), MenuShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.04f)),
                        ),
                        MenuShape,
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.12f)),
                        ),
                        MenuShape,
                    )
                    .padding(NuvioTheme.spacing.md),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            ) {
                Text(
                    text = item.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Rate first, above Details (like the other poster popups); initial focus stays on Details.
                MenuRateButton(currentRating = currentRating, onRate = onRate)
                GlassChip(
                    label = stringResource(R.string.curio_menu_details),
                    selected = false,
                    onSelect = onDetails,
                    icon = Icons.Filled.Info,
                    focusRequester = firstChoice,
                    modifier = Modifier.fillMaxWidth(),
                )
                GlassChip(
                    label = stringResource(
                        if (inLibrary) R.string.hero_remove_from_library else R.string.hero_add_to_library,
                    ),
                    selected = inLibrary,
                    onSelect = onLibrary,
                    icon = if (inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Films only, as on the details page. Series are marked from their episodes.
                if (item.apiType.equals("movie", ignoreCase = true)) {
                    GlassChip(
                        label = stringResource(
                            if (watched) R.string.hero_mark_unwatched else R.string.hero_mark_watched,
                        ),
                        selected = watched,
                        onSelect = onWatched,
                        icon = if (watched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * The Rate button in the hold-OK menu. Clicking it pops up a small card with the three ratings. Choosing one
 * closes the card, and this button then shows the rating that was given.
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
internal fun MenuRateButton(currentRating: CurioReaction?, onRate: (CurioReaction) -> Unit) {
    var cardOpen by remember { mutableStateOf(false) }
    var returnFocus by remember { mutableStateOf(false) }
    val rateFocus = remember { FocusRequester() }
    val firstChoice = remember { FocusRequester() }
    // Focus moves onto the first rating when the card opens, and back onto this button when it closes.
    LaunchedEffect(cardOpen) {
        if (cardOpen) {
            delay(60)
            runCatching { firstChoice.requestFocus() }
        }
    }
    LaunchedEffect(returnFocus) {
        if (returnFocus) {
            withFrameNanos { }
            runCatching { rateFocus.requestFocus() }
            returnFocus = false
        }
    }
    val loveIcon: (@Composable () -> Unit)? = if (currentRating == CurioReaction.Loved) {
        { DoubleThumbUpIcon() }
    } else {
        null
    }
    // A rated title is cleared by pressing its rating again, and Rate comes back.
    fun clearOrOpen() {
        if (currentRating != null) onRate(CurioReaction.Cleared) else cardOpen = true
    }
    GlassChip(
        label = stringResource(
            when (currentRating) {
                CurioReaction.Hidden -> R.string.curio_rate_not_for_me
                CurioReaction.Liked -> R.string.curio_rate_like
                CurioReaction.Loved -> R.string.curio_rate_love
                else -> R.string.curio_action_rate
            },
        ),
        selected = currentRating != null,
        onSelect = { clearOrOpen() },
        icon = if (loveIcon != null) {
            null
        } else if (currentRating == CurioReaction.Hidden) {
            Icons.Filled.ThumbDown
        } else {
            Icons.Filled.ThumbUp
        },
        iconSlot = loveIcon,
        focusRequester = rateFocus,
        modifier = Modifier.fillMaxWidth(),
    )
    if (cardOpen) {
        fun choose(reaction: CurioReaction) {
            cardOpen = false
            returnFocus = true
            onRate(reaction)
        }
        Dialog(
            onDismissRequest = {
                cardOpen = false
                returnFocus = true
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .width(300.dp)
                        .clip(MenuShape)
                        .background(CurioBase.copy(alpha = 0.9f), MenuShape)
                        .border(1.dp, Color.White.copy(alpha = 0.5f), MenuShape)
                        .padding(NuvioTheme.spacing.md),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                ) {
                    GlassChip(
                        label = stringResource(R.string.curio_rate_not_for_me),
                        selected = false,
                        onSelect = { choose(CurioReaction.Hidden) },
                        icon = Icons.Filled.ThumbDown,
                        focusRequester = firstChoice,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassChip(
                        label = stringResource(R.string.curio_rate_like),
                        selected = false,
                        onSelect = { choose(CurioReaction.Liked) },
                        icon = Icons.Filled.ThumbUp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassChip(
                        label = stringResource(R.string.curio_rate_love),
                        selected = false,
                        onSelect = { choose(CurioReaction.Loved) },
                        iconSlot = { DoubleThumbUpIcon() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** The keys that count as OK on the TV remote, for the hold-OK menu. */
private fun isSelectKey(keyCode: Int): Boolean =
    keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * The light-blue glow of the focused poster, the same colour as the Nuvio logo focus.
 *
 * Drawn as a stack of rounded rectangles, each a little larger than the last and fainter, so the light
 * fades out softly past the card's edge. No blur filter is used, which keeps it cheap on a Fire Stick.
 */
internal fun DrawScope.drawFocusHalo() {
    drawFocusHaloAround(0f, 0f, size.width, size.height)
}

/** The same glow around a rectangle inside this drawing area (left/top/width/height in pixels). */
internal fun DrawScope.drawFocusHaloAround(left: Float, top: Float, width: Float, height: Float) {
    // Many thin layers, so each step is too small to see as a ring; the falloff is squared for a soft edge.
    val steps = 16
    val stepPx = 1.dp.toPx()
    val baseRadius = 12.dp.toPx()
    for (i in steps downTo 1) {
        val grow = i * stepPx
        val t = 1f - (i - 1f) / steps
        val alpha = 0.10f * t * t
        drawRoundRect(
            color = Color(169f / 255f, 200f / 255f, 1f, alpha),
            topLeft = Offset(left - grow, top - grow),
            size = Size(width + grow * 2, height + grow * 2),
            cornerRadius = CornerRadius(baseRadius + grow),
        )
    }
}

/** A row of chips that scrolls sideways, so nothing is lost off the edge on a small screen. */
@Composable
private fun ChipRow(
    modifier: Modifier = Modifier.fillMaxWidth(),
    horizontalArrangement: Arrangement.Horizontal,
    content: @Composable () -> Unit,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/** The shape every header choice shares: a flat rectangle with softly rounded corners. */
private val GlassShape = RoundedCornerShape(8.dp)

/**
 * The page background: a deep navy base with soft violet, mauve and blue glows, as in the Glassio reference.
 * When [bitmap] is given, that pre-drawn copy is drawn instead of running the gradients again.
 */
@Composable
internal fun CurioBackdrop(bitmap: ImageBitmap? = null) {
    Canvas(Modifier.fillMaxSize()) {
        if (bitmap != null) drawImage(bitmap) else drawCurioBackdrop(size.width, size.height)
    }
}

/** Renders the backdrop once into an image the same pixel size as the page. */
private fun curioBackdropBitmap(width: Int, height: Int): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(width.toFloat(), height.toFloat()),
    ) {
        drawCurioBackdrop(width.toFloat(), height.toFloat())
    }
    return bitmap
}

/**
 * Draws the backdrop gradients for a [pageWidth] by [pageHeight] page at the current origin. Passed
 * the page size so an overlay clipped to part of the screen can draw the exact same backdrop there.
 */
private fun DrawScope.drawCurioBackdrop(pageWidth: Float, pageHeight: Float) {
    val pageSize = Size(pageWidth, pageHeight)
    drawRect(CurioBase, size = pageSize)
    drawRect(
        brush = Brush.radialGradient(
            listOf(Color(0x806A4FD0), Color.Transparent),
            center = Offset(pageWidth * 0.18f, pageHeight * 0.25f),
            radius = pageWidth * 0.55f,
        ),
        size = pageSize,
    )
    drawRect(
        brush = Brush.radialGradient(
            listOf(Color(0x80B0608F), Color.Transparent),
            center = Offset(pageWidth * 0.6f, pageHeight * 0.02f),
            radius = pageWidth * 0.45f,
        ),
        size = pageSize,
    )
    drawRect(
        brush = Brush.radialGradient(
            listOf(Color(0x8036789A), Color.Transparent),
            center = Offset(pageWidth * 0.92f, pageHeight * 0.9f),
            radius = pageWidth * 0.5f,
        ),
        size = pageSize,
    )
}

/** The height of a header choice, the same as the mood focus rectangle. */
private val GlassChipHeight = 48.dp

/**
 * A rectangle for the header choices, drawn the same way as the mood focus: a frosted white sheen with a
 * gradient edge, and the same 8dp corners and height. Lit when chosen or focused.
 */
@Composable
internal fun GlassChip(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    focusRequester: FocusRequester? = null,
    focusDown: FocusRequester? = null,
    focusUp: FocusRequester? = null,
    /** Explicit focus links left and right, so a drawer can be reached sideways from its neighbours. */
    focusLeft: FocusRequester? = null,
    focusRight: FocusRequester? = null,
    /** An icon drawn before the label, or on its own when [iconOnly] is set. */
    icon: ImageVector? = null,
    /** A square, icon-only choice, the height of the rectangle. */
    iconOnly: Boolean = false,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    /** Called when the choice gains focus, for drawers that open on focus. */
    onFocused: (() -> Unit)? = null,
    /** Called with true when focus arrives on the choice and false when it leaves, so a drawer can track focus. */
    onFocusChange: ((Boolean) -> Unit)? = null,
    /** A custom icon, drawn in place of [icon] (the double thumbs up for Love it). */
    iconSlot: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    // Focus is a bright, solid fill with a thick white edge, so the cursor is easy to find from across the room.
    val fill = when {
        focused -> 0.4f
        selected -> 0.16f
        else -> 0.05f
    }
    val edgeAlpha = when {
        focused -> 1f
        selected -> 0.6f
        else -> 0.2f
    }
    val edgeWidth = if (focused) 2.dp else 1.dp
    Box(
        Modifier
            .then(modifier)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(if (focusDown != null) Modifier.focusProperties { down = focusDown } else Modifier)
            .then(if (focusUp != null) Modifier.focusProperties { up = focusUp } else Modifier)
            .then(
                if (focusLeft != null || focusRight != null) {
                    Modifier.focusProperties {
                        focusLeft?.let { left = it }
                        focusRight?.let { right = it }
                    }
                } else {
                    Modifier
                },
            )
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke()
                onFocusChange?.invoke(it.isFocused)
            }
            .height(GlassChipHeight)
            // The same glow as the posters and the mood row, drawn outside the chip.
            .drawBehind { if (focused) drawFocusHalo() }
            .clip(GlassShape)
            .background(Color.White.copy(alpha = fill), GlassShape)
            .border(edgeWidth, Color.White.copy(alpha = edgeAlpha), GlassShape)
            .clickable(onClick = onSelect)
            .then(
                if (iconOnly) Modifier.width(GlassChipHeight)
                else Modifier.padding(horizontal = NuvioTheme.spacing.md),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconSlot != null) {
                iconSlot()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (label.isNotEmpty()) {
                if (icon != null || iconSlot != null) Spacer(Modifier.width(NuvioTheme.spacing.xs))
                Text(
                    label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = CurioButtonFont,
                        fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}

/** The five ways to narrow the page by type. */
private enum class CurioTypeChoice(val label: Int) {
    All(R.string.curio_kind_all),
    Films(R.string.curio_kind_movies),
    Series(R.string.curio_kind_series),
    Documentary(R.string.curio_filter_documentary),
    Anime(R.string.curio_filter_anime),
}

/** The choice that is on, from the kind and filter the page is showing. */
private fun typeChoiceOf(kind: CurioKind?, filter: CurioFilter?): CurioTypeChoice = when {
    filter == CurioFilter.Anime -> CurioTypeChoice.Anime
    filter == CurioFilter.Documentary -> CurioTypeChoice.Documentary
    kind == CurioKind.Movie -> CurioTypeChoice.Films
    kind == CurioKind.Series -> CurioTypeChoice.Series
    else -> CurioTypeChoice.All
}

/**
 * The type choice at the start of the header. It shows only the chosen one. Focus on it opens the other four
 * beside it. Choosing one makes it the one shown, and focus returns to it without reopening the drawer.
 */
@Composable
private fun CurioTypeSelector(
    selected: CurioTypeChoice,
    onChoose: (CurioTypeChoice) -> Unit,
    focusRequester: FocusRequester,
    focusDown: FocusRequester,
) {
    // Clicked open and closed. It stays open while focus moves through it, and closes once a type is chosen.
    var open by remember { mutableStateOf(false) }
    // Which of its choices hold focus. The drawer closes only when none does, after a short pause.
    var focusedIds by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(focusedIds, open) {
        if (open && focusedIds.isEmpty()) {
            delay(CLOSE_PAUSE_MS)
            if (focusedIds.isEmpty()) open = false
        }
    }
    // The chosen type always comes first, so it keeps its place. The other four follow it while open.
    val ordered = listOf(selected) + CurioTypeChoice.entries.filter { it != selected }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(GlassChipHeight)
            .animateContentSize()
            .clip(GlassShape)
            .background(Color.White.copy(alpha = if (open) 0.14f else 0.05f), GlassShape)
            .border(1.dp, Color.White.copy(alpha = if (open) 0.5f else 0.2f), GlassShape)
            .padding(horizontal = NuvioTheme.spacing.xs),
    ) {
        ordered.forEachIndexed { index, choice ->
            // Keyed by the choice, so an option keeps its focus when it moves to the start after a choice.
            key(choice) {
                if (index == 0 || open) {
                    TypeOption(
                        label = stringResource(choice.label),
                        emphasised = index == 0,
                        focusRequester = if (index == 0) focusRequester else null,
                        focusDown = focusDown,
                        onFocusChange = { gained ->
                            focusedIds = if (gained) focusedIds + choice.name else focusedIds - choice.name
                        },
                        onClick = {
                            if (index == 0) {
                                open = !open
                            } else {
                                open = false
                                onChoose(choice)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** One type inside the long type drawer. The chosen one reads bolder; focus shows a soft highlight. */
@Composable
private fun TypeOption(
    label: String,
    emphasised: Boolean,
    focusRequester: FocusRequester?,
    focusDown: FocusRequester?,
    onFocusChange: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(if (focusDown != null) Modifier.focusProperties { down = focusDown } else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChange(it.isFocused)
            }
            .drawBehind { if (focused) drawFocusHalo() }
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (focused) Color.White.copy(alpha = 0.3f) else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = CurioButtonFont,
                fontWeight = if (emphasised || focused) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

@Composable
private fun Loading(modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = NuvioTheme.colors.TextSecondary)
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun moodLabel(mood: CurioMood): String = stringResource(
    when (mood) {
        CurioMood.ForYou -> R.string.curio_mood_for_you
        CurioMood.FeelGood -> R.string.curio_mood_feel_good
        CurioMood.Cozy -> R.string.curio_mood_cozy
        CurioMood.Funny -> R.string.curio_mood_funny
        CurioMood.Romantic -> R.string.curio_mood_romantic
        CurioMood.Moving -> R.string.curio_mood_moving
        CurioMood.Scary -> R.string.curio_mood_scary
        CurioMood.Thriller -> R.string.curio_mood_thriller
        CurioMood.Gritty -> R.string.curio_mood_gritty
        CurioMood.MindBending -> R.string.curio_mood_mind_bending
        CurioMood.Strange -> R.string.curio_mood_strange
        CurioMood.HiddenGems -> R.string.curio_mood_hidden_gems
        CurioMood.Family -> R.string.curio_mood_family
        CurioMood.International -> R.string.curio_mood_international
        CurioMood.Quick -> R.string.curio_mood_quick
    }
)
