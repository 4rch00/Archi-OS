package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.screens.home.ClassicHomeContent
import com.nuvio.tv.ui.screens.home.GridHomeContent
import com.nuvio.tv.ui.screens.home.GridItem
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.ui.screens.home.HomeRow
import com.nuvio.tv.ui.screens.home.HomeScreenFocusState
import com.nuvio.tv.ui.screens.home.HomeUiState
import com.nuvio.tv.ui.screens.home.ModernCarouselRowBuildCache
import com.nuvio.tv.ui.screens.home.ModernHomeContent
import com.nuvio.tv.ui.screens.home.ModernHomePresentationInput
import com.nuvio.tv.ui.screens.home.ModernHomePresentationState
import com.nuvio.tv.ui.screens.home.buildModernHomePresentation
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * On Demand, Nuvio-home style: your provider's groups as rows, in whichever home layout Nuvio is
 * set to (Classic, Grid or Modern), with the same look and behaviour as Home — plus a settings
 * button (top right, or the Menu button) for Manage VOD Groups.
 *
 * [homeSettings] is Home's own state: every layout option (poster size, hero, labels…) comes from
 * it, so this page always matches Home.
 */
@Composable
fun OnDemandHomeScreen(
    homeSettings: HomeUiState?,
    onOpenDetail: (itemId: String, itemType: String, addonBaseUrl: String?, onDemandUid: String) -> Unit,
    onPlay: (url: String, title: String, type: String, poster: String?, contentId: String, contentName: String, season: Int?, episode: Int?, episodeName: String?) -> Unit,
    /** The search button: Nuvio's own search. */
    onOpenSearch: () -> Unit,
    /** Home's own trailer lookup and results (trailers follow Nuvio's trailer settings). */
    trailers: OnDemandTrailers? = null,
    viewModel: OnDemandViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.home.collectAsStateWithLifecycle()
    val catalogVersion by viewModel.catalogVersion.collectAsStateWithLifecycle()
    LaunchedEffect(catalogVersion) {
        // Opening a title and pressing Back rebuilds this screen over the same ViewModel.
        // Rebuilding the page would reset every group to its first page and pull the saved
        // position out from under the list, so keep it unless the catalog actually changed.
        // Also reload after a catalog bump (an import/manual refresh), instead of staying empty.
        if (!viewModel.homeIsCurrent()) viewModel.loadHome()
    }

    var showManage by remember { mutableStateOf(false) }
    // The card last highlighted, for the Menu button's "Fix poster".
    var lastFocusedCard by remember { mutableStateOf<String?>(null) }
    var cardMenu by remember { mutableStateOf<VodItem?>(null) }
    var fixFor by remember { mutableStateOf<VodItem?>(null) }
    var providerItem by remember { mutableStateOf<VodItem?>(null) }
    // "See all" on a row: that row in Nuvio's See all grid, over this page.
    // The Sort list over See all.
    var sortingUid by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    // Where you were, kept while the app runs: opening a title and pressing Back returns to the
    // same layout position (and the same See all grid position), not to the top.
    var focusState by remember { mutableStateOf(OnDemandReturnState.focusState) }
    var gridFocusState by remember { mutableStateOf(OnDemandReturnState.gridFocusState) }
    var seeAllUid by remember { mutableStateOf(OnDemandReturnState.seeAllUid) }
    // Tidy View folder being browsed (a genre's or director's rows), or null for the page itself.
    var folderId by remember { mutableStateOf<String?>(null) }

    // Leaving this page (Back, the menu, opening a title): stop the trailer straight away, before
    // the switch animates. Tearing the trailer's player down mid-switch, while Home starts up its
    // own screen, made going back to Home lag.
    var trailersActive by remember { mutableStateOf(true) }
    // On Demand's own trailer player. The app's shared one belongs to Home: sharing it meant the
    // same player was attached to both pages while going back, and Android closed the app.
    val ownPool = remember {
        val entry = dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, OnDemandPlayerEntryPoint::class.java)
        com.nuvio.tv.core.player.TrailerPlayerPool(
            context.applicationContext,
            entry.playerSettingsDataStore(),
            entry.trailerSettingsDataStore(),
            entry.youTubeExtractor()
        )
    }
    androidx.compose.runtime.DisposableEffect(ownPool) { onDispose { runCatching { ownPool.release() } } }
    // Home's hero backdrop, kept so it can be put back when you return to Home (the layout keeps
    // one app-wide "last backdrop", and this page would otherwise leave its own there).
    androidx.compose.runtime.LaunchedEffect(Unit) { OnDemandBackdropGuard.enter() }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE, androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    trailersActive = false
                    viewModel.stopTrailers()
                    // Free the video hardware before Home needs it.
                    runCatching { ownPool.yield() }
                    OnDemandBackdropGuard.leave()
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    runCatching { ownPool.reclaim() }
                    trailersActive = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val base = homeSettings ?: HomeUiState()
    // Movies or Series: one at a time (mixed rows were confusing). Remembered while the app runs.
    var kind by remember { mutableStateOf(OnDemandHomeTab.last) }
    val hasMovies = state.rows.any { it.type == com.nuvio.tv.domain.model.ContentType.MOVIE }
    val hasSeries = state.rows.any { it.type == com.nuvio.tv.domain.model.ContentType.SERIES }
    // Only one kind available: show that one.
    val shownKind = when {
        kind == VodKind.SERIES && !hasSeries && hasMovies -> VodKind.MOVIE
        kind == VodKind.MOVIE && !hasMovies && hasSeries -> VodKind.SERIES
        else -> kind
    }
    val wantedType = if (shownKind == VodKind.SERIES) com.nuvio.tv.domain.model.ContentType.SERIES else com.nuvio.tv.domain.model.ContentType.MOVIE
    // Tidy View: its Trending, Popular and Top Rated rows (movies, then series), then its collections.
    val tidyOn = state.tidy
    LaunchedEffect(tidyOn) { if (!tidyOn) folderId = null }
    val inFolder = tidyOn && folderId != null
    val folderRowIds = remember(folderId, state.rows) { folderId?.let { viewModel.tidyFolderRows(it) }.orEmpty() }
    // A folder that went away (nothing left in it): back to the page.
    LaunchedEffect(folderId, state.collections) {
        val id = folderId ?: return@LaunchedEffect
        if (folderRowIds.isEmpty()) folderId = null
    }
    val rows = remember(state.rows, wantedType, tidyOn, folderRowIds) {
        when {
            inFolder -> folderRowIds.mapNotNull { uid -> state.rows.firstOrNull { it.catalogId == uid } }
            tidyOn -> state.rows.filter { TidyIds.isListUid(it.catalogId) }
            else -> state.rows.filter { it.type == wantedType }
        }
    }
    val collections = if (tidyOn && !inFolder) state.collections else emptyList()
    fun switchTo(k: VodKind) {
        if (k == kind) return
        kind = k
        OnDemandHomeTab.last = k
        // A fresh start in the other list (the saved position belongs to the old one).
        focusState = HomeScreenFocusState()
        gridFocusState = HomeScreenFocusState()
        OnDemandReturnState.focusState = focusState
        OnDemandReturnState.gridFocusState = gridFocusState
        OnDemandReturnState.seeAllUid = null
        OnDemandReturnState.seeAllIndex = 0
        OnDemandReturnState.seeAllOffset = 0
        OnDemandReturnState.seeAllFocusedId = null
    }
    fun openSeeAll(uid: String) {
        if (OnDemandReturnState.seeAllUid != uid) {
            OnDemandReturnState.seeAllIndex = 0
            OnDemandReturnState.seeAllOffset = 0
            OnDemandReturnState.seeAllFocusedId = null
        }
        OnDemandReturnState.seeAllUid = uid
        seeAllUid = uid
    }
    val homeRows = remember(rows, collections) { rows.map { HomeRow.Catalog(it) } + collections.map { HomeRow.CollectionRow(it) } }
    val gridItems = remember(rows, collections) {
        buildList {
            rows.forEach { r ->
                add(GridItem.SectionDivider(r.catalogName, r.catalogId, r.addonBaseUrl, r.addonId, r.apiType))
                r.items.forEach { add(GridItem.Content(it, r.addonBaseUrl, r.catalogId, r.catalogName, r.addonId)) }
                // The Grid layout only shows two or three rows of each group and cuts the rest
                // off; without a See all tile there (a group whose titles were all loaded already)
                // the rest of the group couldn't be reached. Any group that may not fit gets one.
                if (r.hasMore || r.items.size > 6) add(GridItem.SeeAll(r.catalogId, r.addonId, r.addonBaseUrl, r.apiType))
            }
            collections.forEach { c ->
                add(GridItem.CollectionHeader(c.id, c.title))
                c.folders.forEach { f -> add(GridItem.CollectionFolder(c.id, c.title, c.focusGlowEnabled, f)) }
            }
        }
    }
    val modernCache = remember { ModernCarouselRowBuildCache() }
    val modernPresentation by produceState(ModernHomePresentationState(), rows, collections, base.homeLayout) {
        if (base.homeLayout != HomeLayout.MODERN) return@produceState
        value = withContext(Dispatchers.Default) {
            buildModernHomePresentation(
                input = ModernHomePresentationInput(
                    homeRows = homeRows,
                    catalogRows = rows,
                    continueWatchingItems = emptyList(),
                    upcomingItems = emptyList(),
                    useLandscapePosters = base.modernLandscapePostersEnabled,
                    showCatalogTypeSuffix = false,
                    showFullReleaseDate = base.showFullReleaseDate,
                    showImdbRatings = base.homeImdbRatingsVisibility.showRatings,
                    localeTag = com.nuvio.tv.LocaleCache.localeTag
                ),
                cache = modernCache,
                context = context
            )
        }
    }
    // Home's settings, with this page's rows (no Continue Watching, no addon hero, no trailers:
    // those belong to Home).
    val ui = base.copy(
        catalogRows = rows,
        homeRows = homeRows,
        gridItems = gridItems,
        continueWatchingItems = emptyList(),
        onDemandContinueWatchingItems = emptyList(),
        upcomingItems = emptyList(),
        heroItems = emptyList(),
        heroSectionEnabled = false,
        isLoading = state.loading,
        error = null,
        modernHomePresentation = modernPresentation,
        heroEnrichmentEnabled = false,
        // No trailers while leaving the page (see trailersActive).
        focusedPosterBackdropTrailerEnabled = base.focusedPosterBackdropTrailerEnabled && trailersActive,
        catalogAddonNameEnabled = false,
        catalogTypeSuffixEnabled = false
    )
    val posterCardStyle = remember(ui.posterCardWidthDp, ui.posterCardCornerRadiusDp) {
        PosterCardStyle(
            width = ui.posterCardWidthDp.dp,
            height = (ui.posterCardWidthDp * 1.5f).roundToInt().dp,
            cornerRadius = ui.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    // Opening a card: Nuvio's details page (Play there plays your provider's copy), or the
    // provider's own details for titles your addons don't know.
    val open: (String) -> Unit = { metaId ->
        val item = viewModel.homeItem(metaId)
        if (item != null && !opening) {
            opening = true
            scope.launch {
                try {
                    when (val t = viewModel.targetFor(item)) {
                        is OnDemandTarget.Details -> onOpenDetail(t.itemId, t.itemType, t.addonBaseUrl, t.uid)
                        is OnDemandTarget.Provider -> providerItem = item
                    }
                } finally { opening = false }
            }
        }
    }
    val onNavigateToDetail: (String, String, String) -> Unit = { id, _, _ -> open(id) }
    val onItemFocus: (MetaPreview) -> Unit = { lastFocusedCard = it.id; viewModel.focusHome(it.id) }
    // Grid layout: "On Demand - <playlist>" at the top, for the title you're on.
    val homeHeader by viewModel.homeHeader.collectAsStateWithLifecycle()
    val loadMore: (String, String, String) -> Unit = { catalogId, _, _ -> viewModel.loadMoreHome(catalogId) }
    // The watched mark, as on Home. A stable lambda that reads the latest watched lists, so
    // a change only redraws the cards (not the whole page).
    val watchedSets = viewModel.watched.collectAsStateWithLifecycle()
    val isWatched: (MetaPreview) -> Boolean = remember(viewModel) {
        { card: MetaPreview -> viewModel.isWatched(card, watchedSets.value) }
    }
    // Holding OK on a card: Home's options (Go to details, Add to Library, Mark as watched),
    // using the title as your addons know it. Titles only your provider has open their details.
    val posterOptions: com.nuvio.tv.ui.components.posteroptions.PosterOptionsViewModel = hiltViewModel()
    val optionsState by posterOptions.controller.state.collectAsStateWithLifecycle()
    var optionsUid by remember { mutableStateOf<String?>(null) }
    val longPress: (MetaPreview) -> Unit = { card ->
        val item = viewModel.homeItem(card.id)
        if (item != null && !opening) {
            opening = true
            scope.launch {
                try {
                    val target = viewModel.optionsTarget(card.id)
                    if (target != null) {
                        optionsUid = item.uid
                        posterOptions.controller.show(target.first, target.second)
                    } else {
                        providerItem = item
                    }
                } finally { opening = false }
            }
        }
    }
    val onCatalogLongPress: (MetaPreview, String) -> Unit = { card, _ -> longPress(card) }

    // The locked Adult card: the parental PIN first; once right, the page redraws with the
    // Adult rows and the folder opens by itself.
    var adultPin by remember { mutableStateOf(false) }
    var adultPinWrong by remember { mutableStateOf(false) }
    var pendingFolder by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingFolder, state.collections) {
        val id = pendingFolder ?: return@LaunchedEffect
        if (!viewModel.isTidyFolderLocked(id) && viewModel.tidyFolderRows(id).isNotEmpty()) {
            pendingFolder = null
            folderId = id
        }
    }
    // A Genres or Directors folder: its own page (a genre's movies and series rows, trending first).
    val openFolder: (String, String) -> Unit = { collectionId, id ->
        if (collectionId == TidyIds.GENRES && viewModel.isTidyFolderLocked(id)) {
            adultPinWrong = false
            adultPin = true
        } else if ((collectionId == TidyIds.GENRES || collectionId == TidyIds.DIRECTORS) && viewModel.tidyFolderRows(id).isNotEmpty()) {
            // (The first-time "Sorting into genres" / "Finding directors" cards have nothing to open.)
            folderId = id
        }
    }

    // Trailers: On Demand's own (found with Nuvio's trailer service), following Nuvio's trailer
    // settings through the layout, and never shared with Home.
    val trailerUrls: Map<String, String> = if (trailersActive) viewModel.trailerUrls else emptyMap()
    val trailerAudioUrls: Map<String, String> = if (trailersActive) viewModel.trailerAudioUrls else emptyMap()
    val requestTrailerById: (String, String, String?, String) -> Unit = { itemId, _, _, _ ->
        if (trailersActive) viewModel.requestTrailer(itemId)
    }
    val requestTrailerForItem: (MetaPreview) -> Unit = { item -> if (trailersActive) viewModel.requestTrailer(item.id) }

    // Back opens the menu, like on every other menu page. Added here because otherwise Back
    // went to the page underneath (Home) on this one. The layouts' own Back handling (scroll a
    // row back to its start, close a full screen trailer) and any open dialog still come first,
    // and with the menu open Back is left to the app (exit).
    val openNuvioSidebar = com.nuvio.tv.LocalOpenSidebar.current
    val sidebarOpen = com.nuvio.tv.LocalSidebarExpanded.current
    val topFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val topContentFocus = com.nuvio.tv.LocalContentFocusRequester.current
    androidx.activity.compose.BackHandler(enabled = !sidebarOpen) { openNuvioSidebar() }
    // In a folder's page: Back returns to Tidy View (See all over it handles its own Back).
    androidx.activity.compose.BackHandler(enabled = inFolder && seeAllUid == null) { folderId = null }

    androidx.compose.runtime.CompositionLocalProvider(com.nuvio.tv.core.player.LocalTrailerPlayerPool provides ownPool) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                // Menu button: Manage VOD Groups, from anywhere on the page.
                if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) {
                    // On a title: Fix poster or Manage VOD Groups. Elsewhere: Manage VOD Groups.
                    val item = lastFocusedCard?.let { viewModel.homeItem(it) }
                    if (item != null) cardMenu = item else showManage = true
                    true
                } else false
            }
    ) {
        when {
            state.loading && rows.isEmpty() && collections.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
            rows.isEmpty() && collections.isEmpty() -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                LiveText(stringResource(R.string.iptv_od_nothing), size = 20.sp, weight = FontWeight.SemiBold, color = NuvioTheme.colors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                LiveText(
                    stringResource(R.string.iptv_od_nothing_help),
                    size = 14.sp, color = NuvioTheme.colors.TextSecondary
                )
            }
            seeAllUid != null -> {
                val seeAllRow = state.rows.firstOrNull { it.catalogId == seeAllUid }
                LaunchedEffect(seeAllUid, seeAllRow?.items?.size) { seeAllUid?.let { viewModel.enrichSeeAll(it) } }
                OnDemandSeeAll(
                    row = seeAllRow,
                    posterCardStyle = posterCardStyle,
                    showLabels = ui.posterLabelsEnabled,
                    onOpen = { open(it) },
                    onFocus = { card ->
                        lastFocusedCard = card.id
                        OnDemandReturnState.seeAllFocusedId = card.id
                        viewModel.focusHome(card.id)
                    },
                    onLoadMore = { seeAllUid?.let { viewModel.loadMoreHome(it) } },
                    onBack = {
                        viewModel.stopSeeAll()
                        seeAllUid = null
                        OnDemandReturnState.seeAllUid = null
                    },
                    // The group's own sort, else Default Sort Order. Tidy View rows aren't groups:
                    // their saved sort lives in the ViewModel.
                    sortLabel = seeAllUid?.let { uid ->
                        sortLabel(viewModel.savedSort(uid) ?: state.groups.firstOrNull { it.uid == uid }?.sort) ?: viewModel.defaultSortLabel()
                    },
                    onSort = { sortingUid = seeAllUid },
                    isWatched = isWatched,
                    onLongPress = longPress,
                    initialFirstVisibleIndex = OnDemandReturnState.seeAllIndex,
                    initialFirstVisibleOffset = OnDemandReturnState.seeAllOffset,
                    initialFocusId = OnDemandReturnState.seeAllFocusedId,
                    onSavePosition = { index, offset ->
                        OnDemandReturnState.seeAllIndex = index
                        OnDemandReturnState.seeAllOffset = offset
                    }
                )
            }
            else -> when (ui.homeLayout) {
                HomeLayout.CLASSIC -> ClassicHomeContent(
                    uiState = ui,
                    posterCardStyle = posterCardStyle,
                    focusState = focusState,
                    trailerPreviewUrls = trailerUrls,
                    trailerPreviewAudioUrls = trailerAudioUrls,
                    onNavigateToDetail = onNavigateToDetail,
                    onContinueWatchingClick = {},
                    onContinueWatchingStartFromBeginning = {},
                    onContinueWatchingPlayManually = {},
                    showContinueWatchingManualPlayOption = false,
                    onNavigateToCatalogSeeAll = { catalogId, _, _ -> openSeeAll(catalogId) },
                    onNavigateToFolderDetail = openFolder,
                    onRemoveContinueWatching = { _, _, _, _ -> },
                    isCatalogItemWatched = isWatched,
                    onCatalogItemLongPress = onCatalogLongPress,
                    onRequestTrailerPreview = requestTrailerForItem,
                    onItemFocus = onItemFocus,
                    catalogSeeAllLabel = stringResource(R.string.iptv_od_see_all),
                    onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                        focusState = focusState.copy(
                            verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                            focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                            focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                        )
                        OnDemandReturnState.focusState = focusState
                    },
                    onFocusedRowKeyChanged = {},
                    scrollToTopTrigger = 0,
                    onRequestLazyCatalogLoad = {}
                )
                HomeLayout.GRID -> GridHomeContent(
                    uiState = ui,
                    gridFocusState = gridFocusState,
                    onNavigateToDetail = onNavigateToDetail,
                    onContinueWatchingClick = {},
                    onContinueWatchingStartFromBeginning = {},
                    onContinueWatchingPlayManually = {},
                    showContinueWatchingManualPlayOption = false,
                    onNavigateToCatalogSeeAll = { catalogId, _, _ -> openSeeAll(catalogId) },
                    onRemoveContinueWatching = { _, _, _, _ -> },
                    isCatalogItemWatched = isWatched,
                    onCatalogItemLongPress = onCatalogLongPress,
                    onNavigateToFolderDetail = openFolder,
                    posterCardStyle = posterCardStyle,
                    onItemFocus = onItemFocus,
                    catalogSeeAllLabel = stringResource(R.string.iptv_od_see_all),
                    stickyTitle = if (inFolder) folderId?.let { viewModel.tidyFolderName(it) } ?: homeHeader else homeHeader,
                    onSaveGridFocusState = { vi, vo, _ ->
                        gridFocusState = gridFocusState.copy(verticalScrollIndex = vi, verticalScrollOffset = vo, hasSavedFocus = true)
                        OnDemandReturnState.gridFocusState = gridFocusState
                    },
                    onFocusedRowKeyChanged = {},
                    scrollToTopTrigger = 0
                )
                HomeLayout.MODERN -> ModernHomeContent(
                    uiState = ui,
                    modernPresentation = modernPresentation,
                    focusState = focusState,
                    // On Demand has no hero enrichment: always empty, as before Nuvio made these State.
                    enrichingItemId = remember { mutableStateOf<String?>(null) },
                    enrichedPreviews = remember { mutableStateOf(emptyMap<String, MetaPreview>()) },
                    failedEnrichmentIds = remember { mutableStateOf(emptySet<String>()) },
                    trailerPreviewUrls = trailerUrls,
                    trailerPreviewAudioUrls = trailerAudioUrls,
                    onNavigateToDetail = onNavigateToDetail,
                    onContinueWatchingClick = {},
                    onContinueWatchingStartFromBeginning = {},
                    onContinueWatchingPlayManually = {},
                    showContinueWatchingManualPlayOption = false,
                    onRequestTrailerPreview = requestTrailerById,
                    onLoadMoreCatalog = loadMore,
                    onRemoveContinueWatching = { _, _, _, _ -> },
                    isCatalogItemWatched = isWatched,
                    onCatalogItemLongPress = onCatalogLongPress,
                    onNavigateToFolderDetail = openFolder,
                    onItemFocus = onItemFocus,
                    onPreloadAdjacentItem = {},
                    onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                        focusState = focusState.copy(
                            verticalScrollIndex = vi, verticalScrollOffset = vo, focusedRowKey = rk,
                            focusedItemKeyByRow = ikm, catalogRowScrollStates = m, catalogRowScrollAnchors = ma,
                            focusedRowIndex = ri, focusedItemIndex = ii, hasSavedFocus = true
                        )
                        OnDemandReturnState.focusState = focusState
                    },
                    onFocusedRowKeyChanged = {},
                    scrollToTopTrigger = 0,
                    onRequestLazyCatalogLoad = {}
                )
            }
        }

        // Top right: Nuvio's search and Manage VOD Groups (not over See all).
        if (seeAllUid == null) Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 24.dp, end = 32.dp)
                // Down from these buttons: into the titles. In the Grid layout there's nothing
                // directly below them for Down to find, so it went nowhere (you had to go out to
                // the menu and back); then it goes to where the page's highlight was.
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown) return@onPreviewKeyEvent false
                    if (topFocusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)) true
                    else { runCatching { topContentFocus.requestFocus() }; true }
                },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TidySwitch(on = tidyOn) { viewModel.setTidy(!tidyOn) }
            Spacer(Modifier.size(6.dp))
            if (hasMovies && hasSeries && !tidyOn) {
                KindTab(tr("Movies"), selected = shownKind == VodKind.MOVIE) { switchTo(VodKind.MOVIE) }
                KindTab(tr("Series"), selected = shownKind == VodKind.SERIES) { switchTo(VodKind.SERIES) }
                Spacer(Modifier.size(6.dp))
            }
            TopButton(Icons.Default.Search, onClick = onOpenSearch)
            TopButton(Icons.Default.Tune, onClick = { showManage = true })
        }
    }

    }

    if (adultPin) {
        com.nuvio.tv.livetv.ui.TextInputDialog(
            title = if (adultPinWrong) stringResource(R.string.account_error_incorrect_pin)
                else stringResource(R.string.profile_pin_unlock_title, stringResource(R.string.iptv_od_adult)),
            initial = "",
            hint = stringResource(R.string.iptv_od_pin),
            confirmLabel = stringResource(R.string.iptv_od_unlock),
            numeric = true,
            onDismiss = { adultPin = false },
            onConfirm = { pin ->
                if (viewModel.unlockAdult(pin)) {
                    adultPin = false
                    pendingFolder = TidyIds.ADULT_FOLDER
                } else adultPinWrong = true
            }
        )
    }

    sortingUid?.let { uid ->
        val saved = state.groups.firstOrNull { it.uid == uid }?.sort
        VodSortPicker(
            title = stringResource(
                R.string.iptv_od_sort_group,
                state.rows.firstOrNull { it.catalogId == uid }?.catalogName ?: stringResource(R.string.iptv_od_this_group)
            ),
            current = VodSort.parse(saved)?.first,
            useDefaultLabel = stringResource(R.string.iptv_od_default_sort, viewModel.defaultSortLabel()),
            onPick = { picked -> sortingUid = null; viewModel.setGroupSort(uid, picked) },
            onDismiss = { sortingUid = null }
        )
    }

    cardMenu?.let { item ->
        val first = remember { androidx.compose.ui.focus.FocusRequester() }
        com.nuvio.tv.livetv.ui.LiveDialog(onDismiss = { cardMenu = null }, width = 460.dp) {
            com.nuvio.tv.livetv.ui.LiveText(OnDemandDatabase.displayTitle(item.name), size = 20.sp, weight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 2)
            androidx.compose.foundation.layout.Spacer(Modifier.height(14.dp))
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                com.nuvio.tv.livetv.ui.MenuItem(stringResource(R.string.iptv_od_fix_poster), Modifier.focusRequester(first)) { cardMenu = null; fixFor = item }
                com.nuvio.tv.livetv.ui.MenuItem(stringResource(R.string.iptv_vod_manage_groups)) { cardMenu = null; showManage = true }
            }
        }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { first.requestFocus() } }
    }
    fixFor?.let { item ->
        com.nuvio.tv.livetv.ui.TextInputDialog(
            title = stringResource(R.string.iptv_od_fix_poster),
            initial = OnDemandDatabase.displayTitle(item.name) + (item.year?.let { " ($it)" } ?: ""),
            hint = stringResource(R.string.iptv_od_fix_poster_hint),
            confirmLabel = "Save",
            onDismiss = { fixFor = null },
            onConfirm = { text ->
                fixFor = null
                val (name, year) = splitFixYear(text)
                viewModel.fixPoster(item, name, year)
            }
        )
    }
    if (showManage) {
        ManageVodGroupsPanel(
            groups = state.groups,
            defaultSortLabel = viewModel.defaultSortLabel(),
            onDone = { edited -> showManage = false; viewModel.saveGroups(edited) },
            onReset = { showManage = false; viewModel.resetGroups() },
            onDismiss = { showManage = false }
        )
    }
    com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost(
        state = optionsState,
        controller = posterOptions.controller,
        onNavigateToDetail = { id, type, addonBaseUrl ->
            onOpenDetail(id, type, addonBaseUrl.ifBlank { null }, optionsUid.orEmpty())
        }
    )
    providerItem?.let { item ->
        ProviderDetailDialog(
            item = item,
            viewModel = viewModel,
            onDismiss = { providerItem = null },
            onPlay = { url, title, poster, season, episode, episodeName, adult ->
                providerItem = null
                // Played with the title's id, so Nuvio tracks progress: resumes, and Continue Watching.
                onPlay(
                    url, title, if (item.kind == VodKind.SERIES) "series" else "movie", poster,
                    if (adult) "" else VodHomeIds.metaId(item.uid), OnDemandDatabase.displayTitle(item.name), season, episode, episodeName
                )
            }
        )
    }
}

@Composable
private fun TopButton(icon: ImageVector, onClick: () -> Unit) {
    val colors = NuvioTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(if (focused) colors.FocusRing else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = if (focused) 0f else 0.18f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = if (focused) colors.Background else colors.TextPrimary, modifier = Modifier.size(24.dp))
    }
}

/** Home's trailer lookup, shared with the On Demand page (results keyed by the real title id). */
class OnDemandTrailers(
    val urls: Map<String, String>,
    val audioUrls: Map<String, String>,
    val requestById: (itemId: String, title: String, releaseInfo: String?, apiType: String) -> Unit,
    val requestItem: (MetaPreview) -> Unit
)

/** The Movies / Series choice, remembered while the app runs. */
object OnDemandHomeTab {
    @Volatile var last: VodKind = VodKind.MOVIE
}

/**
 * Where you were on the On Demand page, remembered while the app runs.
 *
 * The page is left behind when a title's details open, and its composition is rebuilt on the
 * way back. Without this, Back landed on the top of the list (or closed See all) instead of the
 * card you opened. It also keeps the position when switching pages from the menu.
 */
private object OnDemandReturnState {
    @Volatile var focusState = HomeScreenFocusState()
    @Volatile var gridFocusState = HomeScreenFocusState()
    @Volatile var seeAllUid: String? = null
    @Volatile var seeAllIndex: Int = 0
    @Volatile var seeAllOffset: Int = 0
    @Volatile var seeAllFocusedId: String? = null
}

@Composable
private fun KindTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = NuvioTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .height(40.dp)
            .clip(shape)
            .background(
                when {
                    focused -> colors.FocusRing
                    selected -> colors.Secondary.copy(alpha = 0.35f)
                    else -> Color.Black.copy(alpha = 0.45f)
                }
            )
            .border(1.dp, Color.White.copy(alpha = if (focused || selected) 0f else 0.18f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        LiveText(
            label, size = 15.sp, weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (focused) colors.Background else colors.TextPrimary
        )
    }
}

/** "Tidy View" with a small on/off switch: Trending rows and Genres / Directors instead of the groups. */
@Composable
private fun TidySwitch(on: Boolean, onClick: () -> Unit) {
    val colors = NuvioTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(shape)
            .background(if (focused) colors.FocusRing else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = if (focused) 0f else 0.18f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(start = 18.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LiveText(stringResource(R.string.iptv_od_tidy_view), size = 15.sp, weight = FontWeight.SemiBold, color = if (focused) colors.Background else colors.TextPrimary, maxLines = 1)
        // The switch: filled with the theme's accent when on.
        val track = if (on) colors.Secondary else Color.White.copy(alpha = 0.22f)
        Box(
            Modifier
                .width(38.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(track)
                .padding(3.dp),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
        }
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface OnDemandPlayerEntryPoint {
    fun playerSettingsDataStore(): com.nuvio.tv.data.local.PlayerSettingsDataStore
    fun trailerSettingsDataStore(): com.nuvio.tv.data.local.TrailerSettingsDataStore
    fun youTubeExtractor(): com.nuvio.tv.data.trailer.InAppYouTubeExtractor
}

/**
 * Home's hero keeps one app-wide "last backdrop shown" (for a seamless return to Home). This
 * page uses the same layout, so it would leave its own backdrop there: Home then showed the On
 * Demand picture. The backdrop Home had is kept on entering and put back on leaving.
 */
object OnDemandBackdropGuard {
    @Volatile private var homeBackdrop: String? = null
    @Volatile private var inside = false

    fun enter() {
        if (inside) return
        inside = true
        homeBackdrop = com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl
    }

    fun leave() {
        if (!inside) return
        com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl = homeBackdrop
    }

    /** Called as Home is shown: make sure it starts from its own backdrop. */
    fun restoreForHome() {
        if (!inside) return
        inside = false
        com.nuvio.tv.ui.screens.home.HeroBackdropState.lastDisplayedUrl = homeBackdrop
    }
}

/** "Dune (2021)" or "Dune 2021" -> ("Dune", 2021); a name without a year -> (name, null). */
internal fun splitFixYear(text: String): Pair<String, Int?> {
    val t = text.trim()
    val m = FIX_YEAR.find(t) ?: return t to null
    val name = t.substring(0, m.range.first).trim()
    if (name.isEmpty()) return t to null
    return name to m.groupValues[1].toIntOrNull()
}

private val FIX_YEAR = Regex("\\s*\\(?((?:19|20)\\d{2})\\)?\\s*$")

/** Fix Match for an On Demand title: search and pick the right movie or show. */
@Composable
internal fun FixMatchFor(item: VodItem, viewModel: OnDemandViewModel, onDone: () -> Unit) {
    val pin = viewModel.pinnedNow(item)
    com.nuvio.tv.livetv.ui.FixMatchDialog(
        title = OnDemandDatabase.displayTitle(item.name),
        initialQuery = pin?.meta?.name ?: OnDemandDatabase.displayTitle(item.name).let { OnDemandDatabase.withoutTrailingYear(it) ?: it },
        initialSeries = item.kind == VodKind.SERIES,
        initialYear = if (pin == null) item.year else null,
        scopeNote = stringResource(R.string.iptv_od_fix_scope),
        hasFix = pin != null,
        current = com.nuvio.tv.livetv.data.TitleMatchFixes.currentOf(pin),
        search = { q, kind, year -> viewModel.searchMatches(q, kind, year) },
        onPick = { c -> onDone(); viewModel.pickMatch(item, c) },
        onReset = { onDone(); viewModel.pickMatch(item, null) },
        onDismiss = onDone
    )
}
