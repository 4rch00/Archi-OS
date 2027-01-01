package com.nuvio.tv.youtube

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.SectionScales
import com.nuvio.tv.ui.scale.LocalSectionScales
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.DebugReportDialog
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import com.nuvio.tv.core.qr.QrCodeGenerator

private val YtRed = Color(0xFFFF0033)
private val CardBg = Color(0xFF1C1C1E)
/** Small edge margin for the page. The side menu's own room comes from LocalForkPageInset. */
private val YouTubeEdgeInset = 28.dp

/**
 * The YouTube page: its own section in the side menu, laid out like the YouTube app: feeds along
 * the top, then rows or a grid. Videos play in Nuvio's own player via [onPlay]; nothing here feeds
 * Home or Continue Watching.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun YouTubeScreen(
    onPlay: (YtPlayable) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: YouTubeViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val channelAvatars by viewModel.avatars.collectAsState()
    val error by viewModel.error.collectAsState()
    val cardMenu by viewModel.menu.collectAsState()

    // YouTube changes its recommendations over time. A TV app can stay in memory for days, so
    // reload a stale feed when the app comes back instead of showing the same rows forever.
    val lifecycleOwner = LocalLifecycleOwner.current
    val accountViewModel: YouTubeAccountViewModel = hiltViewModel()
    DisposableEffect(lifecycleOwner, accountViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshIfStale()
                accountViewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Coming back to OneTube from another tab should refresh it too, if it has gone stale.
    LaunchedEffect(Unit) {
        // The engine and the first feed load start here, when OneTube opens, not at app start.
        viewModel.ensureStarted()
        viewModel.refreshIfStale()
    }
    // Once a feed has loaded, warm its first video so the first click doesn't wait for a cold start.
    LaunchedEffect(state.tab, state.loading) {
        if (!state.loading) viewModel.prefetchFirstFeedVideo()
    }

    var query by remember { mutableStateOf("") }
    // OneTube sits slightly smaller than the rest of the app; the section scaling above the
    // NavHost applies that now, so this is already the page's final density.
    val contentDensity = LocalDensity.current

    // Signing in happens on this page: the code shows here and the tab reloads when it's approved.
    val account by accountViewModel.state.collectAsState()
    var signInStarted by remember { mutableStateOf(false) }
    var showAccounts by remember { mutableStateOf(false) }
    var suggestionsOpen by remember { mutableStateOf(false) }
    val suggestions by viewModel.suggestions.collectAsState()
    val firstSuggestion = remember { FocusRequester() }
    // Search stays a magnifier until it's opened, so the header isn't dominated by a text box.
    var searchExpanded by remember { mutableStateOf(false) }
    var searchEditing by remember { mutableStateOf(false) }
    var collapseToSearchIcon by remember { mutableStateOf(false) }
    // The mockup-style search page (keys, recent searches); the old inline box stays behind "Use the TV keyboard".
    var searchPageOpen by remember { mutableStateOf(false) }
    // OneTube's own Settings page, opened by the gear.
    var settingsPageOpen by remember { mutableStateOf(false) }
    // Scrolling down through the cards collapses the header and tab strip so more cards fit.
    var headerHidden by remember { mutableStateOf(false) }
    var headerHideSuppressedUntil by remember { mutableLongStateOf(0L) }
    var focusHeaderAfterBack by remember { mutableStateOf(false) }
    var showDebugReport by remember { mutableStateOf(false) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var tabs by remember { mutableStateOf(YouTubeSettings.visibleTabs(appContext)) }
    val tabFocusRequesters = remember(tabs) { tabs.associateWith { FocusRequester() } }
    val fallbackTabFocus = remember { FocusRequester() }
    val selectedTabFocus = tabFocusRequesters[state.tab] ?: tabFocusRequesters[tabs.firstOrNull()] ?: fallbackTabFocus
    // Moving focus across the strip selects the tab after a short settle, so held D-pad repeats
    // don't call selectTab/reload the engine for every chip passed over.
    var pendingFocusTab by remember { mutableStateOf<YtTab?>(null) }
    var focusSwitchToken by remember { mutableIntStateOf(0) }
    val searchIconFocus = remember { FocusRequester() }
    // Down from any tab should land on the first video card, not whichever card happens
    // to sit underneath that tab.
    // Down from any tab should land back in the first feed row, even after it has been
    // scrolled sideways past its first card. Point at the row itself: its focus restorer
    // then picks the card that had focus.
    val firstCardFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    var feedFocusRequested by remember(state.tab, state.subTitle) { mutableStateOf(false) }
    var focusedTab by remember { mutableStateOf<YtTab?>(null) }
    var tabStripUsed by remember { mutableStateOf(false) }
    val focusFeedFromTabs = {
        if (pendingFocusTab == null && (state.rows.isNotEmpty() || state.grid.isNotEmpty())) {
            feedFocusRequested = true
        }
    }
    val finishFeedFocusRequest = { feedFocusRequested = false }
    val tabsDownFocus = when {
        state.rows.isNotEmpty() -> firstRowFocus
        state.grid.isNotEmpty() -> firstCardFocus
        else -> null
    }
    // Down from the header should land on the tab you're actually on, not whichever tab
    // happens to sit underneath the search icon.
    val headerDownFocus = if (state.subTitle == null) selectedTabFocus else null
    // Kept outside the collapsing band so the tab strip doesn't jump back to the start when the
    // header is shown again.
    val tabScrollState = rememberScrollState()
    // Keep focused tabs where they are when they're already fully visible. The default
    // bring-into-view spec centres them, which used to scroll Home off-screen just for pressing
    // Up on the first card.
    val tabDensity = contentDensity
    val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
    val tabBringIntoViewSpec = remember(tabDensity, defaultBringIntoViewSpec) {
        val margin = with(tabDensity) { 8.dp.toPx() }
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        object : BringIntoViewSpec {
            override val scrollAnimationSpec = defaultBringIntoViewSpec.scrollAnimationSpec
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (containerSize <= 0f) return 0f
                val end = offset + abs(size)
                return when {
                    offset < margin -> offset - margin
                    end > containerSize - margin -> end - (containerSize - margin)
                    else -> 0f
                }
            }
        }
    }

    // The centred logo needs room either side of it; on a narrower TV the account chip steps
    // aside while the search box is open instead of colliding with the title.
    val compactHeader = appContext.resources.configuration.screenWidthDp < 1100
    var pinnedPlaylists by remember { mutableStateOf(YouTubeSettings.pinnedPlaylists(appContext)) }
    // Pinning or unpinning happens in the card menu; refresh the row when that closes.
    LaunchedEffect(cardMenu) {
        if (cardMenu == null) pinnedPlaylists = YouTubeSettings.pinnedPlaylists(appContext)
    }
    // Coming back from OneTube Settings: apply tab visibility/order and the focus-switch choice.
    LaunchedEffect(settingsPageOpen) {
        if (!settingsPageOpen) {
            tabs = YouTubeSettings.visibleTabs(appContext)
            pendingFocusTab = null
        }
    }
    LaunchedEffect(tabs) {
        // A tab you've since turned off can't stay open.
        if (tabs.isNotEmpty() && state.tab !in tabs) viewModel.selectTab(tabs.first())
    }
    val currentState by rememberUpdatedState(state)
    LaunchedEffect(focusSwitchToken) {
        val target = pendingFocusTab ?: return@LaunchedEffect
        delay(160)
        if (pendingFocusTab == target) {
            if (currentState.subTitle == null && currentState.tab != target &&
                YouTubeSettings.switchTabsOnFocus(appContext)
            ) {
                viewModel.selectTab(target)
            }
            pendingFocusTab = null
        }
    }
    LaunchedEffect(account.signedIn) {
        if (signInStarted && account.signedIn) {
            signInStarted = false
            viewModel.reloadAfterAccountChange()
        }
    }
    // The page can open before the account is known; once it turns out you're signed in, load your feed.
    LaunchedEffect(account.checked, account.signedIn) {
        if (account.checked && account.signedIn && !state.signedIn) viewModel.selectTab(state.tab)
    }
    // A sign-in that YouTube's account list didn't answer keeps the token but not the name yet.
    var nameRefreshTried by remember { mutableStateOf(false) }
    LaunchedEffect(account.checked, account.signedIn, account.accountName) {
        if (account.checked && account.signedIn && account.accountName == null && !nameRefreshTried) {
            nameRefreshTried = true
            accountViewModel.refreshAccountInfo()
        }
    }
    // An error from a card action is useful for a moment, then it should get out of the way.
    LaunchedEffect(error) {
        if (error != null) {
            delay(6000)
            viewModel.clearError()
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val sidebarExpanded = com.nuvio.tv.LocalSidebarExpanded.current
    val openNuvioSidebar = com.nuvio.tv.LocalOpenSidebar.current
    // Room for the side menu only while it is showing, plus a small edge margin. This keeps
    // the first poster clear of the rail without leaving black bands when the menu is hidden.
    val pageStartInset = com.nuvio.tv.LocalForkPageInset.current + YouTubeEdgeInset
    val pageEndInset = YouTubeEdgeInset

    // Leaving the search behind (another tab, a card, settings) should put the magnifier back,
    // not leave a text box sitting in the header of the next page.
    fun collapseSearch() {
        searchPageOpen = false
        settingsPageOpen = false
        keyboard?.hide()
        suggestionsOpen = false
        searchEditing = false
        searchExpanded = false
        query = ""
    }

    // After the search box closes, the remote's highlight goes back to the magnifier.
    LaunchedEffect(collapseToSearchIcon) {
        if (collapseToSearchIcon) {
            // The header may still be expanding (or hidden), so the magnifier may not be placed
            // on the first frame. Keep asking for a few frames until focus lands.
            repeat(10) {
                if (runCatching { searchIconFocus.requestFocus() }.isSuccess) {
                    collapseToSearchIcon = false
                    return@LaunchedEffect
                }
                delay(40)
            }
            collapseToSearchIcon = false
        }
    }

    // Back goes up from a channel, playlist or search before it leaves the page.
    BackHandler(enabled = state.subTitle == null && !showAccounts && !suggestionsOpen && !sidebarExpanded) { openNuvioSidebar() }
    BackHandler(enabled = state.subTitle != null) {
        viewModel.back()
        // Put focus back on the tab strip so Down can enter the restored feed. Without this,
        // focus stayed on the removed channel/playlist page and the remote seemed stuck.
        headerHidden = false
        focusHeaderAfterBack = true
    }
    BackHandler(enabled = showAccounts) { showAccounts = false }
    BackHandler(enabled = account.code != null) {
        signInStarted = false
        accountViewModel.cancelSignIn()
    }
    BackHandler(enabled = settingsPageOpen) {
        settingsPageOpen = false
        headerHidden = false
        focusHeaderAfterBack = true
    }
    BackHandler(enabled = searchPageOpen) {
        searchPageOpen = false
        collapseToSearchIcon = true
    }
    BackHandler(enabled = suggestionsOpen) { suggestionsOpen = false }
    BackHandler(
        enabled = headerHidden && state.subTitle == null && !showAccounts &&
            !suggestionsOpen && !sidebarExpanded
    ) {
        headerHidden = false
        headerHideSuppressedUntil = android.os.SystemClock.elapsedRealtime() + 700L
        focusHeaderAfterBack = true
    }

    LaunchedEffect(focusHeaderAfterBack, headerHidden) {
        if (focusHeaderAfterBack && !headerHidden) {
            // The header expands with an animation, so the selected tab may not be placed on
            // the first frame. Keep asking across a few frames until focus actually lands.
            repeat(8) {
                delay(30)
                if (runCatching { selectedTabFocus.requestFocus() }.isSuccess) {
                    focusHeaderAfterBack = false
                    return@LaunchedEffect
                }
            }
            focusHeaderAfterBack = false
        }
    }

    // The colours behind the page follow the focused video's picture.
    val otWash = remember { OtWashState() }
    val otLook = rememberOtLook()
    CompositionLocalProvider(LocalDensity provides contentDensity, LocalOtWash provides otWash, LocalOtLook provides otLook, LocalOtAvatars provides channelAvatars) {
    // Holding Back jumps to Search from anywhere on the page. The press that follows the hold is swallowed,
    // so letting go does not also go back a page.
    var backHoldHandled by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(OtBg)
            .otWashBehind(otWash)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key != Key.DirectionDown) {
                    feedFocusRequested = false
                }
                if (event.key != Key.Back) return@onPreviewKeyEvent false
                val native = event.nativeKeyEvent
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        val held = native.repeatCount > 0 || (native.flags and android.view.KeyEvent.FLAG_LONG_PRESS) != 0
                        if (held && !showAccounts && cardMenu == null && !sidebarExpanded) {
                            if (!backHoldHandled) {
                                backHoldHandled = true
                                // Only highlight the magnifier; OK then opens Search.
                                settingsPageOpen = false
                                headerHidden = false
                                headerHideSuppressedUntil = android.os.SystemClock.elapsedRealtime() + 700L
                                collapseToSearchIcon = true
                            }
                            true
                        } else {
                            held && backHoldHandled
                        }
                    }
                    KeyEventType.KeyUp -> if (backHoldHandled) {
                        backHoldHandled = false
                        true
                    } else {
                        false
                    }
                    else -> false
                }
            }
            .padding(start = pageStartInset, end = pageEndInset, top = 16.dp)
    ) {
        // The header and tab strip share one collapsing band, so the cards get the full screen
        // height while browsing and the whole header comes back on one press.
        AnimatedVisibility(
            visible = !headerHidden,
            enter = expandVertically(tween(220)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(120))
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().height(76.mpx),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.mpx)
                ) {
                    // The OneTube tile and page name, at the start of the top bar.
                    Row(
                        Modifier.widthIn(max = if (searchExpanded) 200.mpx else 330.mpx),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.mpx)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.onetube_mark_red),
                            contentDescription = null,
                            modifier = Modifier.size(46.mpx)
                        )
                        Text(
                            state.subTitle ?: "OneTube",
                            color = Color.White,
                            fontSize = 28.msp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // The tab strip takes the room between the logo and the controls and scrolls when
                    // the enabled tabs are wider than that.
                    Box(
                        Modifier
                            .weight(1f)
                            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                // Tabs fade out at both ends of the strip instead of showing arrows.
                                val w = size.width.coerceAtLeast(1f)
                                drawRect(
                                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                                        0f to Color.Transparent,
                                        (14.mpx.toPx() / w).coerceIn(0f, 0.2f) to Color.Black,
                                        (1f - 46.mpx.toPx() / w).coerceIn(0.5f, 1f) to Color.Black,
                                        1f to Color.Transparent
                                    ),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                )
                            }
                    ) {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides tabBringIntoViewSpec) {
                            Row(
                                Modifier
                                    .horizontalScroll(tabScrollState)
                                    .padding(horizontal = 8.mpx, vertical = 8.mpx),
                                horizontalArrangement = Arrangement.spacedBy(8.mpx),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                tabs.forEach { tab ->
                                    TabChip(
                                        stringResource(tab.titleRes),
                                        selected = state.tab == tab && state.subTitle == null,
                                        focusRequester = tabFocusRequesters[tab],
                                        downFocusRequester = tabsDownFocus,
                                        onDownKey = focusFeedFromTabs,
                                        onFocusChange = { focused ->
                                            if (focused) {
                                                focusedTab = tab
                                                tabStripUsed = true
                                                feedFocusRequested = false
                                                if (YouTubeSettings.switchTabsOnFocus(appContext) &&
                                                    state.subTitle == null && state.tab != tab
                                                ) {
                                                    pendingFocusTab = tab
                                                    focusSwitchToken++
                                                } else if (state.tab == tab) {
                                                    pendingFocusTab = null
                                                }
                                            } else {
                                                if (focusedTab == tab) focusedTab = null
                                                if (pendingFocusTab == tab) pendingFocusTab = null
                                            }
                                        }
                                    ) {
                                        pendingFocusTab = null
                                        focusSwitchToken++
                                        query = ""
                                        collapseSearch()
                                        // OK on a tab reloads that tab from YouTube, instead of showing the saved copy.
                                        if (state.tab == tab) viewModel.refreshTab(tab) else viewModel.selectTab(tab)
                                    }
                                }
                            }
                        }
                    }
                    // Search, clock, settings and the account, together at the end.
                    Row(
                        Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.mpx)
                    ) {
                        if (!searchExpanded) {
                            IconChip(
                                Icons.Default.Search,
                                stringResource(R.string.onetube_search),
                                searchIconFocus,
                                downFocusRequester = headerDownFocus
                            ) {
                                searchPageOpen = true
                            }
                        } else {
                            // The box is selected like any other item on the page (it's just something the arrows land on),
                            // and only starts taking text, with the keyboard, once OK is pressed on it.
                            var boxFocused by remember { mutableStateOf(false) }
                            var boxHadFocus by remember { mutableStateOf(false) }
                            var textPlaced by remember { mutableStateOf(false) }
                            // The field gets a focus-lost callback as it enters composition. Only
                            // leave typing mode after it has actually held focus and then lost it.
                            var hadTextFocus by remember { mutableStateOf(false) }
                            val textFocus = remember { FocusRequester() }
                            val clearFocus = remember { FocusRequester() }
                            LaunchedEffect(searchEditing, textPlaced) {
                                if (searchEditing && textPlaced) {
                                    // Focus restoration after the search icon disappears can land on the
                                    // account chip. Keep asking for the field across a few frames until
                                    // it actually owns focus.
                                    repeat(6) {
                                        delay(30)
                                        if (runCatching { textFocus.requestFocus() }.isSuccess) {
                                            keyboard?.show()
                                            return@LaunchedEffect
                                        }
                                    }
                                    keyboard?.show()
                                }
                            }
                            // Back out of the search: the keyboard goes, the suggestions close, and the
                            // magnifier takes its place again. The query is kept for the next time it opens.
                            BackHandler {
                                keyboard?.hide()
                                suggestionsOpen = false
                                searchEditing = false
                                searchExpanded = false
                                query = ""
                                collapseToSearchIcon = true
                            }
                            Box(
                                Modifier
                                    .width(280.dp)
                                    .focusRequester(searchIconFocus)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(CardBg)
                                    .border(2.dp, if (boxFocused || searchEditing) Color.White else Color.Transparent, RoundedCornerShape(24.dp))
                                    // Down from the box goes into the suggestions when they're showing.
                                    .focusProperties {
                                        if (query.isNotEmpty()) right = clearFocus
                                        if (suggestionsOpen && suggestions.isNotEmpty()) down = firstSuggestion
                                        else if (headerDownFocus != null) down = headerDownFocus
                                    }
                                    .onFocusChanged { focusState ->
                                        boxFocused = focusState.isFocused
                                        // Moving focus out to the page (not down into a visible
                                        // suggestion list) means the search is done: collapse it.
                                        if (boxHadFocus && !focusState.hasFocus &&
                                            !(suggestionsOpen && suggestions.isNotEmpty())
                                        ) {
                                            searchEditing = false
                                            searchExpanded = false
                                        }
                                        boxHadFocus = focusState.hasFocus
                                    }
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = null
                                    ) { searchEditing = true }
                                    .padding(horizontal = 20.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    BasicTextField(
                                        value = query,
                                        onValueChange = {
                                            query = it
                                            viewModel.suggest(it)
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(color = Color.White, fontSize = 18.sp),
                                        cursorBrush = SolidColor(Color.White),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            // Close the keyboard and move on to the results.
                                            keyboard?.hide()
                                            suggestionsOpen = false
                                            searchEditing = false
                                            focusManager.moveFocus(FocusDirection.Down)
                                            viewModel.search(query)
                                            query = ""
                                        }),
                                        modifier = Modifier
                                            .weight(1f)
                                            .onPlaced { textPlaced = true }
                                            .focusRequester(textFocus)
                                            // Only while typing: the arrows never land inside the text field by themselves.
                                            .focusProperties {
                                                canFocus = searchEditing
                                                if (suggestionsOpen && suggestions.isNotEmpty()) {
                                                    down = firstSuggestion
                                                } else if (headerDownFocus != null) {
                                                    down = headerDownFocus
                                                }
                                            }
                                            .onFocusChanged {
                                                if (it.isFocused) {
                                                    hadTextFocus = true
                                                    suggestionsOpen = true
                                                    viewModel.suggest(query)
                                                } else if (hadTextFocus && searchEditing) {
                                                    // Focus left the box (down into the suggestions, say): done typing.
                                                    hadTextFocus = false
                                                    searchEditing = false
                                                    // With no suggestion list to browse, the arrows have moved on to the
                                                    // page itself, so put the magnifier back instead of leaving the box open.
                                                    if (!(suggestionsOpen && suggestions.isNotEmpty())) {
                                                        searchExpanded = false
                                                    }
                                                }
                                            },
                                        decorationBox = { inner ->
                                            if (query.isEmpty()) Text(stringResource(R.string.onetube_search_hint), color = Color.Gray, fontSize = 18.sp)
                                            inner()
                                        }
                                    )
                                    if (query.isNotEmpty()) {
                                        var clearFocused by remember { mutableStateOf(false) }
                                        Box(
                                            Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (clearFocused) Color.White.copy(alpha = 0.16f)
                                                    else Color.Transparent
                                                )
                                                .focusRequester(clearFocus)
                                                .onFocusChanged { clearFocused = it.isFocused }
                                                .clickable {
                                                    query = ""
                                                    viewModel.suggest("")
                                                    if (searchEditing) {
                                                        runCatching { textFocus.requestFocus() }
                                                    } else {
                                                        runCatching { searchIconFocus.requestFocus() }
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = stringResource(R.string.onetube_clear_search),
                                                tint = if (clearFocused) Color.White else Color.Gray,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // The clock sits with the search and settings, when it is on in Settings.
                        if (YouTubeSettings.showClock(appContext)) {
                            HeaderClock()
                        }
                        IconChip(
                            Icons.Default.Settings,
                            stringResource(R.string.onetube_settings_title),
                            downFocusRequester = headerDownFocus
                        ) {
                            collapseSearch()
                            settingsPageOpen = true
                        }
                        IconChip(
                            Icons.Default.BugReport,
                            stringResource(R.string.onetube_send_debug_report),
                            downFocusRequester = headerDownFocus
                        ) {
                            collapseSearch()
                            showDebugReport = true
                        }
                        // While the search box is open it takes the room the account chip would
                        // use, so the centred title never collides with the controls.
                        if (!searchExpanded) {
                            AccountChip(
                                label = when {
                                    account.signedIn -> account.accountName ?: stringResource(R.string.onetube_account)
                                    !account.checked -> stringResource(R.string.onetube_account)
                                    else -> stringResource(R.string.onetube_sign_in)
                                },
                                signedIn = account.signedIn,
                                downFocusRequester = headerDownFocus
                            ) {
                                if (account.signedIn) showAccounts = !showAccounts
                                else {
                                    signInStarted = true
                                    accountViewModel.startSignIn()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Playlists pinned from their card menu, so they're one press away from the top of the page.
        if (pinnedPlaylists.isNotEmpty() && state.subTitle == null) {
            LazyRow(
                Modifier.padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    Text(stringResource(R.string.onetube_pinned), color = Color.Gray, fontSize = 14.sp)
                }
                items(pinnedPlaylists) { (id, title) ->
                    TabChip(
                        title,
                        selected = false,
                        upFocusRequester = if (!headerHidden) selectedTabFocus else null,
                        downFocusRequester = tabsDownFocus,
                        onDownKey = focusFeedFromTabs
                    ) {
                        query = ""
                        collapseSearch()
                        viewModel.openPlaylistById(id, title)
                    }
                }
            }
        }

        error?.let {
            Text(it, color = YtRed, modifier = Modifier.padding(bottom = 8.dp).clickable { viewModel.clearError() })
        }

        // A failed sign-in used to be silent: the code screen closed and nothing said why.
        account.error?.let {
            Text(it, color = YtRed, modifier = Modifier.padding(bottom = 8.dp))
        }

        if (searchPageOpen) {
            OtSearchPage(
                viewModel = viewModel,
                suggestions = suggestions,
                onSearch = { text ->
                    searchPageOpen = false
                    query = ""
                    viewModel.search(text)
                },
                onUseTvKeyboard = {
                    searchPageOpen = false
                    searchExpanded = true
                    searchEditing = true
                },
                modifier = Modifier.weight(1f)
            )
        } else if (settingsPageOpen) {
            OtSettingsPage(
                onAccounts = {
                    settingsPageOpen = false
                    showAccounts = true
                },
                onNuvioSettings = {
                    settingsPageOpen = false
                    onOpenSettings()
                },
                modifier = Modifier.weight(1f)
            )
        } else if (suggestionsOpen && suggestions.isNotEmpty()) {
            SuggestionList(
                modifier = Modifier.weight(1f, fill = false),
                items = suggestions,
                recent = query.isBlank(),
                first = firstSuggestion,
                onPick = { text ->
                    query = text
                    suggestionsOpen = false
                    keyboard?.hide()
                    viewModel.search(text)
                },
                onClearHistory = {
                    viewModel.clearSearchHistory()
                    suggestionsOpen = false
                }
            )
        } else Content(
            state = state,
            account = account,
            viewModel = viewModel,
            pageStartInset = pageStartInset,
            pageEndInset = pageEndInset,
            onPlay = { playable ->
                collapseSearch()
                onPlay(playable)
            },
            onSignIn = {
                signInStarted = true
                accountViewModel.startSignIn()
            },
            onCancelSignIn = {
                signInStarted = false
                accountViewModel.cancelSignIn()
            },
            showAccounts = showAccounts,
            onSelectAccount = { id ->
                showAccounts = false
                accountViewModel.selectAccount(id) { viewModel.reloadAfterAccountChange() }
            },
            onAddAccount = {
                showAccounts = false
                signInStarted = true
                accountViewModel.startSignIn()
            },
            onSignOut = {
                showAccounts = false
                accountViewModel.signOut { viewModel.reloadAfterAccountChange() }
            },
            // Up from the first row should land on the tab that's actually selected, not
            // whichever tab happens to sit under the card by geometry. A channel or playlist
            // has no selected tab, so there is nothing to point at then.
            tabsFocus = if (!headerHidden && state.subTitle == null) selectedTabFocus else null,
            firstCardFocus = firstCardFocus,
            firstRowFocus = firstRowFocus,
            feedFocusRequested = feedFocusRequested,
            onFeedFocusHandled = finishFeedFocusRequest,
            allowInitialFeedFocus = !tabStripUsed || state.subTitle != null,
            onScrollPosition = { index, offset ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (index == 0 && offset <= 24) {
                    if (headerHidden && now >= headerHideSuppressedUntil) {
                        headerHidden = false
                        headerHideSuppressedUntil = now + 700L
                    }
                } else if (focusedTab == null && now >= headerHideSuppressedUntil) {
                    headerHidden = true
                }
            }
        )
    }
    // Signing in and the account list are a card on the right edge over the dimmed page.
    if (account.code != null) {
        OtSignInSheet(account) {
            signInStarted = false
            accountViewModel.cancelSignIn()
        }
    } else if (showAccounts) {
        OtAccountsSheet(
            account = account,
            onSelect = { id ->
                showAccounts = false
                accountViewModel.selectAccount(id) { viewModel.reloadAfterAccountChange() }
            },
            onAdd = {
                showAccounts = false
                signInStarted = true
                accountViewModel.startSignIn()
            },
            onSignOut = {
                showAccounts = false
                accountViewModel.signOut { viewModel.reloadAfterAccountChange() }
            },
            onDismiss = { showAccounts = false }
        )
    }
    }

    cardMenu?.let { open ->
        YouTubeItemMenuDialog(
            menu = open,
            onClose = { viewModel.closeMenu() },
            onOpenChannel = {
                open.item.channelId?.let { id ->
                    viewModel.openChannel(id, open.item.author?.takeIf { it.isNotBlank() } ?: open.item.title)
                }
                viewModel.closeMenu()
            },
            onOpenItem = {
                viewModel.open(open.item)
                viewModel.closeMenu()
            },
            onToggleSubscribe = { viewModel.menuToggleSubscribe() },
            onTogglePlaylist = { viewModel.menuTogglePlaylist(it) },
            onNewPlaylist = { viewModel.menuCreatePlaylist(it) },
            onTogglePinned = { viewModel.menuTogglePinned() },
            onDeletePlaylist = { viewModel.menuDeletePlaylist() },
            onNotInterested = { viewModel.menuNotInterested() },
            onBlockChannel = { viewModel.menuBlockChannel() },
            onRemoveFromPlaylist = { viewModel.menuRemoveFromThisPlaylist() }
        )
    }

    if (showDebugReport) {
        DebugReportDialog(onDismiss = { showDebugReport = false })
    }
}

/**
 * Keys for the feed's rows and cards.
 *
 * Cards use [YtItem.uniqueKey], the same identity the feed de-duplicates by, so a key travels
 * with its card when a batch of rows re-sorts the feed instead of staying with the position.
 *
 * A row has no such id: YouTube's group carries only a title and params, and a title can repeat
 * between feeds. Two rows that end up with the same key are made unique by their order, which is
 * why the page is compared by title first: only the rare duplicate falls back to position.
 */
private fun itemKey(item: YtItem): String = item.uniqueKey()

/** The keys for a feed's rows, made unique where two rows share a title. */
private fun rowKeys(rows: List<YtRow>): List<String> {
    val seen = HashMap<String, Int>()
    return rows.map { row ->
        val base = row.group?.params?.takeIf { it.isNotBlank() } ?: row.title
        val n = (seen[base] ?: 0) + 1
        seen[base] = n
        if (n == 1) base else "$base#$n"
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Content(
    state: YtUiState,
    account: YouTubeAccountState,
    viewModel: YouTubeViewModel,
    onPlay: (YtPlayable) -> Unit,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    showAccounts: Boolean,
    onSelectAccount: (Int) -> Unit,
    onAddAccount: () -> Unit,
    onSignOut: () -> Unit,
    pageStartInset: androidx.compose.ui.unit.Dp,
    pageEndInset: androidx.compose.ui.unit.Dp,
    tabsFocus: FocusRequester? = null,
    firstCardFocus: FocusRequester? = null,
    firstRowFocus: FocusRequester? = null,
    feedFocusRequested: Boolean,
    onFeedFocusHandled: () -> Unit,
    allowInitialFeedFocus: Boolean,
    onScrollPosition: (Int, Int) -> Unit = { _, _ -> }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Grids follow the "Posters per row" setting; rows are 16:9 and get their own width so
    // about four cards fit on a 1080p TV, with the next one peeking in at the edge.
    val columnCount = YouTubeSettings.posterColumns(context)
    // Width in the page's own density, so a row fills the space between the two insets.
    val youtubeUiFactor = LocalSectionScales.current[SectionScales.YOUTUBE]?.uiFactor
        ?: SectionScales.defaultFor(SectionScales.YOUTUBE).uiFactor
    val screenWidthDp = context.resources.configuration.screenWidthDp / youtubeUiFactor
    // The same "Posters per row" choice drives horizontal feed rows and grids. It used to
    // affect only grids, so changing it from 5 to 3 or 4 left the Home rows looking identical.
    val rowCardWidth = run {
        val gapDp = 16f * (columnCount - 1).coerceAtLeast(0)
        ((screenWidthDp - (pageStartInset + pageEndInset).value - gapDp) / columnCount.toFloat())
            .coerceIn(150f, 340f)
            .dp
    }
    var needsInitialFocus by remember(state.tab, state.subTitle, allowInitialFeedFocus) {
        mutableStateOf(allowInitialFeedFocus)
    }
    // The row whose cards last held focus. Re-running the vertical animate-scroll for every
    // horizontal focus move made the whole feed bounce while browsing a row.
    var lastFocusedRow by remember(state.tab, state.subTitle) { mutableStateOf(-1) }
    val canRequestInitialFocus = needsInitialFocus && !com.nuvio.tv.LocalSidebarExpanded.current
    val restoreId = viewModel.lastPlayedVideoId
    val firstRowWithVideo = state.rows.indexOfFirst { row -> row.items.any { it.kind == YtKind.VIDEO } }
    val restoredRow = state.rows.indexOfFirst { row -> row.items.any { it.kind == YtKind.VIDEO && it.videoId == restoreId } }
    val targetRow = if (restoredRow >= 0) restoredRow else firstRowWithVideo
    val targetRowVideo = state.rows.getOrNull(targetRow)?.items?.let { items ->
        items.indexOfFirst { it.kind == YtKind.VIDEO && it.videoId == restoreId }.takeIf { it >= 0 }
            ?: items.indexOfFirst { it.kind == YtKind.VIDEO }
    } ?: -1
    val restoredGridIndex = state.grid.indexOfFirst { it.kind == YtKind.VIDEO && it.videoId == restoreId }
    val targetGridIndex = if (restoredGridIndex >= 0) restoredGridIndex else state.grid.indexOfFirst { it.kind == YtKind.VIDEO }
    // Down from the tabs always goes to the first row on the page, even when that row is not
    // made of videos (Gaming's "Top live games", for example).
    val firstRowIndex = state.rows.indexOfFirst { it.items.isNotEmpty() }.takeIf { it >= 0 } ?: 0
    val firstGridCardIndex = state.grid.indexOfFirst { it.kind == YtKind.VIDEO }.takeIf { it >= 0 }
        ?: if (state.grid.isNotEmpty()) 0 else -1
    when {
        state.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = YtRed) }

        !account.checked && !state.signedIn && state.subTitle == null && (state.tab.needsSignIn || state.tab == YtTab.HOME) ->
            Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = YtRed) }

        state.tab.needsSignIn && !state.signedIn && state.subTitle == null -> Message(
            stringResource(R.string.onetube_sign_in_to_see, stringResource(state.tab.titleRes)),
            account.error ?: stringResource(R.string.onetube_code_hint, account.url),
            stringResource(R.string.onetube_sign_in),
            upFocusRequester = tabsFocus,
            onAction = onSignIn
        )

        state.error != null && state.isEmpty -> Message(
            state.error,
            stringResource(R.string.onetube_check_connection),
            stringResource(R.string.onetube_try_again),
            upFocusRequester = tabsFocus
        ) {
            // Take the remote back to the content once it loads, rather than leaving it on the
            // header after the button disappears.
            needsInitialFocus = true
            viewModel.selectTab(state.tab)
        }

        state.isEmpty && !state.signedIn && state.tab == YtTab.HOME && state.subTitle == null -> Message(
            stringResource(R.string.onetube_home_picked),
            stringResource(R.string.onetube_home_picked_sub),
            stringResource(R.string.onetube_sign_in),
            upFocusRequester = tabsFocus,
            onAction = onSignIn
        )

        state.isEmpty -> Message(
            stringResource(R.string.onetube_nothing_here),
            stringResource(R.string.onetube_nothing_here_sub),
            stringResource(R.string.onetube_try_again),
            upFocusRequester = tabsFocus
        ) {
            needsInitialFocus = true
            viewModel.selectTab(state.tab)
        }

        state.rows.isNotEmpty() -> {
          val rowsState = rememberLazyListState()
          val rowsScope = rememberCoroutineScope()
          // Each row remembers its card, so entering a new row starts on its first card and
          // coming back up returns to the card you left, instead of the same screen column.
          val rowFocusRequesters = remember(state.tab, state.subTitle) { mutableMapOf<String, FocusRequester>() }
          val rowFocusedIndexes = remember(state.tab, state.subTitle) { mutableMapOf<String, androidx.compose.runtime.MutableIntState>() }
          val rowItemRequesters = remember(state.tab, state.subTitle) { mutableMapOf<String, MutableMap<Int, FocusRequester>>() }
          LaunchedEffect(state.subTitle) {
              if (state.subTitle != null && state.rows.isNotEmpty()) rowsState.scrollToItem(0)
          }
          LaunchedEffect(needsInitialFocus, targetRow) {
              if (needsInitialFocus && targetRow >= 0) rowsState.scrollToItem(targetRow)
          }
          LaunchedEffect(feedFocusRequested) {
              if (feedFocusRequested) {
                  rowsState.scrollToItem(firstRowIndex)
                  delay(80)
                  firstRowFocus?.let { runCatching { it.requestFocus() } }
                  onFeedFocusHandled()
              }
          }
          // Home keeps the focused video's details and preview pinned above the rows; only the
          // rows below scroll, so the tab strip stays put too.
          val stage = state.tab == YtTab.HOME && state.subTitle == null && YouTubeSettings.homeStage(context)
          var heroItem by remember(state.tab, state.subTitle) { mutableStateOf<YtItem?>(null) }
          val heroShown = heroItem ?: state.rows.getOrNull(targetRow)?.items?.getOrNull(targetRowVideo)
          LaunchedEffect(rowsState, stage) {
              if (stage) return@LaunchedEffect
              snapshotFlow {
                  rowsState.firstVisibleItemIndex to rowsState.firstVisibleItemScrollOffset
              }.collect { (index, offset) -> onScrollPosition(index, offset) }
          }
          val feedRowKeys = remember(state.rows) { rowKeys(state.rows) }
          // The picture behind the page takes its colours from whichever video is focused.
          OtWashEffect(heroShown?.thumbnail)
          Column(Modifier.fillMaxSize()) {
          if (stage && heroShown != null) HomeStageHero(heroShown, viewModel)
          else if (state.tab != YtTab.HOME && state.subTitle == null) OtPageHeader(stringResource(state.tab.titleRes), null)
          LazyColumn(
              Modifier.fillMaxWidth().weight(1f),
              state = rowsState,
              contentPadding = PaddingValues(bottom = 36.dp),
              verticalArrangement = Arrangement.spacedBy(6.mpx)
          ) {
            itemsIndexed(state.rows, key = { i, _ -> feedRowKeys[i] }) { rowIndex, row ->
                val rowState = rememberLazyListState()
                val rowKey = feedRowKeys[rowIndex]
                val rowFocus = rowFocusRequesters.getOrPut(rowKey) { FocusRequester() }
                val rowFocusedIndex = rowFocusedIndexes.getOrPut(rowKey) { mutableIntStateOf(0) }
                val itemRequesters = rowItemRequesters.getOrPut(rowKey) { mutableMapOf() }
                LaunchedEffect(needsInitialFocus, targetRow, targetRowVideo) {
                    if (needsInitialFocus && rowIndex == targetRow && targetRowVideo >= 0) rowState.scrollToItem(targetRowVideo)
                }
                Column {
                    if (row.title.isNotBlank()) {
                        Text(
                            row.title,
                            color = OtInk,
                            fontSize = 33.msp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 24.mpx)
                        )
                    }
                    Box(Modifier.fillMaxWidth().padding(top = 0.mpx)) {
                        LazyRow(
                            state = rowState,
                            // Room round the cards for the focus ring and its focus scale, so neither is clipped at the row's edge.
                            contentPadding = PaddingValues(horizontal = 24.mpx, vertical = 24.mpx),
                            modifier = Modifier
                                .then(
                                    if (rowIndex == firstRowIndex && firstRowFocus != null) {
                                        Modifier.focusRequester(firstRowFocus)
                                    } else {
                                        Modifier.focusRequester(rowFocus)
                                    }
                                )
                                .focusRestorer {
                                    val requesters = rowItemRequesters[rowKey]
                                    val index = rowFocusedIndexes[rowKey]?.intValue ?: 0
                                    requesters?.get(index) ?: requesters?.get(0) ?: FocusRequester.Default
                                }
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(28.mpx)
                        ) {
                            itemsIndexed(row.items, key = { _, v -> itemKey(v) }) { i, v ->
                                val cardRequester = itemRequesters.getOrPut(i) { FocusRequester() }
                                ItemCard(v, viewModel, Modifier.width(rowCardWidth), requestInitialFocus = canRequestInitialFocus && rowIndex == targetRow && i == targetRowVideo, upFocusRequester = if (rowIndex == 0) tabsFocus else null, externalFocusRequester = cardRequester, showPreview = !stage, onInitialFocus = { needsInitialFocus = false }, onFocused = {
                                    rowFocusedIndex.intValue = i
                                    heroItem = v
                                    viewModel.prefetch(v)
                                    // Bring the row the user just entered to the top once, not on
                                    // every horizontal focus change within it.
                                    if (lastFocusedRow != rowIndex) {
                                        lastFocusedRow = rowIndex
                                        rowsScope.launch { rowsState.animateScrollToItem(rowIndex) }
                                    }
                                    if (row.canLoadMore && i >= row.items.size - 4) viewModel.loadMoreRow(rowIndex)
                                }, onLongClick = { viewModel.openMenu(v) }) {
                                    viewModel.activate(v, row.items, onPlay)
                                }
                            }
                        }
                        RowScrollCues(rowState)
                    }
                }
            }
          }
          }
        }

        state.tab == YtTab.SHORTS && state.subTitle == null && state.grid.isNotEmpty() ->
            ShortsViewer(state.grid, viewModel, onPlay, canRequestInitialFocus, firstCardFocus, feedFocusRequested, onFeedFocusHandled) { needsInitialFocus = false }

        state.tab == YtTab.CHANNELS && state.subTitle == null -> ChannelsSplit(state, viewModel, onPlay, canRequestInitialFocus, firstCardFocus, feedFocusRequested, onFeedFocusHandled) { needsInitialFocus = false }

        else -> {
            val gridState = rememberLazyGridState()
            LaunchedEffect(state.subTitle) {
                if (state.subTitle != null && state.grid.isNotEmpty()) gridState.scrollToItem(0)
            }
            LaunchedEffect(needsInitialFocus, targetGridIndex) {
                if (needsInitialFocus && targetGridIndex >= 0) gridState.scrollToItem(targetGridIndex)
            }
            LaunchedEffect(feedFocusRequested) {
                if (feedFocusRequested) {
                    gridState.scrollToItem(0)
                    delay(80)
                    firstCardFocus?.let { runCatching { it.requestFocus() } }
                    onFeedFocusHandled()
                }
            }
            // Keep loading as you near the end, like an endless feed.
            LaunchedEffect(gridState, state.canLoadMore) {
                snapshotFlow {
                    val info = gridState.layoutInfo
                    (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 8
                }.collect { nearEnd -> if (nearEnd) viewModel.loadMore() }
            }
            LaunchedEffect(gridState) {
                snapshotFlow {
                    gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
                }.collect { (index, offset) -> onScrollPosition(index, offset) }
            }
            // Shorts now use the same 16:9 card shape as regular videos, so the same column count.
            val gridColumnCount = columnCount
            // Subscriptions leads with your channels as a filter, built from the videos on the page.
            var subFilter by remember(state.tab, state.subTitle) { mutableStateOf<String?>(null) }
            val channelNames = remember(state.grid, state.tab, state.subTitle) {
                if (state.tab == YtTab.SUBSCRIPTIONS && state.subTitle == null) {
                    state.grid.mapNotNull { youtubeChannelName(it.author, it.meta) }.distinct().take(14)
                } else {
                    emptyList()
                }
            }
            val shownGrid = if (subFilter == null) state.grid else state.grid.filter { youtubeChannelName(it.author, it.meta) == subFilter }
            var focusedThumb by remember(state.tab, state.subTitle) { mutableStateOf<String?>(null) }
            OtWashEffect(focusedThumb ?: shownGrid.firstOrNull()?.thumbnail)
            Column(Modifier.fillMaxSize()) {
                if (state.subTitle == null) {
                    OtPageHeader(
                        stringResource(state.tab.titleRes),
                        if (state.tab == YtTab.SUBSCRIPTIONS && shownGrid.isNotEmpty()) {
                            "${shownGrid.size} videos from " + (subFilter ?: "${channelNames.size} channels")
                        } else {
                            null
                        }
                    )
                }
                if (channelNames.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.mpx, vertical = 10.mpx),
                        horizontalArrangement = Arrangement.spacedBy(12.mpx)
                    ) {
                        item { OtChip(stringResource(R.string.onetube_all), selected = subFilter == null, upFocusRequester = tabsFocus) { subFilter = null } }
                        items(channelNames) { name ->
                            OtChip(name, selected = subFilter == name, avatarName = name, upFocusRequester = tabsFocus) { subFilter = name }
                        }
                    }
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(gridColumnCount),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 24.mpx, end = 24.mpx, top = 24.mpx, bottom = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.mpx),
                    verticalArrangement = Arrangement.spacedBy(34.mpx)
                ) {
                    gridItemsIndexed(shownGrid) { index, v ->
                        ItemCard(v, viewModel, Modifier, requestInitialFocus = canRequestInitialFocus && index == targetGridIndex, upFocusRequester = if (index < gridColumnCount && channelNames.size <= 1) tabsFocus else null, externalFocusRequester = if (index == firstGridCardIndex) firstCardFocus else null, onInitialFocus = { needsInitialFocus = false }, onFocused = { focusedThumb = v.thumbnail; viewModel.prefetch(v) }, onLongClick = { viewModel.openMenu(v) }) { viewModel.activate(v, shownGrid, onPlay) }
                    }
                }
            }
        }
    }
}

/**
 * Your subscribed channels on the left; the video list on the right follows the highlighted channel
 * once you rest on it. OK opens the channel, and holding OK opens its menu.
 */
@Composable
private fun ChannelsSplit(
    state: YtUiState,
    viewModel: YouTubeViewModel,
    onPlay: (YtPlayable) -> Unit,
    needsInitialFocus: Boolean,
    firstFocus: FocusRequester?,
    feedFocusRequested: Boolean,
    onFeedFocusHandled: () -> Unit,
    onInitialFocus: () -> Unit,
) {
    val preview by viewModel.preview.collectAsState()
    var selectedChannel by remember { mutableStateOf<YtItem?>(null) }
    var focusedThumb by remember { mutableStateOf<String?>(null) }
    val channelListState = rememberLazyListState()
    LaunchedEffect(feedFocusRequested) {
        if (feedFocusRequested) {
            channelListState.scrollToItem(0)
            delay(80)
            firstFocus?.let { runCatching { it.requestFocus() } }
            onFeedFocusHandled()
        }
    }
    LaunchedEffect(needsInitialFocus) {
        if (needsInitialFocus && firstFocus != null) {
            delay(80)
            runCatching { firstFocus.requestFocus() }
        }
    }
    // Resting on a channel shows its latest videos; moving fast through the list does not load each one.
    LaunchedEffect(selectedChannel) {
        val channel = selectedChannel ?: return@LaunchedEffect
        delay(450)
        viewModel.previewChannel(channel)
    }
    OtWashEffect(focusedThumb ?: preview.items.firstOrNull()?.thumbnail)
    Column(Modifier.fillMaxSize()) {
        OtPageHeader(stringResource(YtTab.CHANNELS.titleRes), null)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(28.mpx)) {
            LazyColumn(
                state = channelListState,
                modifier = Modifier.width(430.mpx).fillMaxHeight(),
                contentPadding = PaddingValues(horizontal = 6.mpx, vertical = 8.mpx),
                verticalArrangement = Arrangement.spacedBy(8.mpx)
            ) {
                itemsIndexed(state.grid) { i, channel ->
                    var focused by remember { mutableStateOf(false) }
                    var held by remember(channel.channelId) { mutableStateOf(false) }
                    var longFired by remember(channel.channelId) { mutableStateOf(false) }
                    LaunchedEffect(held, longFired) {
                        if (held && !longFired) {
                            delay(550)
                            if (held && !longFired) {
                                longFired = true
                                viewModel.openMenu(channel)
                            }
                        }
                    }
                    val current = selectedChannel?.uniqueKey() == channel.uniqueKey()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(if (i == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
                            .clip(RoundedCornerShape(22.mpx))
                            .background(if (focused) OtFocusFill else if (current) OtCur else Color.Transparent)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (!it.isFocused) {
                                    held = false
                                    longFired = false
                                } else {
                                    selectedChannel = channel
                                    focusedThumb = channel.thumbnail
                                    if (needsInitialFocus) onInitialFocus()
                                    if (i >= state.grid.size - 5) viewModel.loadMore()
                                }
                            }
                            // A held OK shows the channel's menu; a plain press opens the channel.
                            .onPreviewKeyEvent { e ->
                                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                                if (!isOk) return@onPreviewKeyEvent false
                                when (e.type) {
                                    KeyEventType.KeyDown -> {
                                        if (e.nativeKeyEvent.repeatCount == 0) {
                                            held = true
                                            longFired = false
                                        }
                                    }
                                    KeyEventType.KeyUp -> {
                                        if (held && !longFired) viewModel.open(channel)
                                        held = false
                                        longFired = false
                                    }
                                }
                                true
                            }
                            .clickable { viewModel.open(channel) }
                            .padding(horizontal = 16.mpx, vertical = 14.mpx),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.mpx)
                    ) {
                        AsyncImage(
                            model = channel.thumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(68.mpx).clip(CircleShape)
                        )
                        Text(
                            channel.title,
                            color = if (focused) OtFocusInk else OtInk,
                            fontSize = 28.msp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val gridState = rememberLazyGridState()
                LaunchedEffect(gridState, preview.canLoadMore, preview.title) {
                    snapshotFlow {
                        val info = gridState.layoutInfo
                        (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 6
                    }.collect { nearEnd -> if (nearEnd) viewModel.previewMore() }
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(
                        (YouTubeSettings.posterColumns(androidx.compose.ui.platform.LocalContext.current) - 1).coerceAtLeast(2)
                    ),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 24.mpx, end = 24.mpx, top = 24.mpx, bottom = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.mpx),
                    verticalArrangement = Arrangement.spacedBy(34.mpx)
                ) {
                    gridItemsIndexed(preview.items) { _, v ->
                        ItemCard(v, viewModel, Modifier, onFocused = { focusedThumb = v.thumbnail; viewModel.prefetch(v) }, onLongClick = { viewModel.openMenu(v) }) { viewModel.activate(v, preview.items, onPlay) }
                    }
                }
                if (preview.loading && preview.items.isEmpty()) {
                    CircularProgressIndicator(color = YtRed, modifier = Modifier.align(Alignment.Center))
                }
                if (!preview.loading && preview.items.isEmpty()) {
                    Text(
                        stringResource(R.string.onetube_choose_channel),
                        color = OtInk3,
                        fontSize = 26.msp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }
    }
}

@Composable
private fun SignInPanel(account: YouTubeAccountState, onCancel: () -> Unit) {
    val qr = remember(account.activateLink) {
        account.activateLink?.let { link ->
            runCatching { QrCodeGenerator.generate(link, 480, margin = 1).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
            qr?.let {
                Image(it, contentDescription = stringResource(R.string.onetube_qr_sign_in), modifier = Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.onetube_sign_in_title), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, fontFamily = com.nuvio.tv.ui.theme.HeadingFamily)
                Text(
                    if (qr != null) stringResource(R.string.onetube_scan_code_hint, account.url)
                    else stringResource(R.string.onetube_phone_code_hint, account.url),
                    color = Color.Gray,
                    fontSize = 16.sp
                )
                Text(account.code.orEmpty(), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.onetube_waiting_approval), color = Color.Gray, fontSize = 14.sp)
                TabChip(stringResource(R.string.action_cancel), selected = false, onClick = onCancel)
            }
        }
    }
}

@Composable
private fun SuggestionList(
    items: List<String>,
    recent: Boolean,
    first: FocusRequester,
    onPick: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    // A long history (or a long list of suggestions) scrolls instead of running off the bottom of the screen.
    Column(modifier.width(520.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (recent) stringResource(R.string.onetube_recent_searches) else stringResource(R.string.onetube_suggestions), color = Color.Gray, fontSize = 14.sp)
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(items) { i, text ->
                AccountRow(text, null, null, if (i == 0) Modifier.focusRequester(first) else Modifier) { onPick(text) }
            }
            if (recent) item {
                AccountRow(stringResource(R.string.onetube_clear_search_history), null, null, Modifier) { onClearHistory() }
            }
        }
    }
}

@Composable
private fun AccountsPanel(
    account: YouTubeAccountState,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onSignOut: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        Column(Modifier.width(520.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.onetube_whos_watching), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, fontFamily = com.nuvio.tv.ui.theme.HeadingFamily)
            account.accounts.forEachIndexed { i, a ->
                AccountRow(
                    title = if (a.selected) "${a.name}   \u2713" else a.name,
                    detail = a.detail,
                    avatar = a.avatar,
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                ) { onSelect(a.id) }
            }
            AccountRow(stringResource(R.string.onetube_add_account), null, null, Modifier) { onAdd() }
            AccountRow(
                stringResource(
                    R.string.onetube_sign_out_of,
                    account.accountName ?: stringResource(R.string.onetube_this_account)
                ),
                null, null, Modifier
            ) { onSignOut() }
        }
    }
}

@Composable
private fun AccountRow(title: String, detail: String?, avatar: String?, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardBg)
            .border(2.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (avatar != null) {
            AsyncImage(
                model = avatar,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp))
            )
        }
        Column {
            Text(title, color = Color.White, fontSize = 17.sp)
            detail?.let { Text(it, color = Color.Gray, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun Message(
    title: String,
    detail: String?,
    action: String?,
    upFocusRequester: FocusRequester? = null,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            detail?.let { Text(it, color = Color.Gray, fontSize = 16.sp, textAlign = TextAlign.Center) }
            if (action != null) TabChip(action, selected = true, upFocusRequester = upFocusRequester, onClick = onAction)
        }
    }
}

/** A page's title with a quieter line beside it, as in the mockup's page headers. */
@Composable
private fun OtPageHeader(title: String, subtitle: String?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.mpx, top = 16.mpx, bottom = 6.mpx),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(22.mpx)
    ) {
        Text(title, color = OtInk, fontSize = 54.msp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                color = OtInk3,
                fontSize = 24.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.mpx)
            )
        }
    }
}

/** The mockup's filter chip: a soft pill, the chosen one filled light, white on focus. */
@Composable
internal fun OtChip(
    label: String,
    selected: Boolean,
    avatarName: String? = null,
    upFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.05f else 1f, androidx.compose.animation.core.tween(140), label = "otChip")
    Row(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .height(54.mpx)
            .otDepth(CircleShape, focused)
            .clip(CircleShape)
            .background(if (focused) OtFocusFill else if (selected) OtInk else OtSoft)
            .otRim(CircleShape)
            .focusProperties { if (upFocusRequester != null) up = upFocusRequester }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(start = if (avatarName != null) 9.mpx else 24.mpx, end = 24.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.mpx)
    ) {
        if (avatarName != null) OtAvatar(avatarName, 36.mpx)
        Text(
            label,
            color = if (focused || selected) OtFocusInk else OtInk,
            fontSize = 24.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onDownKey: (() -> Unit)? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.05f else 1f, androidx.compose.animation.core.tween(140), label = "otTab")
    // The mockup's tab: a soft pill, the current one marked with a dot, white with dark text on focus.
    Row(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .height(58.mpx)
            .otDepth(CircleShape, focused)
            .clip(CircleShape)
            .background(if (focused) OtFocusFill else if (selected) OtCur else OtSoft)
            .otRim(CircleShape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties {
                if (upFocusRequester != null) up = upFocusRequester
                if (downFocusRequester != null) down = downFocusRequester
            }
            .onPreviewKeyEvent { event ->
                if (onDownKey != null && event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    onDownKey()
                    true
                } else {
                    false
                }
            }
            .onFocusChanged {
                val nowFocused = it.isFocused
                if (nowFocused != focused) {
                    focused = nowFocused
                    onFocusChange?.invoke(nowFocused)
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 22.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.mpx)
    ) {
        if (selected && !focused) {
            Box(Modifier.size(10.mpx).clip(CircleShape).background(Color.White))
        }
        Text(
            label,
            color = if (focused) OtFocusInk else if (selected) OtInk else OtInk2,
            fontSize = 25.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** A round, focusable icon button, for the remote's header actions. */
@Composable
private fun IconChip(
    icon: ImageVector,
    label: String,
    focusRequester: FocusRequester? = null,
    downFocusRequester: FocusRequester? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.05f else 1f, androidx.compose.animation.core.tween(140), label = "otIcon")
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(58.mpx)
            .otDepth(CircleShape, focused)
            .clip(CircleShape)
            .background(if (focused) OtFocusFill else OtSoft)
            .otRim(CircleShape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties { if (downFocusRequester != null) down = downFocusRequester }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = if (focused) OtFocusInk else OtInk2, modifier = Modifier.size(34.mpx))
    }
}

/** The time at the start of the header, in this device's 12/24-hour form. */
@Composable
private fun HeaderClock(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    var time by remember(format) { mutableStateOf(format.format(Date())) }
    // Check once a second but only recompose when the shown minute actually changes.
    LaunchedEffect(format) {
        while (true) {
            val now = format.format(Date())
            if (now != time) time = now
            delay(1000)
        }
    }
    Text(
        time,
        color = OtInk2,
        fontSize = 25.msp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(horizontal = 8.mpx)
    )
}

/** The account pill at the end of the header: avatar, then the name or stringResource(R.string.onetube_sign_in). */
@Composable
private fun AccountChip(
    label: String,
    signedIn: Boolean,
    downFocusRequester: FocusRequester? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.05f else 1f, androidx.compose.animation.core.tween(140), label = "otAccount")
    // Avatar only, as in the mockup; the name is on the account sheet.
    Row(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .height(58.mpx)
            .otDepth(CircleShape, focused)
            .clip(CircleShape)
            .background(if (focused) OtFocusFill else OtSoft)
            .otRim(CircleShape)
            .focusProperties { if (downFocusRequester != null) down = downFocusRequester }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(42.mpx)
                .clip(CircleShape)
                .background(if (signedIn) Color(0xFF7E57C2) else Color(0xFF34343A)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (signedIn) initial else "?",
                color = Color.White,
                fontSize = 22.msp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun YouTubeItemMenuDialog(
    menu: YtItemMenu,
    onClose: () -> Unit,
    onOpenChannel: () -> Unit,
    onOpenItem: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onTogglePlaylist: (YtPlaylistRow) -> Unit,
    onNewPlaylist: (String) -> Unit,
    onTogglePinned: () -> Unit,
    onDeletePlaylist: () -> Unit,
    onNotInterested: () -> Unit,
    onBlockChannel: () -> Unit,
    onRemoveFromPlaylist: () -> Unit
) {
    val menuKey = menu.item.videoId ?: menu.item.channelId ?: menu.item.title
    var showPlaylists by remember(menuKey) { mutableStateOf(false) }
    var creatingPlaylist by remember(menuKey) { mutableStateOf(false) }
    var confirmingDelete by remember(menuKey) { mutableStateOf(false) }
    var newPlaylistName by remember(menuKey) { mutableStateOf("") }
    val firstRow = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(menuKey, creatingPlaylist) {
        kotlinx.coroutines.yield()
        if (creatingPlaylist) {
            runCatching { nameFocus.requestFocus() }
            keyboard?.show()
        } else {
            runCatching { firstRow.requestFocus() }
        }
    }
    val isVideo = menu.item.kind == YtKind.VIDEO
    val isChannel = menu.item.kind == YtKind.CHANNEL
    val hasChannel = menu.item.channelId != null

    if (creatingPlaylist) {
        BackHandler {
            creatingPlaylist = false
            newPlaylistName = ""
            keyboard?.hide()
        }
    }
    if (confirmingDelete) {
        BackHandler { confirmingDelete = false }
    }

    fun create() {
        if (newPlaylistName.isBlank()) return
        onNewPlaylist(newPlaylistName)
        creatingPlaylist = false
        newPlaylistName = ""
        keyboard?.hide()
    }

    NuvioDialog(
        onDismiss = onClose,
        title = if (creatingPlaylist) stringResource(R.string.onetube_new_playlist) else menu.item.title,
        subtitle = when {
            creatingPlaylist -> stringResource(R.string.onetube_video_added)
            // A channel card's own title is its channel name; videos carry the author.
            menu.item.kind == YtKind.CHANNEL ->
                menu.item.author?.takeIf { it.isNotBlank() } ?: menu.item.title
            else -> menu.item.author
        },
        width = 480.dp
    ) {
        if (creatingPlaylist) {
            OutlinedTextField(
                value = newPlaylistName,
                onValueChange = { newPlaylistName = it },
                singleLine = true,
                label = { Text(stringResource(R.string.onetube_playlist_name)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { create() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Color.White,
                    focusedBorderColor = Color.White,
                    unfocusedBorderColor = Color.Gray,
                    focusedLabelColor = Color.White,
                    unfocusedLabelColor = Color.Gray
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus)
            )
            MenuRow(stringResource(R.string.onetube_save_to_new_playlist), enabled = newPlaylistName.isNotBlank() && !menu.busy) { create() }
            MenuRow(stringResource(R.string.action_cancel)) {
                creatingPlaylist = false
                newPlaylistName = ""
                keyboard?.hide()
            }
        } else if (confirmingDelete) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.onetube_delete_video_confirm, menu.item.title),
                    color = Color.White,
                    fontSize = 14.sp
                )
                MenuRow(stringResource(R.string.onetube_delete_playlist), firstRow, enabled = !menu.busy, onClick = onDeletePlaylist)
                MenuRow(stringResource(R.string.action_cancel)) { confirmingDelete = false }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isVideo && !hasChannel && menu.loadingChannel) {
                    Text(stringResource(R.string.onetube_looking_up_channel), color = Color.Gray, fontSize = 14.sp)
                }
                if (isVideo && hasChannel) {
                    MenuRow(stringResource(R.string.onetube_open_channel), firstRow, onClick = onOpenChannel)
                }
                if (menu.item.kind == YtKind.CHANNEL) {
                    MenuRow(stringResource(R.string.onetube_open_channel), firstRow, onClick = onOpenItem)
                }
                if (menu.item.kind == YtKind.PLAYLIST) {
                    MenuRow(stringResource(R.string.onetube_open_playlist), firstRow, onClick = onOpenItem)
                    MenuRow(
                        if (menu.pinned) stringResource(R.string.onetube_unpin) else stringResource(R.string.onetube_pin),
                        enabled = !menu.busy,
                        onClick = onTogglePinned
                    )
                    MenuRow(stringResource(R.string.onetube_delete_playlist), enabled = !menu.busy) { confirmingDelete = true }
                }
                if ((isVideo || isChannel) && hasChannel && menu.subscribed != null) {
                    MenuRow(
                        if (menu.subscribed == true) stringResource(R.string.onetube_unsubscribe) else stringResource(R.string.onetube_subscribe),
                        enabled = !menu.busy,
                        onClick = onToggleSubscribe
                    )
                }
                if (isVideo) {
                    when {
                        menu.loadingPlaylists -> Text(stringResource(R.string.onetube_loading_playlists), color = Color.Gray, fontSize = 14.sp)
                        menu.playlists != null -> {
                            MenuRow(
                                if (showPlaylists) stringResource(R.string.onetube_hide_playlists) else stringResource(R.string.onetube_add_to_playlist),
                                enabled = !menu.busy
                            ) { showPlaylists = !showPlaylists }
                            if (showPlaylists) {
                                menu.playlists.forEach { row ->
                                    MenuRow(
                                        (if (row.contains) "✓  " else "   ") + row.title,
                                        enabled = !menu.busy
                                    ) { onTogglePlaylist(row) }
                                }
                            }
                            MenuRow(stringResource(R.string.onetube_new_playlist), enabled = !menu.busy) {
                                creatingPlaylist = true
                            }
                        }
                    }
                }
                if ((isVideo || isChannel) && hasChannel) {
                    MenuRow(stringResource(R.string.onetube_block_channel), enabled = !menu.busy, onClick = onBlockChannel)
                }
                if (isVideo && menu.playlistId != null && menu.signedIn) {
                    MenuRow(stringResource(R.string.onetube_remove_from_this_playlist), enabled = !menu.busy, onClick = onRemoveFromPlaylist)
                }
                if (isVideo) {
                    MenuRow(stringResource(R.string.onetube_not_interested), enabled = !menu.busy, onClick = onNotInterested)
                }
            }
        }
        menu.message?.let {
            Text(it, color = Color(0xFFFF9A9A), fontSize = 13.sp)
        }
    }
}

@Composable
private fun MenuRow(
    label: String,
    focusRequester: FocusRequester? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    // Whether the OK press currently ending began while this row had focus.
    var pressedHere by remember { mutableStateOf(false) }
    Text(
        label,
        color = if (!enabled) Color.Gray else if (focused) OtFocusInk else OtInk,
        fontSize = 27.msp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.mpx))
            .background(if (focused) OtFocusFill else Color.Transparent)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) pressedHere = false
            }
            // The OK press that opened this menu was already down when the row took focus.
            // Swallow that release so it cannot activate the row.
            .onPreviewKeyEvent { e ->
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!isOk) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> {
                        if (e.nativeKeyEvent.repeatCount == 0) pressedHere = true
                        false
                    }
                    KeyEventType.KeyUp -> {
                        val beganHere = pressedHere
                        pressedHere = false
                        !beganHere
                    }
                    else -> false
                }
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.mpx, vertical = 18.mpx)
    )
}

/** Separators YouTube puts between the channel, its handle, the count and the date. */
private val YOUTUBE_CARD_SEPARATOR = Regex("\\s*[·•|]\\s*|\\n")

/** Bidi and zero-width marks the engine wraps around these parts. */
private val YOUTUBE_CARD_INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u061C\\uFEFF]")

private val YOUTUBE_CARD_HANDLE = Regex("@[A-Za-z0-9._\\-]+")

/** "134K views", "1.2M views", "No views". */
private val YOUTUBE_CARD_VIEWS = Regex(
    "\\b(?:no|\\d+(?:[.,]\\d+)?\\s*[KMB]?)\\s*(?:views?|watches)\\b",
    RegexOption.IGNORE_CASE
)

/** A bare amount like "134K", used when the feed leaves the word out. */
private val YOUTUBE_CARD_VIEWS_SHORT = Regex("\\b\\d+(?:[.,]\\d+)?\\s*[KMB]\\b", RegexOption.IGNORE_CASE)

private val YOUTUBE_CARD_TIMES = listOf(
    // "2 days ago", and History's shorthand "3d ago", "2h ago".
    Regex(
        "\\b\\d+\\s*(?:s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|w|wk|wks|week|weeks|mo|mos|month|months|y|yr|yrs|year|years)\\s+ago\\b",
        RegexOption.IGNORE_CASE
    ),
    Regex("\\b(?:yesterday|today)\\b", RegexOption.IGNORE_CASE),
    Regex("\\b\\d{1,2}\\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*(?:\\s+\\d{4})?\\b", RegexOption.IGNORE_CASE),
    Regex("\\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\s+\\d{1,2}(?:,\\s*\\d{4})?\\b", RegexOption.IGNORE_CASE),
    Regex("\\b\\d{1,2}/\\d{1,2}/\\d{2,4}\\b"),
    Regex("\\b(?:19|20)\\d{2}\\b"),
)

private fun String.cardText(): String = replace(YOUTUBE_CARD_INVISIBLE, "").trim()

private fun youtubeCardParts(vararg values: String?): List<String> =
    values.filterNotNull().flatMap { it.split(YOUTUBE_CARD_SEPARATOR) }
        .map { it.cardText() }
        .filter { it.isNotBlank() }

private fun youtubeCardTime(value: String): String? =
    YOUTUBE_CARD_TIMES.firstNotNullOfOrNull { it.find(value)?.value }

/** What is left of a part once the handle, view count and date are taken out. */
private fun String.withoutCardExtras(): String {
    var text = this
    YOUTUBE_CARD_VIEWS.findAll(text).toList().asReversed().forEach { text = text.removeRange(it.range) }
    YOUTUBE_CARD_VIEWS_SHORT.findAll(text).toList().asReversed().forEach { text = text.removeRange(it.range) }
    youtubeCardTime(text)?.let { time -> text = text.replace(time, "") }
    return YOUTUBE_CARD_HANDLE.replace(text, "")
        .replace(YOUTUBE_CARD_SEPARATOR, " ")
        .trim(' ', '-', '.', '·', '•', '|')
}

/** The channel's own name: no @handle, count or date. */
internal fun youtubeChannelName(vararg values: String?): String? =
    youtubeCardParts(*values)
        .map { it.withoutCardExtras() }
        .firstOrNull { it.isNotBlank() && !it.startsWith("@") }

/** The view count, or a bare amount the feed left the word off. */
private fun youtubeViews(vararg values: String?): String? {
    val parts = youtubeCardParts(*values)
    parts.firstNotNullOfOrNull { YOUTUBE_CARD_VIEWS.find(it)?.value }?.let { return it }
    parts.firstNotNullOfOrNull { YOUTUBE_CARD_VIEWS_SHORT.find(it)?.value }?.let { return "$it views" }
    return null
}

/** The posted date, from the engine's date field or the same metadata line. */
private fun youtubePostedTime(vararg values: String?): String? =
    youtubeCardParts(*values).firstNotNullOfOrNull { youtubeCardTime(it) }

/** Small edge chevrons, so a row with more cards off-screen says so without a stringResource(R.string.onetube_see_all) button. */
@Composable
private fun BoxScope.RowScrollCues(state: LazyListState) {
    if (state.canScrollBackward) RowScrollCue(Alignment.CenterStart, Icons.AutoMirrored.Filled.KeyboardArrowLeft)
    if (state.canScrollForward) RowScrollCue(Alignment.CenterEnd, Icons.AutoMirrored.Filled.KeyboardArrowRight)
}

@Composable
private fun BoxScope.RowScrollCue(alignment: Alignment, icon: ImageVector) {
    Box(
        Modifier
            .align(alignment)
            .padding(horizontal = 4.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0xB3000000)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(23.dp)
        )
    }
}

/**
 * The pinned top of Home: the focused video's channel, title and details on the left, its picture
 * (and, after a pause, the muted video preview) on the right. The cards below no longer play
 * anything themselves.
 */
@Composable
private fun HomeStageHero(item: YtItem, viewModel: YouTubeViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sidebarExpanded = com.nuvio.tv.LocalSidebarExpanded.current
    // A press on a card looks the video up; the preview should not keep playing behind that.
    val resolving by viewModel.resolving.collectAsState()
    val channel = youtubeChannelName(item.author, item.meta)
    val details = listOfNotNull(
        youtubeViews(item.meta, item.author),
        youtubePostedTime(item.postTime, item.meta, item.author),
    ).distinct().joinToString(" · ")
    val previewsOn = YouTubeSettings.videoPreviews(context)
    Box(Modifier.fillMaxWidth().height(410.mpx)) {
        // A clean, raised picture on the right (no fades); the muted video preview plays over it
        // after a pause on a card.
        val previewShape = RoundedCornerShape(28.mpx)
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(730.mpx)
                .aspectRatio(16f / 9f)
                .otDepth(previewShape, elevation = 28.dp)
                .clip(previewShape)
                .background(Color.Black)
                .otRim(previewShape, strength = 0.8f)
        ) {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                contentScale = if (item.isShorts) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (!sidebarExpanded && resolving == null && item.kind == YtKind.VIDEO && previewsOn) {
                YouTubeThumbnailPreview(item, viewModel)
            }
            if (previewsOn && item.kind == YtKind.VIDEO) {
                Text(
                    "PREVIEW",
                    color = Color.White,
                    fontSize = 20.msp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 22.mpx, end = 22.mpx)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                        .padding(horizontal = 14.mpx, vertical = 4.mpx)
                )
            }
        }
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .width(880.mpx)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                OtAvatar(channel ?: item.author, 36.mpx)
                if (item.isLive) {
                    Text(
                        "LIVE",
                        color = Color.White,
                        fontSize = 21.msp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(OtLive, RoundedCornerShape(8.mpx)).padding(horizontal = 12.mpx, vertical = 2.mpx)
                    )
                }
                if (channel != null) {
                    Text(channel, color = OtInk2, fontSize = 27.msp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                item.title,
                color = OtInk,
                fontSize = 60.msp,
                lineHeight = 62.msp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 14.mpx, bottom = 14.mpx)
            )
            if (details.isNotBlank()) {
                Text(details, color = OtInk2, fontSize = 25.msp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ItemCard(item: YtItem, viewModel: YouTubeViewModel, modifier: Modifier, requestInitialFocus: Boolean = false, upFocusRequester: FocusRequester? = null, externalFocusRequester: FocusRequester? = null, showPreview: Boolean = true, onInitialFocus: () -> Unit = {}, onFocused: () -> Unit, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember(item.videoId) { mutableStateOf(false) }
    var opened by remember(item.videoId) { mutableStateOf(false) }
    // OK is held down on this poster (and whether that already counted as a long press).
    var held by remember(item.videoId) { mutableStateOf(false) }
    var longFired by remember(item.videoId) { mutableStateOf(false) }
    val longAction by rememberUpdatedState(onLongClick)
    // Some remotes (the projector included) never send key repeats, so measure the hold
    // ourselves instead of waiting for a repeated key event.
    LaunchedEffect(held, longFired) {
        if (held && !longFired && longAction != null) {
            delay(550)
            if (held && !longFired) {
                longFired = true
                longAction?.invoke()
            }
        }
    }
    // The side menu covers the page, so a preview should not keep playing behind it.
    val sidebarExpanded = com.nuvio.tv.LocalSidebarExpanded.current
    val localFocusRequester = remember { FocusRequester() }
    val focusRequester = externalFocusRequester ?: localFocusRequester
    LaunchedEffect(requestInitialFocus) {
        if (requestInitialFocus) {
            kotlinx.coroutines.yield()
            runCatching { focusRequester.requestFocus() }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    // What this device has played, or what your account says, whichever is further along.
    val watched = remember(item.videoId) {
        maxOf(item.percentWatched, YouTubeProgress.localPercent(context, item.videoId))
    }
    // A video that is being looked up shows a spinner, so a slow start is visible and repeated presses
    // are not needed.
    val resolving by viewModel.resolving.collectAsState()
    val cardScale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.06f else 1f, androidx.compose.animation.core.tween(160), label = "otCard")
    Column(
        modifier
            .focusRequester(focusRequester)
            .focusProperties { if (upFocusRequester != null) up = upFocusRequester }
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) {
                    opened = false
                    held = false
                    longFired = false
                }
                if (it.isFocused && requestInitialFocus) onInitialFocus()
                if (it.isFocused) onFocused()
            }
            // Holding OK opens the poster's options menu; a plain press still plays it.
            .onPreviewKeyEvent { e ->
                if (onLongClick == null) return@onPreviewKeyEvent false
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!isOk) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> {
                        if (e.nativeKeyEvent.flags and android.view.KeyEvent.FLAG_LONG_PRESS != 0) {
                            held = true
                            longFired = true
                            onLongClick?.invoke()
                            return@onPreviewKeyEvent true
                        }
                        if (e.nativeKeyEvent.repeatCount == 0) {
                            held = true
                            longFired = false
                        }
                    }
                    KeyEventType.KeyUp -> {
                        // A plain press plays the video; a long press already did its own action.
                        if (held && !longFired) {
                            opened = true
                            onClick()
                        }
                        held = false
                        longFired = false
                    }
                }
                true
            }
            .clickable { opened = true; onClick() }
    ) {
        // Scale the card inside the focus target instead of scaling the target itself: scaling
        // the target grows its focus rect past a shorter card next to it, which makes that
        // neighbour look like it is below and sends Down sideways instead of to the next row.
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = cardScale; scaleY = cardScale }
        ) {
            // Shorts keep the regular 16:9 card shape: the vertical thumbnail is letterboxed
            // instead of making the whole row taller.
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).otFocusRing(focused, 18.mpx).clip(RoundedCornerShape(18.mpx)).background(Color.Black)) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = null,
                    contentScale = if (item.isShorts) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (showPreview && focused && !opened && !sidebarExpanded && item.kind == YtKind.VIDEO && YouTubeSettings.videoPreviews(context)) {
                    YouTubeThumbnailPreview(item, viewModel)
                }
                // With previews off, the focused card still needs a clear "press OK to play" cue.
                if (showPreview && focused && !opened && item.kind == YtKind.VIDEO && !YouTubeSettings.videoPreviews(context)) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color(0xB3000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                if (watched > 0 && item.kind == YtKind.VIDEO && !item.isLive) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(Color(0x99000000))
                    ) {
                        Box(Modifier.fillMaxWidth(if (watched >= 95) 1f else watched / 100f).height(4.dp).background(YtRed))
                    }
                }
                val badge = when {
                    item.isLive -> "LIVE"
                    item.kind == YtKind.CHANNEL -> stringResource(R.string.onetube_channel_tag)
                    item.kind == YtKind.PLAYLIST -> stringResource(R.string.onetube_playlist_tag)
                    else -> item.badge
                }
                if (!badge.isNullOrBlank()) {
                    Text(
                        badge,
                        color = Color.White,
                        fontSize = 21.msp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(if (item.isLive) Alignment.BottomStart else Alignment.BottomEnd)
                            .padding(horizontal = 10.mpx, vertical = 12.mpx)
                            .background(if (item.isLive) OtLive else Color(0xC7000000), RoundedCornerShape(8.mpx))
                            .padding(horizontal = 10.mpx, vertical = 3.mpx)
                    )
                }
                if (item.videoId != null && resolving == item.videoId) {
                    YouTubeLoadingGlow(Modifier.fillMaxSize())
                }
            }
            // Avatar, then the title and one quiet line, as in the mockup.
            val channel = youtubeChannelName(item.author, item.meta)
            val cleanTrim = { s: String? -> s?.trim { it.isWhitespace() || it == '·' || it == ' ' }?.takeIf { it.isNotEmpty() } }
            // Two quiet lines: the channel, then views and posted date, so neither gets cut off.
            val channelLine = cleanTrim(channel)
            val statsLine = listOfNotNull(
                cleanTrim(youtubeViews(item.meta, item.author)),
                cleanTrim(youtubePostedTime(item.postTime, item.meta, item.author)),
            ).distinct().joinToString(" · ")
            Row(Modifier.padding(top = 14.mpx), horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                if (item.kind == YtKind.VIDEO) OtAvatar(channel ?: item.author, 44.mpx)
                Column(Modifier.weight(1f)) {
                    // The two-line title area stays reserved; while the card has focus a long title
                    // slides on one line instead, like the TV YouTube app.
                    // The box keeps one height whether or not the card has focus: a focused card that is shorter
                    // than its neighbours makes them count as "below" it, and Down then moves sideways.
                    Box(Modifier.height(62.mpx), contentAlignment = Alignment.CenterStart) {
                        Text(
                            item.title,
                            color = OtInk,
                            fontSize = 25.msp,
                            lineHeight = 30.msp,
                            fontWeight = FontWeight.SemiBold,
                            minLines = if (focused) 1 else 2,
                            maxLines = if (focused) 1 else 2,
                            softWrap = !focused,
                            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = if (focused) Modifier.basicMarquee(velocity = 60.dp) else Modifier
                        )
                    }
                    if (!channelLine.isNullOrBlank()) {
                        Text(
                            channelLine,
                            color = OtInk3,
                            fontSize = 21.msp,
                            maxLines = 1,
                            softWrap = !focused,
                            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = if (focused) Modifier.basicMarquee(velocity = 40.dp) else Modifier
                        )
                    }
                    if (statsLine.isNotBlank()) {
                        Text(statsLine, color = OtInk3, fontSize = 21.msp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
