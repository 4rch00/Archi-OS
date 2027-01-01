package com.nuvio.app

import nuvio.composeapp.generated.resources.nuvio_one_logo_red
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.LocalNuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioClassicNavigationBar
import com.nuvio.app.core.ui.DesktopNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.isFullscreenActionActive
import com.nuvio.app.core.ui.rememberNuvioNavBarScrollState
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileSwitcherTab
import com.nuvio.app.features.settings.DesktopNavigationLayout
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.compose_nav_settings
import nuvio.composeapp.generated.resources.sidebar_library
import nuvio.composeapp.generated.resources.sidebar_search
import org.jetbrains.compose.resources.stringResource
/**
 * True while a fullscreen video player owns the window (Live TV player fullscreen, or OneTube /
 * Sports / Music video in window fullscreen). The desktop navigation makes way for it in that
 * state only — plain F11 browsing keeps the menu available. Owner-based so overlapping players
 * (for example the global Music host) cannot clear another screen's flag.
 */
internal object PlayerFullscreenPlaybackState {
    private val owners = mutableStateListOf<Any>()

    val active: Boolean get() = owners.isNotEmpty()

    fun set(owner: Any, active: Boolean) {
        if (active) {
            if (owner !in owners) owners.add(owner)
        } else {
            owners.remove(owner)
        }
    }
}

/** Marks a video player as owning fullscreen while [active] is true (and while composed). */
@Composable
internal fun PlayerFullscreenPlaybackEffect(active: Boolean) {
    val owner = remember { Any() }
    DisposableEffect(owner, active) {
        PlayerFullscreenPlaybackState.set(owner, active)
        onDispose { PlayerFullscreenPlaybackState.set(owner, false) }
    }
}

/**
 * Height of the desktop top navigation bar when it overlays the content, or null when the top
 * bar is not shown (sidebar layout, fullscreen player, mobile/tablet layouts). Desktop-only
 * sections (Live TV, Sports, OneTube, Calendar) read this to keep their own headers below it.
 */
internal val LocalDesktopTopChromePadding = compositionLocalOf<Dp?> { null }

@Composable
internal fun MainTabsDestination(
    selectedTab: AppScreenTab,
    initialHomeReady: Boolean,
    rootRouteActive: Boolean,
    useTabletFloatingTabBar: Boolean,
    useNativeNavigation: Boolean,
    useNativeTabBar: Boolean,
    liquidGlassNativeTabBarSupported: Boolean,
    liquidGlassNativeTabBarEnabled: Boolean,
    desktopNavigationLayout: DesktopNavigationLayout,
    requests: AppTabRequests,
    state: AppTabState,
    actions: (isTabletLayout: Boolean) -> AppTabActions,
    onBack: () -> Unit,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
) {
    PlatformBackHandler(enabled = rootRouteActive && !isDesktop, onBack = onBack)
    val sectionNavigation = LocalDesktopSectionNavigation.current
    val activeSection = sectionNavigation?.active
    val sectionOpen = isDesktop && activeSection != null
    val appFullscreen = isDesktop && isFullscreenActionActive()
    val playerFullscreenPlayback = PlayerFullscreenPlaybackState.active
    val selectMainTab: (AppScreenTab) -> Unit = { tab ->
        sectionNavigation?.close?.invoke()
        onTabSelected(tab)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidth = maxWidth
        val isTabletLayout = useTabletFloatingTabBar || screenWidth >= 768.dp
        val tabActions = remember(actions, isTabletLayout) { actions(isTabletLayout) }
        val useNativeBottomTabs = if (useNativeNavigation) {
            useNativeTabBar
        } else {
            liquidGlassNativeTabBarSupported && liquidGlassNativeTabBarEnabled && initialHomeReady
        }
        val useDesktopSidebar = isDesktop &&
            isTabletLayout &&
            !useNativeBottomTabs &&
            !playerFullscreenPlayback &&
            desktopNavigationLayout == DesktopNavigationLayout.Sidebar
        val useDesktopTopBar = isDesktop &&
            !playerFullscreenPlayback &&
            !useNativeBottomTabs &&
            !useDesktopSidebar &&
            activeSection != DesktopSection.MUSIC
        val useFloatingTopBar = !isDesktop && isTabletLayout && !useNativeBottomTabs
        val topChromePadding = if (useFloatingTopBar || useDesktopTopBar) {
            val statusBarPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            if (useDesktopTopBar) {
                statusBarPadding + 48.dp + 64.dp
            } else {
                max(statusBarPadding + 24.dp, 48.dp) + 64.dp
            }
        } else {
            null
        }
        val tabsRouteActiveState = rememberUpdatedState(rootRouteActive)
        val navBarScrollState = rememberNuvioNavBarScrollState()
        LaunchedEffect(selectedTab) {
            navBarScrollState.switchToTab(selectedTab)
        }
        val navBarHazeState = rememberHazeState()
        val navBarStyleSetting by remember { ThemeSettingsRepository.navBarStyle }.collectAsStateWithLifecycle()
        val homeCatalogSettingsUiState by remember { HomeCatalogSettingsRepository.uiState }.collectAsStateWithLifecycle()

        val sidebarHoverSource = remember { MutableInteractionSource() }
        val hoveredNow by sidebarHoverSource.collectIsHoveredAsState()
        // Opening a section can take the mouse away for a moment; the menu must not twitch because of that.
        var isSidebarHovered by remember { mutableStateOf(false) }
        LaunchedEffect(hoveredNow) {
            if (!hoveredNow) kotlinx.coroutines.delay(260)
            isSidebarHovered = hoveredNow
        }
        var isProfileStackVisible by remember { mutableStateOf(false) }

        val isSidebarExpanded = when (navBarStyleSetting) {
            NavBarStyle.EXPANDED -> true
            NavBarStyle.COMPACT -> isProfileStackVisible
            else -> isSidebarHovered || isProfileStackVisible // ADAPTIVE
        }

        val animatedSidebarWidth by animateDpAsState(
            targetValue = if (isSidebarExpanded) DesktopSidebarExpandedWidth else DesktopSidebarCollapsedWidth,
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            label = "desktop_sidebar_width",
        )

        val isSidebarAlwaysExpanded = useDesktopSidebar && navBarStyleSetting == NavBarStyle.EXPANDED
        // The menu sits beside the page rather than over it: the page's left margin follows the menu's width,
        // so an embedded video is never covered (and never shrunk to a pixel) while the menu is open.
        // It moves over in one step: laying the whole page out again for every frame made the menu drag.
        val contentStartPadding = when {
            !useDesktopSidebar -> 0.dp
            isSidebarExpanded -> DesktopSidebarExpandedWidth
            else -> DesktopSidebarCollapsedWidth
        }
        val navBarGlowEnabledChosen by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
        val navBarGlowEnabled = navBarGlowEnabledChosen && com.nuvio.app.core.device.DevicePower.shine
        var isTopProfileSwitcherOpen by remember { mutableStateOf(false) }
        val extraItems = if (!isDesktop || sectionNavigation == null) {
            emptyList()
        } else {
            fun item(section: DesktopSection, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) =
                DesktopSidebarExtraItem(
                    label = label,
                    icon = icon,
                    selected = activeSection == section,
                    onClick = { sectionNavigation.open(section) },
                    onLongClick = sectionNavigation.editMenu,
                )
            sectionNavigation.menu.map { section ->
                when (section) {
                    DesktopSection.LIVE_TV -> item(section, "Live TV", Icons.Filled.Tv)
                    DesktopSection.SPORTS -> item(section, "Sports", Icons.Filled.SportsSoccer)
                    DesktopSection.YOUTUBE -> item(section, "OneTube", Icons.Filled.PlayCircle).copy(logo = Res.drawable.nuvio_one_logo_red)
                    DesktopSection.MUSIC -> item(section, "Music", Icons.Filled.MusicNote)
                    DesktopSection.GAMES -> item(section, "Games", Icons.Filled.SportsEsports)
                    DesktopSection.CALENDAR -> item(section, "Calendar", Icons.Filled.DateRange)
                }
            } + DesktopSidebarExtraItem(
                label = com.nuvio.app.core.i18n.tr("To the TV"),
                icon = Icons.Filled.Cast,
                selected = false,
                onClick = sectionNavigation.showOnTv,
                onLongClick = sectionNavigation.editMenu,
            )
        }
        val floatingNavigationItems = buildList {
            add(
                FloatingNavigationItem(
                    selected = !sectionOpen && selectedTab == AppScreenTab.Home,
                    onClick = { selectMainTab(AppScreenTab.Home) },
                    icon = Icons.Filled.Home,
                    label = stringResource(Res.string.compose_nav_home),
                ),
            )
            add(
                FloatingNavigationItem(
                    selected = !sectionOpen && selectedTab == AppScreenTab.Search,
                    onClick = { selectMainTab(AppScreenTab.Search) },
                    drawable = Res.drawable.sidebar_search,
                    label = stringResource(Res.string.compose_nav_search),
                ),
            )
            add(
                FloatingNavigationItem(
                    selected = !sectionOpen && selectedTab == AppScreenTab.Library,
                    onClick = { selectMainTab(AppScreenTab.Library) },
                    drawable = Res.drawable.sidebar_library,
                    label = stringResource(Res.string.compose_nav_library),
                ),
            )
            extraItems.forEach { extra ->
                add(
                    FloatingNavigationItem(
                        selected = extra.selected,
                        onClick = extra.onClick,
                        icon = extra.icon,
                        label = extra.label,
                    ),
                )
            }
            add(
                FloatingNavigationItem(
                    selected = !sectionOpen && selectedTab == AppScreenTab.Settings,
                    onClick = { selectMainTab(AppScreenTab.Settings) },
                    label = stringResource(if (isDesktop) Res.string.compose_nav_settings else Res.string.compose_nav_profile),
                    content = { onClick ->
                        ProfileSwitcherTab(
                            selected = !sectionOpen && selectedTab == AppScreenTab.Settings,
                            onClick = onClick,
                            onProfileSelected = onProfileSelected,
                            onAddProfileRequested = onAddProfileRequested,
                            hazeState = navBarHazeState,
                            onPopupStateChanged = { isTopProfileSwitcherOpen = it },
                            avatarSize = if (isDesktop && screenWidth < 800.dp) 26 else if (isDesktop && screenWidth > 1600.dp) 30 else 28,
                            popupBelowAnchor = isDesktop || isTabletLayout,
                        )
                    },
                ),
            )
        }

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (initialHomeReady) 1f else 0f),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                if (!isDesktop && !isTabletLayout && !useNativeBottomTabs && navBarStyleSetting == NavBarStyle.CLASSIC) {
                    NuvioClassicNavigationBar {
                        NavItem(
                            selected = selectedTab == AppScreenTab.Home,
                            onClick = { onTabSelected(AppScreenTab.Home) },
                            icon = Icons.Filled.Home,
                            contentDescription = stringResource(Res.string.compose_nav_home),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Search,
                            onClick = { onTabSelected(AppScreenTab.Search) },
                            icon = Res.drawable.sidebar_search,
                            contentDescription = stringResource(Res.string.compose_nav_search),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Library,
                            onClick = { onTabSelected(AppScreenTab.Library) },
                            icon = Res.drawable.sidebar_library,
                            contentDescription = stringResource(Res.string.compose_nav_library),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Settings,
                            onClick = { onTabSelected(AppScreenTab.Settings) },
                        ) {
                            ProfileSwitcherTab(
                                selected = selectedTab == AppScreenTab.Settings,
                                onClick = { onTabSelected(AppScreenTab.Settings) },
                                onProfileSelected = onProfileSelected,
                                onAddProfileRequested = onAddProfileRequested,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                val requiresNavBarHaze = if (useDesktopTopBar) {
                    true
                } else if (isTabletLayout) {
                    useFloatingTopBar
                } else {
                    !useNativeBottomTabs && navBarStyleSetting != NavBarStyle.CLASSIC
                }
                val shouldAttachNestedScroll = if (isDesktop || isTabletLayout) {
                    true
                } else {
                    navBarStyleSetting == NavBarStyle.ADAPTIVE
                }
                CompositionLocalProvider(
                    LocalNuvioBottomNavigationOverlayPadding provides if (useNativeBottomTabs) 49.dp else if (!isDesktop && !isTabletLayout && navBarStyleSetting != NavBarStyle.CLASSIC) 72.dp else 0.dp,
                    LocalNuvioNavBarScrollState provides navBarScrollState,
                    LocalDesktopTopChromePadding provides topChromePadding,
                ) {
                    val mainContentModifier = Modifier
                        .fillMaxSize()
                        .then(if (requiresNavBarHaze) Modifier.hazeSource(state = navBarHazeState) else Modifier)
                        .then(if (shouldAttachNestedScroll) Modifier.nestedScroll(navBarScrollState.nestedScrollConnection) else Modifier)
                        .padding(innerPadding)
                        .padding(start = contentStartPadding)
                    if (sectionOpen && activeSection != null) {
                        Box(modifier = mainContentModifier) {
                            sectionNavigation?.content?.invoke(activeSection)
                        }
                    } else {
                        AppTabHost(
                            selectedTab = selectedTab,
                            requests = requests,
                            state = state.copy(
                                tabsRouteActiveState = tabsRouteActiveState,
                                topChromePadding = topChromePadding,
                            ),
                            actions = tabActions,
                            modifier = mainContentModifier,
                        )
                    }
                }

                if (useDesktopSidebar) {
                    DesktopHoverSidebar(
                        selectedTab = selectedTab,
                        onTabSelected = selectMainTab,
                        extraItems = extraItems,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                        sidebarExpanded = isSidebarExpanded,
                        sidebarWidth = animatedSidebarWidth,
                        hoverSource = sidebarHoverSource,
                        profileStackVisible = isProfileStackVisible,
                        onProfileStackVisibleChange = { isProfileStackVisible = it },
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }

                if (useFloatingTopBar) {
                    TabletFloatingTopBar(
                        selectedTab = selectedTab,
                        onTabSelected = onTabSelected,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                        navBarStyleSetting = navBarStyleSetting,
                        isHeroEnabled = homeCatalogSettingsUiState.heroEnabled,
                        hazeState = navBarHazeState,
                        scrollState = navBarScrollState,
                        windowWidth = screenWidth,
                    )
                }

                if (isTabletLayout && !useNativeBottomTabs && !isDesktop) {
                    val tabletNavBarScrollState = remember { NuvioNavBarScrollState().apply { collapse() } }
                    FloatingNavigationBar(
                        modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 416.dp),
                        scrollState = tabletNavBarScrollState,
                        hazeState = navBarHazeState,
                        contentPadding = PaddingValues(
                            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                            bottom = 8.dp,
                        ),
                        compactSize = true,
                        items = floatingNavigationItems,
                        glowEnabled = navBarGlowEnabled,
                    )
                }

                if (useDesktopTopBar) {
                    DesktopNavigationBar(
                        items = floatingNavigationItems,
                        modifier = Modifier.align(Alignment.TopCenter),
                        contentPadding = PaddingValues(
                            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                            bottom = 8.dp,
                        ),
                        scrollState = navBarScrollState,
                        hazeState = navBarHazeState,
                        navBarStyle = navBarStyleSetting,
                        isHeroEnabled = homeCatalogSettingsUiState.heroEnabled,
                        profileSwitcherOpen = isTopProfileSwitcherOpen,
                        windowWidth = screenWidth,
                        glowEnabled = navBarGlowEnabled,
                    )
                }

                if (!isDesktop && !isTabletLayout && !useNativeBottomTabs && navBarStyleSetting != NavBarStyle.CLASSIC) {
                    when (navBarStyleSetting) {
                        NavBarStyle.EXPANDED -> navBarScrollState.expand()
                        NavBarStyle.COMPACT -> navBarScrollState.collapse()
                        else -> {}
                    }
                    FloatingNavigationBar(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        scrollState = navBarScrollState,
                        hazeState = navBarHazeState,
                        items = floatingNavigationItems,
                        glowEnabled = navBarGlowEnabled,
                    )
                }
            }
        }
    }
}
