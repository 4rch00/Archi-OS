package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.player.LocalBackgroundTrailerController
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.screens.home.ModernHeroGradientLayer
import com.nuvio.tv.ui.screens.home.ModernHeroMediaLayer
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedGenreLabel
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import kotlinx.coroutines.delay
import android.view.KeyEvent as AndroidKeyEvent

/** Home's hero size hint for the backdrop request; Coil scales the image to fit. */
private const val HERO_REQUEST_WIDTH_PX = 1280
private const val HERO_REQUEST_HEIGHT_PX = 720

/**
 * How far above the mood row the trailer starts. The trailer's own top edge is the hard line the
 * backdrop mask has to cover, so starting it higher lets the mask sit over it instead. It now starts
 * behind the mood picker, which is drawn over it.
 */
private val TRAILER_LIFT = 58.dp

/** How tall the soft fade is at the trailer's bottom edge. */
private const val BOTTOM_FADE_DP = 90

/** How far the trailer runs down behind the top of the poster row. Small, so it only just tucks under. */
private val TRAILER_POSTER_OVERLAP = 48.dp

/** The glow behind each mood, as in the design. */
internal val MoodHues = mapOf(
    CurioMoodId.ForYou to 265f, CurioMoodId.FeelGood to 42f, CurioMoodId.Cozy to 24f, CurioMoodId.Funny to 52f,
    CurioMoodId.Romantic to 335f, CurioMoodId.Moving to 215f, CurioMoodId.Scary to 358f, CurioMoodId.Thriller to 8f,
    CurioMoodId.Gritty to 18f, CurioMoodId.MindBending to 262f, CurioMoodId.Strange to 290f, CurioMoodId.HiddenGems to 168f,
    CurioMoodId.Family to 130f, CurioMoodId.International to 192f, CurioMoodId.Quick to 205f,
)

/** A pick counts as shown once it has stayed on screen this long. */
private const val SHOWN_AFTER_MS = 1_000L

/** Landscape (16:9) card size for the poster row. */
private val POSTER_WIDTH = 180.dp
private val POSTER_HEIGHT = 102.dp

/** Portrait card size, used only by the Anime shelf. */
private val PORTRAIT_WIDTH = 90.dp
private val PORTRAIT_HEIGHT = 135.dp

/**
 * Curio: what to watch, picked from what you have watched.
 *
 * The page reads saved shelves from the engine through [CurioViewModel]; switching type or mood only picks
 * another shelf, so it is instant. The focused title's backdrop and trailer fill the right of the page, as the
 * Home hero does. Left of that sits the focused title's panel, which opens with the reason it was picked, and a
 * row of landscape posters runs along the bottom. Hold OK on a poster for its menu, which includes "Why this?".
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
    val page by viewModel.page.collectAsStateWithLifecycle()
    val extras by viewModel.focus.collectAsStateWithLifecycle()
    val focusedRating by viewModel.focusedRating.collectAsStateWithLifecycle()
    val trailer by viewModel.trailer.collectAsStateWithLifecycle()
    val trailersMuted by viewModel.trailersMuted.collectAsStateWithLifecycle()
    val diceTrailer by viewModel.diceTrailer.collectAsStateWithLifecycle()
    val diceState by viewModel.dice.state.collectAsStateWithLifecycle()
    val diceLogo by viewModel.diceLogo.collectAsStateWithLifecycle()
    // The rolled title's official logo is looked up as soon as the dice lands on it.
    LaunchedEffect(diceState.current?.key, diceState.landing?.key) {
        (diceState.landing ?: diceState.current)?.let(viewModel::loadDiceLogo)
    }
    val level by viewModel.level.collectAsStateWithLifecycle()

    val openNuvioSidebar = com.nuvio.tv.LocalOpenSidebar.current
    val sidebarOpen = com.nuvio.tv.LocalSidebarExpanded.current
    val typeFocus = remember { FocusRequester() }
    val moodPicker = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val undoFocus = remember { FocusRequester() }
    // The poster the focus enters the row on: the one that was open, or the first one.
    val firstPoster = remember { FocusRequester() }
    var moodHasFocus by remember { mutableStateOf(false) }
    // Back from the mood row goes to the type choice. From anywhere else it opens the side menu, as on the other sections.
    androidx.activity.compose.BackHandler(enabled = !sidebarOpen) {
        if (moodHasFocus) runCatching { typeFocus.requestFocus() } else openNuvioSidebar()
    }
    // True when the page is coming back from a title: focus goes to the poster that was open, not to the type row.
    val returning = remember { viewModel.savedFocusKey != null }

    val picks = page.picks
    var focusedKey by remember { mutableStateOf(viewModel.savedFocusKey) }
    val focused = picks.firstOrNull { it.key == focusedKey } ?: picks.firstOrNull()
    val entryKey = picks.firstOrNull { it.key == viewModel.savedFocusKey }?.key ?: picks.firstOrNull()?.key
    val entryIndex = remember { picks.indexOfFirst { it.key == viewModel.savedFocusKey }.coerceAtLeast(0) }
    // One focus requester per poster, so focus can go back to the exact poster after its menu closes.
    val posterFocus = remember { HashMap<String, FocusRequester>() }
    fun requesterFor(key: String): FocusRequester =
        if (key == entryKey) firstPoster else posterFocus.getOrPut(key) { FocusRequester() }
    var menuPick by remember { mutableStateOf<CurioPick?>(null) }
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingFocusKey) {
        val key = pendingFocusKey ?: return@LaunchedEffect
        pendingFocusKey = null
        withFrameNanos { }
        runCatching { requesterFor(key).requestFocus() }
    }

    LaunchedEffect(Unit) {
        viewModel.start()
        viewModel.refreshLevel()
        // Two frames: the poster row has to lay out before a poster can take focus.
        withFrameNanos { }
        withFrameNanos { }
        runCatching { if (returning) firstPoster.requestFocus() else typeFocus.requestFocus() }
        // "Roll one like this" on the Taste DNA sends a genre here: the dice opens already set to it.
        CurioDicePreset.take()?.let { viewModel.dice.openWithGenre(it, viewModel.reducedMotion) }
    }

    // Set when the current title's trailer finishes, so the hero goes back to its still image. It is one state
    // object for the whole page, read by the hero through a lambda it keeps for good, and cleared whenever the trailer changes.
    val trailerEnded = remember { mutableStateOf(false) }
    LaunchedEffect(trailer?.videoUrl) { trailerEnded.value = false }
    LaunchedEffect(focused?.key) { focused?.let(viewModel::focusTitle) }

    // The row starts scrolled to the poster that was open, so it is on screen when focus returns to it.
    val posterRow = rememberLazyListState(initialFirstVisibleItemIndex = entryIndex)
    // Down from Play, and from the action buttons, lands on the poster at the left edge of the row as it is now,
    // so it always reaches a poster on screen.
    val leftmostKey = picks.getOrNull(posterRow.firstVisibleItemIndex)?.key ?: entryKey
    val leftmostRequester = leftmostKey?.let { requesterFor(it) } ?: firstPoster
    // Switching view, mood or type scrolls the row back to its first poster. A return from a title is not a switch.
    val shelfKey = "${page.view}|${page.mood}|${page.kind}"
    LaunchedEffect(shelfKey, page.phase) {
        if (page.phase != CurioPageState.Phase.Ready) return@LaunchedEffect
        if (viewModel.shownShelf != shelfKey) {
            viewModel.shownShelf = shelfKey
            viewModel.savedFocusKey = null
            focusedKey = null
            posterRow.scrollToItem(0)
        }
    }

    val density = LocalDensity.current
    // Bottom edge of the mood row in root coordinates, so the hero can start just below it.
    var moodBottomPx by remember { mutableFloatStateOf(0f) }
    // Top edge of the poster row in root coordinates, so the trailer can stop just above it.
    var posterTopPx by remember { mutableFloatStateOf(0f) }
    val heroHeight = with(density) { (posterTopPx + TRAILER_POSTER_OVERLAP.toPx()).coerceAtLeast(0f).toDp() }

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // The page's radial-gradient backdrop never moves; drawing it once and blending the image on
    // redraws (which happen every video frame while a trailer plays) is far cheaper on the TV GPU.
    val moodHue = if (page.moodsShown) MoodHues[page.mood] ?: 265f else 265f
    val backdropBitmap = remember(rootSize, moodHue) {
        if (rootSize.width > 0 && rootSize.height > 0) curioBackdropBitmap(rootSize.width, rootSize.height, moodHue) else null
    }
    val ready = page.phase == CurioPageState.Phase.Ready && focused != null

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootSize = it.size }) {
        CurioBackdrop(backdropBitmap)
        val heroUrlState = rememberUpdatedState(
            focused?.let { pick ->
                extras.backdrop?.takeIf { it.first == pick.key }?.second ?: pick.backdrop ?: pick.poster
            },
        )
        // Only shown while there are titles. When the page is empty the hero is removed, not left stuck on screen.
        if (ready) Box(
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
                        brush = Brush.horizontalGradient(0f to Color.Transparent, 0.34f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    drawRect(
                        brush = Brush.verticalGradient(0f to Color.Transparent, 0.25f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    // A soft fade over the trailer's bottom edge, so it melts into the page instead of cutting off.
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
                    // Off while Roll the dice is open: both trailers share one player, so the page's own trailer
                    // would fight the rolled title's for it (stutter) and start again when that one ended.
                    shouldPlayHeroTrailer = { trailer != null && !trailerEnded.value && !diceState.open },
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
        // bottom and clear in the middle. Only the hero's rectangle needs it.
        if (ready && rootSize.width > 0 && rootSize.height > 0) Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.7f)
                .height(heroHeight)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val pageH = rootSize.height.toFloat()
                    val top = (moodBottomPx - TRAILER_LIFT.toPx()).coerceAtLeast(0f)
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
                    if (bitmap != null) drawImage(bitmap) else drawCurioBackdrop(pageWidth, pageHeight, moodHue)
                }
            }
        }

        // The design's three scrims: left, bottom and top, so text and buttons always sit on a dark ground.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .width(520.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(0f to StudioBase.copy(alpha = 0.94f), 0.55f to StudioBase.copy(alpha = 0.74f), 1f to Color.Transparent)),
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(215.dp)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to StudioBase.copy(alpha = 0.70f), 1f to StudioBase.copy(alpha = 0.96f))),
        )
        Box(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(150.dp)
                .background(Brush.verticalGradient(0f to StudioBase.copy(alpha = 0.84f), 0.55f to StudioBase.copy(alpha = 0.70f), 1f to Color.Transparent)),
        )

        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 27.dp),
        ) {
            // With the mood row hidden (Documentary and Anime), the type choices go straight down to the Play button.
            val chipDown = if (page.moodsShown) moodPicker else playFocus

            // The logo top left, the type choices in the middle (with Roll the dice beside them), and the
            // Watch stats pill, which carries the level, top right.
            Box(
                Modifier.fillMaxWidth().height(34.dp).padding(horizontal = StudioMargin),
            ) {
                Image(
                    painter = painterResource(R.drawable.curio_logo),
                    contentDescription = stringResource(R.string.curio_title),
                    modifier = Modifier.align(Alignment.CenterStart).height(35.dp),
                )
                // The "Updating" note sits beside the logo, out of the way of the right-hand button.
                Box(Modifier.align(Alignment.CenterStart).padding(start = 128.dp)) {
                    UpdateStatus(
                        building = page.building,
                        failed = page.refreshFailed,
                        onRetry = viewModel::retry,
                        focusDown = chipDown,
                    )
                }
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CurioTypeRow(
                        selected = page.typeChoice,
                        onChoose = { viewModel.setType(it) },
                        selectedFocus = typeFocus,
                        focusDown = chipDown,
                    )
                    // Roll the dice: one pick that fits your taste, for when nobody can decide.
                    StudioButton(
                        label = stringResource(R.string.curio_dice_button),
                        onClick = { viewModel.dice.open(viewModel.reducedMotion) },
                        tone = if (diceState.open) StudioTone.Current else StudioTone.Soft,
                        height = 34.dp,
                        horizontalPadding = 14.dp,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        icon = Icons.Filled.Casino,
                        iconSize = 15.dp,
                        focusDown = chipDown,
                    )
                }
                Box(Modifier.align(Alignment.CenterEnd)) {
                    StatsPill(level = level, onClick = onOpenStats, focusDown = chipDown)
                }
            }

            Spacer(Modifier.height(14.dp))

            if (page.moodsShown) {
                val moodLabels = CurioMoodId.entries.associateWith { moodLabel(it) }
                MoodCarousel(
                    selected = page.mood,
                    labels = moodLabels,
                    onApply = { viewModel.setMood(it) },
                    modifier = Modifier
                        .onFocusChanged { moodHasFocus = it.hasFocus }
                        .focusRequester(moodPicker)
                        .focusProperties {
                            down = playFocus
                            up = typeFocus
                        }
                        .onGloballyPositioned {
                            moodBottomPx = it.positionInRoot().y + it.size.height
                        },
                )
                Text(
                    text = stringResource(moodDescription(page.mood)),
                    color = StudioInk2,
                    fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            } else {
                Text(
                    text = stringResource(
                        if (page.typeChoice == CurioTypeChoice.Anime) R.string.curio_moods_off_anime else R.string.curio_moods_off_documentary,
                    ),
                    color = NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .onGloballyPositioned { moodBottomPx = it.positionInRoot().y + it.size.height },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            // While Curio is still learning, the shelf says so in a line of its own.
            page.subtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    color = NuvioTheme.colors.TextSecondary.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }

            Spacer(Modifier.height(12.dp))

            when (page.phase) {
                CurioPageState.Phase.Loading -> SkeletonPanel(Modifier.weight(1f))
                CurioPageState.Phase.Failed -> StateMessage(
                    text = stringResource(R.string.curio_load_failed),
                    actionLabel = stringResource(R.string.curio_retry),
                    onAction = viewModel::retry,
                    modifier = Modifier.weight(1f),
                    actionIcon = Icons.Filled.Refresh,
                )
                CurioPageState.Phase.Empty -> {
                    val nextMood = CurioMoodId.entries[(page.mood.ordinal + 1) % CurioMoodId.entries.size]
                    StateMessage(
                        text = stringResource(R.string.curio_empty_shelf),
                        actionLabel = if (page.moodsShown) {
                            stringResource(R.string.curio_empty_try_mood, moodLabel(nextMood))
                        } else {
                            stringResource(R.string.curio_empty_show_all)
                        },
                        onAction = {
                            if (page.moodsShown) viewModel.setMood(nextMood) else viewModel.setType(CurioTypeChoice.All)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                CurioPageState.Phase.Ready -> {
                    if (focused != null) {
                        // Details sit on the left, directly under the mood picker, so the posters below never cover them.
                        DetailPanel(
                            pick = focused,
                            modifier = Modifier.weight(1f).padding(start = StudioMargin).width(StudioMargin + 480.dp),
                            inLibrary = extras.inLibrary,
                            watched = extras.watched,
                            extraLogo = extras.logo?.takeIf { it.first == focused.key }?.second,
                            logoSettled = extras.logoDone == focused.key,
                            mdbRatings = extras.mdbRatings?.takeIf { it.first == focused.key }?.second,
                            currentRating = focusedRating,
                            playFocus = playFocus,
                            firstPoster = leftmostRequester,
                            playUp = if (page.moodsShown) moodPicker else typeFocus,
                            trailerAvailable = trailer != null,
                            onTrailer = { trailerEnded.value = false },
                            onPlay = {
                                viewModel.reportOpened(focused.key)
                                onPlaySources(focused.toMetaPreview())
                            },
                            onLibrary = { viewModel.toggleLibrary(focused) },
                            onWatched = { viewModel.toggleWatched(focused) },
                            onRate = { rating ->
                                // Hiding takes the title off the shelf, so focus moves to its neighbor first.
                                if (rating == CurioRating.NotForMe) pendingFocusKey = neighborOf(picks, focused.key)
                                viewModel.rate(focused, rating)
                            },
                        )
                    }
                    // The shelf sits under the details in the same column, so nothing can run underneath it.
                    val portrait = page.view == com.nuvio.tv.core.curio.contract.CurioView.Anime
                    Box(Modifier.fillMaxWidth()) {
                        ShelfHeader(
                            title = if (page.moodsShown) moodLabel(page.mood) else stringResource(typeLabel(page.typeChoice)),
                            count = picks.size,
                            reasonFor = focused,
                        )
                        // Over the bottom right of the hero, while the focused title's trailer is playing.
                        if (trailer != null && !trailerEnded.value) {
                            TrailerTag(muted = trailersMuted, modifier = Modifier.align(Alignment.TopEnd).offset(y = (-55).dp).padding(end = StudioMargin))
                        }
                    }
                    // Starts close to the left and runs off the right edge, so posters come in from off screen.
                    LazyRow(
                        state = posterRow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { posterTopPx = it.positionInRoot().y }
                            .padding(bottom = 0.dp),
                        contentPadding = PaddingValues(start = StudioMargin, end = StudioMargin, top = 18.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Keyed by the pick, so focus and scroll stay put while the engine updates the shelf.
                        itemsIndexed(picks, key = { _, pick -> pick.key }) { _, pick ->
                            // Counts as shown once it has stayed in view for a second. The effect ends when it scrolls away.
                            LaunchedEffect(pick.key) {
                                delay(SHOWN_AFTER_MS)
                                viewModel.reportShown(pick.key)
                            }
                            PosterCard(
                                pick = pick,
                                focusRequester = requesterFor(pick.key),
                                focusUp = playFocus,
                                focusDown = if (page.undo != null) undoFocus else null,
                                onFocus = {
                                    focusedKey = pick.key
                                    viewModel.savedFocusKey = pick.key
                                },
                                onLongPress = { menuPick = pick },
                                onClick = {
                                    // The details page opens already showing this title's artwork, so there is no blank frame.
                                    HeroBackdropState.update(pick.backdrop ?: pick.poster)
                                    viewModel.reportOpened(pick.key)
                                    onOpenDetail(pick.metaId, pick.metaType)
                                },
                                portrait = portrait,
                            )
                        }
                    }
                }
            }
        }

        if (page.phase == CurioPageState.Phase.Loading) {
            SkeletonRow(Modifier.align(Alignment.BottomStart))
        }

        // After Not for me, a short strip offers to bring the title back. Down from the posters reaches it.
        page.undo?.let { notice ->
            UndoStrip(
                title = notice.title,
                onUndo = {
                    viewModel.undoHide()
                    pendingFocusKey = notice.key
                },
                focusRequester = undoFocus,
                focusUp = leftmostRequester,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
            )
        }

        // Holding OK on a poster opens its menu. Back closes it and focus goes back to that poster.
        menuPick?.let { open ->
            fun closeMenu() {
                menuPick = null
                pendingFocusKey = open.key
            }
            CurioPosterMenu(
                pick = open,
                inLibrary = extras.inLibrary,
                watched = extras.watched,
                currentRating = focusedRating,
                onDetails = {
                    menuPick = null
                    HeroBackdropState.update(open.backdrop ?: open.poster)
                    viewModel.reportOpened(open.key)
                    onOpenDetail(open.metaId, open.metaType)
                },
                onLibrary = {
                    viewModel.toggleLibrary(open)
                    closeMenu()
                },
                onWatched = {
                    viewModel.toggleWatched(open)
                    closeMenu()
                },
                // Rating keeps the menu open on its Rate page, so the choice is confirmed on screen.
                onRate = { rating ->
                    if (rating == CurioRating.NotForMe) {
                        pendingFocusKey = neighborOf(picks, open.key)
                        menuPick = null
                    }
                    viewModel.rate(open, rating)
                },
                onDismiss = { closeMenu() },
            )
        }

        // Roll the dice. Its sheet sits over the page and keeps its filters and rolls while the page is open.
        CurioDiceSheet(
            state = diceState,
            actions = DiceActions(
                onFilter = viewModel.dice::setFilter,
                onRoll = viewModel.dice::roll,
                onLoosen = viewModel.dice::loosen,
                // Back closes the trailer first, then steps back through the dice.
                onBack = { if (diceTrailer != null) viewModel.closeDiceTrailer() else viewModel.dice.back() },
                onPlay = { pick ->
                    viewModel.dice.reportOpened(pick)
                    onPlaySources(pick.toMetaPreview())
                },
                onDetails = { pick ->
                    HeroBackdropState.update(pick.backdrop ?: pick.poster)
                    viewModel.dice.reportOpened(pick)
                    onOpenDetail(pick.metaId, pick.metaType)
                },
                onNotForMe = viewModel.dice::notForMe,
                onGoTo = viewModel.dice::goTo,
                onAnswer = viewModel.dice::answer,
                onStep = viewModel.dice::goToStep,
                onMore = viewModel.dice::moreFilters,
                countFor = viewModel.dice::countFor,
                // The Trailer button plays it and, pressed again while it plays, stops it.
                onTrailer = { pick -> if (diceTrailer != null) viewModel.closeDiceTrailer() else viewModel.openDiceTrailer(pick) },
                onCloseTrailer = viewModel::closeDiceTrailer,
            ),
            reducedMotion = viewModel.reducedMotion,
            soundOn = !trailersMuted,
            trailer = diceTrailer,
            trailerMuted = trailersMuted,
            diceLogo = diceLogo,
        )
    }
}

/** The key of the poster next to this one, so focus has somewhere to go when a title leaves the row. */
private fun neighborOf(picks: List<CurioPick>, key: String): String? {
    val index = picks.indexOfFirst { it.key == key }
    return picks.getOrNull(index + 1)?.key ?: picks.getOrNull(index - 1)?.key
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

/**
 * The five type choices, always in view as one segmented group: All, Films, Series, Documentary and Anime.
 * Nothing opens on focus, so every choice can be reached with Left and Right and chosen with OK.
 */
@Composable
private fun CurioTypeRow(
    selected: CurioTypeChoice,
    onChoose: (CurioTypeChoice) -> Unit,
    selectedFocus: FocusRequester,
    focusDown: FocusRequester,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(50))
            .border(0.75.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
            .padding(3.dp),
    ) {
        CurioTypeChoice.entries.forEach { choice ->
            StudioButton(
                label = stringResource(typeLabel(choice)),
                onClick = { onChoose(choice) },
                tone = if (choice == selected) StudioTone.Current else StudioTone.Plain,
                height = 28.dp,
                horizontalPadding = 14.dp,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                dot = choice == selected,
                focusRequester = if (choice == selected) selectedFocus else null,
                focusDown = focusDown,
            )
        }
    }
}

/**
 * The Watch stats entry: a ring with the level in it, and the name of the page above the level and its title.
 * Before the stats page has worked a level out for this profile, it is only the name.
 */
@Composable
private fun StatsPill(level: com.nuvio.tv.core.curio.CurioLevelSummary?, onClick: () -> Unit, focusDown: FocusRequester) {
    StudioButton(
        label = if (level == null) stringResource(R.string.curio_stats_button) else "",
        onClick = onClick,
        tone = StudioTone.Chip,
        height = 34.dp,
        horizontalPadding = 14.dp,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Bold,
        focusDown = focusDown,
        content = if (level == null) null else {
            { ink ->
                LevelRing(level)
                Spacer(Modifier.width(7.dp))
                Column {
                    Text(
                        text = stringResource(R.string.curio_stats_button),
                        color = ink,
                        fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        text = stringResource(
                            R.string.curio_stats_level_line,
                            level.level,
                            stringResource(LevelTitleRes[com.nuvio.tv.core.curio.curioLevelTitleIndex(level.level).coerceIn(0, LevelTitleRes.lastIndex)]),
                        ),
                        color = ink.copy(alpha = 0.66f),
                        fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        },
    )
}

/** The level number inside a ring that fills as the next level gets closer. */
@Composable
private fun LevelRing(level: com.nuvio.tv.core.curio.CurioLevelSummary) {
    Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.dp.toPx()
            val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2)
            drawArc(Color.White.copy(alpha = 0.18f), 0f, 360f, false, topLeft, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawArc(StudioAccent, -90f, 360f * level.progress, false, topLeft, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        Text(
            text = level.level.toString(),
            color = StudioInk,
            fontFamily = com.nuvio.tv.ui.theme.InterFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

private fun typeLabel(choice: CurioTypeChoice): Int = when (choice) {
    CurioTypeChoice.All -> R.string.curio_kind_all
    CurioTypeChoice.Films -> R.string.curio_kind_movies
    CurioTypeChoice.Series -> R.string.curio_kind_series
    CurioTypeChoice.Documentary -> R.string.curio_filter_documentary
    CurioTypeChoice.Anime -> R.string.curio_filter_anime
}

/** A quiet note while picks refresh behind the shelf, or a retry when the refresh failed. The shelf stays as it was. */
@Composable
private fun UpdateStatus(building: Boolean, failed: Boolean, onRetry: () -> Unit, focusDown: FocusRequester) {
    when {
        building -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                color = NuvioTheme.colors.TextSecondary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(NuvioTheme.spacing.xs))
            Text(
                text = stringResource(R.string.curio_updating),
                color = NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        failed -> GlassChip(
            label = stringResource(R.string.curio_update_failed_retry),
            selected = false,
            onSelect = onRetry,
            icon = Icons.Filled.Refresh,
            focusDown = focusDown,
        )
    }
}

@Composable
private fun DetailPanel(
    pick: CurioPick,
    modifier: Modifier,
    inLibrary: Boolean,
    watched: Boolean,
    /** TMDB's logo for the focused title, used when the pick has none. */
    extraLogo: String?,
    /** Whether the logo lookup for this title has finished, so a title with no logo can fall back to type. */
    logoSettled: Boolean,
    /** MDBList ratings for the focused title, shown in place of the TMDB star when set up. */
    mdbRatings: com.nuvio.tv.domain.model.MDBListRatings?,
    /** The rating already given to the focused title, shown on its Rate button. */
    currentRating: CurioRating?,
    playFocus: FocusRequester,
    firstPoster: FocusRequester,
    /** Where Up from Play goes: the mood picker, or the type choice when the mood row is hidden. */
    playUp: FocusRequester,
    trailerAvailable: Boolean,
    onTrailer: () -> Unit,
    onPlay: () -> Unit,
    onLibrary: () -> Unit,
    onWatched: () -> Unit,
    onRate: (CurioRating) -> Unit,
) {
    // Not clipped: the open Rate choices run past the panel's width. Every text line here is single-line or ellipsised.
    Column(
        modifier,
        verticalArrangement = Arrangement.Top,
    ) {
        // The title's own logo (the pick's, or TMDB's for the focused title). Type is used only when the title has no
        // logo at all, and never as a stand-in while one loads, so nothing flashes when focus moves. The "Because you
        // watched" line now sits above the posters, which gives the logo this room.
        CurioTitleArt(
            title = pick.title,
            logo = pick.logo ?: extraLogo,
            textAllowed = pick.logo == null && extraLogo == null && logoSettled,
            logoHeight = 76.dp, logoWidth = 360.dp, textSize = 34f, minTextSize = 22f,
        )

        // One line of facts: year, kind and length, certification, rating, genres.
        val typeLabel = stringResource(if (pick.kind == CurioTitleKind.Movie) R.string.curio_card_film else R.string.curio_card_series)
        val kindAndLength = listOfNotNull(typeLabel, pick.runtimeMinutes?.let { curioRuntime(it) }).joinToString("  ·  ")
        val genreText = pick.genres.take(2).map { localizedGenreLabel(it) }.joinToString(", ")
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val facts = com.nuvio.tv.ui.theme.InterFamily
            pick.year?.let {
                Text(it.toString(), color = StudioInk.copy(alpha = 0.9f), fontFamily = facts, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            Text(kindAndLength, color = StudioInk.copy(alpha = 0.9f), fontFamily = facts, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            pick.certification?.takeIf { it.isNotBlank() }?.let { cert ->
                Box(
                    Modifier
                        .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.5.dp, vertical = 2.5.dp),
                ) {
                    Text(cert, color = StudioInk, fontFamily = facts, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            if (mdbRatings != null) {
                MDBListRatingsRow(ratings = mdbRatings, iconSize = 14.dp)
            } else pick.rating?.let { rating ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = Color(0xFFF5C542), modifier = Modifier.size(11.dp))
                    Text("%.1f".format(rating), color = StudioInk.copy(alpha = 0.9f), fontFamily = facts, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
            if (genreText.isNotBlank()) {
                Text(
                    genreText,
                    color = StudioInk.copy(alpha = 0.9f),
                    fontFamily = facts,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }

        // The synopsis, two lines at most.
        pick.overview?.takeIf { it.isNotBlank() }?.let { description ->
            Spacer(Modifier.height(7.dp))
            // The whole synopsis. It runs five lines at the normal size; a very long one steps down in size
            // (to 6 lines at 11sp) until it fits, so it is never cut off with an ellipsis.
            var descSize by remember(description) { mutableStateOf(12.5f) }
            Text(
                text = description,
                color = StudioInk.copy(alpha = 0.84f),
                fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                fontSize = descSize.sp,
                lineHeight = (descSize * 1.4f).sp,
                maxLines = if (descSize <= 11.5f) 6 else 5,
                onTextLayout = { if (it.hasVisualOverflow && descSize > 10f) descSize -= 0.5f },
                style = androidx.compose.ui.text.TextStyle(
                    shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.55f), blurRadius = 10f),
                ),
                modifier = Modifier.widthIn(max = 480.dp),
            )
        }

        // The buttons: Play, then the round ones, then Rate. Unbounded, so the rating choices open past the panel.
        Spacer(Modifier.height(11.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            // Start-aligned: the default centres an over-wide row, which pushed Play off the left edge.
            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
        ) {
            StudioButton(
                label = stringResource(R.string.curio_action_play),
                onClick = onPlay,
                tone = StudioTone.Primary,
                icon = Icons.Filled.PlayArrow,
                iconSize = 14.dp,
                height = 30.dp,
                horizontalPadding = 13.dp,
                fontSize = 12.sp,
                focusRequester = playFocus,
                focusDown = firstPoster,
                focusUp = playUp,
            )
            StudioButton(
                label = "",
                onClick = onLibrary,
                tone = if (inLibrary) StudioTone.Current else StudioTone.Soft,
                icon = if (inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                iconSize = 15.dp,
                height = 30.dp,
                iconOnly = true,
                contentDescription = stringResource(
                    if (inLibrary) R.string.hero_remove_from_library else R.string.hero_add_to_library,
                ),
            )
            // The watched toggle, on every title so the row never changes: a film is marked as on the details page,
            // a series has all its episodes marked.
            run {
                StudioButton(
                    label = "",
                    onClick = onWatched,
                    tone = if (watched) StudioTone.Current else StudioTone.Soft,
                    icon = if (watched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    iconSize = 15.dp,
                    height = 30.dp,
                    iconOnly = true,
                    contentDescription = stringResource(
                        if (watched) R.string.hero_mark_unwatched else R.string.hero_mark_watched,
                    ),
                )
            }
            // Replays the title's trailer in the hero. Shown only when there is a trailer to play.
            if (trailerAvailable) {
                StudioButton(
                    label = "",
                    onClick = onTrailer,
                    tone = StudioTone.Soft,
                    icon = Icons.Filled.PlayCircle,
                    iconSize = 15.dp,
                    height = 30.dp,
                    iconOnly = true,
                    contentDescription = stringResource(R.string.hero_play_trailer),
                )
            }
            // Rate is last. Its drawer opens over the buttons to its right, and shows the rating already given.
            // Down from every button but Play goes to the poster directly below it, not the one at the left edge.
            CurioRatingDrawer(
                onRate = onRate,
                focusDown = null,
                currentRating = currentRating,
            )
        }
    }
}

/**
 * Why this title is on the shelf, in one line, with the small poster of the title it refers to. Picks from
 * the "Something different" slot carry a tag, so a surprise reads as intended.
 */
@Composable
internal fun ReasonLine(pick: CurioPick) {
    Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        if (pick.reasonTitleKey != null) {
            Box(
                Modifier
                    .size(width = 22.dp, height = 30.dp)
                    .clip(RoundedCornerShape(3.5.dp))
                    .background(tintFor(pick.reasonTitleKey)),
            ) {
                pick.reasonPoster?.let {
                    AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = pick.reason,
            color = StudioInk2,
            fontFamily = com.nuvio.tv.ui.theme.InterFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (pick.isDiscovery) {
            Spacer(Modifier.width(8.dp))
            DiscoveryTag()
        }
    }
}

/**
 * The line above the posters. At the left, why the focused title is here ("Because you watched…"); at the right, which
 * shelf this is and how many picks it holds.
 */
@Composable
private fun ShelfHeader(title: String, count: Int, reasonFor: CurioPick?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = StudioMargin),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        val inter = com.nuvio.tv.ui.theme.InterFamily
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (reasonFor != null) ReasonLine(reasonFor)
        }
        Text(text = title, color = StudioInk, fontFamily = inter, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            text = pluralStringResource(R.plurals.curio_shelf_count, count, count),
            color = StudioInk3,
            fontFamily = inter,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

/** "Trailer · sound on" or "Trailer · muted", so the moving picture explains itself. */
@Composable
private fun TrailerTag(muted: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.4f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = stringResource(if (muted) R.string.curio_trailer_muted else R.string.curio_trailer_sound_on),
            color = StudioInk2,
            fontFamily = com.nuvio.tv.ui.theme.InterFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** A small tag on a card's corner: Film or Series. */
@Composable
private fun KindTag(kind: CurioTitleKind) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(if (kind == CurioTitleKind.Movie) R.string.curio_card_film else R.string.curio_card_series),
            color = Color.White,
            fontFamily = com.nuvio.tv.ui.theme.InterFamily,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** The small "Something different" tag. */
@Composable
internal fun DiscoveryTag() {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = stringResource(R.string.curio_something_different),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

/** A steady dark tint for a title with no picture yet, picked from its key so it does not flicker between visits. */
internal fun tintFor(key: String): Color {
    val hue = ((key.hashCode() and 0x7fffffff) % 360).toFloat()
    return Color.hsv(hue, 0.35f, 0.32f)
}

/**
 * A landscape card. The title and year sit at the bottom over the artwork; a pick from the "Something
 * different" slot carries a small star mark in the corner. When there is no picture yet, a steady tint stands in.
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun PosterCard(
    pick: CurioPick,
    focusRequester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    /** Holding OK (or the menu key) on the focused poster. Opens its menu. */
    onLongPress: () -> Unit = {},
    /** Anime only: portrait cards with the poster first. Every other shelf is landscape. */
    portrait: Boolean = false,
    /** Up from a poster goes to Play. */
    focusUp: FocusRequester? = null,
    /** Down from a poster goes to the undo strip while one is showing. */
    focusDown: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val longPressKeyTracker = rememberLongPressKeyTracker()
    // The focus ring is drawn by this wrapper, outside the card's own clip: a dark gap, then a white ring, as in the design.
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.07f else 1f, androidx.compose.animation.core.tween(150), label = "card-scale")
    Box(
        Modifier
            .width(if (portrait) PORTRAIT_WIDTH else POSTER_WIDTH)
            .height(if (portrait) PORTRAIT_HEIGHT else POSTER_HEIGHT)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                if (focused) {
                    val r = 8.dp.toPx()
                    val outer = 4.dp.toPx()
                    val inner = 2.dp.toPx()
                    drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(-outer, -outer + 11.dp.toPx()), Size(size.width + outer * 2, size.height + outer * 2), CornerRadius(r + outer))
                    drawRoundRect(Color.White, Offset(-outer, -outer), Size(size.width + outer * 2, size.height + outer * 2), CornerRadius(r + outer))
                    drawRoundRect(StudioBase, Offset(-inner, -inner), Size(size.width + inner * 2, size.height + inner * 2), CornerRadius(r + inner))
                }
            },
    ) {
        androidx.tv.material3.Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .then(if (focusUp != null) Modifier.focusProperties { up = focusUp } else Modifier)
                .then(if (focusDown != null) Modifier.focusProperties { down = focusDown } else Modifier)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .onPreviewKeyEvent { keyEvent ->
                    // Holding OK opens the menu. A short press still clicks through to the details page.
                    longPressKeyTracker.handle(keyEvent.nativeKeyEvent, ::isSelectKey) { onLongPress() }
                },
            // The wrapper above grows and rings the card, so the card itself does neither.
            shape = androidx.tv.material3.CardDefaults.shape(RoundedCornerShape(8.dp)),
            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            border = androidx.tv.material3.CardDefaults.border(),
        ) {
            Box(Modifier.fillMaxSize().background(tintFor(pick.key))) {
                AsyncImage(
                    model = if (portrait) pick.poster ?: pick.backdrop else pick.backdrop ?: pick.poster,
                    contentDescription = pick.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // The title and year over a soft shade, so a card with no artwork yet still says what it is.
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))))
                        .padding(start = 9.dp, end = 9.dp, top = 23.dp, bottom = 7.dp),
                ) {
                    Text(
                        text = pick.title,
                        color = Color.White,
                        fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = if (portrait) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(pick.year?.toString(), pick.runtimeMinutes?.let { curioRuntime(it) }).joinToString("  ·  ")
                    if (sub.isNotEmpty()) {
                        Text(sub, color = Color.White.copy(alpha = 0.8f), fontFamily = com.nuvio.tv.ui.theme.InterFamily, fontSize = 10.5.sp, maxLines = 1)
                    }
                }
                Box(Modifier.align(Alignment.TopStart).padding(6.dp)) { KindTag(pick.kind) }
                if (pick.isDiscovery) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.curio_something_different),
                            color = Color.White,
                            fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The strip after Not for me: what was hidden, and Undo to bring it back. */
@Composable
private fun UndoStrip(
    title: String,
    onUndo: () -> Unit,
    focusRequester: FocusRequester,
    focusUp: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CurioBase.copy(alpha = 0.92f))
            .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
    ) {
        Text(
            text = stringResource(R.string.curio_hidden_notice, title),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        GlassChip(
            label = stringResource(R.string.curio_undo),
            selected = false,
            onSelect = onUndo,
            focusRequester = focusRequester,
            focusUp = focusUp,
        )
    }
}

private enum class MenuPage { Main, Rate, Why }

/**
 * The menu for a poster held with OK. One panel with three pages, so nothing stacks on top of anything else:
 * the main list (Why this?, Rate, Details, library, watched), the rating choices, and the "Why this?" view.
 * Back goes from a page to the list, and from the list closes the menu.
 */
@Composable
private fun CurioPosterMenu(
    pick: CurioPick,
    inLibrary: Boolean,
    watched: Boolean,
    currentRating: CurioRating?,
    onDetails: () -> Unit,
    onLibrary: () -> Unit,
    onWatched: () -> Unit,
    onRate: (CurioRating) -> Unit,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(MenuPage.Main) }
    val firstChoice = remember { FocusRequester() }
    // The press that opened this menu is still held, so its repeats and its release must not click the first
    // choice. Only a fresh press (a DOWN that is not a repeat) and its release count.
    var freshPress by remember { mutableStateOf(false) }
    // Each page puts focus on its first choice, so the remote is never left on something that just left the screen.
    LaunchedEffect(page) {
        delay(60)
        runCatching { firstChoice.requestFocus() }
    }
    Dialog(
        onDismissRequest = { if (page == MenuPage.Main) onDismiss() else page = MenuPage.Main },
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
                    .width(if (page == MenuPage.Why) 440.dp else 300.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1B1B1D), RoundedCornerShape(16.dp))
                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    text = pick.title,
                    color = StudioInk,
                    fontFamily = com.nuvio.tv.ui.theme.InterFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
                )
                when (page) {
                    MenuPage.Main -> {
                        StudioMenuRow(
                            label = stringResource(R.string.curio_menu_why),
                            onClick = { page = MenuPage.Why },
                            icon = Icons.Filled.Info,
                            focusRequester = firstChoice,
                        )
                        StudioMenuRow(
                            label = stringResource(
                                when (currentRating) {
                                    CurioRating.NotForMe -> R.string.curio_rate_not_for_me
                                    CurioRating.Liked -> R.string.curio_rate_like
                                    CurioRating.Loved -> R.string.curio_rate_love
                                    else -> R.string.curio_action_rate
                                },
                            ),
                            onClick = { page = MenuPage.Rate },
                            icon = if (currentRating == CurioRating.NotForMe) Icons.Filled.ThumbDown else Icons.Filled.ThumbUp,
                            current = currentRating != null,
                        )
                        StudioMenuRow(
                            label = stringResource(R.string.curio_menu_details),
                            onClick = onDetails,
                            icon = Icons.Filled.PlayArrow,
                        )
                        StudioMenuRow(
                            label = stringResource(
                                if (inLibrary) R.string.hero_remove_from_library else R.string.hero_add_to_library,
                            ),
                            onClick = onLibrary,
                            icon = if (inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                            current = inLibrary,
                        )
                        // On every title, as on the page itself: a film is marked, a series has all its episodes marked.
                        StudioMenuRow(
                            label = stringResource(if (watched) R.string.hero_mark_unwatched else R.string.hero_mark_watched),
                            onClick = onWatched,
                            icon = if (watched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                            current = watched,
                        )
                    }
                    MenuPage.Rate -> {
                        StudioMenuRow(
                            label = stringResource(R.string.curio_rate_not_for_me),
                            onClick = { onRate(CurioRating.NotForMe) },
                            icon = Icons.Filled.ThumbDown,
                            current = currentRating == CurioRating.NotForMe,
                            focusRequester = firstChoice,
                        )
                        StudioMenuRow(
                            label = stringResource(R.string.curio_rate_like),
                            onClick = { onRate(CurioRating.Liked) },
                            icon = Icons.Filled.ThumbUp,
                            current = currentRating == CurioRating.Liked,
                        )
                        StudioMenuRow(
                            label = stringResource(R.string.curio_rate_love),
                            onClick = { onRate(CurioRating.Loved) },
                            iconSlot = { ink -> DoubleThumbUpIcon(tint = ink, size = 13.dp) },
                            current = currentRating == CurioRating.Loved,
                        )
                        if (currentRating != null) {
                            StudioMenuRow(
                                label = stringResource(R.string.curio_rate_clear),
                                onClick = { onRate(CurioRating.Cleared) },
                                icon = Icons.Filled.Refresh,
                            )
                        }
                        StudioMenuRow(
                            label = stringResource(R.string.curio_menu_back),
                            onClick = { page = MenuPage.Main },
                            icon = Icons.Filled.ChevronLeft,
                        )
                    }
                    MenuPage.Why -> WhyThis(pick = pick, backFocus = firstChoice, onBack = { page = MenuPage.Main })
                }
            }
        }
    }
}

/**
 * The "Why this?" view: the reason, then what weighed for the pick as bars. A part that counted against the
 * pick is drawn in the other direction and named as holding it back. Read-only; Back returns to the menu.
 */
@Composable
private fun WhyThis(pick: CurioPick, backFocus: FocusRequester, onBack: () -> Unit) {
    Text(
        text = pick.reason,
        color = Color.White.copy(alpha = 0.9f),
        style = MaterialTheme.typography.titleSmall,
    )
    if (pick.scoreParts.isEmpty()) {
        Text(
            text = stringResource(R.string.curio_why_none),
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    pick.scoreParts.forEach { part ->
        val negative = part.value < 0f
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = part.label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (negative) {
                    Text(
                        text = stringResource(R.string.curio_why_holds_back),
                        color = Color(0xFFFFB4A8),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(kotlin.math.abs(part.value).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(if (negative) Color(0xFFE57373) else Color(0xFFA9C8FF)),
                )
            }
        }
    }
    StudioMenuRow(
        label = stringResource(R.string.curio_menu_back),
        onClick = onBack,
        icon = Icons.Filled.ChevronLeft,
        focusRequester = backFocus,
    )
}

/** The first load with nothing saved: soft blocks where the title panel and the posters will be. */
@Composable
private fun SkeletonPanel(modifier: Modifier) {
    Column(modifier.padding(start = NuvioTheme.spacing.xxxl), verticalArrangement = Arrangement.Center) {
        SkeletonBlock(Modifier.width(240.dp).height(18.dp))
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        SkeletonBlock(Modifier.width(360.dp).height(40.dp))
        Spacer(Modifier.height(NuvioTheme.spacing.md))
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            SkeletonBlock(Modifier.width(110.dp).height(48.dp))
            SkeletonBlock(Modifier.width(48.dp).height(48.dp))
            SkeletonBlock(Modifier.width(96.dp).height(48.dp))
        }
        Spacer(Modifier.height(NuvioTheme.spacing.md))
        SkeletonBlock(Modifier.width(420.dp).height(14.dp))
        Spacer(Modifier.height(6.dp))
        SkeletonBlock(Modifier.width(380.dp).height(14.dp))
    }
}

@Composable
private fun SkeletonRow(modifier: Modifier) {
    Row(
        modifier.padding(start = 20.dp, top = 20.dp, bottom = 16.dp + NuvioTheme.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
    ) {
        repeat(6) { SkeletonBlock(Modifier.width(POSTER_WIDTH).height(POSTER_HEIGHT)) }
    }
}

@Composable
private fun SkeletonBlock(modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.07f)))
}

/**
 * A message with one button, for an empty shelf or a failed first load. The button always has focus on
 * arrival, so the page never leaves the remote with nowhere to go.
 */
@Composable
private fun StateMessage(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier,
    actionIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(
            text = text,
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.titleMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(NuvioTheme.spacing.md))
        GlassChip(label = actionLabel, selected = false, onSelect = onAction, icon = actionIcon)
    }
}

@Composable
internal fun moodLabel(mood: CurioMoodId): String = stringResource(
    when (mood) {
        CurioMoodId.ForYou -> R.string.curio_mood_for_you
        CurioMoodId.FeelGood -> R.string.curio_mood_feel_good
        CurioMoodId.Cozy -> R.string.curio_mood_cozy
        CurioMoodId.Funny -> R.string.curio_mood_funny
        CurioMoodId.Romantic -> R.string.curio_mood_romantic
        CurioMoodId.Moving -> R.string.curio_mood_moving
        CurioMoodId.Scary -> R.string.curio_mood_scary
        CurioMoodId.Thriller -> R.string.curio_mood_thriller
        CurioMoodId.Gritty -> R.string.curio_mood_gritty
        CurioMoodId.MindBending -> R.string.curio_mood_mind_bending
        CurioMoodId.Strange -> R.string.curio_mood_strange
        CurioMoodId.HiddenGems -> R.string.curio_mood_hidden_gems
        CurioMoodId.Family -> R.string.curio_mood_family
        CurioMoodId.International -> R.string.curio_mood_international
        CurioMoodId.Quick -> R.string.curio_mood_quick
    },
)

/** One plain line about each mood, shown under the picker. */
private fun moodDescription(mood: CurioMoodId): Int = when (mood) {
    CurioMoodId.ForYou -> R.string.curio_mood_desc_for_you
    CurioMoodId.FeelGood -> R.string.curio_mood_desc_feel_good
    CurioMoodId.Cozy -> R.string.curio_mood_desc_cozy
    CurioMoodId.Funny -> R.string.curio_mood_desc_funny
    CurioMoodId.Romantic -> R.string.curio_mood_desc_romantic
    CurioMoodId.Moving -> R.string.curio_mood_desc_moving
    CurioMoodId.Scary -> R.string.curio_mood_desc_scary
    CurioMoodId.Thriller -> R.string.curio_mood_desc_thriller
    CurioMoodId.Gritty -> R.string.curio_mood_desc_gritty
    CurioMoodId.MindBending -> R.string.curio_mood_desc_mind_bending
    CurioMoodId.Strange -> R.string.curio_mood_desc_strange
    CurioMoodId.HiddenGems -> R.string.curio_mood_desc_hidden_gems
    CurioMoodId.Family -> R.string.curio_mood_desc_family
    CurioMoodId.International -> R.string.curio_mood_desc_international
    CurioMoodId.Quick -> R.string.curio_mood_desc_quick
}
