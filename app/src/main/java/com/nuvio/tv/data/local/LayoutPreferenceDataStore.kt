package com.nuvio.tv.data.local

import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.LocalHomeCatalogSettingsState
import com.nuvio.tv.core.sync.SyncHomeCatalogPayload
import com.nuvio.tv.core.sync.buildHomeCatalogSyncPayload
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.core.sync.homeCollectionKey
import com.nuvio.tv.core.sync.withLocalServerKeys
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CardDepthStyle
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.ContinueWatchingClickAction
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_EDGE_COVERAGE
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_EDGE_STRENGTH
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_SHEEN_STRENGTH
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.EpisodeOptionsOverlayStyle
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.DetailImdbRatingsVisibility
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.HomeImdbRatingsVisibility
import com.nuvio.tv.domain.model.SectionScale
import com.nuvio.tv.domain.model.SectionScales
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LayoutPreferenceDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val TAG = "LayoutPreferenceDS"
        private const val FEATURE = "layout_settings"
        private const val DEFAULT_POSTER_CARD_WIDTH_DP = 126
        private const val DEFAULT_POSTER_CARD_HEIGHT_DP = 189
        private const val DEFAULT_POSTER_CARD_CORNER_RADIUS_DP = 12
        private const val DEFAULT_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS = 3
        private const val MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS = 0
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private val gson = Gson()

    private val layoutKey = stringPreferencesKey("selected_layout")
    private val hasChosenKey = booleanPreferencesKey("has_chosen_layout")
    private val heroCatalogKey = stringPreferencesKey("hero_catalog_key")
    private val heroCatalogKeysKey = stringPreferencesKey("hero_catalog_keys")
    private val homeCatalogOrderKeysKey = stringPreferencesKey("home_catalog_order_keys")
    private val disabledHomeCatalogKeysKey = stringPreferencesKey("disabled_home_catalog_keys")
    private val customCatalogTitlesKey = stringPreferencesKey("custom_catalog_titles")
    private val sidebarCollapsedKey = booleanPreferencesKey("sidebar_collapsed_by_default")
    private val modernSidebarEnabledKey = booleanPreferencesKey("modern_sidebar_enabled")
    private val legacyModernSidebarEnabledKey = booleanPreferencesKey("glass_sidepanel_enabled")
    private val modernSidebarBlurEnabledKey = booleanPreferencesKey("modern_sidebar_blur_enabled")
    private val modernLandscapePostersEnabledKey = booleanPreferencesKey("modern_landscape_posters_enabled")
    private val heroSectionEnabledKey = booleanPreferencesKey("hero_section_enabled")
    private val posterLabelsEnabledKey = booleanPreferencesKey("poster_labels_enabled")
    private val catalogAddonNameEnabledKey = booleanPreferencesKey("catalog_addon_name_enabled")
    private val catalogTypeSuffixEnabledKey = booleanPreferencesKey("catalog_type_suffix_enabled")
    private val classicFocusGradientEnabledKey = booleanPreferencesKey("classic_focus_gradient_enabled")
    private val focusedPosterBackdropExpandEnabledKey = booleanPreferencesKey("focused_poster_backdrop_expand_enabled")
    private val focusedPosterBackdropExpandDelaySecondsKey = intPreferencesKey("focused_poster_backdrop_expand_delay_seconds")
    private val focusedPosterBackdropTrailerEnabledKey = booleanPreferencesKey("focused_poster_backdrop_trailer_enabled")
    private val focusedPosterBackdropTrailerMutedKey = booleanPreferencesKey("focused_poster_backdrop_trailer_muted")
    private val focusedPosterTrailerContinueInDetailsKey = booleanPreferencesKey("focused_poster_trailer_continue_in_details")
    private val focusedPosterBackdropTrailerPlaybackTargetKey =
        stringPreferencesKey("focused_poster_backdrop_trailer_playback_target")
    private val posterCardWidthDpKey = intPreferencesKey("poster_card_width_dp")
    private val homeTileWidthDpKey = intPreferencesKey("home_tile_width_dp")
    private val liveTvRowWidthDpKey = intPreferencesKey("live_tv_home_row_width_dp")
    private val upcomingRowWidthDpKey = intPreferencesKey("upcoming_home_row_width_dp")
    private val upcomingRowEnabledKey = booleanPreferencesKey("upcoming_home_row_enabled")
    private val posterCardHeightDpKey = intPreferencesKey("poster_card_height_dp")
    private val posterCardCornerRadiusDpKey = intPreferencesKey("poster_card_corner_radius_dp")
    // Live TV fork: one text and one interface percentage for each top-level section.
    private val sectionTextScaleKeys = SectionScales.ALL.associateWith {
        intPreferencesKey("section_text_scale_$it")
    }
    private val sectionUiScaleKeys = SectionScales.ALL.associateWith {
        intPreferencesKey("section_ui_scale_$it")
    }
    private val cardDepthEnabledKey = booleanPreferencesKey("card_depth_enabled")
    private val cardDepthEdgeStrengthKey = intPreferencesKey("card_depth_edge_strength")
    private val cardDepthSheenStrengthKey = intPreferencesKey("card_depth_sheen_strength")
    private val cardDepthEdgeCoverageKey = intPreferencesKey("card_depth_edge_coverage")
    private val cardDepthPostersEnabledKey = booleanPreferencesKey("card_depth_posters_enabled")
    private val cardDepthContinueWatchingEnabledKey = booleanPreferencesKey("card_depth_continue_watching_enabled")
    private val cardDepthEpisodeCardsEnabledKey = booleanPreferencesKey("card_depth_episode_cards_enabled")
    private val cardDepthCastEnabledKey = booleanPreferencesKey("card_depth_cast_enabled")
    private val cardDepthTrailersEnabledKey = booleanPreferencesKey("card_depth_trailers_enabled")
    private val blurUnwatchedEpisodesKey = booleanPreferencesKey("blur_unwatched_episodes")
    private val detailSeasonPostersEnabledKey = booleanPreferencesKey("detail_season_posters_enabled")
    private val randomEpisodeEnabledKey = booleanPreferencesKey("random_episode_enabled")
    private val startupSplashEnabledKey = booleanPreferencesKey("startup_splash_enabled")
    private val alwaysShowLandscapeClearlogoKey = booleanPreferencesKey("always_show_landscape_clearlogo")
    private val heroDescriptionAutoScrollEnabledKey = booleanPreferencesKey("hero_description_auto_scroll_enabled")
    private val episodeOptionsOverlayStyleKey = stringPreferencesKey("episode_options_overlay_style")
    private val homeImdbRatingsVisibilityKey = stringPreferencesKey("home_imdb_ratings_visibility")
    private val detailImdbRatingsVisibilityKey = stringPreferencesKey("detail_imdb_ratings_visibility")
    private val useEpisodeThumbnailsInCwKey = booleanPreferencesKey("use_episode_thumbnails_in_cw")
    private val showContinueWatchingEpisodeCountKey = booleanPreferencesKey("show_continue_watching_episode_count")
    private val continueWatchingEnabledKey = booleanPreferencesKey("continue_watching_enabled")
    private val continueWatchingCardStyleKey = stringPreferencesKey("continue_watching_card_style")
    private val showUnairedNextUpKey = booleanPreferencesKey("show_unaired_next_up")
    private val nextUpFromFurthestEpisodeKey = booleanPreferencesKey("next_up_from_furthest_episode")
    private val blurContinueWatchingNextUpKey = booleanPreferencesKey("blur_continue_watching_next_up")
    private val continueWatchingSortModeKey = stringPreferencesKey("continue_watching_sort_mode")
    private val continueWatchingClickActionKey = stringPreferencesKey("continue_watching_click_action")
    private val detailPageTrailerButtonEnabledKey = booleanPreferencesKey("detail_page_trailer_button_enabled")
    private val preferExternalMetaAddonDetailKey = booleanPreferencesKey("prefer_external_meta_addon_detail")
    private val modernHeroFullScreenBackdropKey = booleanPreferencesKey("modern_hero_full_screen_backdrop")
    private val hideUnreleasedContentKey = booleanPreferencesKey("hide_unreleased_content")
    private val showFullReleaseDateKey = booleanPreferencesKey("show_full_release_date")
    private val memoryOnlyVerticalScrollKey = booleanPreferencesKey("memory_only_vertical_scroll")
    private val smoothBringIntoViewEnabledKey = booleanPreferencesKey("smooth_bring_into_view_enabled")
    private val fastHorizontalNavigationEnabledKey = booleanPreferencesKey("fast_horizontal_navigation_enabled")
    private val followAddonsOrderKey = booleanPreferencesKey("follow_addons_order")
    private val composeHighlighterEnabledKey = booleanPreferencesKey("compose_highlighter_enabled")

    /** Navigation sound: off by default, so nothing changes for people who never asked for it. */
    private val uiSoundsEnabledKey = booleanPreferencesKey("ui_sounds_enabled")
    /** Which sound: one of [com.nuvio.tv.core.sound.UiSound]. */
    private val uiSoundChoiceKey = stringPreferencesKey("ui_sound_choice")
    /** 0-100, applied to the chosen sound. */
    private val uiSoundVolumeKey = intPreferencesKey("ui_sound_volume")

    private val customPosterUrlPatternKey = stringPreferencesKey("custom_poster_url_pattern")
    private val customPosterEnabledScreensKey = stringPreferencesKey("custom_poster_enabled_screens")

    private fun <T> profileFlow(extract: (prefs: androidx.datastore.preferences.core.Preferences) -> T): Flow<T> =
        profileManager.activeProfileId.flatMapLatest { pid ->
            factory.get(pid, FEATURE).data.map { prefs -> extract(prefs) }
        }

    private fun Preferences.getStringOrMigrateSet(key: Preferences.Key<String>): String? {
        return try {
            this[key]
        } catch (e: ClassCastException) {
            val setKey = stringSetPreferencesKey(key.name)
            val legacySet = try { this[setKey] } catch (_: Exception) { null }
            if (legacySet != null) {
                Log.w(TAG, "Key '${key.name}' stored as Set instead of String (${legacySet.size} items), converting")
                gson.toJson(legacySet.toList())
            } else {
                Log.e(TAG, "ClassCastException for key '${key.name}' but no Set value found", e)
                null
            }
        }
    }

    private fun positiveOrDefault(value: Int?, defaultValue: Int): Int =
        value?.takeIf { it > 0 } ?: defaultValue

    val selectedLayout: Flow<HomeLayout> = profileFlow { prefs ->
        val layoutName = prefs[layoutKey] ?: HomeLayout.MODERN.name
        try {
            HomeLayout.valueOf(layoutName)
        } catch (e: IllegalArgumentException) {
            HomeLayout.MODERN
        }
    }

    val continueWatchingEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[continueWatchingEnabledKey] ?: true
    }

    val continueWatchingCardStyle: Flow<ContinueWatchingCardStyle> = profileFlow { prefs ->
        val styleName = prefs[continueWatchingCardStyleKey] ?: ContinueWatchingCardStyle.CARD.name
        try {
            ContinueWatchingCardStyle.valueOf(styleName)
        } catch (e: IllegalArgumentException) {
            ContinueWatchingCardStyle.CARD
        }
    }

    val hasChosenLayout: Flow<Boolean> = profileFlow { prefs ->
        prefs[hasChosenKey] ?: false
    }

    val heroCatalogSelections: Flow<List<String>> = profileFlow { prefs ->
        val multiSelection = parseCatalogKeys(prefs.getStringOrMigrateSet(heroCatalogKeysKey))
        if (multiSelection.isNotEmpty()) {
            multiSelection
        } else {
            prefs.getStringOrMigrateSet(heroCatalogKey)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::listOf)
                .orEmpty()
        }
    }

    val heroCatalogSelection: Flow<String?> = heroCatalogSelections.map { selections ->
        selections.firstOrNull()
    }

    private fun takesMainAddons(profileId: Int): Boolean =
        profileManager.profiles.value.any { it.id == profileId && !it.isPrimary && it.usesPrimaryAddons }

    /**
     * How the start page is arranged. A profile that takes its add-ons from the main one starts with that one's
     * arrangement, and has its own from the first change on.
     */
    private fun arrangement(key: Preferences.Key<String>): Flow<String?> =
        combine(profileManager.activeProfileId, profileManager.profiles) { id, _ -> id to takesMainAddons(id) }
            .distinctUntilChanged()
            .flatMapLatest { (id, shared) ->
                val own = store(id).data.map { it.getStringOrMigrateSet(key) }
                if (shared) combine(own, store(1).data.map { it.getStringOrMigrateSet(key) }) { mine, main -> mine ?: main } else own
            }
            .distinctUntilChanged()

    /** Nothing at all is a choice too: without it the main profile's would show again. */
    private fun MutablePreferences.keep(key: Preferences.Key<String>, json: String?, profileId: Int = profileManager.activeProfileId.value) {
        if (json != null) this[key] = json else if (takesMainAddons(profileId)) this[key] = "" else remove(key)
    }

    val homeCatalogOrderKeys: Flow<List<String>> = arrangement(homeCatalogOrderKeysKey).map(::parseCatalogKeys)

    val disabledHomeCatalogKeys: Flow<List<String>> = arrangement(disabledHomeCatalogKeysKey).map(::parseCatalogKeys)

    val customCatalogTitles: Flow<Map<String, String>> = arrangement(customCatalogTitlesKey).map(::parseCustomTitles)

    val sidebarCollapsedByDefault: Flow<Boolean> = profileFlow { prefs ->
        prefs[sidebarCollapsedKey] ?: false
    }

    val modernSidebarEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernSidebarEnabledKey] ?: prefs[legacyModernSidebarEnabledKey] ?: false
    }

    val modernSidebarBlurEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernSidebarBlurEnabledKey] ?: false
    }

    val modernLandscapePostersEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernLandscapePostersEnabledKey] ?: false
    }

    val modernHeroFullScreenBackdropEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[modernHeroFullScreenBackdropKey] ?: false
    }

    val heroSectionEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[heroSectionEnabledKey] ?: true
    }

    val discoverLocation: Flow<DiscoverLocation> = profileFlow { prefs ->
        val stored = prefs[discoverLocationKey] ?: DiscoverLocation.IN_SEARCH.name
        runCatching { DiscoverLocation.valueOf(stored) }
            .getOrDefault(DiscoverLocation.IN_SEARCH)
    }

    val lastNonOffDiscoverLocation: Flow<DiscoverLocation> = profileFlow { prefs ->
        val stored = prefs[lastNonOffDiscoverLocationKey]
            ?.takeIf { it != DiscoverLocation.OFF.name }
        val fallback = prefs[discoverLocationKey]
            ?.takeIf { it != DiscoverLocation.OFF.name }
        val source = stored ?: fallback ?: DiscoverLocation.IN_SEARCH.name
        runCatching { DiscoverLocation.valueOf(source) }
            .getOrDefault(DiscoverLocation.IN_SEARCH)
    }

    val posterLabelsEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[posterLabelsEnabledKey] ?: true
    }

    val catalogAddonNameEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[catalogAddonNameEnabledKey] ?: true
    }

    val catalogTypeSuffixEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[catalogTypeSuffixEnabledKey] ?: true
    }

    val classicFocusGradientEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[classicFocusGradientEnabledKey] ?: false
    }

    val focusedPosterBackdropExpandEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[focusedPosterBackdropExpandEnabledKey] ?: true
    }

    val focusedPosterBackdropExpandDelaySeconds: Flow<Int> = profileFlow { prefs ->
        (prefs[focusedPosterBackdropExpandDelaySecondsKey]
            ?: DEFAULT_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)
            .coerceAtLeast(MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)
    }

    val focusedPosterBackdropTrailerEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[focusedPosterBackdropTrailerEnabledKey] ?: false
    }

    val focusedPosterBackdropTrailerMuted: Flow<Boolean> = profileFlow { prefs ->
        prefs[focusedPosterBackdropTrailerMutedKey] ?: true
    }

    val focusedPosterTrailerContinueInDetails: Flow<Boolean> = profileFlow { prefs ->
        prefs[focusedPosterTrailerContinueInDetailsKey] ?: false
    }

    val focusedPosterBackdropTrailerPlaybackTarget: Flow<FocusedPosterTrailerPlaybackTarget> =
        profileFlow { prefs ->
            val stored = prefs[focusedPosterBackdropTrailerPlaybackTargetKey]
                ?: FocusedPosterTrailerPlaybackTarget.HERO_MEDIA.name
            runCatching { FocusedPosterTrailerPlaybackTarget.valueOf(stored) }
                .getOrDefault(FocusedPosterTrailerPlaybackTarget.HERO_MEDIA)
        }

    val posterCardWidthDp: Flow<Int> = profileFlow { prefs ->
        positiveOrDefault(prefs[posterCardWidthDpKey], DEFAULT_POSTER_CARD_WIDTH_DP)
    }

    /**
     * Live TV fork: the Home tile size as a poster-width preset (104–140). A tile is the size of a
     * landscape poster at that preset. Null follows the poster Width setting, exactly as before.
     */
    val homeTileWidthDp: Flow<Int?> = profileFlow { prefs ->
        prefs[homeTileWidthDpKey]?.takeIf { it > 0 }
    }

    val liveTvRowWidthDp: Flow<Int> = profileFlow { prefs ->
        (prefs[liveTvRowWidthDpKey] ?: 126).coerceIn(88, 140)
    }

    val upcomingRowWidthDp: Flow<Int> = profileFlow { prefs ->
        (prefs[upcomingRowWidthDpKey] ?: 126).coerceIn(88, 140)
    }

    val upcomingRowEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[upcomingRowEnabledKey] ?: true
    }

    init {
        // The Home layouts publish their tile; this scales it against the poster width they
        // already size their tiles from, so "follow poster Width" is exactly 1.
        scope.launch {
            kotlinx.coroutines.flow.combine(posterCardWidthDp, homeTileWidthDp) { poster, tile ->
                if (tile == null) 1f else tile / poster.toFloat()
            }.collect { com.nuvio.tv.ui.components.HomeTiles.setScale(it) }
        }
        scope.launch {
            liveTvRowWidthDp.collect { width ->
                com.nuvio.tv.ui.components.HomeTiles.setLiveTvScale(width / 126f)
            }
        }
        scope.launch {
            upcomingRowWidthDp.collect { width ->
                com.nuvio.tv.ui.components.HomeTiles.setUpcomingScale(width / 126f)
            }
        }
    }

    val posterCardHeightDp: Flow<Int> = profileFlow { prefs ->
        positiveOrDefault(prefs[posterCardHeightDpKey], DEFAULT_POSTER_CARD_HEIGHT_DP)
    }

    val posterCardCornerRadiusDp: Flow<Int> = profileFlow { prefs ->
        prefs[posterCardCornerRadiusDpKey] ?: DEFAULT_POSTER_CARD_CORNER_RADIUS_DP
    }

    // Live TV fork: per-section text and interface size for the current profile.
    val sectionScales: Flow<Map<String, SectionScale>> = profileFlow { prefs ->
        SectionScales.ALL.associateWith { key ->
            val default = SectionScales.defaultFor(key)
            SectionScale(
                textPercent = SectionScales.clamp(
                    prefs[sectionTextScaleKeys.getValue(key)] ?: default.textPercent
                ),
                uiPercent = SectionScales.clamp(
                    prefs[sectionUiScaleKeys.getValue(key)] ?: default.uiPercent
                )
            )
        }
    }

    val cardDepthStyle: Flow<CardDepthStyle> = profileFlow { prefs ->
        CardDepthStyle(
            enabled = prefs[cardDepthEnabledKey] ?: false,
            edgeStrength = (prefs[cardDepthEdgeStrengthKey]
                ?: DEFAULT_CARD_DEPTH_EDGE_STRENGTH).coerceIn(0, 100),
            sheenStrength = (prefs[cardDepthSheenStrengthKey]
                ?: DEFAULT_CARD_DEPTH_SHEEN_STRENGTH).coerceIn(0, 100),
            edgeCoverage = (prefs[cardDepthEdgeCoverageKey]
                ?: DEFAULT_CARD_DEPTH_EDGE_COVERAGE).coerceIn(0, 100),
            postersEnabled = prefs[cardDepthPostersEnabledKey] ?: true,
            continueWatchingEnabled = prefs[cardDepthContinueWatchingEnabledKey] ?: true,
            episodeCardsEnabled = prefs[cardDepthEpisodeCardsEnabledKey] ?: true,
            castEnabled = prefs[cardDepthCastEnabledKey] ?: true,
            trailersEnabled = prefs[cardDepthTrailersEnabledKey] ?: true
        )
    }

    val blurUnwatchedEpisodes: Flow<Boolean> = profileFlow { prefs ->
        prefs[blurUnwatchedEpisodesKey] ?: false
    }

    val detailSeasonPostersEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[detailSeasonPostersEnabledKey] ?: false
    }

    val randomEpisodeEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[randomEpisodeEnabledKey] ?: false
    }

    fun randomEpisodeEnabledForProfile(profileId: Int): Flow<Boolean> =
        factory.get(profileId, FEATURE).data.map { it[randomEpisodeEnabledKey] ?: false }

    val startupSplashEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[startupSplashEnabledKey] ?: true
    }

    val alwaysShowLandscapeClearlogo: Flow<Boolean> = profileFlow { prefs ->
        prefs[alwaysShowLandscapeClearlogoKey] ?: false
    }

    val heroDescriptionAutoScrollEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[heroDescriptionAutoScrollEnabledKey] ?: false
    }

    val episodeOptionsOverlayStyle: Flow<EpisodeOptionsOverlayStyle> = profileFlow { prefs ->
        val stored = prefs[episodeOptionsOverlayStyleKey] ?: EpisodeOptionsOverlayStyle.BLUR.name
        runCatching { EpisodeOptionsOverlayStyle.valueOf(stored) }
            .getOrDefault(EpisodeOptionsOverlayStyle.BLUR)
    }

    val homeImdbRatingsVisibility: Flow<HomeImdbRatingsVisibility> = profileFlow { prefs ->
        val stored = prefs[homeImdbRatingsVisibilityKey] ?: HomeImdbRatingsVisibility.SHOW_ALL.name
        runCatching { HomeImdbRatingsVisibility.valueOf(stored) }
            .getOrDefault(HomeImdbRatingsVisibility.SHOW_ALL)
    }

    val detailImdbRatingsVisibility: Flow<DetailImdbRatingsVisibility> = profileFlow { prefs ->
        val stored = prefs[detailImdbRatingsVisibilityKey] ?: DetailImdbRatingsVisibility.SHOW_ALL.name
        runCatching { DetailImdbRatingsVisibility.valueOf(stored) }
            .getOrDefault(DetailImdbRatingsVisibility.SHOW_ALL)
            .asEpisodeVisibility()
    }

    val useEpisodeThumbnailsInCw: Flow<Boolean> = profileFlow { prefs ->
        prefs[useEpisodeThumbnailsInCwKey] ?: true
    }

    val showContinueWatchingEpisodeCount: Flow<Boolean> = profileFlow { prefs ->
        prefs[showContinueWatchingEpisodeCountKey] ?: true
    }

    val showUnairedNextUp: Flow<Boolean> = profileFlow { prefs ->
        prefs[showUnairedNextUpKey] ?: true
    }

    val nextUpFromFurthestEpisode: StateFlow<Boolean> = profileFlow { prefs ->
        prefs[nextUpFromFurthestEpisodeKey] ?: true
    }.stateIn(scope, SharingStarted.Eagerly, true)

    val blurContinueWatchingNextUp: Flow<Boolean> = profileFlow { prefs ->
        prefs[blurContinueWatchingNextUpKey] ?: false
    }

    val continueWatchingSortMode: Flow<ContinueWatchingSortMode> = profileFlow { prefs ->
        val stored = prefs[continueWatchingSortModeKey] ?: ContinueWatchingSortMode.DEFAULT.name
        runCatching { ContinueWatchingSortMode.valueOf(stored) }
            .getOrDefault(ContinueWatchingSortMode.DEFAULT)
    }

    val continueWatchingClickAction: Flow<ContinueWatchingClickAction> = profileFlow { prefs ->
        val stored = prefs[continueWatchingClickActionKey] ?: ContinueWatchingClickAction.STREAM.name
        runCatching { ContinueWatchingClickAction.valueOf(stored) }
            .getOrDefault(ContinueWatchingClickAction.STREAM)
    }

    val detailPageTrailerButtonEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[detailPageTrailerButtonEnabledKey] ?: true
    }

    val preferExternalMetaAddonDetail: StateFlow<Boolean> = profileFlow { prefs ->
        prefs[preferExternalMetaAddonDetailKey] ?: true
    }.stateIn(scope, SharingStarted.Eagerly, true)

    val hideUnreleasedContent: Flow<Boolean> = profileFlow { prefs ->
        prefs[hideUnreleasedContentKey] ?: false
    }

    val showFullReleaseDate: Flow<Boolean> = profileFlow { prefs ->
        prefs[showFullReleaseDateKey] ?: true
    }

    val memoryOnlyVerticalScroll: Flow<Boolean> = profileFlow { prefs ->
        prefs[memoryOnlyVerticalScrollKey] ?: true
    }

    val smoothBringIntoViewEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[smoothBringIntoViewEnabledKey] ?: true
    }

    val fastHorizontalNavigationEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[fastHorizontalNavigationEnabledKey] ?: false
    }

    val followAddonsOrder: Flow<Boolean> = profileFlow { prefs ->
        prefs[followAddonsOrderKey] ?: false
    }

    val composeHighlighterEnabled: Flow<Boolean> = profileFlow { prefs ->
        prefs[composeHighlighterEnabledKey] ?: false
    }

    // ---------------------------------------------------------------- navigation sound

    val uiSoundsEnabled: Flow<Boolean> = profileFlow { prefs -> prefs[uiSoundsEnabledKey] ?: false }

    val uiSoundChoice: Flow<String> = profileFlow { prefs ->
        prefs[uiSoundChoiceKey] ?: com.nuvio.tv.core.sound.UiSound.DEFAULT.id
    }

    val uiSoundVolume: Flow<Int> = profileFlow { prefs ->
        (prefs[uiSoundVolumeKey] ?: 70).coerceIn(0, 100)
    }

    suspend fun setUiSoundsEnabled(enabled: Boolean) = store().edit { it[uiSoundsEnabledKey] = enabled }

    suspend fun setUiSoundChoice(id: String) = store().edit { it[uiSoundChoiceKey] = id }

    suspend fun setUiSoundVolume(percent: Int) = store().edit { it[uiSoundVolumeKey] = percent.coerceIn(0, 100) }

    /** Custom poster URL pattern with `{placeholder}` tokens. Empty string means disabled. */
    val customPosterUrlPattern: Flow<String> = profileFlow { prefs ->
        prefs[customPosterUrlPatternKey] ?: ""
    }

    val customPosterEnabledScreens: Flow<Set<com.nuvio.tv.core.poster.CustomPosterScreen>> = profileFlow { prefs ->
        com.nuvio.tv.core.poster.CustomPosterScreen.fromStorageValue(prefs[customPosterEnabledScreensKey])
    }

    suspend fun setMemoryOnlyVerticalScroll(enabled: Boolean) {
        store().edit { prefs ->
            prefs[memoryOnlyVerticalScrollKey] = enabled
        }
    }

    suspend fun setSmoothBringIntoViewEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[smoothBringIntoViewEnabledKey] = enabled
        }
    }

    suspend fun setFastHorizontalNavigationEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[fastHorizontalNavigationEnabledKey] = enabled
        }
    }

    suspend fun setFollowAddonsOrder(enabled: Boolean) {
        store().edit { prefs ->
            prefs[followAddonsOrderKey] = enabled
        }
    }

    suspend fun setComposeHighlighterEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[composeHighlighterEnabledKey] = enabled
        }
    }

    suspend fun setCustomPosterUrlPattern(pattern: String) {
        store().edit { prefs ->
            if (pattern.isBlank()) {
                prefs.remove(customPosterUrlPatternKey)
            } else {
                prefs[customPosterUrlPatternKey] = pattern.trim()
            }
        }
    }

    suspend fun clearCustomPosterSettings() {
        store().edit { prefs ->
            prefs.remove(customPosterUrlPatternKey)
            prefs.remove(customPosterEnabledScreensKey)
        }
    }

    suspend fun setCustomPosterEnabledScreens(screens: Set<com.nuvio.tv.core.poster.CustomPosterScreen>) {
        store().edit { prefs ->
            val stored = com.nuvio.tv.core.poster.CustomPosterScreen.toStorageValue(screens)
            if (stored == null) {
                prefs.remove(customPosterEnabledScreensKey)
            } else {
                prefs[customPosterEnabledScreensKey] = stored
            }
        }
    }

    suspend fun setLayout(layout: HomeLayout) {
        store().edit { prefs ->
            val hadChosenLayout = prefs[hasChosenKey] ?: false
            prefs[layoutKey] = layout.name
            if (
                layout == HomeLayout.MODERN &&
                !hadChosenLayout &&
                prefs[focusedPosterBackdropTrailerPlaybackTargetKey] == null
            ) {
                prefs[focusedPosterBackdropTrailerPlaybackTargetKey] =
                    FocusedPosterTrailerPlaybackTarget.HERO_MEDIA.name
            }
            prefs[hasChosenKey] = true
        }
    }

    suspend fun setHeroCatalogKeys(catalogKeys: List<String>) {
        val normalizedKeys = normalizeCatalogOrderKeys(catalogKeys)
        store().edit { prefs ->
            if (normalizedKeys.isEmpty()) {
                prefs.remove(heroCatalogKeysKey)
                prefs.remove(heroCatalogKey)
            } else {
                prefs[heroCatalogKeysKey] = gson.toJson(normalizedKeys)
                prefs[heroCatalogKey] = normalizedKeys.first()
            }
        }
    }

    suspend fun setHeroCatalogKey(catalogKey: String) {
        setHeroCatalogKeys(listOf(catalogKey))
    }

    suspend fun setHomeCatalogOrderKeys(keys: List<String>) {
        val normalizedKeys = normalizeCatalogOrderKeys(keys)
        store().edit { prefs ->
            prefs.keep(homeCatalogOrderKeysKey, gson.toJson(normalizedKeys).takeIf { normalizedKeys.isNotEmpty() })
        }
    }

    suspend fun setDisabledHomeCatalogKeys(keys: List<String>) {
        val normalizedKeys = normalizeCatalogOrderKeys(keys)
        store().edit { prefs ->
            prefs.keep(disabledHomeCatalogKeysKey, gson.toJson(normalizedKeys).takeIf { normalizedKeys.isNotEmpty() })
        }
    }

    suspend fun setSidebarCollapsedByDefault(collapsed: Boolean) {
        store().edit { prefs ->
            prefs[sidebarCollapsedKey] = collapsed
        }
    }

    suspend fun setModernSidebarEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernSidebarEnabledKey] = enabled
            prefs.remove(legacyModernSidebarEnabledKey)
        }
    }

    suspend fun setModernSidebarBlurEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernSidebarBlurEnabledKey] = enabled
        }
    }

    suspend fun setModernLandscapePostersEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernLandscapePostersEnabledKey] = enabled
        }
    }

    suspend fun setModernHeroFullScreenBackdropEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[modernHeroFullScreenBackdropKey] = enabled
        }
    }

    suspend fun setHeroSectionEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[heroSectionEnabledKey] = enabled
        }
    }

    suspend fun setDiscoverLocation(location: DiscoverLocation) {
        store().edit { prefs ->
            prefs[discoverLocationKey] = location.name
            if (location != DiscoverLocation.OFF) {
                prefs[lastNonOffDiscoverLocationKey] = location.name
            }
            prefs.remove(legacySearchDiscoverEnabledKey)
        }
    }

    suspend fun setPosterLabelsEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[posterLabelsEnabledKey] = enabled
        }
    }

    suspend fun setCatalogAddonNameEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[catalogAddonNameEnabledKey] = enabled
        }
    }

    suspend fun setCatalogTypeSuffixEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[catalogTypeSuffixEnabledKey] = enabled
        }
    }

    suspend fun setClassicFocusGradientEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[classicFocusGradientEnabledKey] = enabled
        }
    }

    suspend fun setFocusedPosterBackdropExpandEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropExpandEnabledKey] = enabled
            if (!enabled) {
                prefs[focusedPosterBackdropTrailerEnabledKey] = false
                prefs[focusedPosterBackdropTrailerMutedKey] = true
            }
        }
    }

    suspend fun setFocusedPosterBackdropExpandDelaySeconds(seconds: Int) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropExpandDelaySecondsKey] =
                seconds.coerceAtLeast(MIN_FOCUSED_POSTER_BACKDROP_EXPAND_DELAY_SECONDS)
        }
    }

    suspend fun setFocusedPosterBackdropTrailerEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerEnabledKey] = enabled
            if (!enabled) {
                prefs[focusedPosterBackdropTrailerMutedKey] = true
            }
        }
    }

    suspend fun setFocusedPosterBackdropTrailerMuted(muted: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerMutedKey] = muted
        }
    }

    suspend fun setFocusedPosterTrailerContinueInDetails(enabled: Boolean) {
        store().edit { prefs ->
            prefs[focusedPosterTrailerContinueInDetailsKey] = enabled
        }
    }

    suspend fun setFocusedPosterBackdropTrailerPlaybackTarget(
        target: FocusedPosterTrailerPlaybackTarget
    ) {
        store().edit { prefs ->
            prefs[focusedPosterBackdropTrailerPlaybackTargetKey] = target.name
        }
    }

    suspend fun setPosterCardWidthDp(widthDp: Int) {
        store().edit { prefs ->
            prefs[posterCardWidthDpKey] = positiveOrDefault(widthDp, DEFAULT_POSTER_CARD_WIDTH_DP)
        }
    }

    /** Live TV fork: the shared Home tile size, or null to follow the poster Width setting. */
    suspend fun setHomeTileWidthDp(widthDp: Int?) {
        store().edit { prefs ->
            if (widthDp == null) {
                prefs.remove(homeTileWidthDpKey)
            } else {
                prefs[homeTileWidthDpKey] = widthDp.coerceIn(104, 140)
            }
        }
    }

    suspend fun setLiveTvRowWidthDp(widthDp: Int) {
        store().edit { prefs -> prefs[liveTvRowWidthDpKey] = widthDp.coerceIn(88, 140) }
    }

    suspend fun setUpcomingRowWidthDp(widthDp: Int) {
        store().edit { prefs -> prefs[upcomingRowWidthDpKey] = widthDp.coerceIn(88, 140) }
    }

    suspend fun setUpcomingRowEnabled(enabled: Boolean) {
        store().edit { prefs -> prefs[upcomingRowEnabledKey] = enabled }
    }

    suspend fun setPosterCardHeightDp(heightDp: Int) {
        store().edit { prefs ->
            prefs[posterCardHeightDpKey] = positiveOrDefault(heightDp, DEFAULT_POSTER_CARD_HEIGHT_DP)
        }
    }

    suspend fun setPosterCardCornerRadiusDp(cornerRadiusDp: Int) {
        store().edit { prefs ->
            prefs[posterCardCornerRadiusDpKey] = cornerRadiusDp
        }
    }

    /** Live TV fork: one section's text size, as a percentage (see [SectionScales]). */
    suspend fun setSectionTextScale(section: String, percent: Int) {
        val key = sectionTextScaleKeys[section] ?: return
        store().edit { prefs ->
            prefs[key] = SectionScales.clamp(percent)
        }
    }

    /** Live TV fork: one section's whole-interface size, as a percentage. */
    suspend fun setSectionUiScale(section: String, percent: Int) {
        val key = sectionUiScaleKeys[section] ?: return
        store().edit { prefs ->
            prefs[key] = SectionScales.clamp(percent)
        }
    }

    /** Live TV fork: every section goes back to its first-run size. */
    suspend fun resetSectionScales() {
        store().edit { prefs ->
            sectionTextScaleKeys.values.forEach { prefs.remove(it) }
            sectionUiScaleKeys.values.forEach { prefs.remove(it) }
        }
    }

    suspend fun setCardDepthEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[cardDepthEnabledKey] = enabled
        }
    }

    suspend fun setCardDepthEdgeStrength(strength: Int) {
        store().edit { prefs ->
            prefs[cardDepthEdgeStrengthKey] = strength.coerceIn(0, 100)
        }
    }

    suspend fun setCardDepthSheenStrength(strength: Int) {
        store().edit { prefs ->
            prefs[cardDepthSheenStrengthKey] = strength.coerceIn(0, 100)
        }
    }

    suspend fun setCardDepthEdgeCoverage(coverage: Int) {
        store().edit { prefs ->
            prefs[cardDepthEdgeCoverageKey] = coverage.coerceIn(0, 100)
        }
    }

    suspend fun setCardDepthSurfaceEnabled(surface: CardDepthSurface, enabled: Boolean) {
        store().edit { prefs ->
            val key = when (surface) {
                CardDepthSurface.POSTERS -> cardDepthPostersEnabledKey
                CardDepthSurface.CONTINUE_WATCHING -> cardDepthContinueWatchingEnabledKey
                CardDepthSurface.EPISODE_CARDS -> cardDepthEpisodeCardsEnabledKey
                CardDepthSurface.CAST -> cardDepthCastEnabledKey
                CardDepthSurface.TRAILERS -> cardDepthTrailersEnabledKey
            }
            prefs[key] = enabled
        }
    }

    suspend fun resetCardDepthStyle() {
        store().edit { prefs ->
            prefs.remove(cardDepthEnabledKey)
            prefs.remove(cardDepthEdgeStrengthKey)
            prefs.remove(cardDepthSheenStrengthKey)
            prefs.remove(cardDepthEdgeCoverageKey)
            prefs.remove(cardDepthPostersEnabledKey)
            prefs.remove(cardDepthContinueWatchingEnabledKey)
            prefs.remove(cardDepthEpisodeCardsEnabledKey)
            prefs.remove(cardDepthCastEnabledKey)
            prefs.remove(cardDepthTrailersEnabledKey)
        }
    }

    suspend fun setBlurUnwatchedEpisodes(enabled: Boolean) {
        store().edit { prefs ->
            prefs[blurUnwatchedEpisodesKey] = enabled
        }
    }

    suspend fun setDetailSeasonPostersEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[detailSeasonPostersEnabledKey] = enabled
        }
    }

    suspend fun setRandomEpisodeEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[randomEpisodeEnabledKey] = enabled
        }
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[startupSplashEnabledKey] = enabled
        }
    }

    suspend fun setAlwaysShowLandscapeClearlogo(enabled: Boolean) {
        store().edit { prefs ->
            prefs[alwaysShowLandscapeClearlogoKey] = enabled
        }
    }

    suspend fun setHeroDescriptionAutoScrollEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[heroDescriptionAutoScrollEnabledKey] = enabled
        }
    }

    suspend fun setEpisodeOptionsOverlayStyle(style: EpisodeOptionsOverlayStyle) {
        store().edit { prefs ->
            prefs[episodeOptionsOverlayStyleKey] = style.name
        }
    }

    suspend fun setHomeImdbRatingsVisibility(visibility: HomeImdbRatingsVisibility) {
        store().edit { prefs ->
            prefs[homeImdbRatingsVisibilityKey] = visibility.name
        }
    }

    suspend fun setDetailImdbRatingsVisibility(visibility: DetailImdbRatingsVisibility) {
        store().edit { prefs ->
            prefs[detailImdbRatingsVisibilityKey] = visibility.asEpisodeVisibility().name
        }
    }

    suspend fun setUseEpisodeThumbnailsInCw(enabled: Boolean) {
        store().edit { prefs ->
            prefs[useEpisodeThumbnailsInCwKey] = enabled
        }
    }

    suspend fun setShowContinueWatchingEpisodeCount(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showContinueWatchingEpisodeCountKey] = enabled
        }
    }

    suspend fun setContinueWatchingEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[continueWatchingEnabledKey] = enabled
        }
    }

    suspend fun setContinueWatchingCardStyle(style: ContinueWatchingCardStyle) {
        store().edit { prefs ->
            prefs[continueWatchingCardStyleKey] = style.name
        }
    }

    suspend fun setShowUnairedNextUp(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showUnairedNextUpKey] = enabled
        }
    }

    suspend fun setNextUpFromFurthestEpisode(enabled: Boolean) {
        store().edit { prefs ->
            prefs[nextUpFromFurthestEpisodeKey] = enabled
        }
    }

    suspend fun setBlurContinueWatchingNextUp(enabled: Boolean) {
        store().edit { prefs ->
            prefs[blurContinueWatchingNextUpKey] = enabled
        }
    }

    suspend fun setContinueWatchingSortMode(mode: ContinueWatchingSortMode) {
        store().edit { prefs ->
            prefs[continueWatchingSortModeKey] = mode.name
        }
    }

    suspend fun setContinueWatchingClickAction(action: ContinueWatchingClickAction) {
        store().edit { prefs ->
            prefs[continueWatchingClickActionKey] = action.name
        }
    }

    suspend fun setDetailPageTrailerButtonEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[detailPageTrailerButtonEnabledKey] = enabled
        }
    }

    suspend fun setPreferExternalMetaAddonDetail(enabled: Boolean) {
        store().edit { prefs ->
            prefs[preferExternalMetaAddonDetailKey] = enabled
        }
    }

    suspend fun setHideUnreleasedContent(enabled: Boolean) {
        store().edit { prefs ->
            prefs[hideUnreleasedContentKey] = enabled
        }
    }

    suspend fun setShowFullReleaseDate(enabled: Boolean) {
        store().edit { prefs ->
            prefs[showFullReleaseDateKey] = enabled
        }
    }

    private fun parseCatalogKeys(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            val parsed = gson.fromJson<List<String>>(json, type).orEmpty()
            normalizeCatalogOrderKeys(parsed)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalizeCatalogOrderKeys(keys: List<String>): List<String> {
        return keys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    private fun parseCustomTitles(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(json, type).orEmpty()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    suspend fun setCustomCatalogTitles(titles: Map<String, String>) {
        store().edit { prefs ->
            val filtered = titles.filterValues { it.isNotBlank() }
            prefs.keep(customCatalogTitlesKey, gson.toJson(filtered).takeIf { filtered.isNotEmpty() })
        }
    }

    internal suspend fun getHomeCatalogSettingsState(): LocalHomeCatalogSettingsState {
        val own = readHomeCatalogSettingsState(store().data.first())
        // What is shown, also while this profile still has the main one's arrangement.
        return own.copy(orderKeys = homeCatalogOrderKeys.first(), disabledKeys = disabledHomeCatalogKeys.first().toSet(), customTitles = customCatalogTitles.first())
    }

    internal suspend fun exportCatalogSettingsToSyncPayload(
        addons: List<Addon>,
        collections: List<Collection>
    ): SyncHomeCatalogPayload {
        return buildHomeCatalogSyncPayload(
            addons = addons,
            collections = collections,
            localState = getHomeCatalogSettingsState()
        )
    }

    suspend fun applyCatalogSettingsFromRemote(payload: SyncHomeCatalogPayload) {
        val sortedItems = payload.items.sortedBy { it.order }
        val remoteOrderKeys = sortedItems.map { item ->
            if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
        }
        val remoteDisabledKeys = sortedItems.filter { !it.enabled }.map { item ->
            if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
        }
        val remoteTitles = sortedItems.associate { item ->
            val key = if (item.isCollection) homeCollectionKey(item.collectionId)
            else homeCatalogKey(item.addonId, item.type, item.catalogId)
            key to item.customTitle
        }.filterValues { it.isNotBlank() }

        store().edit { prefs ->
            val local = readHomeCatalogSettingsState(prefs)
            val orderKeys = remoteOrderKeys.withLocalServerKeys(local.orderKeys)
            val disabledKeys = remoteDisabledKeys + local.disabledKeys.filter(ServerCatalog::isServerKey)
            val titles = remoteTitles + local.customTitles.filterKeys(ServerCatalog::isServerKey)
            prefs[hideUnreleasedContentKey] = payload.hideUnreleasedContent
            prefs.keep(homeCatalogOrderKeysKey, gson.toJson(orderKeys).takeIf { orderKeys.isNotEmpty() })
            prefs.keep(disabledHomeCatalogKeysKey, gson.toJson(disabledKeys).takeIf { disabledKeys.isNotEmpty() })
            prefs.keep(customCatalogTitlesKey, gson.toJson(titles).takeIf { titles.isNotEmpty() })
        }
    }

    private fun readHomeCatalogSettingsState(prefs: Preferences): LocalHomeCatalogSettingsState {
        return LocalHomeCatalogSettingsState(
            orderKeys = parseCatalogKeys(prefs.getStringOrMigrateSet(homeCatalogOrderKeysKey)),
            disabledKeys = parseCatalogKeys(prefs.getStringOrMigrateSet(disabledHomeCatalogKeysKey)).toSet(),
            customTitles = parseCustomTitles(prefs.getStringOrMigrateSet(customCatalogTitlesKey)),
            hideUnreleasedContent = prefs[hideUnreleasedContentKey] ?: false
        )
    }
}

internal val legacySearchDiscoverEnabledKey = booleanPreferencesKey("search_discover_enabled")
internal val discoverLocationKey = stringPreferencesKey("discover_location")
internal val lastNonOffDiscoverLocationKey = stringPreferencesKey("last_non_off_discover_location")
