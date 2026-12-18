package com.nuvio.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.collectAsState
import com.nuvio.app.core.ui.NativeTabBridge
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.features.settings.togglePinnedTab
import com.nuvio.app.features.settings.togglePinnedCurio
import com.nuvio.app.features.settings.togglePinnedNavTab
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayCircle
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.features.youtube.YouTubeHost
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.FloatingNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.LocalNuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioClassicNavigationBar
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.LocalNuvioTabletNavLayout
import com.nuvio.app.core.ui.floatingNavigationBarPadding
import com.nuvio.app.features.music.MusicHost
import com.nuvio.app.features.settings.NavBarPosition
import com.nuvio.app.core.ui.rememberNuvioNavBarScrollState
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileSwitcherTab
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.kyant.backdrop.Backdrop
import com.nuvio.app.core.ui.glass.nuvioBackdropSource
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.core.ui.glass.LiquidGlassEffectDefaults
import com.nuvio.app.core.ui.glass.LiquidGlassEffectSettings
import com.nuvio.app.core.ui.glass.LiquidGlassStyle
import nuvio.composeapp.generated.resources.settings_curio_title
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_more
import nuvio.composeapp.generated.resources.nav_more_hint
import nuvio.composeapp.generated.resources.nav_more_pin
import nuvio.composeapp.generated.resources.nav_more_title
import nuvio.composeapp.generated.resources.nav_more_unpin
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.compose_nav_live_tv
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.sidebar_library
import nuvio.composeapp.generated.resources.sidebar_search
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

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
    showLiveTvInNavigation: Boolean,
    requests: AppTabRequests,
    state: AppTabState,
    actions: (isTabletLayout: Boolean) -> AppTabActions,
    onBack: () -> Unit,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
) {
    PlatformBackHandler(enabled = true, onBack = onBack)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTabletLayout = useTabletFloatingTabBar || maxWidth >= 768.dp
        val nativeActiveTab by NativeTabBridge.activeTab.collectAsState()
        val highlightedTab = if (useNativeNavigation) nativeActiveTab.toAppScreenTab() else selectedTab
        val tabActions = remember(actions, isTabletLayout) { actions(isTabletLayout) }
        val useNativeBottomTabs = if (useNativeNavigation) {
            useNativeTabBar
        } else {
            liquidGlassNativeTabBarSupported && liquidGlassNativeTabBarEnabled && initialHomeReady
        }
        val sections = rememberSectionVisibility()
        val tabsRouteActive = rootRouteActive
        val navBarScrollState = rememberNuvioNavBarScrollState()
        val navBarStyleSetting by remember { ThemeSettingsRepository.navBarStyle }.collectAsStateWithLifecycle()
        val navBarGlowEnabled by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
        val navBarPosition by ThemeSettingsRepository.navBarPosition.collectAsStateWithLifecycle()
        val navBarGlass by ThemeSettingsRepository.navBarGlass.collectAsStateWithLifecycle()
        val navBarDefaultIconColorEnabled by ThemeSettingsRepository.navBarDefaultIconColorEnabled.collectAsStateWithLifecycle()
        val navBarDefaultIconColor by ThemeSettingsRepository.navBarDefaultIconColor.collectAsStateWithLifecycle()
        val navBarDefaultIconColorOverride = if (navBarDefaultIconColorEnabled) {
            Color(navBarDefaultIconColor or 0xFF000000.toInt())
        } else {
            null
        }
        val floatingBarOnTop = navBarStyleSetting != NavBarStyle.CLASSIC && navBarPosition == NavBarPosition.TOP
        val watchFullscreen by com.nuvio.app.features.youtube.WatchFullscreenState.active.collectAsStateWithLifecycle()
        // The backdrop source is only consumed by the custom floating bar, not native or CLASSIC navigation.
        val floatingBarVisible = tabsRouteActive && !useNativeBottomTabs && navBarStyleSetting != NavBarStyle.CLASSIC && !watchFullscreen
        val navBarBackdrop = if (floatingBarVisible) rememberNuvioBackdrop() else null
        var navMoreOpen by remember { mutableStateOf(false) }
        val navEnabledTabs = rememberNavEnabledTabs(showLiveTvInNavigation)
        val navPinnedTabs by ThemeSettingsRepository.navPinnedTabs.collectAsStateWithLifecycle()
        val navPinnedCurio by ThemeSettingsRepository.navPinnedCurio.collectAsStateWithLifecycle()
        val floatingNavigationItems = mainFloatingNavigationItems(
            highlightedTab = highlightedTab,
            showLiveTv = showLiveTvInNavigation,
            onTabSelected = onTabSelected,
            onProfileSelected = onProfileSelected,
            onAddProfileRequested = onAddProfileRequested,
            backdrop = navBarBackdrop,
            defaultIconColorOverride = navBarDefaultIconColorOverride,
            onMoreClick = { navMoreOpen = true },
            onCurioClick = tabActions.onCurioClick,
        )

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (initialHomeReady) 1f else 0f),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                if (tabsRouteActive && !isTabletLayout && !useNativeBottomTabs && navBarStyleSetting == NavBarStyle.CLASSIC && !watchFullscreen) {
                    MainClassicNavigationBar(
                        onCurioClick = tabActions.onCurioClick,
                        highlightedTab = highlightedTab,
                        showLiveTv = showLiveTvInNavigation,
                        onTabSelected = onTabSelected,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                    )
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(
                    LocalNuvioBottomNavigationOverlayPadding provides when {
                        tabsRouteActive && useNativeBottomTabs -> 49.dp
                        // Settings keeps its last rows (the footer) clear of a floating pill at the bottom, as the
                        // Settings route does; the other tabs run underneath the pill.
                        selectedTab == AppScreenTab.Settings && floatingBarVisible && !floatingBarOnTop && !isTabletLayout -> 72.dp
                        // Floating pills are overlays: content runs underneath them instead of
                        // leaving a background strip behind the navigation.
                        else -> 0.dp
                    },
                    LocalNuvioNavBarScrollState provides navBarScrollState,
                    LocalNuvioTabletNavLayout provides isTabletLayout,
                ) {
                    AppTabHost(
                        selectedTab = selectedTab,
                        requests = requests,
                        state = state,
                        actions = tabActions,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (floatingBarVisible) {
                                    navBarBackdrop?.let { Modifier.nuvioBackdropSource(it) } ?: Modifier
                                } else {
                                    Modifier
                                },
                            )
                            .then(if (tabsRouteActive && navBarStyleSetting == NavBarStyle.ADAPTIVE) Modifier.nestedScroll(navBarScrollState.nestedScrollConnection) else Modifier)
                            .padding(innerPadding),
                    )
                }

                if (floatingBarVisible && !floatingBarOnTop) {
                    // The pill rises with the navigation bar when its labels open, so the
                    // expanded bar never sits on top of it.
                    val navLabelFraction by animateFloatAsState(
                        targetValue = navBarScrollState.labelVisibility,
                        animationSpec = tween(220),
                        label = "musicPillNavOffset",
                    )
                    val navLabelHeight = if (isTabletLayout) 4.dp else 16.dp
                    val pillBottom = floatingNavigationBarPadding().calculateBottomPadding() +
                        48.dp + navLabelHeight * navLabelFraction + 8.dp
                    if (sections.music) {
                        MusicHost.nowPlayingPill?.invoke(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(start = 16.dp, end = 16.dp, bottom = pillBottom)
                                .widthIn(max = 520.dp)
                                .fillMaxWidth(),
                            {
                                onTabSelected(AppScreenTab.Music)
                                MusicHost.openNowPlayingRequest++
                            }
                        )
                    }
                }

                // CLASSIC keeps the previous per-form-factor chrome: a top rail on
                // tablet/landscape and the solid bottom bar on phones. Every other
                // style now uses the floating pill at the bottom on all sizes.
                if (isTabletLayout && !useNativeBottomTabs && navBarStyleSetting == NavBarStyle.CLASSIC && !watchFullscreen) {
                    TabletFloatingTopBar(
                        selectedTab = highlightedTab,
                        showLiveTv = showLiveTvInNavigation,
                        onTabSelected = onTabSelected,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                    )
                }

                if (floatingBarVisible) {
                    when (navBarStyleSetting) {
                        NavBarStyle.EXPANDED -> navBarScrollState.expand()
                        NavBarStyle.COMPACT -> navBarScrollState.collapse()
                        else -> {}
                    }
                    MainFloatingNavigationBar(
                        modifier = Modifier.align(if (floatingBarOnTop) Alignment.TopCenter else Alignment.BottomCenter),
                        scrollState = navBarScrollState,
                        backdrop = navBarBackdrop,
                        contentPadding = if (floatingBarOnTop) {
                            PaddingValues(
                                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                                bottom = 8.dp,
                            )
                        } else {
                            floatingNavigationBarPadding()
                        },
                        items = floatingNavigationItems,
                        glowEnabled = navBarGlowEnabled,
                        inlineLabels = isTabletLayout,
                        glassStyle = navBarGlass,
                        defaultIconColorOverride = navBarDefaultIconColorOverride,
                    )
                    if (navMoreOpen) {
                        NavMoreSheet(
                            enabledTabs = navEnabledTabs,
                            pinnedTabs = navPinnedTabs,
                            pinnedCurio = navPinnedCurio,
                            onTabSelected = onTabSelected,
                            onTogglePin = { tab ->
                                ThemeSettingsRepository.setNavPins(togglePinnedTab(ThemeSettingsRepository.navPins(), tab))
                            },
                            onToggleCurioPin = {
                                ThemeSettingsRepository.setNavPins(togglePinnedCurio(ThemeSettingsRepository.navPins()))
                            },
                            onDismiss = { navMoreOpen = false },
                            onCurioClick = tabActions.onCurioClick,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Keep the high-frequency glass-effect draft flows subscribed in the navigation-bar leaf.
 * Dragging effect sliders then updates this bar without invalidating MainTabsDestination and its tab host.
 */
@Composable
private fun MainFloatingNavigationBar(
    modifier: Modifier,
    scrollState: com.nuvio.app.core.ui.NuvioNavBarScrollState?,
    backdrop: Backdrop?,
    contentPadding: PaddingValues,
    items: List<FloatingNavigationItem>,
    glowEnabled: Boolean,
    inlineLabels: Boolean,
    glassStyle: LiquidGlassStyle,
    defaultIconColorOverride: Color?,
) {
    val liquidGlassBarEffects by ThemeSettingsRepository.navBarLiquidGlassBarEffects.collectAsStateWithLifecycle()
    val liquidGlassSelectionEffects by ThemeSettingsRepository.navBarLiquidGlassSelectionEffects.collectAsStateWithLifecycle()

    FloatingNavigationBar(
        items = items,
        modifier = modifier,
        scrollState = scrollState,
        backdrop = backdrop,
        glassStyle = glassStyle,
        contentPadding = contentPadding,
        glowEnabled = glowEnabled,
        liquidGlassBarEffects = liquidGlassBarEffects,
        liquidGlassSelectionEffects = liquidGlassSelectionEffects,
        inlineLabels = inlineLabels,
        defaultIconColorOverride = defaultIconColorOverride,
    )
}

@Composable
internal fun mainFloatingNavigationItems(
    highlightedTab: AppScreenTab,
    showLiveTv: Boolean,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
    backdrop: Backdrop?,
    defaultIconColorOverride: Color? = null,
    onMoreClick: () -> Unit = {},
    onCurioClick: (() -> Unit)? = null,
): List<FloatingNavigationItem> {
    val sections = rememberSectionVisibility()
    val enabledTabs = rememberNavEnabledTabs(showLiveTv)
    val pinned by ThemeSettingsRepository.navPinnedTabs.collectAsStateWithLifecycle()
    val pinnedCurio by ThemeSettingsRepository.navPinnedCurio.collectAsStateWithLifecycle()
    val hideNavMore by ThemeSettingsRepository.navMoreHidden.collectAsStateWithLifecycle()
    val barTabs = pinned.filter { it in enabledTabs }
    val overflowTabs = enabledTabs.filter { it != AppScreenTab.Home && it !in barTabs }
    return buildList {
    add(
        FloatingNavigationItem(
            selected = highlightedTab == AppScreenTab.Home,
            onClick = { onTabSelected(AppScreenTab.Home) },
            icon = Icons.Filled.Home,
            label = stringResource(Res.string.compose_nav_home),
        ),
    )
    add(
        FloatingNavigationItem(
            selected = highlightedTab == AppScreenTab.Search,
            onClick = { onTabSelected(AppScreenTab.Search) },
            drawable = Res.drawable.sidebar_search,
            label = stringResource(Res.string.compose_nav_search),
        ),
    )
    if (AppScreenTab.Library in barTabs) add(
        FloatingNavigationItem(
            selected = highlightedTab == AppScreenTab.Library,
            onClick = { onTabSelected(AppScreenTab.Library) },
            drawable = Res.drawable.sidebar_library,
            label = stringResource(Res.string.compose_nav_library),
        ),
    )
    if (AppScreenTab.YouTube in barTabs && com.nuvio.app.features.youtube.YouTubeHost.available && sections.youtube) {
        add(
            FloatingNavigationItem(
                selected = highlightedTab == AppScreenTab.YouTube,
                onClick = { onTabSelected(AppScreenTab.YouTube) },
                icon = Icons.Filled.PlayCircle,
                label = "OneTube",
            ),
        )
    }
    if (AppScreenTab.Music in barTabs && com.nuvio.app.features.music.MusicHost.available && sections.music) {
        add(
            FloatingNavigationItem(
                selected = highlightedTab == AppScreenTab.Music,
                onClick = { onTabSelected(AppScreenTab.Music) },
                icon = Icons.Filled.LibraryMusic,
                label = "Music",
            ),
        )
    }
    if (AppScreenTab.LiveTv in barTabs && showLiveTv && sections.liveTv) {
        add(
            FloatingNavigationItem(
                selected = highlightedTab == AppScreenTab.LiveTv,
                onClick = { onTabSelected(AppScreenTab.LiveTv) },
                icon = Icons.Filled.LiveTv,
                label = "Live TV",
            ),
        )
    }
    if (pinnedCurio && onCurioClick != null) add(
        FloatingNavigationItem(
            selected = false,
            onClick = onCurioClick,
            icon = Icons.Rounded.AutoAwesome,
            label = stringResource(Res.string.settings_curio_title),
        ),
    )
    if ((overflowTabs.isNotEmpty() || onCurioClick != null) && !hideNavMore) add(
        FloatingNavigationItem(
            selected = highlightedTab in overflowTabs,
            onClick = onMoreClick,
            icon = Icons.Filled.MoreHoriz,
            label = stringResource(Res.string.compose_nav_more),
        ),
    )
    add(
        FloatingNavigationItem(
            selected = highlightedTab == AppScreenTab.Settings,
            onClick = { onTabSelected(AppScreenTab.Settings) },
            label = stringResource(Res.string.compose_nav_profile),
            content = { onClick, iconColorOverride ->
                ProfileSwitcherTab(
                    selected = highlightedTab == AppScreenTab.Settings,
                    onClick = onClick,
                    onProfileSelected = onProfileSelected,
                    onAddProfileRequested = onAddProfileRequested,
                    backdrop = backdrop,
                    popupBelowAnchor = false,
                    defaultIconColorOverride = iconColorOverride ?: defaultIconColorOverride,
                )
            },
        ),
    )
    }
}

/** Sections the user has switched on that may appear on the phone bar, in bar order. */
@Composable
internal fun rememberNavEnabledTabs(showLiveTv: Boolean): List<AppScreenTab> {
    val sections = rememberSectionVisibility()
    return buildList {
        add(AppScreenTab.Home)
        add(AppScreenTab.Library)
        if (com.nuvio.app.features.youtube.YouTubeHost.available && sections.youtube) add(AppScreenTab.YouTube)
        if (com.nuvio.app.features.music.MusicHost.available && sections.music) add(AppScreenTab.Music)
        if (showLiveTv && sections.liveTv) add(AppScreenTab.LiveTv)
    }
}

@Composable
private fun navTabLabel(tab: AppScreenTab): String = when (tab) {
    AppScreenTab.Home -> stringResource(Res.string.compose_nav_home)
    AppScreenTab.Library -> stringResource(Res.string.compose_nav_library)
    AppScreenTab.YouTube -> "OneTube"
    AppScreenTab.Music -> "Music"
    AppScreenTab.LiveTv -> "Live TV"
    else -> tab.name
}

/** The More sheet: every enabled section, with a pin toggle. Turned-off sections are not listed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NavMoreSheet(
    enabledTabs: List<AppScreenTab>,
    pinnedTabs: List<AppScreenTab>,
    pinnedCurio: Boolean,
    onTabSelected: (AppScreenTab) -> Unit,
    onTogglePin: (AppScreenTab) -> Unit,
    onToggleCurioPin: () -> Unit,
    onDismiss: () -> Unit,
    onCurioClick: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                text = stringResource(Res.string.nav_more_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            enabledTabs.forEach { tab ->
                val pinned = tab in pinnedTabs
                NuvioBottomSheetActionRow(
                    title = navTabLabel(tab),
                    onClick = {
                        onTabSelected(tab)
                        onDismiss()
                    },
                    selected = pinned,
                    // Home is always on the bar, so it has no pin action.
                    trailingContent = if (tab == AppScreenTab.Home) {
                        null
                    } else {
                        {
                            Text(
                                text = stringResource(if (pinned) Res.string.nav_more_unpin else Res.string.nav_more_pin),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.nuvio.colors.accent,
                                modifier = Modifier.clickable { onTogglePin(tab) }.padding(start = 12.dp),
                            )
                        }
                    },
                )
            }
            if (onCurioClick != null) {
                NuvioBottomSheetActionRow(
                    title = stringResource(Res.string.settings_curio_title),
                    onClick = {
                        onCurioClick()
                        onDismiss()
                    },
                    selected = pinnedCurio,
                    trailingContent = {
                        Text(
                            text = stringResource(if (pinnedCurio) Res.string.nav_more_unpin else Res.string.nav_more_pin),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.nuvio.colors.accent,
                            modifier = Modifier.clickable { onToggleCurioPin() }.padding(start = 12.dp),
                        )
                    },
                )
            }
            Text(
                text = stringResource(Res.string.nav_more_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
internal fun MainClassicNavigationBar(
    highlightedTab: AppScreenTab,
    showLiveTv: Boolean,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
    modifier: Modifier = Modifier,
    onCurioClick: (() -> Unit)? = null,
) {
    val enabledTabs = rememberNavEnabledTabs(showLiveTv)
    val pinned by ThemeSettingsRepository.navPinnedTabs.collectAsStateWithLifecycle()
    val pinnedCurio by ThemeSettingsRepository.navPinnedCurio.collectAsStateWithLifecycle()
    val hideNavMore by ThemeSettingsRepository.navMoreHidden.collectAsStateWithLifecycle()
    val barTabs = pinned.filter { it in enabledTabs }
    val overflowTabs = enabledTabs.filter { it != AppScreenTab.Home && it !in barTabs }
    var moreOpen by remember { mutableStateOf(false) }
    NuvioClassicNavigationBar(modifier) {
        NavItem(
            selected = highlightedTab == AppScreenTab.Home,
            onClick = { onTabSelected(AppScreenTab.Home) },
            icon = Icons.Filled.Home,
            contentDescription = stringResource(Res.string.compose_nav_home),
        )
        NavItem(
            selected = highlightedTab == AppScreenTab.Search,
            onClick = { onTabSelected(AppScreenTab.Search) },
            icon = Res.drawable.sidebar_search,
            contentDescription = stringResource(Res.string.compose_nav_search),
        )
        if (AppScreenTab.Library in barTabs) NavItem(
            selected = highlightedTab == AppScreenTab.Library,
            onClick = { onTabSelected(AppScreenTab.Library) },
            icon = Res.drawable.sidebar_library,
            contentDescription = stringResource(Res.string.compose_nav_library),
        )
        if (AppScreenTab.YouTube in barTabs) {
            NavItem(
                selected = highlightedTab == AppScreenTab.YouTube,
                onClick = { onTabSelected(AppScreenTab.YouTube) },
                icon = Icons.Filled.PlayCircle,
                contentDescription = "OneTube",
            )
        }
        if (AppScreenTab.Music in barTabs) {
            NavItem(
                selected = highlightedTab == AppScreenTab.Music,
                onClick = { onTabSelected(AppScreenTab.Music) },
                icon = Icons.Filled.LibraryMusic,
                contentDescription = "Music",
            )
        }
        if (AppScreenTab.LiveTv in barTabs) {
            NavItem(
                selected = highlightedTab == AppScreenTab.LiveTv,
                onClick = { onTabSelected(AppScreenTab.LiveTv) },
                icon = Icons.Filled.LiveTv,
                contentDescription = "Live TV",
            )
        }
        if (pinnedCurio && onCurioClick != null) NavItem(
            selected = false,
            onClick = onCurioClick,
            icon = Icons.Rounded.AutoAwesome,
            contentDescription = stringResource(Res.string.settings_curio_title),
        )
        if ((overflowTabs.isNotEmpty() || onCurioClick != null) && !hideNavMore) NavItem(
            selected = highlightedTab in overflowTabs,
            onClick = { moreOpen = true },
            icon = Icons.Filled.MoreHoriz,
            contentDescription = stringResource(Res.string.compose_nav_more),
        )
        NavItem(
            selected = highlightedTab == AppScreenTab.Settings,
            onClick = { onTabSelected(AppScreenTab.Settings) },
        ) {
            ProfileSwitcherTab(
                selected = highlightedTab == AppScreenTab.Settings,
                onClick = { onTabSelected(AppScreenTab.Settings) },
                onProfileSelected = onProfileSelected,
                onAddProfileRequested = onAddProfileRequested,
            )
        }
    }
    if (moreOpen) {
        NavMoreSheet(
            enabledTabs = enabledTabs,
            pinnedTabs = pinned,
            pinnedCurio = pinnedCurio,
            onTabSelected = onTabSelected,
            onTogglePin = { tab -> ThemeSettingsRepository.setNavPins(togglePinnedTab(ThemeSettingsRepository.navPins(), tab)) },
            onToggleCurioPin = { ThemeSettingsRepository.setNavPins(togglePinnedCurio(ThemeSettingsRepository.navPins())) },
            onDismiss = { moreOpen = false },
            onCurioClick = onCurioClick,
        )
    }
}

@Composable
internal fun BoxScope.SettingsRouteNavigationBar(
    isTabletLayout: Boolean,
    showLiveTv: Boolean,
    backdrop: Backdrop?,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
    onBottomOverlayChanged: (Dp) -> Unit,
    onCurioClick: (() -> Unit)? = null,
    highlightedTab: AppScreenTab = AppScreenTab.Settings,
) {
    val style by remember { ThemeSettingsRepository.navBarStyle }.collectAsStateWithLifecycle()
    val glowEnabled by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
    val position by ThemeSettingsRepository.navBarPosition.collectAsStateWithLifecycle()
    val glass by ThemeSettingsRepository.navBarGlass.collectAsStateWithLifecycle()
    val liquidGlassBarEffects by ThemeSettingsRepository.navBarLiquidGlassBarEffects.collectAsStateWithLifecycle()
    val liquidGlassSelectionEffects by ThemeSettingsRepository.navBarLiquidGlassSelectionEffects.collectAsStateWithLifecycle()
    val defaultIconColorEnabled by ThemeSettingsRepository.navBarDefaultIconColorEnabled.collectAsStateWithLifecycle()
    val defaultIconColor by ThemeSettingsRepository.navBarDefaultIconColor.collectAsStateWithLifecycle()
    val defaultIconColorOverride = if (defaultIconColorEnabled) {
        Color(defaultIconColor or 0xFF000000.toInt())
    } else {
        null
    }
    val density = LocalDensity.current
    val watchFullscreen by com.nuvio.app.features.youtube.WatchFullscreenState.active.collectAsStateWithLifecycle()
    if (watchFullscreen) return
    // The floating bar's More opens the same sheet as on the tabs (pins, sections, Curio). The classic bar has its own.
    var moreOpen by remember { mutableStateOf(false) }
    if (moreOpen) {
        val enabledTabs = rememberNavEnabledTabs(showLiveTv)
        val pinnedTabs by ThemeSettingsRepository.navPinnedTabs.collectAsStateWithLifecycle()
        val pinnedCurio by ThemeSettingsRepository.navPinnedCurio.collectAsStateWithLifecycle()
        NavMoreSheet(
            enabledTabs = enabledTabs,
            pinnedTabs = pinnedTabs,
            pinnedCurio = pinnedCurio,
            onTabSelected = onTabSelected,
            onTogglePin = { tab -> ThemeSettingsRepository.setNavPins(togglePinnedTab(ThemeSettingsRepository.navPins(), tab)) },
            onToggleCurioPin = { ThemeSettingsRepository.setNavPins(togglePinnedCurio(ThemeSettingsRepository.navPins())) },
            onDismiss = { moreOpen = false },
            onCurioClick = onCurioClick,
        )
    }

    when {
        style == NavBarStyle.CLASSIC && isTabletLayout -> {
            SideEffect { onBottomOverlayChanged(0.dp) }
            TabletFloatingTopBar(
                selectedTab = highlightedTab,
                showLiveTv = showLiveTv,
                onTabSelected = onTabSelected,
                onProfileSelected = onProfileSelected,
                onAddProfileRequested = onAddProfileRequested,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        style == NavBarStyle.CLASSIC -> {
            Box(
                Modifier.align(Alignment.BottomCenter).onSizeChanged {
                    onBottomOverlayChanged(with(density) { it.height.toDp() })
                },
            ) {
                MainClassicNavigationBar(
                    onCurioClick = onCurioClick,
                    highlightedTab = highlightedTab,
                    showLiveTv = showLiveTv,
                    onTabSelected = onTabSelected,
                    onProfileSelected = onProfileSelected,
                    onAddProfileRequested = onAddProfileRequested,
                )
            }
        }
        else -> {
            val onTop = position == NavBarPosition.TOP
            SideEffect { onBottomOverlayChanged(if (onTop) 0.dp else 72.dp) }
            FloatingNavigationBar(
                items = mainFloatingNavigationItems(
                    highlightedTab = highlightedTab,
                    showLiveTv = showLiveTv,
                    onTabSelected = onTabSelected,
                    onProfileSelected = onProfileSelected,
                    onAddProfileRequested = onAddProfileRequested,
                    backdrop = backdrop,
                    defaultIconColorOverride = defaultIconColorOverride,
                    onMoreClick = { moreOpen = true },
                    onCurioClick = onCurioClick,
                ),
                modifier = Modifier.align(if (onTop) Alignment.TopCenter else Alignment.BottomCenter),
                scrollState = if (style == NavBarStyle.COMPACT) {
                    remember { com.nuvio.app.core.ui.NuvioNavBarScrollState().apply { collapse() } }
                } else {
                    null
                },
                backdrop = backdrop,
                contentPadding = if (onTop) {
                    PaddingValues(
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                        bottom = 8.dp,
                    )
                } else {
                    floatingNavigationBarPadding()
                },
                glowEnabled = glowEnabled,
                inlineLabels = isTabletLayout,
                glassStyle = glass,
                liquidGlassBarEffects = liquidGlassBarEffects,
                liquidGlassSelectionEffects = liquidGlassSelectionEffects,
                defaultIconColorOverride = defaultIconColorOverride,
            )
        }
    }
}
