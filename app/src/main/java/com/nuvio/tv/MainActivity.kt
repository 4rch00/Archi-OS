package com.nuvio.tv

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import com.nuvio.tv.ui.screens.player.CurioRatingPromptHost
import com.nuvio.tv.livetv.record.LiveTvRecordingService
import com.nuvio.tv.livetv.ui.shrinkToFit
import com.nuvio.tv.livetv.ui.shrinkWithMenu
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.tv.ui.screens.ambient.AmbientIdleController
import com.nuvio.tv.ui.screens.ambient.AmbientModeHost
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import com.nuvio.tv.ui.components.GlobalStatsOverlay
import com.nuvio.tv.ui.components.LocalStartupLoadingState
import com.nuvio.tv.ui.components.LocalStartupSplashEnabled
import com.nuvio.tv.ui.components.StartupLoadingState
import com.nuvio.tv.ui.components.StartupDestination
import com.nuvio.tv.ui.components.shouldShowStartupSplash
import com.nuvio.tv.ui.components.startupDestinationForRoute
import com.nuvio.tv.core.runtime.PluginRuntimeHooks
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.lifecycleScope
import androidx.metrics.performance.JankStats
import androidx.metrics.performance.PerformanceMetricsState
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.contentColorFor
import androidx.tv.material3.rememberDrawerState
import com.nuvio.tv.R
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.auth.DeviceSessionRegistration
import com.nuvio.tv.core.deeplink.DeepLinkHandler
import com.nuvio.tv.core.deeplink.DeepLinkInstallResult
import com.nuvio.tv.data.repository.TrackingAddonConsentController
import com.nuvio.tv.ui.components.TrackingAddonConsentDialog
import com.nuvio.tv.core.deeplink.DeepLinkParser
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.core.party.PartyRepository
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.core.sync.StartupSyncService
import com.nuvio.tv.core.tracking.TrackingProgressRefreshCoordinator
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.AppOnboardingDataStore
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.ExperienceModeDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.StartupAuthNotice
import com.nuvio.tv.data.local.ThemeDataStore
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.CardDepthStyle
import com.nuvio.tv.domain.model.CosmeticEntitlement
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.MemberAccess
import com.nuvio.tv.domain.model.ProfileBackgroundSelection
import com.nuvio.tv.domain.model.resolveProfileBackgroundSelection
import com.nuvio.tv.domain.model.resolveAppTheme
import com.nuvio.tv.domain.model.resolveCustomThemeColors
import com.nuvio.tv.domain.deeplink.AppDeepLink
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.components.NuvioScrollDefaults
import com.nuvio.tv.ui.components.BrandWordmark
import com.nuvio.tv.ui.components.LocalCardDepthStyle
import com.nuvio.tv.ui.components.LocalLandscapePosterMode
import com.nuvio.tv.ui.components.LocalAlwaysBackdropWithLogo
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.navigation.LocalNavViewModelStoreOwner
import com.nuvio.tv.ui.navigation.NuvioNavHost
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.rememberNavSessionViewModelStoreOwner
import com.nuvio.tv.ui.screens.party.PartyEffects
import com.nuvio.tv.ui.membership.LocalMemberAccess
import com.nuvio.tv.ui.screens.account.AuthQrSignInScreen
import com.nuvio.tv.ui.screens.addon.EssentialAddonSetupScreen
import com.nuvio.tv.ui.screens.profile.ProfileSelectionScreen
import com.nuvio.tv.ui.theme.NuvioComponents
import com.nuvio.tv.ui.theme.NuvioLayout
import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.theme.NuvioRadii
import com.nuvio.tv.ui.theme.NuvioStrokes
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.accentBrush
import com.nuvio.tv.ui.theme.brandWordmarkResource
import com.nuvio.tv.ui.util.LocalFastHorizontalNavigationEnabled
import com.nuvio.tv.ui.util.LocalRecompositionHighlighterEnabled
import com.nuvio.tv.ui.util.rememberDrawerItemFocusRequesters
import com.nuvio.tv.ui.util.rememberRawSvgPainter
import com.nuvio.tv.updater.UpdateViewModel
import com.nuvio.tv.updater.ui.UpdateBannerHost
import com.nuvio.tv.updater.ui.WhatsNewPopupHost
import dagger.hilt.android.AndroidEntryPoint
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

val LocalSidebarExpanded = compositionLocalOf { false }
val LocalRootContentInset = compositionLocalOf { 0.dp }

/** Live TV fork pages' room for the older side menu (only while the menu is showing). */
val LocalForkPageInset = compositionLocalOf { 0.dp }

/** Opens Nuvio's side menu from a screen (used by Live TV's back button). */
val LocalOpenSidebar = compositionLocalOf<() -> Unit> { {} }
/** Shows the shared "press back again to exit" prompt at the app root. */
val LocalRequestAppExit = compositionLocalOf<() -> Unit> { {} }
val LocalContentFocusRequester = compositionLocalOf { FocusRequester.Default }

data class SplashBackground(
    val profileColorHex: String? = null,
    val backgroundUrl: String? = null,
    val backgroundCacheKey: String? = null,
    val skipGradient: Boolean = false,
    val brandWordmarkRes: Int? = null
)
val LocalSplashBackground = compositionLocalOf { SplashBackground() }

private const val SIDEBAR_AUTO_COLLAPSE_DELAY_MS = 3_000L
private const val SIDEBAR_FOCUS_RECOVERY_ATTEMPTS = 15

private const val MAX_SUPPORTED_FONT_SCALE = 1.15f

data class DrawerItem(
    val route: String,
    val label: String,
    val iconRes: Int? = null,
    val icon: ImageVector? = null,
    // Live TV fork: the menu's Live TV entry (opens a list: Guide, On Demand and Recordings).
    /** Opens its own list (or, as that list's top row, goes back) instead of opening a page. */
    val isGroup: Boolean = false,
    /** The group's list is showing (this is its "‹ back" row). */
    val groupOpen: Boolean = false,
    /** A page in a group's list. */
    val isChild: Boolean = false,
    /** A small red dot (something is recording). */
    val badge: Boolean = false,
    /** The name shown in the small floating menu pill, when not [label]. */
    val pillLabel: String? = null,
    /** A thin line above this item (it starts a new part of the menu). */
    val sectionStart: Boolean = false,
    /** Kept at the bottom of the menu, below the rest (Settings). */
    val pinnedBottom: Boolean = false
)

/** Live TV fork: the menu entry that holds Guide, On Demand and Recordings. */
internal const val LIVE_TV_GROUP_ROUTE = "livetv_menu_group"

private data class MainUiPrefs(
    val theme: AppTheme = AppTheme.WHITE,
    val customThemeColors: CustomThemeColors = CustomThemeColors.Default,
    val memberAccess: MemberAccess = MemberAccess.None,
    val font: AppFont = AppFont.INTER,
    val amoledMode: Boolean = false,
    val amoledSurfacesMode: Boolean = false,
    val hasChosenLayout: Boolean? = null,
    val experienceMode: ExperienceMode? = null,
    val experienceModeLoaded: Boolean = false,
    val addonSetupSkipped: Boolean = false,
    val sidebarCollapsed: Boolean = false,
    val modernSidebarEnabled: Boolean = false,
    val modernSidebarBlurPref: Boolean = false,
    val discoverLocation: DiscoverLocation? = null,
    val smoothBringIntoViewEnabled: Boolean = true,
    val fastHorizontalNavigationEnabled: Boolean = false,
    val composeHighlighterEnabled: Boolean = false,
    val cardDepthStyle: CardDepthStyle = CardDepthStyle(),
    val landscapePosterMode: Boolean = false,
    val alwaysBackdropWithLogo: Boolean = false
)

/**
 * Singletons MainActivity accesses lazily instead of by field injection: injecting all
 * ~29 fields built their transitive graphs (and started their eager DataStore
 * collectors) inside super.onCreate on the main thread — measured at ~3.4s on a
 * Fire TV Stick before the first frame. These are only touched on navigation,
 * interaction, or after a short post-start delay, so they are fetched on first use.
 */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface MainActivityEntryPoint {
    fun onDemandRepository(): com.nuvio.tv.livetv.ondemand.OnDemandRepository
    fun liveTvRecorder(): com.nuvio.tv.livetv.record.LiveTvRecorder
    fun liveTvRecordingScheduler(): com.nuvio.tv.livetv.record.LiveTvRecordingScheduler
    fun sportsRepository(): com.nuvio.tv.livetv.sports.SportsRepository
    fun sportsSettingsStore(): com.nuvio.tv.livetv.sports.SportsSettingsStore
    fun calendarRepository(): com.nuvio.tv.livetv.calendar.CalendarRepository
    fun trackingProgressRefreshCoordinator(): TrackingProgressRefreshCoordinator
    fun startupSyncService(): StartupSyncService
    fun androidTvChannelSyncService(): com.nuvio.tv.core.sync.androidtv.AndroidTvChannelSyncService
    fun profileSyncService(): ProfileSyncService
    fun deviceSessionRegistration(): DeviceSessionRegistration
    fun avatarRepository(): AvatarRepository
    fun profileBackgroundRepository(): com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository
    fun deepLinkHandler(): DeepLinkHandler
    fun trackingAddonConsentController(): TrackingAddonConsentController
    fun appIconManager(): com.nuvio.tv.launcher.AppIconManager
}

@AndroidEntryPoint
open class MainActivity : ComponentActivity(), com.nuvio.tv.remote.RemoteInputOwner {

    private val remoteControlStore by lazy { com.nuvio.tv.remote.RemoteControls.store(applicationContext) }

    /** Lets a screen customize remote buttons on this TV without changing normal navigation. */
    override val remoteInputRouter by lazy {
        com.nuvio.tv.remote.RemoteInputRouter(
            configuration = { remoteControlStore.state.value.configuration },
            // Replay bypasses this override, so an unchanged half of a custom gesture cannot loop.
            replay = { super.dispatchKeyEvent(it) }
        )
    }

    private fun mainEntryPoint(): MainActivityEntryPoint =
        dagger.hilt.android.EntryPointAccessors.fromApplication(application, MainActivityEntryPoint::class.java)

    private val onDemandRepository: com.nuvio.tv.livetv.ondemand.OnDemandRepository by lazy { mainEntryPoint().onDemandRepository() }
    private val liveTvRecorder: com.nuvio.tv.livetv.record.LiveTvRecorder by lazy { mainEntryPoint().liveTvRecorder() }
    private val liveTvRecordingScheduler: com.nuvio.tv.livetv.record.LiveTvRecordingScheduler by lazy { mainEntryPoint().liveTvRecordingScheduler() }
    private val sportsRepository: com.nuvio.tv.livetv.sports.SportsRepository by lazy { mainEntryPoint().sportsRepository() }
    private val sportsSettingsStore: com.nuvio.tv.livetv.sports.SportsSettingsStore by lazy { mainEntryPoint().sportsSettingsStore() }
    private val calendarRepository: com.nuvio.tv.livetv.calendar.CalendarRepository by lazy { mainEntryPoint().calendarRepository() }
    private val trackingProgressRefreshCoordinator: TrackingProgressRefreshCoordinator by lazy { mainEntryPoint().trackingProgressRefreshCoordinator() }
    private val startupSyncService: StartupSyncService by lazy { mainEntryPoint().startupSyncService() }
    private val androidTvChannelSyncService: com.nuvio.tv.core.sync.androidtv.AndroidTvChannelSyncService by lazy { mainEntryPoint().androidTvChannelSyncService() }
    private val profileSyncService: ProfileSyncService by lazy { mainEntryPoint().profileSyncService() }
    private val deviceSessionRegistration: DeviceSessionRegistration by lazy { mainEntryPoint().deviceSessionRegistration() }
    private val avatarRepository: AvatarRepository by lazy { mainEntryPoint().avatarRepository() }
    private val profileBackgroundRepository: com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository by lazy { mainEntryPoint().profileBackgroundRepository() }
    private val deepLinkHandler: DeepLinkHandler by lazy { mainEntryPoint().deepLinkHandler() }
    private val trackingAddonConsentController: TrackingAddonConsentController by lazy { mainEntryPoint().trackingAddonConsentController() }
    private val appIconManager: com.nuvio.tv.launcher.AppIconManager by lazy { mainEntryPoint().appIconManager() }

    private var startupOverlayBlocksNavigation = false
    private val startupWorkToken = Any()
    private var pendingLauncherRows: kotlinx.coroutines.Job? = null

    @Inject
    lateinit var themeDataStore: ThemeDataStore

    @Inject
    lateinit var liveTvPreferences: com.nuvio.tv.livetv.data.LiveTvPreferences

    // Live TV fork: set up with the app, so the Live TV player's settings and callbacks are in
    // place whatever screen starts a channel (Home, Sports, the Calendar…).
    @Inject
    lateinit var liveTvPlayerHooks: com.nuvio.tv.livetv.player.LiveTvPlayerHooks

    @Inject
    lateinit var layoutPreferenceDataStore: LayoutPreferenceDataStore

    @Inject
    lateinit var experienceModeDataStore: ExperienceModeDataStore

    @Inject
    lateinit var memberAccessRepository: MemberAccessRepository

    @Inject
    lateinit var addonRepository: AddonRepository

    @Inject
    lateinit var profileManager: ProfileManager

    @Inject
    lateinit var authManager: AuthManager

    @Inject
    lateinit var authSessionNoticeDataStore: AuthSessionNoticeDataStore

    @Inject
    lateinit var appOnboardingDataStore: AppOnboardingDataStore

    @Inject
    lateinit var trailerPlayerPool: com.nuvio.tv.core.player.TrailerPlayerPool

    @Inject
    lateinit var backgroundTrailerController: com.nuvio.tv.core.player.BackgroundTrailerController

    @Inject
    lateinit var externalPlaybackTracker: com.nuvio.tv.core.player.ExternalPlaybackTracker

    @Inject
    lateinit var partyRepository: PartyRepository

    private val pendingDeepLinkUrl = MutableStateFlow<String?>(null)
    private val pendingLaunchIntent = MutableStateFlow<Intent?>(null)
    /** Started with the Live TV key: straight there, with the last profile. */
    private val pendingLiveTv = MutableStateFlow(false)

    private lateinit var jankStats: JankStats

    /** Activity-level launcher for external video players. Survives all navigation changes. */
    private val externalPlayerLauncher = registerForActivityResult(
        com.nuvio.tv.core.player.ExternalPlayerResultContract()
    ) { result ->
        Log.d("MainActivity", "External player ActivityResult: $result")
        externalPlaybackTracker.onActivityResult(result)
    }

    /** True until the first onResume after onCreate completes. */
    private var isFirstResumeAfterCreate = false

    /** The language this activity was created with; recreate when the active profile's language differs. */
    private var appliedLocaleTag: String = ""

    @OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
    override fun attachBaseContext(newBase: Context) {
        val tag = LocaleCache.localeTag.takeIf { it != LocaleCache.UNSET }
        appliedLocaleTag = tag.orEmpty()

        if (!tag.isNullOrEmpty()) {
            val locale = Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(locale)
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else {
            // Cache not ready yet (very early cold start) — use system locale
            // The IO coroutine in Application.onCreate will finish before any activity
            // is usually created, but if not, we just use system locale until next launch
            super.attachBaseContext(newBase)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Live TV fork: a fresh open of the app (not a rebuild of the same screen), so "Start in
        // Full Screen" runs again even if Android kept the app running in the background.
        if (savedInstanceState == null) com.nuvio.tv.livetv.ui.LiveTvAppOpens.count++
        if (savedInstanceState == null) com.nuvio.tv.core.diagnostics.SafeStart.opened()
        // Live TV fork: start reading the saved channel list and guide as the app opens (before
        // any screen, even the profile picker), so Live TV is ready when you get to it.
        // Switching profile can change the language; recreate so the UI picks it up.
        lifecycleScope.launch {
            com.nuvio.tv.core.profile.ProfileLocale.changes.collect {
                val current = LocaleCache.localeTag.takeIf { it != LocaleCache.UNSET }.orEmpty()
                if (current != appliedLocaleTag) recreate()
            }
        }
        if (!com.nuvio.tv.core.diagnostics.SafeStart.active) lifecycleScope.launch { runCatching { com.nuvio.tv.livetv.startup.LiveTvPreload.start(this@MainActivity) } }
        // Resolve and normalize launcher component entries at startup.
        runCatching { appIconManager.state.value }
        // Navigation sounds: load the chosen sound once, then keep the player's enabled/volume in
        // step with settings. The key handler only ever reads those two fields.
        runCatching {
            com.nuvio.tv.core.sound.UiSoundPlayer.init(this)
            lifecycleScope.launch {
                runCatching {
                    kotlinx.coroutines.flow.combine(
                        layoutPreferenceDataStore.uiSoundsEnabled,
                        layoutPreferenceDataStore.uiSoundChoice,
                        layoutPreferenceDataStore.uiSoundVolume,
                    ) { on, choice, volumePercent -> Triple(on, choice, volumePercent) }
                        .collect { (on, choice, volumePercent) ->
                            com.nuvio.tv.core.sound.UiSoundPlayer.enabled = on
                            com.nuvio.tv.core.sound.UiSoundPlayer.volume = volumePercent / 100f
                            com.nuvio.tv.core.sound.UiSoundPlayer.setSound(
                                this@MainActivity,
                                com.nuvio.tv.core.sound.UiSound.fromId(choice),
                            )
                        }
                }.onFailure { android.util.Log.w("UiSound", "settings observer stopped", it) }
            }
        }.onFailure { android.util.Log.w("UiSound", "couldn't start navigation sounds", it) }
        // Live TV fork: Home drawn (see AppSettled): Sports' first scores round and the Calendar's
        // first look-ups wait for it, so they don't land while Home is still loading.
        runCatching { fullyDrawnReporter.addOnReportDrawnListener { com.nuvio.tv.livetv.startup.AppSettled.markDrawn() } }
        // Create the shared trailer ExoPlayer during the post-draw lull: building it at
        // the first trailer focus used to stall that first frame on the main thread.
        runCatching {
            fullyDrawnReporter.addOnReportDrawnListener {
                lifecycleScope.launch {
                    delay(2_000L)
                    // On small heaps the first actual trailer acquires the pool. Do not
                    // allocate a speculative player while the guide and Home are filling.
                    if (!com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        runCatching { trailerPlayerPool.acquire() }
                    }
                }
            }
        }
        // Live TV fork: "Open the App On" kept where the first screen can read it instantly.
        // Wait for the saved Sports setting before deciding, so a Sports-off device never saves
        // (or briefly picks) a Sports start page from the placeholder default.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                kotlinx.coroutines.flow.combine(
                    liveTvPreferences.settings,
                    sportsSettingsStore.state.map { if (it.loaded) it.settings.showInSidebar else null }
                ) { st, sportsOn -> st to sportsOn }
                    .collect { (st, sportsOn) ->
                        if (sportsOn != null) {
                            com.nuvio.tv.livetv.startup.StartPage.save(this@MainActivity, com.nuvio.tv.livetv.startup.StartPage.routeFor(st, sportsOn))
                        }
                    }
            }
        }
        // Live TV fork: scheduled recordings (sets their alarms; series look for new airings)
        // and the Calendar (your shows' new episodes, for Home and the Calendar page).
        // Both start off the main thread: their graphs used to be constructed inside onCreate.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // An old stick first gets its page, much later the rest.
            if (com.nuvio.tv.core.diagnostics.SafeStart.active) delay(90_000)
            runCatching { liveTvRecordingScheduler.start() }
            if (!com.nuvio.tv.core.diagnostics.SafeStart.active) runCatching {
                com.nuvio.tv.livetv.calendar.CalendarHomeFeed.init(this@MainActivity)
                calendarRepository.start()
            }
        }
        isFirstResumeAfterCreate = true
        window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))

        // Wire the Activity-level launcher to the tracker
        externalPlaybackTracker.activityLauncher = externalPlayerLauncher

        PluginRuntimeHooks.onActivityCreate(this)

        // Extract extras set by the Continue Watching launcher channel preview programs.
        val isFreshLaunch = isFreshLaunchIntent(
            hasSavedInstanceState = savedInstanceState != null,
            intentFlags = intent?.flags ?: 0
        )
        val launchContentId = intent?.getStringExtra("contentId")?.takeIf { isFreshLaunch }
        val launchContentType = intent?.getStringExtra("contentType")
        val launchMode = intent?.getStringExtra("launchMode")
        val launchVideoId = intent?.getStringExtra("videoId")
        val launchName = intent?.getStringExtra("name")
        val launchPoster = intent?.getStringExtra("poster")
        val launchBackdrop = intent?.getStringExtra("backdrop")
        val launchLogo = intent?.getStringExtra("logo")
        val launchSeason = intent?.getIntExtra("season", -1)?.takeIf { it >= 0 }
        val launchEpisode = intent?.getIntExtra("episode", -1)?.takeIf { it >= 0 }
        val launchEpisodeTitle = intent?.getStringExtra("episodeTitle")
        captureDeepLinkIntent(intent)

        val protectLaunch = com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier &&
            (intent?.action == Intent.ACTION_MAIN || intent?.action == null) &&
            intent?.data == null && launchContentId == null && launchVideoId == null &&
            profileManager.startupSplashEnabled.value
        val startupWork = com.nuvio.tv.livetv.startup.startupWork
        if (protectLaunch) {
            startupWork.begin(startupWorkToken)
            lifecycleScope.launch {
                delay(15_000L)
                startupWork.finish(startupWorkToken)
            }
        }

        setContent {
            var hasSelectedProfileThisSession by rememberSaveable { mutableStateOf(false) }
            var startupSession by remember { mutableIntStateOf(0) }
            // One brand reveal per launcher start. Direct playback and deep links keep their fast path.
            var launchAnimationPending by rememberSaveable {
                mutableStateOf((intent?.action == Intent.ACTION_MAIN || intent?.action == null) &&
                    intent?.data == null && launchContentId == null && launchVideoId == null &&
                    profileManager.startupSplashEnabled.value)
            }
            // Triggered immediately on profile click (before system confirms selection).
            var splashTriggered by remember { mutableStateOf(false) }
            var enteringProfile by remember { mutableStateOf<com.nuvio.tv.ui.components.EnteringProfile?>(null) }
            // Overrides splash background with the currently focused profile
            // so the splash matches the profile selection background.
            var focusedSplashColor by remember { mutableStateOf<String?>(null) }
            var focusedSplashBgUrl by remember { mutableStateOf<String?>(null) }
            var focusedSplashCacheKey by remember { mutableStateOf<String?>(null) }
            var focusedSplashTheme by remember { mutableStateOf<AppTheme?>(null) }
            var onboardingCompletedThisSession by remember { mutableStateOf(false) }
            var onboardingProfileSyncInProgress by remember { mutableStateOf(false) }
            val hasSeenAuthQrFlow = remember(appOnboardingDataStore) {
                appOnboardingDataStore.hasSeenAuthQrOnFirstLaunch.map<Boolean, Boolean?> { it }
            }
            val hasSeenAuthQrOnFirstLaunch by hasSeenAuthQrFlow.collectAsState(initial = null)
            val authState by authManager.authState.collectAsState()
            val context = LocalContext.current

            LaunchedEffect(authSessionNoticeDataStore, context) {
                authSessionNoticeDataStore.pendingNotice.collect { notice ->
                    if (notice == StartupAuthNotice.NUVIO) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.auth_notice_nuvio_logged_out),
                            Toast.LENGTH_LONG
                        ).show()
                        authSessionNoticeDataStore.consumeNotice(notice)
                    }
                }
            }

            PartyEffects(partyRepository)

            LaunchedEffect(hasSeenAuthQrOnFirstLaunch, authState) {
                if (hasSeenAuthQrOnFirstLaunch == false && authState is AuthState.FullAccount) {
                    appOnboardingDataStore.setHasSeenAuthQrOnFirstLaunch(true)
                    onboardingCompletedThisSession = true
                }
            }

            val activeProfileId by profileManager.activeProfileId.collectAsState()
            val startupSplashEnabled by profileManager.startupSplashEnabled.collectAsState()
            val startupLoadingState = remember(activeProfileId, startupSession) { StartupLoadingState() }
            val profiles by profileManager.profiles.collectAsState()
            val hasEverSelectedProfile by profileManager.hasEverSelectedProfile.collectAsState()
            val rememberLastProfileEnabled by profileManager.rememberLastProfileEnabled.collectAsState()
            val activeProfile = remember(activeProfileId, profiles) {
                profiles.firstOrNull { it.id == activeProfileId }
            }
            var profilePinStates by remember { mutableStateOf<Map<Int, Boolean>>(emptyMap()) }

            LaunchedEffect(authState, profiles) {
                if (authState is AuthState.FullAccount) {
                    profileSyncService.pullProfileLockStates()
                        .onSuccess { profilePinStates = it }
                        .onFailure { profilePinStates = emptyMap() }
                } else {
                    profilePinStates = emptyMap()
                }
            }

            val activeProfileHasPin = remember(activeProfileId, profilePinStates) {
                profilePinStates[activeProfileId] == true
            }

            var profileSwitchedManually by remember { mutableStateOf(false) }
            val wantsLiveTv by pendingLiveTv.collectAsState()
            val shouldAutoSelectProfile = (rememberLastProfileEnabled || wantsLiveTv) &&
                hasEverSelectedProfile && !activeProfileHasPin &&
                !hasSelectedProfileThisSession && !profileSwitchedManually
            if (shouldAutoSelectProfile && !splashTriggered) {
                splashTriggered = true
                hasSelectedProfileThisSession = true
            }
            LaunchedEffect(shouldAutoSelectProfile) {
                if (shouldAutoSelectProfile) {
                    // Past the first frame, and constructed off the main thread: sync +
                    // background preload are invisible if they land a couple of seconds in.
                    delay(2_000L)
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        if (authManager.authState.value is AuthState.FullAccount) {
                            runCatching { startupSyncService.requestSyncNow() }
                        }
                        // Preload profile background catalog so the splash can show it
                        activeProfile?.profileBackgroundId?.let {
                            runCatching { profileBackgroundRepository.loadSelectedAndPreload(it) }
                        }
                    }
                }
            }

            var avatarCatalog by remember { mutableStateOf(emptyList<com.nuvio.tv.data.remote.supabase.AvatarCatalogItem>()) }
            val avatarMemberAccess by memberAccessRepository.access.collectAsState()
            val hasProfileAvatarAccess = avatarMemberAccess.entitlements
                .includes(CosmeticEntitlement.PROFILE_AVATARS)

            LaunchedEffect(hasProfileAvatarAccess) {
                avatarCatalog = runCatching {
                    avatarRepository.getAvatarCatalog(hasProfileAvatarAccess)
                }
                    .getOrDefault(emptyList())
            }

            val activeProfileAvatarImageUrl = remember(activeProfile, avatarCatalog) {
                activeProfile?.avatarUrl?.takeIf { it.isNotBlank() }
                    ?: activeProfile?.avatarId?.let { avatarRepository.getAvatarImageUrl(it, avatarCatalog) }
            }

            val mainUiPrefsFlow = remember(
                activeProfileId,
                startupSession,
                themeDataStore,
                layoutPreferenceDataStore,
                experienceModeDataStore,
                memberAccessRepository
            ) {
                val activeThemeFlow = combine(
                    themeDataStore.themeSelection,
                    memberAccessRepository.access
                ) { selection, memberAccess ->
                    selection.copy(
                        theme = resolveAppTheme(selection.theme, memberAccess.entitlements),
                        customColors = resolveCustomThemeColors(selection.customColors, memberAccess.tier)
                    ) to memberAccess
                }
                // Group flows into two batches to reduce intermediate flow allocations.
                // Each batch uses a single combine() instead of chaining .combine() calls,
                // which avoids N intermediate flow objects and redundant emissions on startup.
                val themeAndExperienceFlow = combine(
                    activeThemeFlow,
                    themeDataStore.selectedFont,
                    themeDataStore.amoledMode,
                    themeDataStore.amoledSurfacesMode,
                    experienceModeDataStore.mode,
                ) { themeAndAccess, font, amoledMode, amoledSurfacesMode, experienceMode ->
                    MainUiPrefs(
                        theme = themeAndAccess.first.theme ?: AppTheme.WHITE,
                        customThemeColors = themeAndAccess.first.customColors,
                        memberAccess = themeAndAccess.second,
                        font = font,
                        amoledMode = amoledMode,
                        amoledSurfacesMode = amoledSurfacesMode,
                        experienceMode = experienceMode,
                        experienceModeLoaded = true,
                    )
                }
                val layoutAndFeaturesFlow = combine(
                    layoutPreferenceDataStore.hasChosenLayout,
                    layoutPreferenceDataStore.sidebarCollapsedByDefault,
                    layoutPreferenceDataStore.modernSidebarEnabled,
                    layoutPreferenceDataStore.modernSidebarBlurEnabled,
                    layoutPreferenceDataStore.discoverLocation,
                ) { hasChosenLayout, sidebarCollapsed, modernSidebarEnabled, modernSidebarBlurPref, discoverLocation ->
                    MainUiPrefs(
                        hasChosenLayout = hasChosenLayout,
                        sidebarCollapsed = sidebarCollapsed,
                        modernSidebarEnabled = modernSidebarEnabled,
                        modernSidebarBlurPref = modernSidebarBlurPref,
                        discoverLocation = discoverLocation,
                    )
                }
                val extraFeaturesFlow = combine(
                    experienceModeDataStore.addonSetupSkipped,
                    layoutPreferenceDataStore.smoothBringIntoViewEnabled,
                    layoutPreferenceDataStore.fastHorizontalNavigationEnabled,
                    layoutPreferenceDataStore.composeHighlighterEnabled,
                ) { addonSetupSkipped, smoothBringIntoView, fastHorizontalNav, composeHighlighter ->
                    MainUiPrefs(
                        addonSetupSkipped = addonSetupSkipped,
                        smoothBringIntoViewEnabled = smoothBringIntoView,
                        fastHorizontalNavigationEnabled = fastHorizontalNav,
                        composeHighlighterEnabled = composeHighlighter,
                    )
                }
                val landscapePrefsFlow = combine(
                    layoutPreferenceDataStore.modernLandscapePostersEnabled,
                    layoutPreferenceDataStore.alwaysShowLandscapeClearlogo
                ) { landscape, backdropWithLogo -> landscape to backdropWithLogo }

                combine(
                    themeAndExperienceFlow,
                    layoutAndFeaturesFlow,
                    extraFeaturesFlow,
                    layoutPreferenceDataStore.cardDepthStyle,
                    landscapePrefsFlow
                ) { themePrefs, layoutPrefs, extraPrefs, cardDepthStyle, (landscapePosterMode, alwaysBackdropWithLogo) ->
                    themePrefs.copy(
                        hasChosenLayout = layoutPrefs.hasChosenLayout,
                        sidebarCollapsed = layoutPrefs.sidebarCollapsed,
                        modernSidebarEnabled = layoutPrefs.modernSidebarEnabled,
                        modernSidebarBlurPref = layoutPrefs.modernSidebarBlurPref,
                        discoverLocation = layoutPrefs.discoverLocation,
                        addonSetupSkipped = extraPrefs.addonSetupSkipped,
                        smoothBringIntoViewEnabled = extraPrefs.smoothBringIntoViewEnabled,
                        fastHorizontalNavigationEnabled = extraPrefs.fastHorizontalNavigationEnabled,
                        composeHighlighterEnabled = extraPrefs.composeHighlighterEnabled,
                        cardDepthStyle = cardDepthStyle,
                        landscapePosterMode = landscapePosterMode,
                        alwaysBackdropWithLogo = alwaysBackdropWithLogo
                    )
                }
            }
            // Last session's gate values, persisted whenever the real flows emit. The
            // prefs combine below took seconds to apply on a slow box even after every
            // value had arrived, holding the splash the whole time; seeding the gate
            // from the snapshot opens it on the first frame, and the flows correct it
            // moments later (usually to identical values, so nothing visibly changes).
            val snapshotSharedPrefs = remember { context.getSharedPreferences("main_ui_prefs_snapshot", Context.MODE_PRIVATE) }
            val snapshotHasChosenLayout = remember(snapshotSharedPrefs) {
                // A snapshot value of the wrong type (corrupt prefs, older build writing
                // differently) must seed defaults, never crash first composition.
                runCatching {
                    if (snapshotSharedPrefs.contains("hasChosenLayout")) {
                        snapshotSharedPrefs.getBoolean("hasChosenLayout", false)
                    } else {
                        null
                    }
                }.getOrNull()
            }
            val snapshotExperienceModeLoaded = remember(snapshotSharedPrefs) {
                runCatching {
                    snapshotSharedPrefs.getBoolean("experienceModeLoaded", false)
                }.getOrDefault(false)
            }
            val snapshotExperienceMode = remember(snapshotSharedPrefs) {
                runCatching {
                    snapshotSharedPrefs.getString("experienceMode", null)?.let { ExperienceMode.valueOf(it) }
                }.getOrNull()
            }
            val snapshotAddonSetupSkipped = remember(snapshotSharedPrefs) {
                runCatching {
                    snapshotSharedPrefs.getBoolean("addonSetupSkipped", false)
                }.getOrDefault(false)
            }
            val snapshotAddonsKnown = remember(snapshotSharedPrefs) {
                runCatching {
                    snapshotSharedPrefs.getBoolean("addonsKnown", false)
                }.getOrDefault(false)
            }
            val mainUiPrefs by key(activeProfileId, startupSession) {
                mainUiPrefsFlow.collectAsState(
                    initial = MainUiPrefs(
                        hasChosenLayout = snapshotHasChosenLayout,
                        experienceModeLoaded = snapshotExperienceModeLoaded,
                        experienceMode = snapshotExperienceMode,
                        addonSetupSkipped = snapshotAddonSetupSkipped
                    )
                )
            }
            val installedAddons by key(activeProfileId, startupSession) {
                remember(addonRepository) {
                    addonRepository.getInstalledAddons()
                }.collectAsState(initial = if (snapshotAddonsKnown) emptyList() else null)
            }
            LaunchedEffect(
                mainUiPrefs.hasChosenLayout, mainUiPrefs.experienceModeLoaded,
                mainUiPrefs.experienceMode, mainUiPrefs.addonSetupSkipped
            ) {
                if (mainUiPrefs.hasChosenLayout != null && mainUiPrefs.experienceModeLoaded) {
                    snapshotSharedPrefs.edit()
                        .putBoolean("hasChosenLayout", mainUiPrefs.hasChosenLayout == true)
                        .putBoolean("experienceModeLoaded", true)
                        .putString("experienceMode", mainUiPrefs.experienceMode?.name)
                        .putBoolean("addonSetupSkipped", mainUiPrefs.addonSetupSkipped)
                        .apply()
                }
            }
            LaunchedEffect(installedAddons) {
                if (installedAddons != null) {
                    snapshotSharedPrefs.edit().putBoolean("addonsKnown", true).apply()
                }
            }
            val discoverLocation = mainUiPrefs.discoverLocation

            NuvioTheme(
                appTheme = mainUiPrefs.theme,
                customThemeColors = mainUiPrefs.customThemeColors,
                appFont = mainUiPrefs.font,
                amoledMode = mainUiPrefs.amoledMode,
                amoledSurfacesMode = mainUiPrefs.amoledSurfacesMode
            ) {
                val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
                val bringIntoViewSpec = if (mainUiPrefs.smoothBringIntoViewEnabled) {
                    NuvioScrollDefaults.smoothScrollSpec
                } else {
                    defaultBringIntoViewSpec
                }
                val systemDensity = LocalDensity.current
                val clampedFontScaleDensity = remember(systemDensity) {
                    Density(
                        density = systemDensity.density,
                        fontScale = systemDensity.fontScale.coerceAtMost(MAX_SUPPORTED_FONT_SCALE)
                    )
                }
                val highlighterEnabled = BuildConfig.IS_DEBUG_BUILD && mainUiPrefs.composeHighlighterEnabled
                com.nuvio.tv.ui.util.RecompositionHighlighterFlag.enabled = highlighterEnabled
                val profileBgSelection = resolveProfileBackgroundSelection(
                    profile = activeProfile,
                    entitlements = mainUiPrefs.memberAccess.entitlements
                )
                val profileBgCatalog by profileBackgroundRepository.catalog.collectAsState()
                // Cache splash background in SharedPreferences so the splash
                // can show the correct background on cold start when
                // "remember last profile" skips the profile selection screen.
                val splashPrefs = remember {
                    context.getSharedPreferences("startup_splash", android.content.Context.MODE_PRIVATE)
                }
                val splashPreferencesReady = mainUiPrefs.hasChosenLayout != null && mainUiPrefs.experienceModeLoaded
                val splashBackground = remember(
                    profileBgSelection, profileBgCatalog, activeProfile, activeProfileId,
                    focusedSplashColor, focusedSplashBgUrl, focusedSplashCacheKey,
                    focusedSplashTheme, splashPreferencesReady, mainUiPrefs.theme
                ) {
                    val bgUrl = when (profileBgSelection) {
                        is ProfileBackgroundSelection.Custom -> profileBgSelection.url
                        is ProfileBackgroundSelection.Catalog -> {
                            profileBgCatalog.firstOrNull { it.id == profileBgSelection.id }
                                ?.imageFile?.toURI()?.toString()
                        }
                        else -> null
                    }
                    val colorHex = activeProfile?.avatarColorHex
                    // Only overwrite bg_url when we have a real value or when
                    // we know the profile has no background at all.
                    if (splashPreferencesReady && colorHex != null) {
                        splashPrefs.edit().putString("color_$activeProfileId", colorHex).apply()
                    }
                    if (splashPreferencesReady && bgUrl != null) {
                        splashPrefs.edit()
                            .putString("bg_url_$activeProfileId", bgUrl)
                            .apply()
                    } else if (splashPreferencesReady && profileBgSelection == null && activeProfile != null) {
                        splashPrefs.edit()
                            .remove("bg_url_$activeProfileId")
                            .apply()
                    }
                    val activeTheme = mainUiPrefs.theme
                    if (splashPreferencesReady && activeTheme != AppTheme.WHITE) {
                        splashPrefs.edit().putString("theme_$activeProfileId", activeTheme.name).apply()
                    } else if (splashPreferencesReady) {
                        splashPrefs.edit().remove("theme_$activeProfileId").apply()
                    }
                    // Fall back to cached values only on cold start (no focused override)
                    val hasFocusedOverride = focusedSplashColor != null
                    val fallbackColor = if (colorHex == null && !hasFocusedOverride) splashPrefs.getString("color_$activeProfileId", null) else null
                    val fallbackBg = if (
                        bgUrl == null && !hasFocusedOverride && (!splashPreferencesReady || profileBgSelection != null)
                    ) splashPrefs.getString("bg_url_$activeProfileId", null) else null
                    val resolvedBgUrl = if (hasFocusedOverride) focusedSplashBgUrl else (bgUrl ?: fallbackBg)
                    val skipGradient = !hasFocusedOverride && resolvedBgUrl == null &&
                        profileBgSelection is ProfileBackgroundSelection.Catalog
                    // Resolve branded logo: focused theme (profile screen) > active theme > cached theme > default
                    val resolvedTheme = focusedSplashTheme
                        ?: activeTheme.takeIf { splashPreferencesReady }
                        ?: splashPrefs.getString("theme_$activeProfileId", null)
                            ?.let { name -> AppTheme.entries.firstOrNull { it.name == name } }
                        ?: AppTheme.WHITE
                    SplashBackground(
                        profileColorHex = if (hasFocusedOverride) focusedSplashColor else (colorHex ?: fallbackColor),
                        backgroundUrl = resolvedBgUrl,
                        backgroundCacheKey = if (hasFocusedOverride) focusedSplashCacheKey else when (profileBgSelection) {
                            is ProfileBackgroundSelection.Catalog -> profileBgCatalog
                                .firstOrNull { it.id == profileBgSelection.id }
                                ?.let { "profile-background-${it.id}-v${it.assetVersion}" }
                            is ProfileBackgroundSelection.Custom -> "custom-profile-background-${profileBgSelection.url}"
                            null -> null
                        },
                        skipGradient = skipGradient,
                        brandWordmarkRes = resolvedTheme.brandWordmarkResource
                    )
                }
                CompositionLocalProvider(
                    LocalDensity provides clampedFontScaleDensity,
                    LocalBringIntoViewSpec provides bringIntoViewSpec,
                    LocalFastHorizontalNavigationEnabled provides mainUiPrefs.fastHorizontalNavigationEnabled,
                    LocalRecompositionHighlighterEnabled provides highlighterEnabled,
                    LocalCardDepthStyle provides mainUiPrefs.cardDepthStyle,
                    LocalLandscapePosterMode provides mainUiPrefs.landscapePosterMode,
                    LocalAlwaysBackdropWithLogo provides mainUiPrefs.alwaysBackdropWithLogo,
                    LocalMemberAccess provides mainUiPrefs.memberAccess,
                    LocalAmbientIdleController provides ambientIdleController,
                    com.nuvio.tv.core.player.LocalTrailerPlayerPool provides trailerPlayerPool,
                    com.nuvio.tv.core.player.LocalBackgroundTrailerController provides backgroundTrailerController,
                    LocalSplashBackground provides splashBackground,
                    LocalStartupLoadingState provides startupLoadingState,
                    LocalStartupSplashEnabled provides startupSplashEnabled,
                    com.nuvio.tv.ui.components.LocalIntroPending provides launchAnimationPending
                ) {
                val transparentPlayerBackdrop = PlayerWindowBackdrop.isTransparentRequested
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape,
                    colors = SurfaceDefaults.colors(
                        containerColor = if (transparentPlayerBackdrop) {
                            Color.Transparent
                        } else {
                            NuvioTheme.colors.Background
                        },
                        contentColor = contentColorFor(NuvioTheme.colors.Background)
                    )
                ) {
                    // Wrap everything in a Box. This prevents any black flash between
                    // profile selection and the home content
                    Box(modifier = Modifier.fillMaxSize()) {

                    var startupDestination = StartupDestination.Loading
                    val reducedSplashMotion = remember { com.nuvio.tv.ui.components.splashReducedMotionOn(context) }
                    val windowIntro = remember {
                        com.nuvio.tv.ui.components.windowIntro(
                            android.os.Build.VERSION.SDK_INT, com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
                        )
                    }
                    // Keep the profile/auth state and splash outside this gate. Loading still
                    // owns the final logo when the navigation tree starts building underneath.
                    val deferContent = com.nuvio.tv.ui.components.deferLaunchContent(
                        windowIntro, startupSplashEnabled, launchAnimationPending, reducedSplashMotion
                    )
                    val surfaceContentReady = !deferContent && hasSeenAuthQrOnFirstLaunch != null &&
                        authState !is AuthState.Loading

                    if (!surfaceContentReady) {
                        // Still loading auth state; nothing to show yet.
                    } else if (
                        hasSeenAuthQrOnFirstLaunch == false &&
                        authState !is AuthState.FullAccount &&
                        !onboardingCompletedThisSession
                    ) {
                        startupDestination = StartupDestination.Setup
                        AuthQrSignInScreen(
                            onBackPress = { finish() },
                            onContinue = {
                                lifecycleScope.launch {
                                    val shouldRunRemoteOnboardingSync =
                                        authManager.authState.value is AuthState.FullAccount

                                    if (shouldRunRemoteOnboardingSync) {
                                        if (onboardingProfileSyncInProgress) return@launch
                                        onboardingProfileSyncInProgress = true
                                        val maxAttempts = 3
                                        var synced = false
                                        for (attempt in 0 until maxAttempts) {
                                            val result = profileSyncService.pullFromRemote()
                                            if (result.isSuccess) {
                                                synced = true
                                                break
                                            }
                                            if (attempt < maxAttempts - 1) {
                                                delay(1_000)
                                            }
                                        }
                                        if (!synced) {
                                            android.util.Log.w(
                                                "MainActivity",
                                                "Onboarding profile sync failed after retries; continuing"
                                            )
                                        }
                                    }
                                    appOnboardingDataStore.setHasSeenAuthQrOnFirstLaunch(true)
                                    onboardingCompletedThisSession = true
                                    onboardingProfileSyncInProgress = false
                                }
                                if (authManager.authState.value is AuthState.FullAccount) {
                                    startupSyncService.requestSyncNow()
                                }
                            }
                        )
                    } else {

                    val shouldShowProfileSelection =
                        !hasSelectedProfileThisSession && (profiles.size > 1 || activeProfileHasPin)

                    if (shouldShowProfileSelection) {
                        startupDestination = if (splashTriggered) StartupDestination.Loading else StartupDestination.ProfileSelection
                        // From Home the page comes up out of the dark instead of cutting in.
                        val pageLight = remember { androidx.compose.animation.core.Animatable(if (profileSwitchedManually && !reducedSplashMotion) 0f else 1f) }
                        LaunchedEffect(Unit) { pageLight.animateTo(1f, androidx.compose.animation.core.tween(280)) }
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = pageLight.value }) {
                        ProfileSelectionScreen(
                            onProfileClicked = {
                                splashTriggered = true
                            },
                            onProfileChosen = { chosen, imageUrl ->
                                enteringProfile = com.nuvio.tv.ui.components.EnteringProfile(chosen.name, chosen.avatarColorHex, imageUrl)
                            },
                            onProfileSelectionFailed = {
                                splashTriggered = false
                            },
                            onProfileFocusChanged = { colorHex, bgUrl, cacheKey ->
                                if (!splashTriggered) {
                                    focusedSplashColor = colorHex
                                    focusedSplashBgUrl = bgUrl
                                    focusedSplashCacheKey = cacheKey
                                }
                            },
                            onProfileThemeFocused = { theme ->
                                if (!splashTriggered) {
                                    focusedSplashTheme = theme
                                }
                            },
                            onProfileSelected = {
                                hasSelectedProfileThisSession = true
                                if (authManager.authState.value is AuthState.FullAccount) {
                                    startupSyncService.requestSyncNow()
                                }
                            }
                        )
                        }
                    } else {

                    val layoutChosen = mainUiPrefs.hasChosenLayout
                    val prefsLoading = layoutChosen == null || !mainUiPrefs.experienceModeLoaded || installedAddons == null
                    if (!prefsLoading) {
                    val effectiveExperienceMode = mainUiPrefs.experienceMode
                        ?: if (layoutChosen) ExperienceMode.ADVANCED else null
                    val needsExperienceSelection = effectiveExperienceMode == null
                    val needsEssentialAddonSetup =
                        effectiveExperienceMode == ExperienceMode.ESSENTIAL &&
                            installedAddons.orEmpty().isEmpty() &&
                            !mainUiPrefs.addonSetupSkipped
                    val pendingDeepLink by pendingDeepLinkUrl.collectAsState()

                    LaunchedEffect(pendingDeepLink) {
                        val url = pendingDeepLink ?: return@LaunchedEffect
                        val deepLink = DeepLinkParser.parse(url)
                        if (deepLink is AppDeepLink.AddonInstall && (needsEssentialAddonSetup || !layoutChosen)) {
                            Toast.makeText(context, context.getString(R.string.addon_installing), Toast.LENGTH_SHORT).show()
                            val installResult = deepLinkHandler.installAddon(deepLink.manifestUrl)
                            if (pendingDeepLinkUrl.value == url) {
                                pendingDeepLinkUrl.value = null
                            }
                            if (installResult !is DeepLinkInstallResult.ConsentRequired) {
                                Toast.makeText(context, installResult.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }

                    val pendingTrackingInstall by trackingAddonConsentController.pending.collectAsState()
                    pendingTrackingInstall?.let { pending ->
                        TrackingAddonConsentDialog(
                            addonName = pending.addon.displayName.ifBlank { pending.addon.baseUrl },
                            onInstall = {
                                lifecycleScope.launch {
                                    val installed = trackingAddonConsentController.install() ?: return@launch
                                    Toast.makeText(
                                        context,
                                        context.getString(
                                            R.string.addon_install_success,
                                            installed.displayName.ifBlank { installed.baseUrl }
                                        ),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            onDismiss = trackingAddonConsentController::dismiss
                        )
                    }

                    if (needsEssentialAddonSetup) {
                        startupDestination = StartupDestination.Setup
                        EssentialAddonSetupScreen(
                            onSkip = {
                                lifecycleScope.launch {
                                    experienceModeDataStore.setAddonSetupSkipped(true)
                                }
                            }
                        )
                    } else {
                    val sidebarCollapsed = mainUiPrefs.sidebarCollapsed
                    val modernSidebarEnabled = mainUiPrefs.modernSidebarEnabled
                    val modernSidebarBlurEnabled =
                        mainUiPrefs.modernSidebarBlurPref && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                    // Live TV fork: the modern sidebar is hidden until opened now, and there is no
                    // floating pill, so keep the built-in page headers (they were hidden for the pill).
                    val hideBuiltInHeadersForFloatingPill = false

                    // Live TV fork: "Open the App On": that page is the first screen, in place of
                    // Home (read once, so the first screen never changes underneath).
                    val openOnRoute = remember { com.nuvio.tv.livetv.startup.StartPage.cachedRoute(this@MainActivity) }
                    val startDestination = when {
                        needsExperienceSelection -> Screen.ExperienceModeSelection.route
                        layoutChosen -> openOnRoute ?: Screen.Home.route
                        else -> Screen.LayoutSelection.route
                    }
                    val navController = rememberNavController()
                    val navViewModelStoreOwner = rememberNavSessionViewModelStoreOwner(navController)
                    var optimisticRoute by remember { mutableStateOf<String?>(null) }
                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val actualRoute = navBackStackEntry?.destination?.route
                    val currentRoute = optimisticRoute ?: actualRoute
                    startupDestination = startupDestinationForRoute(actualRoute ?: startDestination)

                    LaunchedEffect(actualRoute) {
                        optimisticRoute = null
                        ambientIdleController.onInteraction()
                    }

                    // The player and home are routes inside this activity, so leaving the
                    // player or returning home never reaches onResume. Ask for the same
                    // throttled watch state pull a foreground return gets.
                    LaunchedEffect(navController) {
                        var previousRoute: String? = null
                        navController.currentBackStackEntryFlow.collect { entry ->
                            val route = entry.destination.route
                            if (route == previousRoute) return@collect
                            val leftPlayer = previousRoute == Screen.Player.route
                            val returnedHome = previousRoute != null && route == Screen.Home.route
                            if (leftPlayer || returnedHome) {
                                startupSyncService.requestNavigationSync()
                            }
                            previousRoute = route
                        }
                    }

                    // Auto-play next episode for EXTERNAL players: the tracker resolves the
                    // next episode and we navigate into the same Screen.Stream auto-play route
                    // the internal onPlaybackEnded path uses. Collected from the root composable
                    // so it survives StreamScreen's self-pop and a process kill (metadata is
                    // recovered from disk and the event replayed).
                    LaunchedEffect(navController) {
                        externalPlaybackTracker.autoPlayNext.collect { next ->
                            if (!externalPlaybackTracker.claimAutoPlayNextNavigation(next)) {
                                return@collect
                            }
                            Log.d(
                                "MainActivity",
                                "autoPlayNext received: S${next.nextSeason}E${next.nextEpisode} " +
                                    "videoId=${next.nextVideoId}; navigating to Stream"
                            )
                            navController.navigate(
                                Screen.Stream.createRoute(
                                    videoId = next.nextVideoId,
                                    contentType = next.contentType,
                                    title = next.contentName,
                                    poster = next.poster,
                                    backdrop = next.backdrop,
                                    logo = next.logo,
                                    season = next.nextSeason,
                                    episode = next.nextEpisode,
                                    year = next.year,
                                    contentId = next.contentId,
                                    contentName = next.contentName,
                                    returnToDetailOnBack = next.contentType.equals("series", ignoreCase = true),
                                    profileId = next.profileId
                                )
                            ) {
                                // Replace any lingering Stream screen (e.g. the previous
                                // episode's, restored from the backstack after a process restart).
                                popUpTo(Screen.Stream.route) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }

                    // Navigate to content when launched from the Continue Watching channel row.
                    LaunchedEffect(navController) {
                        if (launchContentId != null && launchContentType != null && layoutChosen) {
                            if (launchMode == "stream" && launchVideoId != null && launchName != null) {
                                navController.navigate(
                                    Screen.Stream.createRoute(
                                        videoId = launchVideoId,
                                        contentType = launchContentType,
                                        title = launchName,
                                        poster = launchPoster,
                                        backdrop = launchBackdrop,
                                        logo = launchLogo,
                                        season = launchSeason,
                                        episode = launchEpisode,
                                        episodeName = launchEpisodeTitle,
                                        contentId = launchContentId,
                                        contentName = launchName,
                                        returnToDetailOnBack = launchContentType.equals("series", ignoreCase = true),
                                        returnToHomeOnBack = true
                                    )
                                )
                            } else {
                                navController.navigate(
                                    Screen.Detail.createRoute(
                                        itemId = launchContentId,
                                        itemType = launchContentType
                                    )
                                )
                            }
                        }
                    }

                    LaunchedEffect(navController, layoutChosen, wantsLiveTv) {
                        if (!layoutChosen || !wantsLiveTv) return@LaunchedEffect
                        pendingLiveTv.value = false
                        if (navController.currentDestination?.route != Screen.LiveTv.route) {
                            navController.navigate(Screen.LiveTv.route) { launchSingleTop = true }
                        }
                    }

                    val pendingLaunch by pendingLaunchIntent.collectAsState()
                    LaunchedEffect(navController, layoutChosen, pendingLaunch) {
                        val intent = pendingLaunch ?: return@LaunchedEffect
                        if (!layoutChosen) return@LaunchedEffect
                        pendingLaunchIntent.value = null
                        val contentId = intent.getStringExtra("contentId") ?: return@LaunchedEffect
                        val contentType = intent.getStringExtra("contentType") ?: return@LaunchedEffect
                        val videoId = intent.getStringExtra("videoId")
                        val name = intent.getStringExtra("name")
                        if (videoId != null && name != null) {
                            navController.navigate(
                                Screen.Stream.createRoute(
                                    videoId = videoId,
                                    contentType = contentType,
                                    title = name,
                                    poster = intent.getStringExtra("poster"),
                                    backdrop = intent.getStringExtra("backdrop"),
                                    logo = intent.getStringExtra("logo"),
                                    season = intent.getIntExtra("season", -1).takeIf { it >= 0 },
                                    episode = intent.getIntExtra("episode", -1).takeIf { it >= 0 },
                                    episodeName = intent.getStringExtra("episodeTitle"),
                                    contentId = contentId,
                                    contentName = name,
                                    returnToDetailOnBack = contentType.equals("series", ignoreCase = true),
                                    returnToHomeOnBack = true
                                )
                            )
                        } else {
                            navController.navigate(
                                Screen.Detail.createRoute(
                                    itemId = contentId,
                                    itemType = contentType
                                )
                            )
                        }
                    }

                    LaunchedEffect(navController, layoutChosen, pendingDeepLink) {
                        val url = pendingDeepLink ?: return@LaunchedEffect
                        if (!layoutChosen) return@LaunchedEffect
                        // Live TV fork: a launcher row's channel or game.
                        if (url.startsWith("nuvio://livetv")) {
                            pendingDeepLinkUrl.value = null
                            runCatching { com.nuvio.tv.livetv.home.LiveTvLauncherRows.open(context, navController, url) }
                            return@LaunchedEffect
                        }
                        when (val deepLink = DeepLinkParser.parse(url)) {
                            is AppDeepLink.Meta -> {
                                pendingDeepLinkUrl.value = null
                                navController.navigate(
                                    Screen.Detail.createRoute(
                                        itemId = deepLink.id,
                                        itemType = deepLink.type
                                    )
                                ) {
                                    launchSingleTop = true
                                }
                            }
                            is AppDeepLink.Party -> {
                                pendingDeepLinkUrl.value = null
                                navController.navigate(Screen.WatchParty.createRoute(deepLink.code)) {
                                    launchSingleTop = true
                                }
                            }
                            is AppDeepLink.AddonInstall -> {
                                navController.navigate(Screen.AddonManager.route) {
                                    launchSingleTop = true
                                }
                                Toast.makeText(context, context.getString(R.string.addon_installing), Toast.LENGTH_SHORT).show()
                                val installResult = deepLinkHandler.installAddon(deepLink.manifestUrl)
                                if (pendingDeepLinkUrl.value == url) {
                                    pendingDeepLinkUrl.value = null
                                }
                                if (installResult !is DeepLinkInstallResult.ConsentRequired) {
                                    Toast.makeText(context, installResult.message, Toast.LENGTH_LONG).show()
                                }
                            }
                            null -> {
                                pendingDeepLinkUrl.value = null
                            }
                        }
                    }

                    val view = LocalView.current
                    LaunchedEffect(currentRoute) {
                        val holder = PerformanceMetricsState.getHolderForHierarchy(view)
                        if (currentRoute != null) {
                            holder.state?.putState("Screen", currentRoute)
                        }
                    }

                    LaunchedEffect(discoverLocation, currentRoute) {
                        if (discoverLocation == null) return@LaunchedEffect
                        val onDiscoverRoute = currentRoute == Screen.Discover.route ||
                            currentRoute?.startsWith("${Screen.Discover.route}/") == true
                        if (discoverLocation == DiscoverLocation.OFF && onDiscoverRoute) {
                            navController.navigate(Screen.Home.route) {
                                popUpTo(navController.graph.startDestinationId) { saveState = false }
                                launchSingleTop = true
                            }
                        }
                    }

                    val liveTvSettingsFlow = remember { liveTvPreferences.settings }
                    val liveTvSettingsNow = liveTvSettingsFlow
                        .collectAsState(initial = com.nuvio.tv.livetv.model.LiveTvSettings())
                        .value
                    val liveTvInSidebar = liveTvSettingsNow.showInSidebar
                    // Sidebar badges (On Demand/recordings/sports/calendar visibility) read
                    // lazily-built repositories; collecting them in the first frame used to
                    // construct those graphs inside the splash window. They switch on just
                    // after it — the menu items simply appear a moment later.
                    val badgesReady = remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        delay(800L)
                        // Build the lazy graphs here, on IO: first touching them during
                        // composition (when the gate flips) stalled the main thread.
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { onDemandRepository }
                            runCatching { liveTvRecorder }
                            runCatching { liveTvRecordingScheduler }
                            runCatching {
                                // Preload the Sports graph on IO only while Sports is really on.
                                // When it is off, nothing Sports-related is constructed at startup.
                                val state = sportsSettingsStore.state.first { it.loaded }
                                if (state.settings.showInSidebar || state.settings.scoringAlerts) sportsRepository
                            }
                            runCatching { calendarRepository }
                        }
                        badgesReady.value = true
                    }
                    // Live TV fork: On Demand shows in the menu only when a provider's movies or
                    // series are imported.
                    val onDemandHasContent = if (badgesReady.value) {
                        remember { onDemandRepository.also { it.start() }.hasContent }.collectAsState().value
                    } else {
                        false
                    }
                    val onDemandInSidebar = onDemandHasContent && liveTvSettingsNow.onDemandEnabled && liveTvSettingsNow.onDemandInSidebar
                    // Live TV fork: Recordings, in the menu once anything is recorded or set to record
                    // (switched off in Settings → Menu & Features it only leaves the menu: recording
                    // still works, and it's always in Live TV by the guide's ⚙).
                    val allRecordings = if (badgesReady.value) {
                        liveTvRecorder.recordings.collectAsState().value
                    } else {
                        emptyList()
                    }
                    val recordingNow = allRecordings.any {
                        it.status == com.nuvio.tv.livetv.record.RecordingStatus.RECORDING
                    }
                    // Always read both lists: reading them only when the switches above are on made
                    // the screen under the menu rebuild (Settings lost its place) when one changed.
                    val hasSchedules = if (badgesReady.value) {
                        liveTvRecordingScheduler.schedules.collectAsState().value.isNotEmpty()
                    } else {
                        false
                    }
                    val hasSeries = if (badgesReady.value) {
                        liveTvRecordingScheduler.series.collectAsState().value.isNotEmpty()
                    } else {
                        false
                    }
                    val recordingsInSidebar = liveTvSettingsNow.recordingsInSidebar && liveTvInSidebar &&
                        (allRecordings.isNotEmpty() || hasSchedules || hasSeries)
                    // Opened from the guide's ● button, Back goes back to the guide; from the menu it's a menu page.
                    val recordingsFromGuide = currentRoute == Screen.Recordings.route &&
                        navController.previousBackStackEntry?.destination?.route == Screen.LiveTv.route
                    // Live TV fork: the Sports page (on unless switched off in Settings → Menu & Features).
                    val sportsInSidebar = if (badgesReady.value) {
                        sportsSettingsStore.showInSidebar.collectAsState().value
                    } else {
                        false
                    }
                    // Live TV fork: the Calendar shows in the menu once a show's bell is rung (or
                    // when switched on in Settings → Menu & Features).
                    val calendarFollowCount = if (badgesReady.value) {
                        calendarRepository.follows.collectAsState().value.size
                    } else {
                        0
                    }
                    val calendarOff = com.nuvio.tv.livetv.calendar.SideMenuPages.CALENDAR in
                        com.nuvio.tv.livetv.calendar.SideMenuPages.hidden(liveTvSettingsNow.sideMenuHidden)
                    // ...or once your shows (watch history, Library) have episodes on it.
                    val calendarHasShows = if (badgesReady.value) {
                        calendarRepository.hasShows.collectAsState().value
                    } else {
                        false
                    }
                    val calendarInSidebar = !calendarOff && (calendarFollowCount > 0 || calendarHasShows || liveTvSettingsNow.calendarInMenu)
                    // Live TV fork: Home can be taken off the menu once the app opens on another page.
                    // Anything that would go back to Home then goes to that page instead.
                    val startRouteNow = com.nuvio.tv.livetv.startup.StartPage.routeFor(liveTvSettingsNow, sportsInSidebar)
                    val homeHidden = startRouteNow != null && com.nuvio.tv.livetv.calendar.SideMenuPages.HOME in
                        com.nuvio.tv.livetv.calendar.SideMenuPages.hidden(liveTvSettingsNow.sideMenuHidden)
                    // The start page is applied once, by startDestination. Do not redirect every
                    // later visit to Home back to it: Back from a menu page must be able to reach
                    // the menu/Home instead of snapping to the startup page again.
                    // Live TV fork: the menu's order and the pages taken off it (Settings → Menu & Features).
                    val sideMenuOrder = liveTvSettingsNow.sideMenuOrder
                    val sideMenuHidden = liveTvSettingsNow.sideMenuHidden
                    val sideMenuLine = liveTvSettingsNow.sideMenuLine
                    // (The Live TV sub-list is gone: every page is in the one menu again. These stay
                    // so the menus' wiring is unchanged; nothing opens a sub-list any more.)
                    val menuScope = androidx.compose.runtime.rememberCoroutineScope()
                    var liveTvGroupOpen by remember { mutableStateOf(false) }
                    var sidebarOpenNow by remember { mutableStateOf(false) }
                    val rootRoutes = remember(discoverLocation, liveTvInSidebar, onDemandInSidebar, recordingsFromGuide) {
                        buildSet {
                            add(Screen.Home.route)
                            if (!recordingsFromGuide) add(Screen.Recordings.route)
                            if (liveTvInSidebar) add(Screen.LiveTv.route)
                            // Live TV fork: On Demand is always a menu page (Back opens the menu
                            // first, like every other page), even while its catalog is being
                            // checked or updated; only its menu entry depends on having content.
                            add(Screen.OnDemand.route)
                            add(Screen.Sports.route)
                            add(Screen.YouTube.route)
                            add(Screen.Music.route)
                            add(Screen.Games.route)
                            add(Screen.MyTv.route)
                            add(Screen.Calendar.route)
                            add(Screen.Search.route)
                            add(Screen.Library.route)
                            add(Screen.Settings.route)
                            // Curio opens the side menu on Back, like the other sections, and its next Back exits.
                            add(Screen.Curio.route)
                            if (discoverLocation == DiscoverLocation.IN_SIDEBAR) {
                                add(Screen.Discover.route)
                            }
                        }
                    }

                    val strNavHome = stringResource(R.string.nav_home)
                    val strNavDiscover = stringResource(R.string.nav_discover)
                    val strNavSearch = stringResource(R.string.nav_search)
                    val strNavLibrary = stringResource(R.string.nav_library)
                    val strNavMusic = stringResource(R.string.music_nav_label)
                    val strNavSettings = stringResource(R.string.nav_settings)
                    // Live TV fork: Home first and Settings at the bottom; the pages between in the
                    // order set in Settings → Menu & Features, with a thin line above Live TV's own pages.
                    val menuAtTop = com.nuvio.tv.ui.components.MenuPlace.atTop(this@MainActivity)
                    val strClock = stringResource(R.string.clock_title)
                    // The bar shows the clock itself; the list only where the clock is on the page behind it.
                    val clockInMenu = menuAtTop || currentRoute == Screen.Home.route
                    val drawerItems = remember(
                        clockInMenu,
                        strClock,
                        strNavHome,
                        strNavDiscover,
                        strNavSearch,
                        strNavLibrary,
                        strNavMusic,
                        strNavSettings,
                        discoverLocation,
                        liveTvInSidebar,
                        onDemandInSidebar,
                        recordingNow,
                        recordingsInSidebar,
                        sportsInSidebar,
                        calendarInSidebar,
                        homeHidden,
                        sideMenuOrder,
                        sideMenuHidden,
                        sideMenuLine,
                        menuAtTop
                    ) {
                        val pages = com.nuvio.tv.livetv.calendar.SideMenuPages
                        val hiddenPages = pages.hidden(sideMenuHidden)
                        fun page(id: String): DrawerItem? = when (id) {
                            pages.HOME -> if (!homeHidden) DrawerItem(route = Screen.Home.route, label = strNavHome, icon = Icons.Default.Home) else null
                            pages.DISCOVER -> if (discoverLocation == DiscoverLocation.IN_SIDEBAR) {
                                DrawerItem(route = Screen.Discover.route, label = strNavDiscover, icon = Icons.Default.Explore)
                            } else null
                            pages.SEARCH -> if (id !in hiddenPages) DrawerItem(route = Screen.Search.route, label = strNavSearch, iconRes = R.raw.sidebar_search) else null
                            pages.LIBRARY -> if (id !in hiddenPages) DrawerItem(route = Screen.Library.route, label = strNavLibrary, iconRes = R.raw.sidebar_library) else null
                            pages.CALENDAR -> if (calendarInSidebar && id !in hiddenPages) DrawerItem(route = Screen.Calendar.route, label = "Calendar", icon = Icons.Default.DateRange) else null
                            // Live TV's dot: something is recording (Recordings opens from the guide).
                            pages.LIVE_TV -> if (liveTvInSidebar) DrawerItem(route = Screen.LiveTv.route, label = "Live TV", icon = Icons.Default.LiveTv, badge = recordingNow && !recordingsInSidebar) else null
                            pages.RECORDINGS -> if (recordingsInSidebar) DrawerItem(route = Screen.Recordings.route, label = "Recordings", icon = Icons.Default.RadioButtonChecked, badge = recordingNow) else null
                            pages.SPORTS -> if (sportsInSidebar) DrawerItem(route = Screen.Sports.route, label = "Sports", icon = Icons.Default.EmojiEvents) else null
                            pages.ON_DEMAND -> if (onDemandInSidebar) DrawerItem(route = Screen.OnDemand.route, label = "On Demand", icon = Icons.Default.VideoLibrary) else null
                            // YouTube fork: OneTube and Music are ordinary menu pages now, so
                            // Menu & Features can switch them off and move them like the rest.
                            pages.YOUTUBE -> if (id !in hiddenPages) DrawerItem(route = Screen.YouTube.route, label = "OneTube", icon = Icons.Default.PlayCircle, sectionStart = true) else null
                            pages.MUSIC -> if (id !in hiddenPages) DrawerItem(route = Screen.Music.route, label = strNavMusic, icon = Icons.Default.LibraryMusic) else null
                            pages.MY_TV -> if (id !in hiddenPages) DrawerItem(route = Screen.MyTv.route, label = "My TV", icon = Icons.Default.Tv) else null
                            pages.GAMES -> if (id !in hiddenPages) DrawerItem(route = Screen.Games.route, label = "Games", icon = Icons.Default.SportsEsports) else null
                            // Curio: its own section, and Home rows can be shown independently.
                            pages.CURIO -> if (id !in hiddenPages) DrawerItem(route = Screen.Curio.route, label = "Curio", icon = Icons.Default.AutoAwesome, sectionStart = true) else null
                            else -> null
                        }
                        buildList {
                            var lineDone = false
                            pages.order(sideMenuOrder).forEach { id ->
                                val item = page(id) ?: return@forEach
                                // The thin line goes above the first of Live TV's pages (not when it's first).
                                val line = sideMenuLine && !lineDone && id in pages.LIVE_FAMILY && isNotEmpty()
                                if (id in pages.LIVE_FAMILY) lineDone = true
                                add(if (line) item.copy(sectionStart = true) else item)
                            }
                            val clock = DrawerItem(route = CLOCK_ROUTE, label = strClock, icon = Icons.Default.Schedule, pinnedBottom = true)
                            if (clockInMenu && !menuAtTop) add(clock)
                            add(
                                DrawerItem(
                                    route = Screen.Settings.route,
                                    label = strNavSettings,
                                    iconRes = R.raw.sidebar_settings,
                                    pinnedBottom = true
                                )
                            )
                            if (menuAtTop) add(clock)
                        }
                    }
                    // Live TV fork: Recordings belongs to Live TV in the menu.
                    val menuRoute = if (currentRoute == Screen.Recordings.route && (recordingsFromGuide || !recordingsInSidebar)) Screen.LiveTv.route else currentRoute
                    val selectedDrawerRoute = drawerItems.firstOrNull { item ->
                        menuRoute == item.route || menuRoute?.startsWith("${item.route}/") == true
                    }?.route
                    val selectedDrawerItem = drawerItems.firstOrNull { it.route == selectedDrawerRoute } ?: drawerItems.first()

                    val handleExitApp: () -> Unit = { this@MainActivity.handleAppExit() }

                    // Live TV fork: Back with the side menu open goes to Home first, then the
                    // usual exit prompt once Home is showing. dispatchKeyEvent uses this while
                    // the drawer owns the key.
                    val handleSidebarBack: () -> Unit = remember(currentRoute, navController) {
                        {
                            if (currentRoute == Screen.Home.route) {
                                handleExitApp()
                            } else {
                                navigateToDrawerRoute(navController, currentRoute, Screen.Home.route)
                            }
                        }
                    }
                    SideEffect { sidebarBackToHome = handleSidebarBack }
                    DisposableEffect(Unit) { onDispose { sidebarBackToHome = null } }

                    val updateViewModel: UpdateViewModel = hiltViewModel(this@MainActivity)
                    val updateState by updateViewModel.uiState.collectAsState()
                    val updateBannerState = updateState.copy(
                        showBanner = updateState.showBanner && currentRoute?.startsWith("player/") != true &&
                            currentRoute != Screen.LiveTvMultiview.route && currentRoute != Screen.SportsMultiview.route
                    )
                    // Live TV fork: the Live TV row on Home lets Up through to the banner while it shows.
                    LaunchedEffect(updateBannerState.showBanner, updateBannerState.update != null) {
                        com.nuvio.tv.livetv.home.LiveTvHomeReveal.updateBannerShown.value =
                            updateBannerState.showBanner && updateBannerState.update != null
                    }

                    WhatsNewPopupHost(suppress = currentRoute?.startsWith("player/") == true)

                    UpdateBannerHost(
                        state = updateBannerState,
                        onDismissBanner = updateViewModel::dismissBanner,
                        onDownload = updateViewModel::downloadUpdate,
                        onInstall = updateViewModel::installUpdateOrRequestPermission,
                        onDismissUnknownSources = updateViewModel::dismissUnknownSourcesDialog,
                        onOpenUnknownSources = updateViewModel::openUnknownSourcesSettings,
                        onFeedbackShown = updateViewModel::consumeFeedbackMessage
                    ) {
                        val handleSwitchProfile = {
                            startupSession++
                            splashTriggered = false
                            profileSwitchedManually = true
                            focusedSplashColor = null
                            focusedSplashBgUrl = null
                            focusedSplashCacheKey = null
                            focusedSplashTheme = null
                            hasSelectedProfileThisSession = false
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            CompositionLocalProvider(
                                LocalNavViewModelStoreOwner provides navViewModelStoreOwner,
                                com.nuvio.tv.livetv.ui.LocalSideMenuFit provides liveTvSettingsNow.sideMenuFit
                            ) {
                                if (modernSidebarEnabled || menuAtTop) {
                                    ModernSidebarScaffold(
                                        atTop = menuAtTop,
                                        longPressBackHeld = longPressBackHeld,
                                        navController = navController,
                                        startDestination = startDestination,
                                        currentRoute = currentRoute,
                                        rootRoutes = rootRoutes,
                                        drawerItems = drawerItems,
                                        selectedDrawerRoute = selectedDrawerRoute,
                                        selectedDrawerItem = selectedDrawerItem,
                                        sidebarCollapsed = sidebarCollapsed,
                                        modernSidebarBlurEnabled = modernSidebarBlurEnabled,
                                        hideBuiltInHeaders = hideBuiltInHeadersForFloatingPill,
                                        activeProfileName = activeProfile?.name ?: "",
                                        activeProfileColorHex = activeProfile?.avatarColorHex ?: "#1E88E5",
                                        activeProfileAvatarImageUrl = activeProfileAvatarImageUrl,
                                        showProfileSelector = profiles.size > 1,
                                        onSwitchProfile = handleSwitchProfile,
                                        onNavigate = { optimisticRoute = it },
                                        onExitApp = handleExitApp,
                                        onToggleLiveTvGroup = { liveTvGroupOpen = !liveTvGroupOpen },
                                        onSidebarExpandedChange = { expanded ->
                                            sidebarOpenNow = expanded
                                            sidebarOpenForBack = expanded
                                            // Closed: ready for next time (unchanged when opening).
                                            // Only once the menu has faded out: fewer rows made it grow for a moment.
                                            if (!expanded) menuScope.launch { delay(600); if (!sidebarOpenNow) liveTvGroupOpen = false }
                                        }
                                    )
                                } else {
                                    LegacySidebarScaffold(
                                        longPressBackHeld = longPressBackHeld,
                                        navController = navController,
                                        startDestination = startDestination,
                                        currentRoute = currentRoute,
                                        rootRoutes = rootRoutes,
                                        drawerItems = drawerItems,
                                        selectedDrawerRoute = selectedDrawerRoute,
                                        sidebarCollapsed = sidebarCollapsed,
                                        hideBuiltInHeaders = false,
                                        activeProfileName = activeProfile?.name ?: "",
                                        activeProfileColorHex = activeProfile?.avatarColorHex ?: "#1E88E5",
                                        activeProfileAvatarImageUrl = activeProfileAvatarImageUrl,
                                        showProfileSelector = profiles.size > 1,
                                        onSwitchProfile = handleSwitchProfile,
                                        onNavigate = { optimisticRoute = it },
                                        onExitApp = handleExitApp,
                                        onToggleLiveTvGroup = { liveTvGroupOpen = !liveTvGroupOpen },
                                        onSidebarExpandedChange = { expanded ->
                                            sidebarOpenNow = expanded
                                            sidebarOpenForBack = expanded
                                            // Closed: ready for next time (unchanged when opening).
                                            // Only once the menu has faded out: fewer rows made it grow for a moment.
                                            if (!expanded) menuScope.launch { delay(600); if (!sidebarOpenNow) liveTvGroupOpen = false }
                                        }
                                    )
                                }
                            }

                            com.nuvio.tv.ui.screens.settings.SideMenuEditorDialog()

                            val autoNextOverlay by externalPlaybackTracker.autoNextOverlay.collectAsState()
                            autoNextOverlay?.let { ov ->
                                com.nuvio.tv.ui.screens.player.LoadingOverlay(
                                    visible = true,
                                    backdropUrl = ov.backdrop,
                                    logoUrl = ov.logo,
                                    title = ov.title,
                                    message = ov.message ?: stringResource(R.string.external_auto_next_loading),
                                    progress = ov.progress,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            // Live TV fork: not over a channel that's playing (the guide's preview or
                            // full screen); the idle slideshow came up in the middle of watching TV.
                            val liveTvPlaying by com.nuvio.tv.livetv.player.LiveWatching.active.collectAsState()
                            // Watching counts as activity: the idle wait starts over when it stops.
                            // The same for every screen that asks to stay awake (the quiz, where only the phones are touched).
                            val keptAwake by com.nuvio.tv.livetv.ui.ScreenAwake.held.collectAsState()
                            LaunchedEffect(liveTvPlaying, keptAwake) { ambientIdleController.onInteraction() }
                            val isTrailerPlaying by trailerPlayerPool.isTrailerPlaying.collectAsState()
                            // Music playing in the background keeps the screensaver off, like a video does.
                            val musicState by com.nuvio.tv.music.MusicPlayer.state.collectAsState()
                            val musicActive = musicState.isPlaying || musicState.isBuffering
                            LaunchedEffect(isTrailerPlaying) {
                                if (!isTrailerPlaying) ambientIdleController.onInteraction()
                            }
                            AmbientModeHost(
                                controller = ambientIdleController,
                                allowed = currentRoute?.startsWith("player/") != true &&
                                    currentRoute != Screen.LiveTvMultiview.route &&
                                    currentRoute != Screen.SportsMultiview.route &&
                                    autoNextOverlay == null &&
                                    !isTrailerPlaying &&
                                    liveTvPlaying == null &&
                                    !keptAwake,
                                musicActive = musicActive,
                                onShown = { trailerPlayerPool.stop() }
                            )
                        }
                    }
                } 
            } 
        } 
    }

                    LaunchedEffect(startupDestination, startupLoadingState) {
                        if (startupDestination == StartupDestination.Content) {
                            startupLoadingState.complete = true
                        }
                    }
                    LaunchedEffect(startupSplashEnabled) {
                        // The animation takes under a second; whatever happens, it never locks anyone out.
                        if (startupSplashEnabled) kotlinx.coroutines.delay(4_000L)
                        launchAnimationPending = false
                    }
                    val showSplash = shouldShowStartupSplash(
                        enabled = startupSplashEnabled,
                        complete = startupLoadingState.complete,
                        destination = startupDestination,
                        launchAnimationPending = launchAnimationPending
                    )
                    val splashOpacity = remember {
                        androidx.compose.runtime.mutableFloatStateOf(if (showSplash) 1f else 0f)
                    }
                    LaunchedEffect(showSplash, reducedSplashMotion) {
                        // Somebody was chosen: they come softly over the profile page. The app's own start covers at once.
                        val soft = !reducedSplashMotion && (!showSplash || enteringProfile != null)
                        val from = splashOpacity.floatValue
                        val to = if (showSplash) 1f else 0f
                        if (!soft) splashOpacity.floatValue = to
                        if (!soft || from == to) return@LaunchedEffect
                        // Home has only just been put together: let it settle, or the fade stutters.
                        if (!showSplash) com.nuvio.tv.ui.components.awaitCalmFrames()
                        val length = if (showSplash) com.nuvio.tv.ui.components.PROFILE_COVER_MS * 1_000_000L else 520_000_000L
                        var previous = withFrameNanos { it }
                        var elapsed = 0L
                        while (elapsed < length) {
                            val frame = withFrameNanos { it }
                            elapsed += com.nuvio.tv.ui.components.splashFrameStep(previous, frame)
                            previous = frame
                            splashOpacity.floatValue = from + (to - from) * FastOutSlowInEasing.transform(
                                (elapsed.toFloat() / length).coerceAtMost(1f))
                        }
                    }
                    // Sample opacity in the layer, outside the navigation tree's composition.
                    val overlayVisible by remember(splashOpacity) { derivedStateOf { splashOpacity.value > 0f } }
                    val holdForArt = startupLoadingState.awaitingArtwork
                    SideEffect {
                        if (protectLaunch && !showSplash && !overlayVisible) startupWork.finish(startupWorkToken)
                        startupOverlayBlocksNavigation = if (showSplash) launchAnimationPending || holdForArt
                            else overlayVisible
                    }
                    LaunchedEffect(overlayVisible, showSplash, startupDestination) {
                        if (!showSplash && !overlayVisible && startupDestination != StartupDestination.ProfileSelection) {
                            focusedSplashColor = null
                            focusedSplashBgUrl = null
                            focusedSplashCacheKey = null
                            focusedSplashTheme = null
                        }
                    }
                    if (showSplash || overlayVisible) {
                        com.nuvio.tv.ui.components.StartupSplashScreen(
                            profileBackgroundUrl = splashBackground.backgroundUrl,
                            backgroundCacheKey = splashBackground.backgroundCacheKey,
                            animate = launchAnimationPending,
                            onAnimationFinished = { launchAnimationPending = false },
                            entering = enteringProfile,
                            modifier = if (showSplash && enteringProfile == null) Modifier else Modifier.graphicsLayer {
                                val opacity = splashOpacity.value
                                alpha = opacity
                            }
                        )
                    }
                    }
                }
                }
            }
        }

        jankStats = JankStats.createAndTrack(window) { frameData ->
            // Counted per screen for the start-up report (Live TV says guide or full screen).
            // It used to write every slow frame to the system log, which cost a little on each
            // one and nobody could see; that's kept for debug builds only.
            val states = frameData.states
            val screen = states.firstOrNull { it.key == "LiveTv" }?.value
                ?: states.firstOrNull { it.key == "Screen" }?.value
            com.nuvio.tv.livetv.model.LiveSmoothness.frame(screen, frameData.isJank)
            if (frameData.isJank && BuildConfig.IS_DEBUG_BUILD) {
                Log.w(
                    "JankStats",
                    "JANK: ${frameData.frameDurationUiNanos / 1_000_000}ms | states: ${frameData.states}"
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ambientIdleController.dismiss()
        if (::jankStats.isInitialized) jankStats.isTrackingEnabled = true
        memberAccessRepository.refreshIfStale()
        // Off-main: touching these lazily-built graphs on the main thread during the
        // first resume used to stall the splash exit.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { deviceSessionRegistration.requestForegroundRegistration() }
            runCatching { startupSyncService.requestForegroundSync() }
        }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val refreshIntent = if (isFirstResumeAfterCreate) {
                isFirstResumeAfterCreate = false
                TrackingRefreshIntent.INVALIDATED
            } else {
                TrackingRefreshIntent.AUTOMATIC
            }
            runCatching { trackingProgressRefreshCoordinator.refreshConnected(refreshIntent) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureDeepLinkIntent(intent)
        captureLaunchIntent(intent)
    }

    private fun captureDeepLinkIntent(intent: Intent?) {
        val url = intent?.dataString?.trim()?.takeIf(String::isNotBlank) ?: return
        pendingDeepLinkUrl.value = url
    }

    private fun captureLaunchIntent(intent: Intent?) {
        if (intent?.getStringExtra("launchMode") == "live") {
            intent.removeExtra("launchMode")
            pendingLiveTv.value = true
            return
        }
        val contentId = intent?.getStringExtra("contentId") ?: return
        val launchMode = intent.getStringExtra("launchMode") ?: return
        if (launchMode != "stream") return
        pendingLaunchIntent.value = intent
    }

    override fun onPause() {
        remoteInputRouter.cancelPending()
        LiveTvRecordingService.onAppLeaving(applicationContext)
        super.onPause()
        if (::jankStats.isInitialized) jankStats.isTrackingEnabled = false
    }

    // Intercept Back at the Activity level, before any Compose BackHandler, so the auto-next loader
    // can always be dismissed. Compose back-dispatch ordering kept putting the destination screen's
    // handler above the loader's, so Back never reached it.
    // Tracks whether a long-press Back sequence is in progress. When true, all Back
    // key events are consumed at the Activity level so that repeated DOWN events from a
    // held Back key don't cascade through Compose BackHandlers (e.g. opening the sidebar
    // and then immediately exiting the app).
    val longPressBackHeld = mutableStateOf(false)

    /** Sidebar state for the Activity-level Back handler, kept in step by the scaffolds. */
    @Volatile private var sidebarOpenForBack = false
    /** Back with the side menu open: Home first, then the usual exit prompt. Set by the UI. */
    @Volatile private var sidebarBackToHome: (() -> Unit)? = null
    private var confirmExitPressedOnce = false
    private val confirmExitHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val confirmExitReset = Runnable { confirmExitPressedOnce = false }

    /**
     * One place for the exit prompt. The Compose drawer's own Back handling was closing the
     * sidebar before this could run, so Back is intercepted in [dispatchKeyEvent] while the
     * sidebar is open.
     */
    private fun handleAppExit() {
        val confirm = runCatching { profileManager.confirmExitEnabled.value }.getOrDefault(true)
        if (!confirm || confirmExitPressedOnce) {
            finishAffinity()
            finishAndRemoveTask()
            // Full exit can close the UI, but the DVR shares this process.
            if (confirm && LiveTvRecordingService.canTerminateOnExit()) {
                // Kill the process to free RAM on low-memory devices.
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        } else {
            confirmExitPressedOnce = true
            Toast.makeText(this, getString(R.string.confirm_exit_toast), Toast.LENGTH_SHORT).show()
            confirmExitHandler.removeCallbacks(confirmExitReset)
            confirmExitHandler.postDelayed(confirmExitReset, 2000L)
        }
    }

    private val ambientIdleController = AmbientIdleController()

    override fun onUserInteraction() {
        super.onUserInteraction()
        ambientIdleController.onInteraction()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Don't activate an invisible card while the brand animation plays.
        if (startupOverlayBlocksNavigation && (isDirectionKey(event.keyCode) ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER ||
                event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) return true
        // Live TV fork: remember when the remote was last used (the home screen's Live TV row
        // only claims the first highlight while nobody has pressed anything yet).
        if (event.action == KeyEvent.ACTION_DOWN) {
            val now = android.os.SystemClock.uptimeMillis()
            com.nuvio.tv.livetv.home.LiveTvHomeFocus.lastKeyAt = now
            com.nuvio.tv.livetv.data.BackgroundWork.noteRemoteInput(now)
        }
        // Navigation sound on a direction press. Done here rather than per-card: every DPAD move
        // goes through this, so one call covers the rows, grids, dialogs and the sidebar alike.
        // Held-key repeats are filtered inside the player.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && isDirectionKey(event.keyCode)) {
            com.nuvio.tv.core.sound.UiSoundPlayer.play()
        }
        if (ambientIdleController.consumeKeyEvent(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (longPressBackHeld.value) {
                if (event.action == KeyEvent.ACTION_UP) longPressBackHeld.value = false
                return true
            }
            // Once the prompt is showing, the next Back exits even if the menu was closed
            // by the prompt itself.
            if (confirmExitPressedOnce) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    handleAppExit()
                }
                return true
            }
            // While the menu is open, Back goes Home first (or shows the exit prompt when Home
            // is already showing). Handling it here keeps the drawer's own Back handler from
            // closing the sidebar first.
            if (sidebarOpenForBack) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val backToHome = sidebarBackToHome
                    if (backToHome != null) backToHome() else handleAppExit()
                }
                return true
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK &&
            externalPlaybackTracker.autoNextOverlay.value != null
        ) {
            if (event.action == KeyEvent.ACTION_UP) {
                Log.d("ExtAutoNext", "dispatchKeyEvent BACK -> dismissAutoNextOverlay (loader showing)")
                externalPlaybackTracker.dismissAutoNextOverlay()
            }
            return true
        }
        if (remoteInputRouter.dispatch(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) remoteInputRouter.cancelPending()
        super.onWindowFocusChanged(hasFocus)
    }

    /** The four directions a remote moves the highlight with. */
    private fun isDirectionKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
        else -> false
    }

    override fun onStart() {
        // Returning from an external player: raise the auto-next loader before the player's
        // result is dispatched and before the window repaints, so the transition shows the
        // loader instantly with no episode-list flash. No-op unless a series episode is being
        // tracked; onActivityResult keeps it for a completion or dismisses it otherwise.
        externalPlaybackTracker.raiseAutoNextOverlayOnReturn()
        super.onStart()
        startupSyncService.startPeriodicSurfacePulls()
        if (!com.nuvio.tv.core.diagnostics.SafeStart.active) androidTvChannelSyncService.onForegroundChanged(true)
        com.nuvio.tv.remote.PhoneRemote.resume(this)
        // Live TV fork: make sure the launcher rows exist once the app has loaded its channels.
        // On a low-RAM TV, let startup sync and the first screen settle before drawing 36 cards.
        val launcherRowsDelay = com.nuvio.tv.livetv.home.LauncherRowsProfile.current.startupDelayMs
        pendingLauncherRows?.cancel()
        pendingLauncherRows = lifecycleScope.launch {
            delay(launcherRowsDelay)
            if (!com.nuvio.tv.core.diagnostics.SafeStart.active) com.nuvio.tv.livetv.home.LiveTvLauncherRows.refresh(applicationContext)
        }
    }

    override fun onStop() {
        val music = com.nuvio.tv.music.MusicPlayer.state.value
        if (!com.nuvio.tv.music.MusicSettings.keepPlayingInBackground.value &&
            (music.isPlaying || music.isBuffering)
        ) {
            com.nuvio.tv.music.MusicPlayer.pause()
        }
        externalPlaybackTracker.onExternalPlayerCoveredApp()
        com.nuvio.tv.remote.PhoneRemote.pause(this)
        com.nuvio.tv.livetv.startup.startupWork.finish(startupWorkToken)
        super.onStop()
        com.nuvio.tv.core.diagnostics.SafeStart.fine()
        startupSyncService.stopPeriodicSurfacePulls()
        // App going to background (e.g. user returning to the launcher): reconcile the
        // Continue Watching channel once so Projectivy repaints it with fresh progress.
        if (!com.nuvio.tv.core.diagnostics.SafeStart.active) androidTvChannelSyncService.onForegroundChanged(false)
        // This immediate refresh supersedes a delayed startup refresh on a quick return to Home.
        pendingLauncherRows?.cancel()
        pendingLauncherRows = null
        if (!com.nuvio.tv.core.diagnostics.SafeStart.active) runCatching { com.nuvio.tv.livetv.home.LiveTvLauncherRows.refresh(applicationContext) }
    }

    override fun onDestroy() {
        com.nuvio.tv.livetv.startup.startupWork.finish(startupWorkToken)
        remoteInputRouter.close()
        super.onDestroy()
        PluginRuntimeHooks.onActivityDestroy()
    }
}

@Composable
private fun SidebarFocusRecoveryEffect(
    drawerItems: List<DrawerItem>,
    selectedDrawerRoute: String?,
    drawerItemFocusRequesters: Map<String, FocusRequester>,
    sidebarOwnsFocus: Boolean,
    sidebarHasFocus: Boolean
) {
    LaunchedEffect(drawerItems, sidebarOwnsFocus, selectedDrawerRoute, sidebarHasFocus) {
        if (!sidebarOwnsFocus) {
            return@LaunchedEffect
        }
        val selectedVisible = selectedDrawerRoute != null && drawerItems.any { it.route == selectedDrawerRoute }
        if (selectedVisible && sidebarHasFocus) {
            return@LaunchedEffect
        }
        val targetRoute = if (selectedVisible) selectedDrawerRoute else drawerItems.firstOrNull()?.route
        val requester = targetRoute?.let { drawerItemFocusRequesters[it] } ?: return@LaunchedEffect
        repeat(SIDEBAR_FOCUS_RECOVERY_ATTEMPTS) {
            repeat(2) { withFrameNanos { } }
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LegacySidebarScaffold(
    longPressBackHeld: MutableState<Boolean>,
    navController: NavHostController,
    startDestination: String,
    currentRoute: String?,
    rootRoutes: Set<String>,
    drawerItems: List<DrawerItem>,
    selectedDrawerRoute: String?,
    sidebarCollapsed: Boolean,
    hideBuiltInHeaders: Boolean,
    activeProfileName: String,
    activeProfileColorHex: String,
    activeProfileAvatarImageUrl: String?,
    showProfileSelector: Boolean,
    onSwitchProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    onExitApp: () -> Unit,
    onToggleLiveTvGroup: () -> Unit = {},
    onSidebarExpandedChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerItemFocusRequesters = rememberDrawerItemFocusRequesters(drawerItems)
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Live TV fork: full screen now happens inside the Live TV screen (one video view that just
    // grows), which is one of the menu's pages, so the menu has to step aside for it.
    val liveTvFullscreen by com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.collectAsState()
    val showSidebar = currentRoute in rootRoutes && !liveTvFullscreen &&
        !com.nuvio.tv.livetv.ui.LiveTvFullscreen.pending
    // Music is a full-bleed page: its rail only appears when the menu is opened, not as a
    // permanently visible collapsed strip along the left edge.
    // Live TV fork: no permanent collapsed strip or pill in any section. The menu opens with
    // Left/Menu/Back and hides again after a selection, as it already did in Music.
    val hideSidebarRail = true

    val sidebarTokens = NuvioComponents.tokens.sidebar
    val closedDrawerWidth = if (sidebarCollapsed || hideSidebarRail) NuvioTheme.spacing.none else sidebarTokens.legacyCollapsedWidth
    val openDrawerWidth = sidebarTokens.legacyExpandedWidth
    val openDrawerItemWidth = sidebarTokens.itemWidth

    val focusManager = LocalFocusManager.current
    val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val contentFocusRequester = remember { FocusRequester() }
    var pendingContentFocusTransfer by remember { mutableStateOf(false) }
    var pendingSidebarFocusRequest by remember { mutableStateOf(false) }
    var drawerHasFocus by remember { mutableStateOf(false) }
    // Bumped on every key event the drawer sees so the auto-collapse timer
    // resets while the user navigates between drawer items.
    var legacyDrawerInteractionVersion by remember { mutableStateOf(0) }

    LaunchedEffect(currentRoute) {
        longPressBackHeld.value = false
        drawerState.setValue(DrawerValue.Closed)
    }

    // Live TV fork: Back with the menu open returns Home; once Home is showing it is the exit prompt.
    val backFromMenu: () -> Unit = {
        if (currentRoute == Screen.Home.route || currentRoute == Screen.Curio.route) onExitApp()
        else navigateToDrawerRoute(navController, currentRoute, Screen.Home.route)
    }

    BackHandler(
        enabled = currentRoute in rootRoutes &&
            currentRoute != Screen.Music.route &&
            drawerState.currentValue == DrawerValue.Closed &&
            !com.nuvio.tv.livetv.ui.LiveTvGuideBack.reorderActive
    ) {
        if (System.currentTimeMillis() < com.nuvio.tv.livetv.ui.LiveTvGuideBack.suppressMenuUntilMs) {
            com.nuvio.tv.livetv.ui.LiveTvGuideBack.suppressMenuUntilMs = 0L
            return@BackHandler
        }
        // Back opens the side menu from every section, Home included (the same as Left).
        // With the menu open, the next Back shows the exit prompt on Home.
        pendingSidebarFocusRequest = true
        drawerState.setValue(DrawerValue.Open)
    }

    BackHandler(enabled = currentRoute in rootRoutes && drawerState.currentValue == DrawerValue.Open) {
        if (longPressBackHeld.value) return@BackHandler
        backFromMenu()
    }

    // Live TV fork: back from the menu to Home, the Live TV row gets the highlight back only if
    // it had it when the menu opened (otherwise Nuvio returns to the row you were on).
    LaunchedEffect(drawerState.currentValue) {
        if (drawerState.currentValue == DrawerValue.Open) com.nuvio.tv.livetv.home.LiveTvHomeFocus.menuOpened()
        else if (currentRoute == Screen.Home.route) com.nuvio.tv.livetv.home.LiveTvHomeFocus.menuClosed()
        onSidebarExpandedChange(drawerState.currentValue == DrawerValue.Open)
    }

    // Live TV fork: Back in the Live TV list returns to the main menu.
    val liveTvListShowing = drawerItems.any { it.isGroup && it.groupOpen }
    BackHandler(enabled = currentRoute in rootRoutes && drawerState.currentValue == DrawerValue.Open && liveTvListShowing) {
        if (longPressBackHeld.value) return@BackHandler
        onToggleLiveTvGroup()
    }
    // Live TV fork: opening the Live TV list puts the highlight on its first page (or the one
    // you're on).
    var pendingLiveTvListFocus by remember { mutableStateOf(false) }
    LaunchedEffect(drawerItems, pendingLiveTvListFocus) {
        if (!pendingLiveTvListFocus) return@LaunchedEffect
        val pages = drawerItems.filter { it.isChild }
        if (pages.isEmpty()) return@LaunchedEffect
        val target = pages.firstOrNull { it.route == selectedDrawerRoute } ?: pages.first()
        repeat(2) { withFrameNanos { } }
        runCatching { drawerItemFocusRequesters[target.route]?.requestFocus() }
        pendingLiveTvListFocus = false
    }

    LaunchedEffect(drawerState.currentValue, pendingContentFocusTransfer) {
        if (!pendingContentFocusTransfer || drawerState.currentValue != DrawerValue.Closed) {
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        runCatching { contentFocusRequester.requestFocus() }
        pendingContentFocusTransfer = false
    }

    LaunchedEffect(drawerState.currentValue, selectedDrawerRoute, showSidebar, pendingSidebarFocusRequest) {
        if (!showSidebar || !pendingSidebarFocusRequest || drawerState.currentValue != DrawerValue.Open) {
            return@LaunchedEffect
        }
        val targetRoute = selectedDrawerRoute ?: drawerItems.firstOrNull()?.route ?: run {
            pendingSidebarFocusRequest = false
            return@LaunchedEffect
        }
        val requester = drawerItemFocusRequesters[targetRoute] ?: run {
            pendingSidebarFocusRequest = false
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        runCatching { requester.requestFocus() }
        pendingSidebarFocusRequest = false
    }

    SidebarFocusRecoveryEffect(
        drawerItems = drawerItems,
        selectedDrawerRoute = selectedDrawerRoute,
        drawerItemFocusRequesters = drawerItemFocusRequesters,
        sidebarOwnsFocus = showSidebar && drawerState.currentValue == DrawerValue.Open,
        sidebarHasFocus = drawerHasFocus
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = { drawerValue ->
            if (showSidebar && (drawerValue == DrawerValue.Open || !hideSidebarRail)) {
                val drawerWidth = if (drawerValue == DrawerValue.Open) openDrawerWidth else closedDrawerWidth
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(drawerWidth)
                        .background(NuvioTheme.colors.Background)
                        .padding(NuvioTheme.spacing.card.outer)
                        .selectableGroup()
                        .onFocusChanged { drawerHasFocus = it.hasFocus }
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown) {
                                legacyDrawerInteractionVersion++
                            }
                            if (keyEvent.key == Key.Back) {
                                if (keyEvent.type == KeyEventType.KeyUp) {
                                    if (longPressBackHeld.value) longPressBackHeld.value = false
                                    // Consume the release too: otherwise the drawer's own
                                    // handler still sees it and closes the menu.
                                    if (drawerValue == DrawerValue.Open) return@onPreviewKeyEvent true
                                }
                                if (keyEvent.type == KeyEventType.KeyDown && drawerValue == DrawerValue.Open) {
                                    // The menu is open: Back goes Home first, then the exit prompt.
                                    if (!longPressBackHeld.value) {
                                        if (liveTvListShowing) onToggleLiveTvGroup() else backFromMenu()
                                    }
                                    return@onPreviewKeyEvent true
                                }
                            }
                            val closeKey = if (isRtl) Key.DirectionLeft else Key.DirectionRight
                            if (keyEvent.key == closeKey && keyEvent.type == KeyEventType.KeyDown) {
                                drawerState.setValue(DrawerValue.Closed)
                                pendingContentFocusTransfer = false
                                true
                            } else {
                                false
                            }
                        }
                ) {
                    val isExpanded = drawerValue == DrawerValue.Open
                    val itemWidth by animateDpAsState(
                        targetValue = if (isExpanded) openDrawerItemWidth else NuvioTheme.sizes.avatars.md,
                        animationSpec = tween(durationMillis = NuvioMotion.tokens.durations.fast, easing = NuvioMotion.tokens.easings.standard),
                        label = "legacySidebarItemWidth"
                    )

                    if (isExpanded) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                        ) {
                            Spacer(modifier = Modifier.height(30.dp))
                            if (showProfileSelector && activeProfileName.isNotEmpty()) {
                                var isProfileFocused by remember { mutableStateOf(false) }
                                val profileItemShape = NuvioTheme.shapes.navItem
                                val profileLeadingInset = NuvioTheme.spacing.lg + NuvioTheme.spacing.xxs
                                val profileAvatarSize = NuvioTheme.sizes.sidebar.leadingVisual
                                val profileLabelStart = 60.dp
                                val profileGapAfterAvatar =
                                    (profileLabelStart - profileLeadingInset - profileAvatarSize).coerceAtLeast(NuvioTheme.spacing.none)
                                val profileBgColor = if (isProfileFocused) NuvioTheme.colors.FocusBackground else Color.Transparent
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .width(itemWidth)
                                            .height(sidebarTokens.itemHeight)
                                            .background(color = profileBgColor, shape = profileItemShape)
                                            .onFocusChanged { isProfileFocused = it.isFocused }
                                            .clickable {
                                                onSwitchProfile()
                                                drawerState.setValue(DrawerValue.Closed)
                                            }
                                            .semantics { role = Role.Button },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Spacer(modifier = Modifier.width(profileLeadingInset))
                                        ProfileAvatarCircle(
                                            name = activeProfileName,
                                            colorHex = activeProfileColorHex,
                                            size = profileAvatarSize,
                                            avatarImageUrl = activeProfileAvatarImageUrl,
                                            imageCrossfade = false
                                        )
                                        Spacer(modifier = Modifier.width(profileGapAfterAvatar))
                                        Text(
                                            text = activeProfileName,
                                            color = if (isProfileFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Start,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else {
                                BrandWordmark(
                                    contentDescription = stringResource(R.string.app_name),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                )
                            }
                        }
                    }

                    // Live TV fork: every page in one menu. Slimmer items, a thin line between
                    // Nuvio's pages and the Live TV pages, Settings kept at the bottom, and the
                    // list starts below the logo (scrolling if it ever doesn't fit) instead of
                    // being centred, which grew up into the logo as pages were added.
                    val renderItem: @Composable (DrawerItem) -> Unit = { item ->
                        key(item.route) {
                            Column {
                                if (item.sectionStart) {
                                    Box(
                                        Modifier
                                            .offset(x = NuvioTheme.spacing.md)
                                            .width(itemWidth)
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                            .height(1.dp)
                                            .background(Color.White.copy(alpha = 0.14f))
                                    )
                                }
                                LegacySidebarButton(
                                    label = item.label,
                                    iconRes = item.iconRes,
                                    icon = item.icon,
                                    selected = selectedDrawerRoute == item.route,
                                    expanded = isExpanded,
                                    badge = item.badge,
                                    trailingIcon = null,
                                    onClick = click@{
                                        if (item.route == CLOCK_ROUTE) {
                                            com.nuvio.tv.ui.components.ClockStyle.next(context)
                                            return@click
                                        }
                                        keyboardController?.hide()
                                        onNavigate(item.route)
                                        navigateToDrawerRoute(
                                            navController = navController,
                                            currentRoute = currentRoute,
                                            targetRoute = item.route
                                        )
                                        drawerState.setValue(DrawerValue.Closed)
                                        pendingContentFocusTransfer = currentRoute == item.route
                                    },
                                    modifier = Modifier.focusRequester(
                                        drawerItemFocusRequesters.getValue(item.route)
                                    )
                                        // Live TV fork: Up / Down go to the item above / below,
                                        // across the gap above Settings too (with fewer pages in
                                        // the menu, Down from the last one landed on the page).
                                        .focusProperties {
                                            val i = drawerItems.indexOfFirst { it.route == item.route }
                                            drawerItems.getOrNull(i + 1)?.let { n -> drawerItemFocusRequesters[n.route]?.let { down = it } }
                                            if (i > 0) drawerItems.getOrNull(i - 1)?.let { p -> drawerItemFocusRequesters[p.route]?.let { up = it } }
                                        }
                                        .width(itemWidth)
                                        .offset(x = NuvioTheme.spacing.md)
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxSize()
                            .padding(top = 92.dp, bottom = 8.dp)
                    ) {
                        // Shrinks a little to fit when the pages don't (Settings → Menu & Features).
                        val fitMenu = com.nuvio.tv.livetv.ui.LocalSideMenuFit.current
                        val menuScale = com.nuvio.tv.livetv.ui.rememberSideMenuScale()
                        androidx.compose.foundation.layout.BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            val room = maxHeight - 8.dp
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                                    // Room for the highlighted item, which grows a little.
                                    .padding(vertical = 4.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .shrinkToFit(fitMenu, room, 0f, menuScale),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    drawerItems.filter { !it.pinnedBottom }.forEach { renderItem(it) }
                                }
                            }
                        }
                        Column(
                            modifier = Modifier.shrinkWithMenu(fitMenu, 0f, menuScale),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            drawerItems.filter { it.pinnedBottom }.forEach { renderItem(it) }
                        }
                    }
            }
        }
        }
    ) {
        // Applied per root destination (not on the NavHost container) so it only changes
        // with the collapse setting, never during a navigation transition.
        val rootContentInset by animateDpAsState(
            targetValue = if (sidebarCollapsed || hideSidebarRail) {
                NuvioTheme.spacing.none
            } else {
                NuvioLayout.tokens.sidebarContentOffset
            },
            animationSpec = tween(NuvioMotion.tokens.durations.medium),
            label = "rootContentInset"
        )
        // Live TV fork pages keep the old rule: room for the menu only while it's showing.
        val forkPageInset by animateDpAsState(
            targetValue = if (showSidebar && !sidebarCollapsed && !hideSidebarRail) {
                NuvioLayout.tokens.sidebarContentOffset
            } else {
                NuvioTheme.spacing.none
            },
            animationSpec = tween(NuvioMotion.tokens.durations.medium),
            label = "forkPageInset"
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { keyEvent ->
                    // Long-press Back on a root route directly opens the sidebar,
                    // bypassing the "scroll row to start" BackHandler in home content.
                    if (keyEvent.key == Key.Back) {
                        if (
                            keyEvent.type == KeyEventType.KeyDown &&
                            showSidebar &&
                            drawerState.currentValue == DrawerValue.Closed &&
                            currentRoute in rootRoutes &&
                            // Live TV fork: in the guide and on Sports, holding Back returns to
                            // full screen (Sports opens the menu itself when nothing's playing).
                            // Music handles holding Back itself to jump to the player bar.
                            currentRoute != Screen.LiveTv.route &&
                            currentRoute != Screen.Sports.route &&
                            // OneTube: holding Back jumps to its Search page, so the page handles it.
                            currentRoute != Screen.YouTube.route &&
                            currentRoute != Screen.Music.route &&
                            keyEvent.nativeKeyEvent.isLongPress
                        ) {
                            if (!longPressBackHeld.value) {
                                longPressBackHeld.value = true
                                pendingSidebarFocusRequest = true
                                drawerState.setValue(DrawerValue.Open)
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (longPressBackHeld.value) {
                            if (keyEvent.type == KeyEventType.KeyUp) longPressBackHeld.value = false
                            return@onPreviewKeyEvent true
                        }
                    }
                    false
                }
                .onKeyEvent { keyEvent ->
                    val openKey = if (isRtl) Key.DirectionRight else Key.DirectionLeft
                    if (
                        showSidebar &&
                        drawerState.currentValue == DrawerValue.Closed &&
                        keyEvent.type == KeyEventType.KeyDown &&
                        keyEvent.key == openKey
                    ) {
                        // Live TV and Music use Left for their own navigation/focus. Back opens
                        // the Nuvio menu from those sections instead.
                        if (currentRoute == Screen.LiveTv.route || currentRoute == Screen.Music.route) {
                            false
                        } else if (focusManager.moveFocus(if (isRtl) FocusDirection.Right else FocusDirection.Left)) {
                            // Move across the current content row first. With the rail hidden,
                            // Left opens the menu only after there is no in-content target.
                            true
                        } else {
                            pendingSidebarFocusRequest = true
                            drawerState.setValue(DrawerValue.Open)
                            true
                        }
                    } else {
                        false
                    }
                }
        ) {
            CompositionLocalProvider(
                LocalSidebarExpanded provides (drawerState.currentValue == DrawerValue.Open),
                LocalRootContentInset provides rootContentInset,
                LocalForkPageInset provides forkPageInset,
                LocalContentFocusRequester provides contentFocusRequester,
                LocalRequestAppExit provides onExitApp,
                LocalOpenSidebar provides {
                    pendingSidebarFocusRequest = true
                    drawerState.setValue(DrawerValue.Open)
                }
            ) {
                Box(Modifier.fillMaxSize()) {
                    NuvioNavHost(
                        navController = navController,
                        startDestination = startDestination,
                        hideBuiltInHeaders = hideBuiltInHeaders,
                        discoverIsRoot = Screen.Discover.route in rootRoutes
                    )
                    GlobalStatsOverlay()
                    com.nuvio.tv.livetv.ui.LiveWindowHost(navController)
                    com.nuvio.tv.ui.screens.settings.PhoneTypeHint()
                    com.nuvio.tv.ui.screens.settings.PhoneHub()
                    com.nuvio.tv.ui.seerr.SeerrWatch()
                    CurioRatingPromptHost()
                }
            }
        }
    }
}

@Composable
private fun LegacySidebarButton(
    label: String,
    iconRes: Int?,
    icon: ImageVector?,
    selected: Boolean,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    badge: Boolean = false,
    trailingIcon: ImageVector? = null,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val itemShape = NuvioTheme.shapes.navItem
    val backgroundColor by animateColorAsState(
        targetValue = when {
            isFocused -> NuvioTheme.colors.FocusBackground
            expanded && selected -> NuvioTheme.colors.Secondary
            else -> Color.Transparent
        },
        label = "legacySidebarItemBackground"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            isFocused -> NuvioTheme.colors.TextPrimary
            expanded && selected -> NuvioTheme.colors.OnSecondary
            else -> NuvioTheme.colors.TextSecondary
        },
        label = "legacySidebarItemContent"
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            isFocused -> NuvioTheme.colors.TextPrimary
            expanded && selected -> NuvioTheme.colors.OnSecondary
            selected -> NuvioTheme.colors.Secondary
            !expanded -> NuvioTheme.colors.TextTertiary
            else -> NuvioTheme.colors.TextSecondary
        },
        label = "legacySidebarItemIconTint"
    )
    val selectedCollapsedIconBrush = if (selected && !expanded) {
        NuvioTheme.palette.accentBrush()
    } else {
        null
    }
    val itemScale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = NuvioMotion.tokens.durations.fast, easing = NuvioMotion.tokens.easings.standard),
        label = "legacySidebarItemScale"
    )

    Card(
        onClick = onClick,
        onLongClick = { com.nuvio.tv.ui.screens.settings.SideMenuEditor.open = true },
        modifier = modifier
            // Live TV fork: slimmer items, so every page fits in the one menu.
            .height(42.dp)
            .graphicsLayer {
                scaleX = itemScale
                scaleY = itemScale
                transformOrigin = TransformOrigin.Center
            }
            .focusProperties { canFocus = expanded }
            .onFocusChanged { isFocused = it.hasFocus },
        colors = CardDefaults.colors(
            containerColor = backgroundColor,
            focusedContainerColor = backgroundColor,
        ),
        border = CardDefaults.border(
            border = androidx.tv.material3.Border.None,
            focusedBorder = androidx.tv.material3.Border(
                border = androidx.compose.foundation.BorderStroke(NuvioStrokes.tokens.thin, Color.Transparent),
                shape = itemShape
            )
        ),
        shape = CardDefaults.shape(shape = itemShape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = label
                    role = Role.Tab
                    this.selected = selected
                }
        ) {
        DrawerItemIcon(
            iconRes = iconRes,
            icon = icon,
            tint = iconTint,
            brush = selectedCollapsedIconBrush,
            modifier = Modifier
                .size(NuvioComponents.tokens.sidebar.iconSize)
                .align(Alignment.CenterStart)
                .offset(x = 13.dp)
        )
        // Live TV fork: something is recording: a small red dot on the icon, like a badge.
        if (badge) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = 13.dp + NuvioComponents.tokens.sidebar.iconSize - 6.dp, y = (-9).dp)
                    .size(9.dp)
                    .background(Color(0xFFE53935), CircleShape)
            )
        }
        if (expanded) {
            // Live TV fork: every label the same size, small enough for all of them to fit (see
            // SidebarLabel).
            SidebarLabel(
                text = label,
                color = contentColor,
                textAlign = TextAlign.Start,
                key = label + if (trailingIcon != null) "|arrow" else "",
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 54.dp, end = if (trailingIcon != null) 44.dp else 14.dp)
            )
            // Live TV fork: the arrow on an entry that opens its own list.
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 14.dp)
                        .size(22.dp)
                )
            }
        }
    }
}
}

@Composable
private fun ModernSidebarScaffold(
    /** A bar at the top instead of the list on the left. */
    atTop: Boolean,
    longPressBackHeld: MutableState<Boolean>,
    navController: NavHostController,
    startDestination: String,
    currentRoute: String?,
    rootRoutes: Set<String>,
    drawerItems: List<DrawerItem>,
    selectedDrawerRoute: String?,
    selectedDrawerItem: DrawerItem,
    sidebarCollapsed: Boolean,
    modernSidebarBlurEnabled: Boolean,
    hideBuiltInHeaders: Boolean,
    activeProfileName: String,
    activeProfileColorHex: String,
    activeProfileAvatarImageUrl: String?,
    showProfileSelector: Boolean,
    onSwitchProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    onExitApp: () -> Unit,
    onToggleLiveTvGroup: () -> Unit = {},
    onSidebarExpandedChange: (Boolean) -> Unit = {}
) {
    // Live TV fork: full screen now happens inside the Live TV screen (one video view that just
    // grows), which is one of the menu's pages, so the menu has to step aside for it.
    val liveTvFullscreen by com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.collectAsState()
    val showSidebar = currentRoute in rootRoutes && !liveTvFullscreen &&
        !com.nuvio.tv.livetv.ui.LiveTvFullscreen.pending
    // Music is full-bleed: no permanent collapsed strip or pill until the menu is opened.
    // Live TV fork: the whole app now behaves that way; Left/Menu/Back opens the menu.
    val hideSidebarRail = true
    val sidebarTokens = NuvioComponents.tokens.sidebar
    val collapsedSidebarWidth = if (sidebarCollapsed || hideSidebarRail) NuvioTheme.spacing.none else sidebarTokens.collapsedWidth
    val openSidebarWidth = sidebarTokens.expandedWidth

    val context = LocalContext.current
    val profileFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val contentFocusRequester = remember { FocusRequester() }
    val drawerItemFocusRequesters = rememberDrawerItemFocusRequesters(drawerItems)
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    var isSidebarExpanded by remember { mutableStateOf(false) }
    var sidebarCollapsePending by remember { mutableStateOf(false) }
    var pendingContentFocusTransfer by remember { mutableStateOf(false) }
    var pendingSidebarFocusRequest by remember { mutableStateOf(false) }
    var sidebarHasFocus by remember { mutableStateOf(false) }
    var focusedDrawerIndex by remember { mutableStateOf(-1) }
    var isFloatingPillIconOnly by remember { mutableStateOf(false) }
    var pillExpandRequestCount by remember { mutableIntStateOf(0) }
    val keepFloatingPillExpanded = false
    val keepSidebarFocusDuringCollapse =
        isSidebarExpanded || sidebarCollapsePending || pendingContentFocusTransfer
    val hasSidebarProfileItem = showProfileSelector && activeProfileName.isNotEmpty()
    val sidebarTopBoundaryIndex = if (hasSidebarProfileItem) drawerItems.size else 0

    LaunchedEffect(showSidebar) {
        if (!showSidebar) {
            isSidebarExpanded = false
            sidebarCollapsePending = false
            pendingContentFocusTransfer = false
            pendingSidebarFocusRequest = false
            isFloatingPillIconOnly = false
        }
    }

    // Collapse sidebar when navigating between root routes (e.g. Settings -> Home via Back)
    LaunchedEffect(currentRoute) {
        if (isSidebarExpanded && showSidebar) {
            sidebarCollapsePending = true
        }
    }

    LaunchedEffect(keepFloatingPillExpanded, showSidebar) {
        if (!showSidebar || keepFloatingPillExpanded) {
            isFloatingPillIconOnly = false
        }
    }

    // Expand pill label briefly after navigating to a different root route
    LaunchedEffect(selectedDrawerRoute) {
        if (showSidebar && !isSidebarExpanded) {
            isFloatingPillIconOnly = false
            pillExpandRequestCount++
        }
    }
    // Behind the open menu the pill is already small: closing the menu used to show its wide label first,
    // which looked as if the menu grew once more.
    LaunchedEffect(isSidebarExpanded) {
        if (isSidebarExpanded) isFloatingPillIconOnly = true
    }

    // Live TV fork: Back with the menu open returns Home; once Home is showing it is the exit prompt.
    val backFromMenu: () -> Unit = {
        if (currentRoute == Screen.Home.route || currentRoute == Screen.Curio.route) onExitApp()
        else navigateToDrawerRoute(navController, currentRoute, Screen.Home.route)
    }

    BackHandler(
        enabled = currentRoute in rootRoutes &&
            currentRoute != Screen.Music.route &&
            !isSidebarExpanded &&
            !sidebarCollapsePending &&
            !com.nuvio.tv.livetv.ui.LiveTvGuideBack.reorderActive
    ) {
        if (System.currentTimeMillis() < com.nuvio.tv.livetv.ui.LiveTvGuideBack.suppressMenuUntilMs) {
            com.nuvio.tv.livetv.ui.LiveTvGuideBack.suppressMenuUntilMs = 0L
            return@BackHandler
        }
        // Back opens the side menu from every section, Home included (the same as Left).
        // With the menu open, the next Back shows the exit prompt on Home.
        isSidebarExpanded = true
        sidebarCollapsePending = false
        pendingSidebarFocusRequest = true
    }

    BackHandler(enabled = currentRoute in rootRoutes && isSidebarExpanded && !sidebarCollapsePending) {
        if (longPressBackHeld.value) return@BackHandler
        backFromMenu()
    }

    LaunchedEffect(sidebarCollapsePending, isSidebarExpanded, showSidebar) {
        if (!showSidebar || !sidebarCollapsePending) {
            return@LaunchedEffect
        }
        if (!isSidebarExpanded) {
            sidebarCollapsePending = false
            return@LaunchedEffect
        }
        delay(95L)
        isSidebarExpanded = false
        sidebarCollapsePending = false
    }

    // Auto-collapse the expanded sidebar after a short period of inactivity.
    // The timer resets every time focus moves between drawer items, so the

    // Auto-collapse the floating pill back to icon-only when the user reveals
    // its label (DPAD UP from content) and then leaves it idle. The DPAD DOWN
    // path already collapses it instantly, this just covers the case where the
    // user releases UP and walks away.
    LaunchedEffect(isFloatingPillIconOnly, keepFloatingPillExpanded, showSidebar, isSidebarExpanded, pillExpandRequestCount) {
        if (!showSidebar || isFloatingPillIconOnly || keepFloatingPillExpanded || isSidebarExpanded) {
            return@LaunchedEffect
        }
        delay(SIDEBAR_AUTO_COLLAPSE_DELAY_MS)
        isFloatingPillIconOnly = true
    }

    val sidebarVisible = showSidebar && (isSidebarExpanded || (!sidebarCollapsed && !hideSidebarRail))
    val sidebarHazeState = remember { HazeState() }
    // Panel is always laid out at full expanded width; open/close is
    // purely a graphicsLayer transform (scale + alpha) so Compose never
    // re-layouts and haze doesn't re-render blur every frame.
    val sidebarWidth = if (sidebarVisible) openSidebarWidth else collapsedSidebarWidth
    val animationEasing = if (sidebarVisible) FastOutSlowInEasing else FastOutLinearInEasing

    val sidebarSurfaceAlpha by animateFloatAsState(
        targetValue = if (isSidebarExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = if (isSidebarExpanded) 280 else 200, easing = animationEasing),
        label = "sidebarSurfaceAlpha"
    )
    val shouldApplySidebarHaze = showSidebar && modernSidebarBlurEnabled &&
        (isSidebarExpanded || !hideSidebarRail)
    val sidebarTransition = updateTransition(
        targetState = isSidebarExpanded,
        label = "sidebarTransition"
    )
    // Labels and icons are always at full size — the panel is rendered
    // complete and the open/close animation is purely graphicsLayer.
    val sidebarLabelAlpha = 1f
    val sidebarExpandProgress by sidebarTransition.animateFloat(
        transitionSpec = {
            if (targetState) {
                tween(durationMillis = NuvioMotion.tokens.durations.sidebarPanelIn, easing = FastOutSlowInEasing)
            } else {
                tween(durationMillis = NuvioMotion.tokens.durations.sidebarPanelOut, easing = LinearOutSlowInEasing)
            }
        },
        label = "sidebarExpandProgress"
    ) { expanded ->
        if (expanded) 1f else 0f
    }

    // derivedStateOf prevents per-frame recomposition — only triggers when the boolean crosses the threshold
    val sidebarBlocksContentKeys by remember { derivedStateOf { sidebarExpandProgress > 0.2f } }
    val sidebarShowExpandedPanel by remember { derivedStateOf { sidebarExpandProgress > 0.01f } }
    val sidebarShowCollapsedPill by remember { derivedStateOf { sidebarExpandProgress < 0.2f } }

    val sidebarIconScale = 1f

    // Live TV fork: back from the sidebar to Home, the Live TV row gets the highlight back only if
    // it had it when the sidebar opened (otherwise Nuvio returns to the row you were on).
    LaunchedEffect(isSidebarExpanded) {
        if (isSidebarExpanded) com.nuvio.tv.livetv.home.LiveTvHomeFocus.menuOpened()
        else if (currentRoute == Screen.Home.route) com.nuvio.tv.livetv.home.LiveTvHomeFocus.menuClosed()
        onSidebarExpandedChange(isSidebarExpanded)
    }

    // Live TV fork: Back in the Live TV list returns to the main menu.
    val liveTvListShowing = drawerItems.any { it.isGroup && it.groupOpen }
    BackHandler(enabled = currentRoute in rootRoutes && isSidebarExpanded && !sidebarCollapsePending && liveTvListShowing) {
        if (longPressBackHeld.value) return@BackHandler
        onToggleLiveTvGroup()
    }
    // Live TV fork: opening the Live TV list puts the highlight on its first page (or the one
    // you're on).
    var pendingLiveTvListFocus by remember { mutableStateOf(false) }
    LaunchedEffect(drawerItems, pendingLiveTvListFocus) {
        if (!pendingLiveTvListFocus) return@LaunchedEffect
        val pages = drawerItems.filter { it.isChild }
        if (pages.isEmpty()) return@LaunchedEffect
        val target = pages.firstOrNull { it.route == selectedDrawerRoute } ?: pages.first()
        repeat(2) { withFrameNanos { } }
        runCatching { drawerItemFocusRequesters[target.route]?.requestFocus() }
        pendingLiveTvListFocus = false
    }

    LaunchedEffect(isSidebarExpanded, sidebarCollapsePending, pendingContentFocusTransfer, showSidebar) {
        if (!showSidebar || !pendingContentFocusTransfer || isSidebarExpanded || sidebarCollapsePending) {
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        runCatching { contentFocusRequester.requestFocus() }
        pendingContentFocusTransfer = false
    }

    LaunchedEffect(isSidebarExpanded, pendingSidebarFocusRequest, showSidebar, selectedDrawerRoute) {
        if (!showSidebar || !pendingSidebarFocusRequest || !isSidebarExpanded) {
            return@LaunchedEffect
        }
        val targetRoute = selectedDrawerRoute ?: drawerItems.firstOrNull()?.route ?: run {
            pendingSidebarFocusRequest = false
            return@LaunchedEffect
        }
        val requester = drawerItemFocusRequesters[targetRoute] ?: run {
            pendingSidebarFocusRequest = false
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        runCatching { requester.requestFocus() }
        pendingSidebarFocusRequest = false
    }

    SidebarFocusRecoveryEffect(
        drawerItems = drawerItems,
        selectedDrawerRoute = selectedDrawerRoute,
        drawerItemFocusRequesters = drawerItemFocusRequesters,
        sidebarOwnsFocus = showSidebar && isSidebarExpanded && !sidebarCollapsePending,
        sidebarHasFocus = sidebarHasFocus
    )

    val topMenuGap = NuvioTheme.spacing.md
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { keyEvent ->
                // Consume all Back key events after long-press until released,
                // preventing the exit-app BackHandler from firing during the hold.
                if (longPressBackHeld.value && keyEvent.key == Key.Back) {
                    if (keyEvent.type == KeyEventType.KeyUp) longPressBackHeld.value = false
                    return@onPreviewKeyEvent true
                }
                // The menu is open: Back belongs to the exit confirmation, not to closing
                // the sidebar. Letting the drawer close here made the second Back return
                // to the startup page instead of offering to exit.
                if (keyEvent.key == Key.Back && isSidebarExpanded) {
                    // Consume the release as well; otherwise the sidebar's own handler
                    // still sees it and closes the menu after the prompt is shown.
                    if (keyEvent.type == KeyEventType.KeyUp) return@onPreviewKeyEvent true
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        if (liveTvListShowing) onToggleLiveTvGroup() else backFromMenu()
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (shouldApplySidebarHaze) Modifier.hazeSource(state = sidebarHazeState)
                    else Modifier
                )
                .onPreviewKeyEvent { keyEvent ->
                    // Long-press Back on a root route directly opens the sidebar,
                    // bypassing the "scroll row to start" BackHandler in home content.
                    if (keyEvent.key == Key.Back) {
                        if (
                            keyEvent.type == KeyEventType.KeyDown &&
                            showSidebar &&
                            !isSidebarExpanded &&
                            !sidebarCollapsePending &&
                            currentRoute in rootRoutes &&
                            // Live TV fork: in the guide and on Sports, holding Back returns to
                            // full screen (Sports opens the menu itself when nothing's playing).
                            // Music handles holding Back itself to jump to the player bar.
                            currentRoute != Screen.LiveTv.route &&
                            currentRoute != Screen.Sports.route &&
                            // OneTube: holding Back jumps to its Search page, so the page handles it.
                            currentRoute != Screen.YouTube.route &&
                            currentRoute != Screen.Music.route &&
                            keyEvent.nativeKeyEvent.isLongPress
                        ) {
                            if (!longPressBackHeld.value) {
                                longPressBackHeld.value = true
                                isSidebarExpanded = true
                                sidebarCollapsePending = false
                                pendingSidebarFocusRequest = true
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (longPressBackHeld.value) {
                            if (keyEvent.type == KeyEventType.KeyUp) longPressBackHeld.value = false
                            return@onPreviewKeyEvent true
                        }
                    }
                    if (
                        isSidebarExpanded &&
                        !sidebarCollapsePending &&
                        sidebarBlocksContentKeys &&
                        keyEvent.type == KeyEventType.KeyDown &&
                        isBlockedContentKey(keyEvent.key)
                    ) {
                        true
                    } else {
                        false
                    }
                }
                .onKeyEvent { keyEvent ->
                    if (showSidebar && !isSidebarExpanded && keyEvent.type == KeyEventType.KeyDown) {
                        if (!keepFloatingPillExpanded) {
                            when (keyEvent.key) {
                                Key.DirectionDown -> isFloatingPillIconOnly = true
                                Key.DirectionUp -> {
                                    isFloatingPillIconOnly = false
                                    pillExpandRequestCount++
                                }
                                else -> Unit
                            }
                        }
                        val openKey = if (atTop) Key.DirectionUp else if (isRtl) Key.DirectionRight else Key.DirectionLeft
                        val outwards = if (atTop) FocusDirection.Up else if (isRtl) FocusDirection.Right else FocusDirection.Left
                        if (keyEvent.key == openKey) {
                            // Live TV and Music use Left for their own navigation/focus. Back opens
                            // the Nuvio menu from those sections instead.
                            if (currentRoute == Screen.LiveTv.route || currentRoute == Screen.Music.route) {
                                false
                            } else if (focusManager.moveFocus(outwards)) {
                                // Preserve leftward row navigation even though the sidebar rail
                                // is hidden; open the menu only when content has no left target.
                                true
                            } else {
                                isSidebarExpanded = true
                                sidebarCollapsePending = false
                                pendingSidebarFocusRequest = true
                                true
                            }
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                }
        ) {
            CompositionLocalProvider(
                LocalSidebarExpanded provides isSidebarExpanded,
                LocalContentFocusRequester provides contentFocusRequester,
                LocalRequestAppExit provides onExitApp,
                LocalOpenSidebar provides {
                    isSidebarExpanded = true
                    sidebarCollapsePending = false
                    pendingSidebarFocusRequest = true
                }
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        // Menu at the top: the page makes room for it instead of showing behind it.
                        .graphicsLayer {
                            if (atTop && showSidebar) translationY = sidebarExpandProgress * (64.dp + topMenuGap * 2).toPx()
                        }
                ) {
                    NuvioNavHost(
                        navController = navController,
                        startDestination = startDestination,
                        hideBuiltInHeaders = hideBuiltInHeaders
                    )
                    GlobalStatsOverlay()
                    com.nuvio.tv.livetv.ui.LiveWindowHost(navController)
                    com.nuvio.tv.ui.screens.settings.PhoneTypeHint()
                    com.nuvio.tv.ui.screens.settings.PhoneHub()
                    com.nuvio.tv.ui.seerr.SeerrWatch()
                    CurioRatingPromptHost()
                }
            }
        }

        val clickItem: (String) -> Unit = click@{ targetRoute ->
            if (targetRoute == CLOCK_ROUTE) {
                com.nuvio.tv.ui.components.ClockStyle.next(context)
                return@click
            }
            // Live TV fork: Live TV opens its list; its "‹ Live TV" row goes back.
            if (targetRoute == LIVE_TV_GROUP_ROUTE) {
                if (drawerItems.none { it.isGroup && it.groupOpen }) pendingLiveTvListFocus = true
                onToggleLiveTvGroup()
                return@click
            }
            keyboardController?.hide()
            onNavigate(targetRoute)
            navigateToDrawerRoute(
                navController = navController,
                currentRoute = currentRoute,
                targetRoute = targetRoute
            )
            pendingSidebarFocusRequest = false
            isSidebarExpanded = false
            sidebarCollapsePending = false
            pendingContentFocusTransfer = currentRoute == targetRoute
        }

        if (atTop && showSidebar && (sidebarVisible || sidebarShowExpandedPanel)) {
            TopMenuBar(
                items = drawerItems,
                selectedRoute = selectedDrawerRoute,
                focusEnabled = keepSidebarFocusDuringCollapse,
                requesters = drawerItemFocusRequesters,
                profileRequester = profileFocusRequester,
                profile = activeProfileName.takeIf { hasSidebarProfileItem },
                profileColor = activeProfileColorHex,
                profilePicture = activeProfileAvatarImageUrl,
                onProfile = onSwitchProfile,
                onFocused = { focusedDrawerIndex = it },
                onClick = clickItem,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md)
                    .graphicsLayer {
                        alpha = sidebarSurfaceAlpha
                        translationY = -(1f - sidebarExpandProgress) * 48.dp.toPx()
                    }
                    .selectableGroup()
                    .onFocusChanged { sidebarHasFocus = it.hasFocus }
                    .onPreviewKeyEvent { keyEvent ->
                        if (!isSidebarExpanded || keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val forward = if (isRtl) Key.DirectionLeft else Key.DirectionRight
                        val back = if (isRtl) Key.DirectionRight else Key.DirectionLeft
                        when (keyEvent.key) {
                            forward, back -> {
                                // The profile comes first and has the number after the last page.
                                val order = (if (hasSidebarProfileItem) listOf(drawerItems.size) else emptyList()) + drawerItems.indices
                                val next = order.getOrNull(order.indexOf(focusedDrawerIndex) + if (keyEvent.key == forward) 1 else -1)
                                val requester = if (next == drawerItems.size) profileFocusRequester else next?.let { drawerItemFocusRequesters[drawerItems[it].route] }
                                runCatching { requester?.requestFocus() }
                                true
                            }
                            Key.DirectionDown -> {
                                pendingContentFocusTransfer = false
                                sidebarCollapsePending = true
                                true
                            }
                            Key.DirectionUp -> true
                            else -> false
                        }
                    }
            )
        }

        if (!atTop && showSidebar && (sidebarVisible || sidebarShowExpandedPanel)) {
            val showExpandedPanel = isSidebarExpanded || sidebarShowExpandedPanel
            val shade = androidx.compose.ui.graphics.lerp(NuvioTheme.colors.Background, NuvioTheme.palette.secondary, 0.05f)
            val shadeBrush = remember(shade) {
                Brush.horizontalGradient(0f to shade.copy(alpha = 0.98f), 0.55f to shade.copy(alpha = 0.92f), 0.8f to shade.copy(alpha = 0.55f), 1f to Color.Transparent)
            }

            // The menu is no box on top of the page: the page itself gets darker towards the edge.
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxHeight()
                    .width(openSidebarWidth * 1.7f)
                    .graphicsLayer { alpha = sidebarExpandProgress }
                    .background(shadeBrush)
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .width(openSidebarWidth)
                    .padding(start = NuvioTheme.spacing.lg - NuvioTheme.spacing.xxs, top = NuvioTheme.spacing.lg, bottom = NuvioTheme.spacing.md, end = NuvioTheme.spacing.sm)
                    .graphicsLayer {
                        // It only fades, together with the shade behind it: anything else looked like a twitch.
                        alpha = sidebarExpandProgress
                    }
                    .selectableGroup()
                    .onFocusChanged { sidebarHasFocus = it.hasFocus }
                    .onPreviewKeyEvent { keyEvent ->
                        if (!isSidebarExpanded || keyEvent.type != KeyEventType.KeyDown) {
                            return@onPreviewKeyEvent false
                        }
                        when (keyEvent.key) {
                            Key.DirectionUp -> {
                                if (focusedDrawerIndex == sidebarTopBoundaryIndex) {
                                    true
                                } else if (focusedDrawerIndex in 1..drawerItems.lastIndex) {
                                    // Live TV fork: straight to the item above (across the gap
                                    // above Settings, too).
                                    val prev = drawerItems[focusedDrawerIndex - 1].route
                                    val requester = drawerItemFocusRequesters[prev]
                                    if (requester == null || runCatching { requester.requestFocus() }.isFailure) {
                                        focusManager.moveFocus(FocusDirection.Up)
                                    }
                                    true
                                } else {
                                    // Move focus within the sidebar; consume unconditionally
                                    // so focus never escapes into the content behind.
                                    focusManager.moveFocus(FocusDirection.Up)
                                    true
                                }
                            }

                            Key.DirectionDown -> {
                                if (focusedDrawerIndex == drawerItems.lastIndex) {
                                    // Already at the bottom drawer item — stay put.
                                    true
                                } else if (focusedDrawerIndex == drawerItems.size && hasSidebarProfileItem) {
                                    // Profile → first drawer item: skip moveFocus (the
                                    // Spacer gap causes it to land in content) and
                                    // request the first drawer item directly.
                                    drawerItems.firstOrNull()?.route?.let { route ->
                                        drawerItemFocusRequesters[route]?.requestFocus()
                                    }
                                    true
                                } else if (focusedDrawerIndex in 0 until drawerItems.lastIndex) {
                                    // Live TV fork: straight to the next item. Settings sits at
                                    // the bottom after a gap; with fewer pages in the menu (no On
                                    // Demand or Recordings) the gap is big enough that moving
                                    // focus "down" landed on the page behind instead.
                                    val next = drawerItems[focusedDrawerIndex + 1].route
                                    val requester = drawerItemFocusRequesters[next]
                                    if (requester == null || runCatching { requester.requestFocus() }.isFailure) {
                                        focusManager.moveFocus(FocusDirection.Down)
                                    }
                                    true
                                } else {
                                    focusManager.moveFocus(FocusDirection.Down)
                                    true
                                }
                            }

                            Key.DirectionRight, Key.DirectionLeft -> {
                                val collapseKey = if (isRtl) Key.DirectionLeft else Key.DirectionRight
                                if (keyEvent.key == collapseKey) {
                                    pendingContentFocusTransfer = false
                                    sidebarCollapsePending = true
                                    true
                                } else {
                                    false
                                }
                            }

                            else -> false
                        }
                    }
            ) {
                if (showExpandedPanel) {
                    ModernSidebarBlurPanel(
                        drawerItems = drawerItems,
                        selectedDrawerRoute = selectedDrawerRoute,
                        keepSidebarFocusDuringCollapse = keepSidebarFocusDuringCollapse,
                        sidebarLabelAlpha = sidebarLabelAlpha,
                        sidebarIconScale = sidebarIconScale,
                        sidebarExpandProgress = sidebarExpandProgress,
                        drawerItemFocusRequesters = drawerItemFocusRequesters,
                        onDrawerItemFocused = { focusedDrawerIndex = it },
                        onDrawerItemClick = clickItem,
                        activeProfileName = activeProfileName,
                        activeProfileColorHex = activeProfileColorHex,
                        activeProfileAvatarImageUrl = activeProfileAvatarImageUrl,
                        showProfileSelector = showProfileSelector,
                        onSwitchProfile = onSwitchProfile
                    )
                }
            }

            if (
                !sidebarCollapsed &&
                !hideSidebarRail &&
                sidebarShowCollapsedPill &&
                selectedDrawerRoute != Screen.Search.route
            ) {
                CollapsedSidebarPill(
                    label = selectedDrawerItem.pillLabel ?: selectedDrawerItem.label,
                    iconRes = selectedDrawerItem.iconRes,
                    // Live TV fork: the Guide page shows as "Live TV" in the pill.
                    icon = if (selectedDrawerItem.route == Screen.LiveTv.route) Icons.Default.LiveTv else selectedDrawerItem.icon,
                    iconOnly = isFloatingPillIconOnly && !keepFloatingPillExpanded,
                    blurEnabled = modernSidebarBlurEnabled,
                    hazeState = if (modernSidebarBlurEnabled) sidebarHazeState else null,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset {
                            IntOffset(
                                (NuvioTheme.spacing.lg - NuvioTheme.spacing.xxs).roundToPx(),
                                NuvioTheme.spacing.lg.roundToPx()
                            )
                        }
                        .graphicsLayer {
                            val progress = sidebarExpandProgress
                            // Never both at once: the larger words of this one looked like the menu growing.
                            alpha = (1f - progress / 0.2f).coerceIn(0f, 1f)
                        },
                    onExpand = {
                        isSidebarExpanded = true
                        sidebarCollapsePending = false
                        pendingSidebarFocusRequest = true
                    }
                )
            }
        }
    }
}

@Composable
private fun CollapsedSidebarPill(
    label: String,
    iconRes: Int?,
    icon: ImageVector?,
    iconOnly: Boolean,
    blurEnabled: Boolean,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit
) {
    val pillShape = RoundedCornerShape(NuvioRadii.tokens.full)
    val colors = NuvioTheme.colors
    val bgElevated = colors.BackgroundElevated
    val bgCard = colors.BackgroundCard
    val borderBase = colors.Border
    val mediaColors = colors.media
    val pillBackgroundBrush = remember(blurEnabled) {
        val alpha = if (blurEnabled) 0.65f else 0.96f
        Brush.verticalGradient(listOf(
            Color(0xFF1C1C1E).copy(alpha = alpha),
            Color(0xFF1C1C1E).copy(alpha = alpha)
        ))
    }

    Row(
        modifier = modifier
            .focusProperties { canFocus = false }
            .clickable(onClick = onExpand)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = NuvioTheme.spacing.hairline, vertical = NuvioTheme.spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .height(NuvioTheme.sizes.player.control)
                .clip(pillShape)
                .then(
                    if (blurEnabled && hazeState != null) {
                        Modifier.hazeEffect(state = hazeState) {
                            blurRadius = 24.dp
                            inputScale = HazeInputScale.Fixed(0.66f)
                        }
                    } else {
                        Modifier
                    }
                )
                .background(brush = pillBackgroundBrush, shape = pillShape)
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .padding(start = 5.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(NuvioTheme.sizes.sidebar.leadingVisual),
                    contentAlignment = Alignment.Center
                ) {
                    DrawerItemIcon(
                        iconRes = iconRes,
                        icon = icon,
                        tint = NuvioTheme.colors.text.onOverlay,
                        modifier = Modifier
                            .size(NuvioTheme.sizes.sidebar.leadingVisual - NuvioTheme.spacing.md)
                            .offset(y = (-0.5).dp)
                    )
                }

                AnimatedVisibility(
                    visible = !iconOnly,
                    enter = expandHorizontally(
                            animationSpec = tween(NuvioMotion.tokens.durations.fast, easing = FastOutSlowInEasing),
                            expandFrom = Alignment.Start,
                            clip = true
                        ),
                    exit = shrinkHorizontally(
                            animationSpec = tween(NuvioMotion.tokens.durations.fast, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Start,
                            clip = true
                        )
                ) {
                    Text(
                        text = label,
                        color = NuvioTheme.colors.text.onOverlay,
                        style = androidx.tv.material3.MaterialTheme.typography.titleLarge.copy(
                            lineHeight = 30.sp
                        ),
                        modifier = Modifier
                            .padding(start = 9.dp, end = NuvioTheme.spacing.md - 5.dp)
                            .offset(y = (-0.5).dp),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun navigateToDrawerRoute(
    navController: NavHostController,
    currentRoute: String?,
    targetRoute: String
) {
    // Live TV fork: Search picked from the side menu always shows everything, even when the
    // search screen on top was opened from the guide or On Demand (their limited scope).
    if (targetRoute == Screen.Search.route) {
        com.nuvio.tv.livetv.ui.LiveTvSearchBridge.origin.value = com.nuvio.tv.livetv.ui.LiveTvSearchBridge.HOME
    }
    if (currentRoute == targetRoute) {
        if (targetRoute == Screen.Home.route) {
            // Scroll Home to top by clearing saved focus/scroll state on the ViewModel.
            val homeEntry = try {
                navController.getBackStackEntry(Screen.Home.route)
            } catch (_: IllegalArgumentException) {
                // "home" not yet on the back stack (e.g. nav graph not fully initialized).
                return
            }
            val homeViewModel = androidx.lifecycle.ViewModelProvider(homeEntry)[com.nuvio.tv.ui.screens.home.HomeViewModel::class.java]
            homeViewModel.requestScrollToTop()
        }
        return
    }
    try {
        if (targetRoute == Screen.Settings.route) {
            // Settings opens on top of the section it came from, so Back returns to that section.
            navController.navigate(targetRoute) { launchSingleTop = true }
        } else {
            navController.navigate(targetRoute) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    } catch (e: IllegalArgumentException) {
        Log.w("NuvioNavigation", "Route not found in nav graph: $targetRoute", e)
    }
}

private fun isBlockedContentKey(key: Key): Boolean {
    return key == Key.DirectionUp ||
        key == Key.DirectionDown ||
        key == Key.DirectionLeft ||
        key == Key.DirectionRight ||
        key == Key.DirectionCenter ||
        key == Key.Enter
}

@Composable
private fun DrawerItemIcon(
    iconRes: Int?,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    tint: Color = androidx.tv.material3.LocalContentColor.current,
    brush: Brush? = null
) {
    val iconModifier = if (brush == null) {
        modifier
    } else {
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                onDrawWithContent {
                    drawContent()
                    drawRect(brush = brush, blendMode = BlendMode.SrcIn)
                }
            }
    }
    val iconTint = if (brush == null) tint else Color.White
    when {
        icon != null -> Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = iconModifier
        )

        iconRes != null -> Icon(
            painter = rememberRawSvgPainter(iconRes),
            contentDescription = null,
            tint = iconTint,
            modifier = iconModifier
        )
    }
}

object LocaleCache {
    const val UNSET = "__UNSET__"

    @Volatile
    var localeTag: String = UNSET
}
