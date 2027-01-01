package com.nuvio.app.livetv.data

import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.livetv.model.AddonChannelSource
import com.nuvio.app.livetv.model.ChannelSort
import com.nuvio.app.livetv.model.CustomGroup
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.livetv.model.ZapMode
import com.nuvio.app.livetv.model.matchFrameRate
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPrefsData
import com.nuvio.app.livetv.platform.LiveTvPrefsDataStore
import com.nuvio.app.livetv.platform.LiveTvPrefsKey
import com.nuvio.app.livetv.platform.LiveTvSeries
import com.nuvio.app.livetv.platform.booleanKey
import com.nuvio.app.livetv.platform.get
import com.nuvio.app.livetv.platform.intKey
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.livetv.platform.liveTvPrefsDataStore
import com.nuvio.app.livetv.platform.longKey
import com.nuvio.app.livetv.platform.remove
import com.nuvio.app.livetv.platform.set
import com.nuvio.app.livetv.platform.stringKey
import com.nuvio.app.livetv.platform.stringSetKey
import com.nuvio.app.music.MusicSyncBridge
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.musicRandomId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The sender-known-keys manifest riding inside a sync snapshot (`_sync_known_keys`), as on TV:
 * which top-level keys, and which playlist fields, this build can write. Receivers only delete a
 * local key the sender knew about and has now dropped — an older sender's snapshot (no manifest)
 * deletes nothing, so newer keys survive a round trip through an old build instead of being wiped.
 * Absent/garbled manifest = preserve-only.
 */
internal object SyncManifest {
    const val KEY = "_sync_known_keys"

    /** Playlist fields an older encoder omits: absent in a sender's row means "can't write", not "cleared". */
    val SERIES_FIELDS = setOf("seriesId", "seriesType", "seriesPoster", "seriesAnchorMs", "seriesEntries")

    /** Every field mobile's encodePlaylists can emit. */
    val PLAYLIST_FIELDS: Set<String> = setOf(
        "id", "name", "url", "enabled", "enabledAt", "userAgent", "useEmbeddedEpg",
        "xtreamServer", "xtreamUsername", "xtreamPassword", "lastUpdatedMs", "lastError", "channelCount",
        "importVod", "importLive", "streamFormat", "serverTimezone", "catchupNoHlsSince",
        "logoSource", "stalkerPortal", "stalkerMac", "sourceType", "addonType", "addonCatalog",
        "seriesId", "seriesType", "seriesPoster", "seriesAnchorMs", "seriesEntries"
    )

    data class Parsed(val keys: Set<String>, val playlistFields: Set<String>)

    fun entry(keys: Collection<String>, playlistFields: Collection<String>): JsonObject? {
        val sortedKeys = keys.sorted()
        if (sortedKeys.isEmpty()) return null
        val payload = buildJsonObject {
            put("v", 1)
            put("keys", buildJsonArray { sortedKeys.forEach { add(JsonPrimitive(it)) } })
            put("playlistFields", buildJsonArray { playlistFields.sorted().forEach { add(JsonPrimitive(it)) } })
        }
        return buildJsonObject {
            put("t", "str")
            put("v", payload.toString())
        }
    }

    fun parse(data: JsonObject?): Parsed? {
        val e = data?.get(KEY) as? JsonObject ?: return null
        val type = (e["t"] as? JsonPrimitive)?.contentOrNull
        if (type != "str") return null
        val raw = (e["v"] as? JsonPrimitive)?.contentOrNull ?: return null
        val payload = runCatching { liveTvJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val arr = payload["keys"] as? JsonArray ?: return null
        val keys = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return null
        val fieldsArr = payload["playlistFields"] as? JsonArray
        val fields = fieldsArr?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty().filter { it.isNotBlank() }.toSet()
        return Parsed(keys, fields)
    }
}

/**
 * Manifest claims are exact key names: profile 1's "custom_channels" never claims profile 2's
 * "custom_channels_p2". Base keys are claimed for every profile this device knows, while a
 * custom 24/7 key is claimed only for a profile whose definitions file is carried here.
 */
internal fun exactSyncManifestKeys(
    baseKeys: Collection<String>,
    profileIds: Collection<Int>,
    carriedCustomProfileIds: Collection<Int>
): Set<String> {
    val bases = baseKeys.filterNot { it == "custom_channels" }.toSet()
    val keys = LinkedHashSet<String>(bases)
    for (id in profileIds) {
        if (id > 1) bases.forEach { keys += "${it}_p$id" }
    }
    for (id in carriedCustomProfileIds) {
        if (id > 0) keys += CustomChannels.syncKeyName(id)
    }
    return keys
}

/** The JSON text to save for an imported custom-channels key, or null for empty/invalid definitions. */
internal fun customChannelTextToSave(entryText: String?): String? {
    if (entryText.isNullOrBlank()) return null
    return entryText.takeIf { CustomChannels.decode(it).isNotEmpty() }
}

/** True when [manifest] claims this exact custom-channel key (never a generic base claim). */
internal fun customChannelManifestClaims(manifest: SyncManifest.Parsed?, keyName: String): Boolean =
    manifest != null && keyName in manifest.keys

/** An explicit entry (including "[]") or an exact manifest claim lets import delete the file. */
internal fun shouldDeleteCustomChannelFile(entryPresent: Boolean, exactManifestClaim: Boolean): Boolean =
    entryPresent || exactManifestClaim

/** Profile-scoped sync tombstones ("profileId|id"), ignoring blank ids. */
internal fun profileScopedTombstones(profileId: Int, ids: Collection<String>): Set<String> =
    ids.filter { it.isNotBlank() }.mapTo(HashSet()) { "$profileId|$it" }

class LiveTvPreferences(
    private val profileManager: com.nuvio.app.livetv.data.LiveTvProfile,
    storeOverride: LiveTvPrefsDataStore? = null,
    deviceStoreOverride: LiveTvPrefsDataStore? = null,
) {
    private val store: LiveTvPrefsDataStore = storeOverride ?: liveTvPrefsDataStore("live_tv")

    /**
     * Small, frequently written, this-TV-only data (quality badges, On Demand import times),
     * kept apart so saving it doesn't rewrite and re-read the main settings every time.
     */
    private val deviceStore: LiveTvPrefsDataStore = deviceStoreOverride ?: liveTvPrefsDataStore("live_tv_device")

    /** Forgets every Live TV setting: playlists, guides, groups, edits, favorites, PIN, reminders. */
    suspend fun clearAll() {
        store.edit { it.clear() }
        deviceStore.edit { it.clear() }
    }

    private object Keys {
        val playlists = stringKey("playlists")
        val addonChannels = stringKey("addon_channels")
        /**
         * Build-your-own 24/7 channel definitions (see CustomChannels). Never written to this
         * store: the JSON lives in its own file per profile and is mirrored through sync under
         * this name, so it can never be clobbered by, or clobber, the playlists payload. The
         * manifest still claims it (knownSyncBaseKeys reflects these fields), so a sender that
         * knows it deletes it everywhere by absence — and older builds just preserve it.
         */
        val customChannels = stringKey("custom_channels")
        /** Bumped when the per-profile 24/7 definitions in their own files change, so sync wakes up. */
        val customChannelsWake = longKey("custom_channels_wake")
        val epgs = stringKey("epg_sources")

        val showInSidebar = booleanKey("show_in_sidebar")
        val showNames = booleanKey("show_channel_names")
        val showNumbers = booleanKey("show_channel_numbers")
        val markPlaying = booleanKey("mark_playing_channel")
        val showLogos = booleanKey("show_channel_logos")
        val showPreview = booleanKey("show_preview")
        val showDetails = booleanKey("show_program_details")
        val showFavGroup = booleanKey("show_favorites_group")
        val showRecentGroup = booleanKey("show_recent_group")
        val compactRows = booleanKey("compact_rows")
        val showProgramTimes = booleanKey("show_program_times")
        val showEpisodeNumbers = booleanKey("show_episode_numbers")
        val guideSize = stringKey("guide_size")
        val epgOffset = intKey("epg_offset_minutes")
        val reverseZap = booleanKey("reverse_zap")
        val zapMode = stringKey("zap_mode")
        val autoPlayLast = booleanKey("auto_play_last_2")
        val rememberGroup = booleanKey("remember_group")
        val fullscreenOnSelect = booleanKey("fullscreen_on_select")
        val bannerSeconds = intKey("banner_seconds")
        val playlistRefresh = intKey("playlist_refresh_hours")
        val epgRefresh = intKey("epg_refresh_hours")
        val epgPast = intKey("epg_past_hours")
        val epgFuture = intKey("epg_future_days")
        val clock24 = booleanKey("clock_24h")
        val autoReconnect = booleanKey("auto_reconnect")
        val autoBackupChannel = booleanKey("auto_backup_channel")
        val catchupCache = booleanKey("catchup_cache")
        val catchupDaysCap = intKey("catchup_days_cap")
        val channelSort = stringKey("channel_sort")
        val solidHighlight = booleanKey("solid_highlight")
        val showInSearch = booleanKey("show_in_search")
        val guideSearchLive = booleanKey("guide_search_live")
        val guideSearchCatalog = booleanKey("guide_search_catalog")
        val guideSearchOnDemand = booleanKey("guide_search_ondemand")
        val vodSearchLive = booleanKey("vod_search_live")
        val vodSearchCatalog = booleanKey("vod_search_catalog")
        val vodSearchOnDemand = booleanKey("vod_search_ondemand")
        val showAllGroup = booleanKey("show_all_group")
        val resumeInPreview = booleanKey("resume_in_preview")
        val showGroupCounts = booleanKey("show_group_counts")
        val smallHeader = booleanKey("small_header")
        val aspectMode = stringKey("aspect_mode")
        val sequentialNumbers = booleanKey("sequential_numbers")
        val overlayMode = booleanKey("overlay_mode")
        val startOnLiveTv = booleanKey("start_on_live_tv")
        val startPage = stringKey("start_page")
        val openOn = stringKey("open_on")
        val launcherCardShape = stringKey("launcher_card_shape")
        val logoSourcesOff = stringKey("logo_sources_off")
        val catchupPreferHls = booleanKey("catchup_prefer_hls")
        val catchupShift = intKey("catchup_shift_minutes")
        val parentalPin = stringKey("parental_pin")
        val relockMinutes = intKey("relock_minutes")
        val lockAdultContent = booleanKey("lock_adult_content")
        val showQualityBadges = booleanKey("show_quality_badges")
        val showFrameRate = booleanKey("show_frame_rate")
        val matchFrameRate = booleanKey("match_frame_rate")
        val frameRateMode = stringKey("frame_rate_mode")
        val onDemandInSidebar = booleanKey("on_demand_in_sidebar")
        val onDemandHomeRowEnabled = booleanKey("on_demand_home_row_enabled")
        val recordingsInSidebar = booleanKey("recordings_in_sidebar")
        val sideMenuOrder = stringKey("side_menu_order")
        val sideMenuHidden = stringKey("side_menu_hidden")
        val calendarInMenu = booleanKey("calendar_in_menu")
        val calendarUpcomingRow = booleanKey("calendar_upcoming_row")
        val calendarNewEpisodeCards = booleanKey("calendar_new_episode_cards")
        val calendarHideSpoilers = booleanKey("calendar_hide_spoilers")
        val calendarCountry = stringKey("calendar_country")
        val calendarSkipNewsTalk = booleanKey("calendar_skip_news_talk")
        val calendarView = stringKey("calendar_view")
        val calendarOkAction = stringKey("calendar_ok_action")
        val calendarHideWatched = booleanKey("calendar_hide_watched")
        val calendarSports = booleanKey("calendar_sports")
        val calendarFollows = stringKey("calendar_follows")
        val calendarHiddenShows = stringKey("calendar_hidden_shows")
        val calendarChannelPicks = stringKey("calendar_channel_picks")
        val calendarPlans = stringKey("calendar_plans")
        val onDemandInStreams = booleanKey("on_demand_in_streams")
        val channelGrid = booleanKey("channel_grid")
        val onDemandStreamsPosition = stringKey("on_demand_streams_position")
        val onDemandAutoPlay = booleanKey("on_demand_auto_play")
        val searchOrder = stringKey("search_order")
        val searchPreview = booleanKey("search_preview")
        val onDemandAddonPosters = booleanKey("on_demand_addon_posters")
        val groupPlaylistHeadings = booleanKey("group_playlist_headings")
        /** This TV has had Group by Playlist turned on once (per TV, never synced). */
        val groupPlaylistTurnedOn = booleanKey("group_playlist_turned_on_once")
        /** This TV only: ids of playlists and guides removed here, not yet passed on by sync. */
        val removedSources = stringSetKey("removed_sources")
        val nameRemovals = stringKey("name_removals")
        val cleanGroupNames = booleanKey("clean_group_names")
        val developerTools = booleanKey("developer_tools")
        val browseByChannelName = booleanKey("browse_by_channel_name")
        val showPlaylistInInfo = booleanKey("show_playlist_in_info")
        val showNowLine = booleanKey("show_now_line")
        val audioPassthrough = booleanKey("audio_passthrough")
        val showPosters = booleanKey("show_posters")
        val vodMergeDuplicates = booleanKey("vod_merge_duplicates")
        val vodDefaultSort = stringKey("vod_default_sort")
        val recordingStorage = stringKey("recording_storage")
    val recordingSmbEnabled = booleanKey("recording_smb_enabled")
        val recordingSpaceRule = stringKey("recording_space_rule")
        /** Where you'd got to in each recording (JSON object), kept the same on every TV and phone by account sync. */
        val recordingWatched = stringKey("recording_watched")
        val recordPre = intKey("record_pre_minutes")
        val recordPost = intKey("record_post_minutes")
        val vodSorts = stringKey("vod_sorts")
        val homeRowEnabled = booleanKey("home_row_enabled")
        val homeRowHiddenProfiles = stringSetKey("home_row_hidden_profiles")
        val homeRowAboveContinueWatching = booleanKey("home_row_above_cw")
        val homeRowSource = stringKey("home_row_source")
        val homeRowTitle = stringKey("home_row_title")
        val homeRowSort = stringKey("home_row_sort")
        val homeRowLimit = intKey("home_row_limit")
        val homeRowHidePlaceholders = booleanKey("home_row_hide_placeholders")
        val homeRowOpensGuide = booleanKey("home_row_opens_guide")
        val homeRowShowNext = booleanKey("home_row_show_next")
        val homeRowCompact = booleanKey("home_row_compact")
        val bufferSize = stringKey("buffer_size")
        val groupSort = stringKey("group_sort")
        val timeshiftEnabled = booleanKey("timeshift_enabled")
        val timeshiftMinutes = intKey("timeshift_minutes")
        val rewindAlways = booleanKey("rewind_always")
        val captionsByDefault = booleanKey("captions_by_default")
        val clockMode = stringKey("clock_mode")
        val playlistAccounts = stringKey("playlist_accounts")
        val clockPosition = stringKey("clock_position")
        val clockSize = stringKey("clock_size")
        val clockOpacity = intKey("clock_opacity")
        val clockBackground = booleanKey("clock_background")
        val panelBackground = stringKey("panel_background")
        val guideInfoBackground = stringKey("guide_info_background")
        val guideBackdrop = stringKey("guide_backdrop")
        val recentInPanel = booleanKey("recent_in_panel")
        val panelRow = stringKey("panel_row")
        val channelSurf = booleanKey("channel_surf")
        val barHidden = stringKey("bar_hidden")
        val guideInfoHidden = stringKey("guide_info_hidden")
        val launcherRows = stringKey("launcher_rows")
        val lockedGroups = stringSetKey("locked_groups")
        val reminders = stringKey("reminders")
        val channelQuality = stringKey("channel_quality")
        val channelAudio = stringKey("channel_audio")
        val channelCaptions = stringKey("channel_captions")
        val vodHiddenCategories = stringSetKey("vod_hidden_categories")
        val vodGroupOrder = stringKey("vod_group_order")
        val vodGroupNames = stringKey("vod_group_names")
        val onDemandImports = stringKey("on_demand_imports")
        val channelOrder = stringKey("channel_order")
        val channelCopies = stringKey("channel_copies")

        val hiddenChannels = stringSetKey("hidden_channels")
        val hiddenGroups = stringSetKey("hidden_groups")
        /** Playlist source ids this profile hides; the sources themselves stay shared. */
        val hiddenPlaylists = stringSetKey("hidden_playlists")
        val groupTagFilters = stringSetKey("group_tag_filters")
        val favorites = stringKey("favorites")
        val recent = stringKey("recent")
        val lastChannel = stringKey("last_channel")
        val previousChannel = stringKey("previous_channel")
        val lastGroup = stringKey("last_group")
        val channelNames = stringKey("channel_names")
        val channelLogos = stringKey("channel_logos")
        val channelNumbers = stringKey("channel_numbers")
        val groupNames = stringKey("group_names")
        val groupOrder = stringKey("group_order")
        val customGroups = stringKey("custom_groups")
        val epgOverrides = stringKey("epg_overrides")
        /** Channel key → PictureShape name, for channels set away from Auto. */
        val pictureShapes = stringKey("picture_shapes")
        /** Sports: settings and channel fixes (shared by every profile), as JSON. */
        val sports = stringKey("sports")
        /** Sports: the teams, leagues and names you follow, and game reminders (per profile), as JSON. */
        val sportsMine = stringKey("sports_mine")

        /** Every key declared above (the sync manifest claims the names this build knows). */
        val all: List<LiveTvPrefsKey<*>> = listOf(
            playlists,
            addonChannels,
            customChannels,
            customChannelsWake,
            epgs,
            showInSidebar,
            showNames,
            showNumbers,
            markPlaying,
            showLogos,
            showPreview,
            showDetails,
            showFavGroup,
            showRecentGroup,
            compactRows,
            showProgramTimes,
            showEpisodeNumbers,
            guideSize,
            epgOffset,
            reverseZap,
            zapMode,
            autoPlayLast,
            rememberGroup,
            fullscreenOnSelect,
            bannerSeconds,
            playlistRefresh,
            epgRefresh,
            epgPast,
            epgFuture,
            clock24,
            autoReconnect,
            autoBackupChannel,
            catchupCache,
            catchupDaysCap,
            channelSort,
            solidHighlight,
            showInSearch,
            guideSearchLive,
            guideSearchCatalog,
            guideSearchOnDemand,
            vodSearchLive,
            vodSearchCatalog,
            vodSearchOnDemand,
            showAllGroup,
            resumeInPreview,
            showGroupCounts,
            smallHeader,
            aspectMode,
            sequentialNumbers,
            overlayMode,
            startOnLiveTv,
            startPage,
            openOn,
            launcherCardShape,
            logoSourcesOff,
            catchupPreferHls,
            catchupShift,
            parentalPin,
            relockMinutes,
            lockAdultContent,
            showQualityBadges,
            showFrameRate,
            matchFrameRate,
            frameRateMode,
            onDemandInSidebar,
            onDemandHomeRowEnabled,
            recordingsInSidebar,
            sideMenuOrder,
            sideMenuHidden,
            calendarInMenu,
            calendarUpcomingRow,
            calendarNewEpisodeCards,
            calendarHideSpoilers,
            calendarCountry,
            calendarSkipNewsTalk,
            calendarView,
            calendarOkAction,
            calendarHideWatched,
            calendarSports,
            calendarFollows,
            calendarHiddenShows,
            calendarChannelPicks,
            calendarPlans,
            onDemandInStreams,
            channelGrid,
            onDemandStreamsPosition,
            onDemandAutoPlay,
            searchOrder,
            searchPreview,
            onDemandAddonPosters,
            groupPlaylistHeadings,
            groupPlaylistTurnedOn,
            removedSources,
            nameRemovals,
            cleanGroupNames,
            developerTools,
            browseByChannelName,
            showPlaylistInInfo,
            showNowLine,
            audioPassthrough,
            showPosters,
            vodMergeDuplicates,
            vodDefaultSort,
            recordingStorage,
            recordingSmbEnabled,
            recordingSpaceRule,
            recordingWatched,
            recordPre,
            recordPost,
            vodSorts,
            homeRowEnabled,
            homeRowHiddenProfiles,
            homeRowAboveContinueWatching,
            homeRowSource,
            homeRowTitle,
            homeRowSort,
            homeRowLimit,
            homeRowHidePlaceholders,
            homeRowOpensGuide,
            homeRowShowNext,
            homeRowCompact,
            bufferSize,
            groupSort,
            timeshiftEnabled,
            timeshiftMinutes,
            rewindAlways,
            captionsByDefault,
            clockMode,
            playlistAccounts,
            clockPosition,
            clockSize,
            clockOpacity,
            clockBackground,
            panelBackground,
            guideInfoBackground,
            guideBackdrop,
            recentInPanel,
            panelRow,
            channelSurf,
            barHidden,
            guideInfoHidden,
            launcherRows,
            lockedGroups,
            reminders,
            channelQuality,
            channelAudio,
            channelCaptions,
            vodHiddenCategories,
            vodGroupOrder,
            vodGroupNames,
            onDemandImports,
            channelOrder,
            channelCopies,
            hiddenChannels,
            hiddenGroups,
            hiddenPlaylists,
            groupTagFilters,
            favorites,
            recent,
            lastChannel,
            previousChannel,
            lastGroup,
            channelNames,
            channelLogos,
            channelNumbers,
            groupNames,
            groupOrder,
            customGroups,
            epgOverrides,
            pictureShapes,
            sports,
            sportsMine
        )
    }

    // ---------- Nuvio profiles ----------
    // Favorites, recents, hidden and arranged groups/channels, reminders and On Demand's hidden
    // categories and order are kept per Nuvio profile. Playlists, guides, settings, renames,
    // channel numbers, EPG choices and parental locks stay shared by every profile.
    // The first profile uses the original keys (so nothing moves for it); the others use the same
    // names with "_p<id>" on the end, the same way Nuvio names its own per-profile files.

    private val currentProfile: Int get() = profileManager.activeProfileId.value

    private val personalStringKeys: List<LiveTvPrefsKey<String>> = listOf(
        Keys.favorites, Keys.recent, Keys.lastChannel, Keys.previousChannel, Keys.lastGroup,
        Keys.groupOrder, Keys.customGroups, Keys.channelOrder, Keys.channelCopies, Keys.reminders,
        Keys.vodGroupOrder, Keys.vodSorts, Keys.sportsMine
    )
    private val personOnlyKeys = setOf(
        Keys.favorites, Keys.recent, Keys.lastChannel, Keys.previousChannel, Keys.lastGroup, Keys.reminders, Keys.sportsMine
    )
    private val personalSetKeys: List<LiveTvPrefsKey<Set<String>>> = listOf(
        Keys.hiddenChannels, Keys.hiddenGroups, Keys.hiddenPlaylists, Keys.groupTagFilters, Keys.vodHiddenCategories
    )

    private fun <T> my(key: LiveTvPrefsKey<T>, id: Int = currentProfile): LiveTvPrefsKey<T> =
        if (id <= 1) key else LiveTvPrefsKey("${key.name}_p$id")

    private fun seededKey(id: Int) = booleanKey("profile_seeded_p$id")
    private val SEEDED = Regex("""^profile_seeded_p(\d+)$""")

    /**
     * The stored data as profile [id] sees it: its own copies of the personal keys put in place
     * of the first profile's. A profile that hasn't been set up yet sees the first profile's.
     */
    private fun profileView(p: MutableMap<String, Any?>, id: Int): LiveTvPrefsData =
        profileView(LiveTvPrefsData(p.toMap()), id)

    private fun profileView(p: LiveTvPrefsData, id: Int): LiveTvPrefsData {
        if (id <= 1) return p
        val seeded = p[seededKey(id)] == true
        val m = p.asMap.toMutableMap()
        personalStringKeys.forEach { k ->
            val own = p[my(k, id)]
            if (own != null) m[k] = own else if (seeded) m.remove(k)
        }
        personalSetKeys.forEach { k ->
            val own = p[my(k, id)]
            if (own != null) m[k] = own else if (seeded) m.remove(k)
        }
        return LiveTvPrefsData(m)
    }

    /**
     * The first time a profile uses Live TV, it starts with the first profile's order and hidden
     * groups; from then on each profile changes only its own. Favorites, history, reminders and
     * clubs belong to one person: they start empty.
     */
    private suspend fun seedProfile(id: Int) {
        if (id <= 1) return
        store.edit { p ->
            if (p[seededKey(id)] == true) return@edit
            (personalStringKeys - personOnlyKeys).forEach { k -> if (p[my(k, id)] == null) p[k]?.let { p[my(k, id)] = it } }
            personalSetKeys.forEach { k -> if (p[my(k, id)] == null) p[k]?.let { p[my(k, id)] = it } }
            p[seededKey(id)] = true
        }
    }

    init {
        CoroutineScope(musicIoDispatcher + SupervisorJob()).launch {
            runCatching { turnOnPlaylistGroupsOnce() }
        }
        CoroutineScope(musicIoDispatcher + SupervisorJob()).launch {
            profileManager.activeProfileId.collect { id -> runCatching { seedProfile(id) } }
        }
    }

    /**
     * Group by Playlist, switched on once for everyone (people with several playlists kept asking
     * where it was): the first time this version starts on a TV. Turned off after that, it stays
     * off: this TV remembers it's been done (kept per TV, not synced) and never does it again.
     */
    private suspend fun turnOnPlaylistGroupsOnce() {
        if (deviceStore.data.first()[Keys.groupPlaylistTurnedOn] == true) return
        store.edit { it[Keys.groupPlaylistHeadings] = true }
        deviceStore.edit { it[Keys.groupPlaylistTurnedOn] = true }
    }

    // A SharedFlow (not a StateFlow with drop(1)): a change made while a collector is still
    // starting up is never mistaken for the initial value and dropped.
    private val _customChannelChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the active profile's 24/7 definitions change (saved, removed or synced in). */
    val customChannelChanges: Flow<Unit> = _customChannelChanges

    /** Tells sync watchers something changed; definitions live in their own files, not this store. */
    internal suspend fun noteCustomChannelsChanged() {
        store.edit { it[Keys.customChannelsWake] = (it[Keys.customChannelsWake] ?: 0L) + 1L }
        _customChannelChanges.tryEmit(Unit)
    }

    /**
     * Clears this profile's Live TV data when the profile is deleted (ready to wire from the
     * profile deletion flow): its profile-scoped keys, 24/7 definitions and schedules, noting
     * the removed 24/7 channels as scoped tombstones for sync.
     */
    suspend fun removeProfileData(profileId: Int) {
        if (profileId <= 1) return
        val customIds = CustomChannels.load(profileId).map { it.id }
        val suffix = "_p$profileId"
        store.edit { p ->
            p.keys.filter { it.endsWith(suffix) }.forEach { p.remove(it) }
        }
        deviceStore.edit { p ->
            p.keys.filter { it.endsWith(suffix) }.forEach { p.remove(it) }
            if (customIds.isNotEmpty()) {
                p[Keys.removedSources] = (p[Keys.removedSources] ?: emptySet()) + profileScopedTombstones(profileId, customIds)
            }
        }
        withContext(musicIoDispatcher) {
            CustomChannels.delete(profileId)
            customIds.forEach { id ->
                LiveTvFiles.delete("playlists/${LiveTvSeries.playlistIdFor(id)}.series")
            }
        }
        _customChannelChanges.tryEmit(Unit)
    }

    val playlists: Flow<List<PlaylistSource>> = store.data
        .map { decodePlaylists(it[Keys.playlists]) }
        .distinctUntilChanged()

    val addonChannelSources: Flow<List<AddonChannelSource>> = store.data
        .map { decodeAddonChannels(it[Keys.addonChannels]) }
        .distinctUntilChanged()

    val epgSources: Flow<List<EpgSource>> = store.data
        .map { decodeEpgs(it[Keys.epgs]) }
        .distinctUntilChanged()

    val settings: Flow<LiveTvSettings> = store.data.map { p ->
        val d = LiveTvSettings()
        LiveTvSettings(
            showInSidebar = p[Keys.showInSidebar] ?: d.showInSidebar,
            showChannelNames = p[Keys.showNames] ?: d.showChannelNames,
            showChannelNumbers = p[Keys.showNumbers] ?: d.showChannelNumbers,
            markPlayingChannel = p[Keys.markPlaying] ?: d.markPlayingChannel,
            showChannelLogos = p[Keys.showLogos] ?: d.showChannelLogos,
            showPreview = p[Keys.showPreview] ?: d.showPreview,
            showProgramDetails = p[Keys.showDetails] ?: d.showProgramDetails,
            showFavoritesGroup = p[Keys.showFavGroup] ?: d.showFavoritesGroup,
            showRecentGroup = p[Keys.showRecentGroup] ?: d.showRecentGroup,
            compactRows = p[Keys.compactRows] ?: d.compactRows,
            showProgramTimes = p[Keys.showProgramTimes] ?: d.showProgramTimes,
            showEpisodeNumbers = p[Keys.showEpisodeNumbers] ?: d.showEpisodeNumbers,
            guideSize = p[Keys.guideSize] ?: d.guideSize,
            epgOffsetMinutes = p[Keys.epgOffset] ?: d.epgOffsetMinutes,
            reverseZap = p[Keys.reverseZap] ?: d.reverseZap,
            zapMode = p[Keys.zapMode]?.let { runCatching { ZapMode.valueOf(it) }.getOrNull() } ?: d.zapMode,
            autoPlayLastChannel = p[Keys.autoPlayLast] ?: d.autoPlayLastChannel,
            rememberLastGroup = p[Keys.rememberGroup] ?: d.rememberLastGroup,
            openFullscreenOnSelect = p[Keys.fullscreenOnSelect] ?: d.openFullscreenOnSelect,
            infoBannerSeconds = p[Keys.bannerSeconds] ?: d.infoBannerSeconds,
            playlistRefreshHours = p[Keys.playlistRefresh] ?: d.playlistRefreshHours,
            epgRefreshHours = p[Keys.epgRefresh] ?: d.epgRefreshHours,
            epgPastHours = p[Keys.epgPast] ?: d.epgPastHours,
            epgFutureDays = p[Keys.epgFuture] ?: d.epgFutureDays,
            use24HourClock = p[Keys.clock24] ?: d.use24HourClock,
            autoReconnect = p[Keys.autoReconnect] ?: d.autoReconnect,
            autoBackupChannel = p[Keys.autoBackupChannel] ?: d.autoBackupChannel,
            catchupCache = p[Keys.catchupCache] ?: d.catchupCache,
            catchupDaysCap = (p[Keys.catchupDaysCap] ?: d.catchupDaysCap).coerceIn(0, 7),
            channelSort = p[Keys.channelSort]?.let { runCatching { ChannelSort.valueOf(it) }.getOrNull() } ?: d.channelSort,
            solidHighlight = p[Keys.solidHighlight] ?: d.solidHighlight,
            showInSearch = p[Keys.showInSearch] ?: d.showInSearch,
            guideSearchLive = p[Keys.guideSearchLive] ?: d.guideSearchLive,
            guideSearchCatalog = p[Keys.guideSearchCatalog] ?: d.guideSearchCatalog,
            guideSearchOnDemand = p[Keys.guideSearchOnDemand] ?: d.guideSearchOnDemand,
            onDemandSearchLive = p[Keys.vodSearchLive] ?: d.onDemandSearchLive,
            onDemandSearchCatalog = p[Keys.vodSearchCatalog] ?: d.onDemandSearchCatalog,
            onDemandSearchOnDemand = p[Keys.vodSearchOnDemand] ?: d.onDemandSearchOnDemand,
            showAllChannelsGroup = p[Keys.showAllGroup] ?: d.showAllChannelsGroup,
            resumeLastInPreview = p[Keys.resumeInPreview] ?: d.resumeLastInPreview,
            showGroupCounts = p[Keys.showGroupCounts] ?: d.showGroupCounts,
            smallHeader = p[Keys.smallHeader] ?: d.smallHeader,
            aspectMode = p[Keys.aspectMode] ?: d.aspectMode,
            sequentialNumbers = p[Keys.sequentialNumbers] ?: d.sequentialNumbers,
            overlayMode = p[Keys.overlayMode] ?: d.overlayMode,
            startOnLiveTv = p[Keys.startOnLiveTv] ?: d.startOnLiveTv,
            startPage = p[Keys.startPage] ?: d.startPage,
            openOn = p[Keys.openOn] ?: d.openOn,
            launcherCardShape = p[Keys.launcherCardShape] ?: d.launcherCardShape,
            logoSourcesOff = p[Keys.logoSourcesOff] ?: d.logoSourcesOff,
            catchupPreferHls = p[Keys.catchupPreferHls] ?: d.catchupPreferHls,
            catchupShiftMinutes = p[Keys.catchupShift] ?: d.catchupShiftMinutes,
            parentalPin = p[Keys.parentalPin] ?: d.parentalPin,
            relockMinutes = p[Keys.relockMinutes] ?: d.relockMinutes,
            lockAdultContent = p[Keys.lockAdultContent] ?: d.lockAdultContent,
            showQualityBadges = p[Keys.showQualityBadges] ?: d.showQualityBadges,
            showFrameRate = p[Keys.showFrameRate] ?: d.showFrameRate,
            // Before the three choices it was on or off; on worked like "On start/stop".
            frameRateMode = p[Keys.frameRateMode] ?: if (p[Keys.matchFrameRate] == true) "START_STOP" else d.frameRateMode,
            onDemandInSidebar = p[Keys.onDemandInSidebar] ?: d.onDemandInSidebar,
            onDemandHomeRowEnabled = p[Keys.onDemandHomeRowEnabled] ?: d.onDemandHomeRowEnabled,
            recordingsInSidebar = p[Keys.recordingsInSidebar] ?: d.recordingsInSidebar,
            sideMenuOrder = p[Keys.sideMenuOrder] ?: d.sideMenuOrder,
            sideMenuHidden = p[Keys.sideMenuHidden] ?: d.sideMenuHidden,
            calendarInMenu = p[Keys.calendarInMenu] ?: d.calendarInMenu,
            calendarUpcomingRow = p[Keys.calendarUpcomingRow] ?: d.calendarUpcomingRow,
            calendarNewEpisodeCards = p[Keys.calendarNewEpisodeCards] ?: d.calendarNewEpisodeCards,
            calendarHideSpoilers = p[Keys.calendarHideSpoilers] ?: d.calendarHideSpoilers,
            calendarCountry = p[Keys.calendarCountry] ?: d.calendarCountry,
            calendarSkipNewsTalk = p[Keys.calendarSkipNewsTalk] ?: d.calendarSkipNewsTalk,
            calendarView = p[Keys.calendarView] ?: d.calendarView,
            calendarOkAction = p[Keys.calendarOkAction] ?: d.calendarOkAction,
            calendarHideWatched = p[Keys.calendarHideWatched] ?: d.calendarHideWatched,
            calendarSports = p[Keys.calendarSports] ?: d.calendarSports,
            onDemandInStreams = p[Keys.onDemandInStreams] ?: d.onDemandInStreams,
            channelGrid = p[Keys.channelGrid] ?: d.channelGrid,
            onDemandStreamsPosition = p[Keys.onDemandStreamsPosition] ?: d.onDemandStreamsPosition,
            onDemandAutoPlay = p[Keys.onDemandAutoPlay] ?: d.onDemandAutoPlay,
            searchOrder = p[Keys.searchOrder] ?: d.searchOrder,
            searchPreview = p[Keys.searchPreview] ?: d.searchPreview,
            onDemandAddonPosters = p[Keys.onDemandAddonPosters] ?: d.onDemandAddonPosters,
            groupPlaylistHeadings = p[Keys.groupPlaylistHeadings] ?: d.groupPlaylistHeadings,
            nameRemovals = p[Keys.nameRemovals] ?: d.nameRemovals,
            cleanGroupNames = p[Keys.cleanGroupNames] ?: d.cleanGroupNames,
            developerTools = p[Keys.developerTools] ?: d.developerTools,
            browseByChannelName = p[Keys.browseByChannelName] ?: d.browseByChannelName,
            showPlaylistInInfo = p[Keys.showPlaylistInInfo] ?: d.showPlaylistInInfo,
            showNowLine = p[Keys.showNowLine] ?: d.showNowLine,
            audioPassthrough = p[Keys.audioPassthrough] ?: d.audioPassthrough,
            showPosters = p[Keys.showPosters] ?: d.showPosters,
            vodMergeDuplicates = p[Keys.vodMergeDuplicates] ?: d.vodMergeDuplicates,
            vodDefaultSort = p[Keys.vodDefaultSort] ?: d.vodDefaultSort,
            recordingStorage = p[Keys.recordingStorage] ?: d.recordingStorage,
            recordingSmbEnabled = p[Keys.recordingSmbEnabled] ?: d.recordingSmbEnabled,
            recordingSpaceRule = p[Keys.recordingSpaceRule] ?: d.recordingSpaceRule,
            recordPreMinutes = p[Keys.recordPre] ?: d.recordPreMinutes,
            recordPostMinutes = p[Keys.recordPost] ?: d.recordPostMinutes,
            // The row used to be on/off for the whole app. Turned off before (with no per-profile
            // choice saved yet): that was done from the main profile, so it stays off there only.
            homeRowEnabled = true,
            homeRowHiddenProfiles = p[Keys.homeRowHiddenProfiles]?.mapNotNull { it.toIntOrNull() }?.toSet()
                ?: if (p[Keys.homeRowEnabled] == false) setOf(1) else emptySet(),
            homeRowAboveContinueWatching = p[Keys.homeRowAboveContinueWatching] ?: d.homeRowAboveContinueWatching,
            homeRowSource = p[Keys.homeRowSource] ?: d.homeRowSource,
            homeRowTitle = p[Keys.homeRowTitle] ?: d.homeRowTitle,
            homeRowSort = p[Keys.homeRowSort] ?: d.homeRowSort,
            homeRowLimit = p[Keys.homeRowLimit] ?: d.homeRowLimit,
            homeRowHidePlaceholders = p[Keys.homeRowHidePlaceholders] ?: d.homeRowHidePlaceholders,
            homeRowOpensGuide = p[Keys.homeRowOpensGuide] ?: d.homeRowOpensGuide,
            homeRowShowNext = p[Keys.homeRowShowNext] ?: d.homeRowShowNext,
            homeRowCompact = p[Keys.homeRowCompact] ?: d.homeRowCompact,
            bufferSize = p[Keys.bufferSize] ?: d.bufferSize,
            groupSort = p[Keys.groupSort] ?: d.groupSort,
            timeshiftEnabled = p[Keys.timeshiftEnabled] ?: d.timeshiftEnabled,
            timeshiftMinutes = p[Keys.timeshiftMinutes] ?: d.timeshiftMinutes,
            rewindAlways = p[Keys.rewindAlways] ?: d.rewindAlways,
            captionsByDefault = p[Keys.captionsByDefault] ?: d.captionsByDefault,
            clockMode = p[Keys.clockMode] ?: d.clockMode,
            clockPosition = p[Keys.clockPosition] ?: d.clockPosition,
            clockSize = p[Keys.clockSize] ?: d.clockSize,
            clockOpacity = p[Keys.clockOpacity] ?: d.clockOpacity,
            clockBackground = p[Keys.clockBackground] ?: d.clockBackground,
            panelBackground = p[Keys.panelBackground] ?: d.panelBackground,
            guideInfoBackground = p[Keys.guideInfoBackground] ?: d.guideInfoBackground,
            guideBackdrop = p[Keys.guideBackdrop] ?: d.guideBackdrop,
            recentInPanel = p[Keys.recentInPanel] ?: d.recentInPanel,
            // Before the choice existed it was an on / off switch for Recent.
            panelRow = p[Keys.panelRow] ?: if (p[Keys.recentInPanel] == false) "OFF" else d.panelRow,
            channelSurf = p[Keys.channelSurf] ?: d.channelSurf,
            barHidden = p[Keys.barHidden] ?: d.barHidden,
            guideInfoHidden = p[Keys.guideInfoHidden] ?: d.guideInfoHidden,
            launcherRows = p[Keys.launcherRows] ?: d.launcherRows
        )
    }.distinctUntilChanged()

    /**
     * Channels and groups hidden in every profile that uses Live TV. No one sees them, so the
     * guide doesn't store their listings (big providers' hidden groups made the guide database
     * many times bigger than what anyone looks at).
     */
    val hiddenEverywhere: Flow<HiddenEverywhere> = store.data.map { p ->
        val ids = listOf(1) + p.asMap.keys.mapNotNull { name ->
            SEEDED.find(name)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { p[booleanKey(name)] == true }
        }
        HiddenEverywhere(ids.distinct().map { id ->
            val v = profileView(p, id)
            val hiddenGroups = v[Keys.hiddenGroups] ?: emptySet()
            // Channels this profile still shows somewhere else: in Favorites, in a group of its
            // own, or copied into another group. Their own group being hidden doesn't hide them.
            val kept = HashSet<String>()
            kept += decodeStringList(v[Keys.favorites])
            decodeCustomGroups(v[Keys.customGroups]).forEach { g -> if (g.id !in hiddenGroups) kept += g.channelKeys }
            decodeListMap(v[Keys.channelCopies]).forEach { (groupId, keys) -> if (groupId !in hiddenGroups) kept += keys }
            HiddenView(
                v[Keys.hiddenChannels] ?: emptySet(),
                hiddenGroups,
                kept,
                v[Keys.groupTagFilters] ?: emptySet()
            )
        })
    }.distinctUntilChanged()

    suspend fun currentHiddenEverywhere(): HiddenEverywhere = hiddenEverywhere.first()

    val userState: Flow<LiveUserState> = kotlinx.coroutines.flow.combine(store.data, deviceStore.data, profileManager.activeProfileId) { p0, d, id ->
        val p = profileView(p0, id)
        LiveUserState(
            hiddenChannels = p[Keys.hiddenChannels] ?: emptySet(),
            hiddenGroups = p[Keys.hiddenGroups] ?: emptySet(),
            hiddenPlaylists = p[Keys.hiddenPlaylists] ?: emptySet(),
            groupTagFilters = p[Keys.groupTagFilters] ?: emptySet(),
            favorites = decodeStringList(p[Keys.favorites]),
            recent = decodeStringList(p[Keys.recent]),
            lastChannelKey = p[Keys.lastChannel],
            previousChannelKey = p[Keys.previousChannel],
            lastGroupId = p[Keys.lastGroup],
            channelNames = decodeStringMap(p[Keys.channelNames]),
            channelLogos = decodeStringMap(p[Keys.channelLogos]),
            channelNumbers = decodeStringMap(p[Keys.channelNumbers]).mapNotNull { (k, v) -> v.toIntOrNull()?.let { k to it } }.toMap(),
            groupNames = decodeStringMap(p[Keys.groupNames]),
            groupOrder = decodeStringList(p[Keys.groupOrder]),
            customGroups = decodeCustomGroups(p[Keys.customGroups]),
            epgOverrides = decodeStringMap(p[Keys.epgOverrides]).mapNotNull { (k, v) ->
                val parts = v.split(EPG_SEP, limit = 2)
                if (parts.size == 2) k to com.nuvio.app.livetv.model.EpgAssignment(parts[0], parts[1]) else null
            }.toMap(),
            channelOrder = decodeListMap(p[Keys.channelOrder]),
            channelCopies = decodeListMap(p[Keys.channelCopies]),
            lockedGroups = p[Keys.lockedGroups] ?: emptySet(),
            reminders = decodeReminders(p[Keys.reminders]),
            channelQuality = decodeStringMap(d[Keys.channelQuality] ?: p[Keys.channelQuality]),
            channelAudio = decodeStringMap(p[Keys.channelAudio]),
            channelCaptions = decodeStringMap(p[Keys.channelCaptions]),
            vodHiddenCategories = p[Keys.vodHiddenCategories] ?: emptySet(),
            vodGroupOrder = decodeStringList(p[Keys.vodGroupOrder]),
            vodGroupNames = decodeStringMap(p[Keys.vodGroupNames]),
            vodSorts = decodeStringMap(p[Keys.vodSorts])
        )
    }.distinctUntilChanged()

    suspend fun currentPlaylists(): List<PlaylistSource> = playlists.first()
    suspend fun currentAddonChannelSources(): List<AddonChannelSource> = addonChannelSources.first()
    suspend fun currentEpgSources(): List<EpgSource> = epgSources.first()
    suspend fun currentSettings(): LiveTvSettings = settings.first()

    // ---------- sources ----------

    suspend fun updatePlaylists(transform: (List<PlaylistSource>) -> List<PlaylistSource>) {
        var removed = emptySet<String>()
        store.edit { p ->
            val before = decodePlaylists(p[Keys.playlists])
            val after = transform(before)
            removed = before.map { it.id }.toSet() - after.map { it.id }.toSet()
            p[Keys.playlists] = encodePlaylists(after)
        }
        noteRemovedSources(removed)
    }

    suspend fun updateAddonChannelSources(transform: (List<AddonChannelSource>) -> List<AddonChannelSource>) {
        store.edit { p -> p[Keys.addonChannels] = encodeAddonChannels(transform(decodeAddonChannels(p[Keys.addonChannels]))) }
    }

    suspend fun updateEpgSources(transform: (List<EpgSource>) -> List<EpgSource>) {
        var removed = emptySet<String>()
        store.edit { p ->
            val before = decodeEpgs(p[Keys.epgs])
            val after = transform(before)
            removed = before.map { it.id }.toSet() - after.map { it.id }.toSet()
            p[Keys.epgs] = encodeEpgs(after)
        }
        noteRemovedSources(removed)
    }

    // Playlists and guides removed on this TV (by you), until Google Drive sync has passed that on.
    // Sync only takes a source out of the saved copy when it's listed here, so a TV that simply
    // never had a playlist (or lost it) can't delete it from your other TVs.
    private suspend fun noteRemovedSources(ids: Set<String>) {
        val clean = ids.filter { it.isNotBlank() }
        if (clean.isEmpty()) return
        deviceStore.edit { it[Keys.removedSources] = (it[Keys.removedSources] ?: emptySet()) + clean }
    }

    /** Notes 24/7 channels taken out of [profileId] (the active profile by default) for sync. */
    internal suspend fun noteRemovedCustomChannels(ids: Set<String>, profileId: Int = currentProfile) {
        val scoped = profileScopedTombstones(profileId, ids)
        if (scoped.isEmpty()) return
        deviceStore.edit { it[Keys.removedSources] = (it[Keys.removedSources] ?: emptySet()) + scoped }
    }

    suspend fun removedSourceIds(): Set<String> =
        (deviceStore.data.first()[Keys.removedSources] ?: emptySet()) +
            // Liked songs and Music playlists removed here (Music library sync).
            MusicSyncBridge.removedSourceIds()

    suspend fun forgetRemovedSources(ids: Set<String>) {
        if (ids.isEmpty()) return
        MusicSyncBridge.forgetRemovedSources(ids)
        deviceStore.edit { it[Keys.removedSources] = (it[Keys.removedSources] ?: emptySet()) - ids }
    }

    /** Notes duplicate playlists a sync took out, so the removal reaches the other devices. */
    suspend fun noteRemovedPlaylists(ids: Set<String>) = noteRemovedSources(ids)

    /**
     * Takes duplicate add-on lists (same add-on, type and catalog) out of the playlists, noting them
     * as removed so sync passes that on. Returns how many were taken out.
     */
    suspend fun collapseAddonDuplicates(): Int {
        val before = currentPlaylists()
        if (AddonListDuplicates.collapse(before).size == before.size) return 0
        var removed = 0
        updatePlaylists { list -> AddonListDuplicates.collapse(list).also { removed = list.size - it.size } }
        return removed
    }

    // ---------- calendar (synced with the rest of Live TV's settings) ----------

    /** Shows whose bell is rung: a JSON list (see CalendarFollow). */
    val calendarFollows: Flow<String> = store.data.map { it[Keys.calendarFollows] ?: "" }.distinctUntilChanged()

    suspend fun editCalendarFollows(transform: (String) -> String) {
        store.edit { it[Keys.calendarFollows] = transform(it[Keys.calendarFollows] ?: "") }
    }

    /** Shows hidden from the Calendar: a JSON list of { id, name }. */
    val calendarHiddenShows: Flow<String> = store.data.map { it[Keys.calendarHiddenShows] ?: "" }.distinctUntilChanged()

    suspend fun editCalendarHiddenShows(transform: (String) -> String) {
        store.edit { it[Keys.calendarHiddenShows] = transform(it[Keys.calendarHiddenShows] ?: "") }
    }

    /** The channel picked for each network ("Always use the channel I pick for FX"): a JSON object. */
    val calendarChannelPicks: Flow<String> = store.data.map { it[Keys.calendarChannelPicks] ?: "" }.distinctUntilChanged()

    suspend fun editCalendarChannelPicks(transform: (String) -> String) {
        store.edit { it[Keys.calendarChannelPicks] = transform(it[Keys.calendarChannelPicks] ?: "") }
    }

    /** The Calendar's Live TV plans ("record when it's in my guide", "record every new episode"), as JSON. */
    val calendarPlans: Flow<String> = store.data.map { it[Keys.calendarPlans] ?: "" }.distinctUntilChanged()

    suspend fun editCalendarPlans(transform: (String) -> String) {
        store.edit { it[Keys.calendarPlans] = transform(it[Keys.calendarPlans] ?: "") }
    }

    /** Where you'd got to in each recording (JSON object), kept the same on every TV and phone by account sync. */
    val recordingWatched: Flow<String> = store.data.map { it[Keys.recordingWatched] ?: "" }.distinctUntilChanged()

    suspend fun editRecordingWatched(transform: (String) -> String) {
        store.edit {
            val before = it[Keys.recordingWatched] ?: ""
            val after = transform(before)
            if (after != before) it[Keys.recordingWatched] = after
        }
    }

    // ---------- settings ----------

    suspend fun updateSettings(transform: (LiveTvSettings) -> LiveTvSettings) {
        val next = transform(currentSettings())
        store.edit { p -> writeSettings(p, next) }
    }

    private fun writeSettings(p: MutableMap<String, Any?>, s: LiveTvSettings) {
        p[Keys.showInSidebar] = s.showInSidebar
        p[Keys.showNames] = s.showChannelNames
        p[Keys.showNumbers] = s.showChannelNumbers
        p[Keys.markPlaying] = s.markPlayingChannel
        p[Keys.showLogos] = s.showChannelLogos
        p[Keys.showPreview] = s.showPreview
        p[Keys.showDetails] = s.showProgramDetails
        p[Keys.showFavGroup] = s.showFavoritesGroup
        p[Keys.showRecentGroup] = s.showRecentGroup
        p[Keys.compactRows] = s.compactRows
        p[Keys.showProgramTimes] = s.showProgramTimes
        p[Keys.showEpisodeNumbers] = s.showEpisodeNumbers
        p[Keys.guideSize] = s.guideSize
        p[Keys.epgOffset] = s.epgOffsetMinutes
        p[Keys.reverseZap] = s.reverseZap
        p[Keys.zapMode] = s.zapMode.name
        p[Keys.autoPlayLast] = s.autoPlayLastChannel
        p[Keys.rememberGroup] = s.rememberLastGroup
        p[Keys.fullscreenOnSelect] = s.openFullscreenOnSelect
        p[Keys.bannerSeconds] = s.infoBannerSeconds
        p[Keys.playlistRefresh] = s.playlistRefreshHours
        p[Keys.epgRefresh] = s.epgRefreshHours
        p[Keys.epgPast] = s.epgPastHours
        p[Keys.epgFuture] = s.epgFutureDays
        p[Keys.clock24] = s.use24HourClock
        p[Keys.autoReconnect] = s.autoReconnect
        p[Keys.autoBackupChannel] = s.autoBackupChannel
        p[Keys.catchupCache] = s.catchupCache
        p[Keys.catchupDaysCap] = s.catchupDaysCap.coerceIn(0, 7)
        p[Keys.channelSort] = s.channelSort.name
        p[Keys.solidHighlight] = s.solidHighlight
        p[Keys.showInSearch] = s.showInSearch
        p[Keys.guideSearchLive] = s.guideSearchLive
        p[Keys.guideSearchCatalog] = s.guideSearchCatalog
        p[Keys.guideSearchOnDemand] = s.guideSearchOnDemand
        p[Keys.vodSearchLive] = s.onDemandSearchLive
        p[Keys.vodSearchCatalog] = s.onDemandSearchCatalog
        p[Keys.vodSearchOnDemand] = s.onDemandSearchOnDemand
        p[Keys.showAllGroup] = s.showAllChannelsGroup
        p[Keys.resumeInPreview] = s.resumeLastInPreview
        p[Keys.showGroupCounts] = s.showGroupCounts
        p[Keys.smallHeader] = s.smallHeader
        p[Keys.aspectMode] = s.aspectMode
        p[Keys.sequentialNumbers] = s.sequentialNumbers
        p[Keys.overlayMode] = s.overlayMode
        p[Keys.startOnLiveTv] = s.startOnLiveTv
        p[Keys.startPage] = s.startPage
        p[Keys.openOn] = s.openOn
        p[Keys.launcherCardShape] = s.launcherCardShape
        p[Keys.logoSourcesOff] = s.logoSourcesOff
        p[Keys.catchupPreferHls] = s.catchupPreferHls
        p[Keys.catchupShift] = s.catchupShiftMinutes
        p[Keys.parentalPin] = s.parentalPin
        p[Keys.relockMinutes] = s.relockMinutes
        p[Keys.lockAdultContent] = s.lockAdultContent
        p[Keys.showQualityBadges] = s.showQualityBadges
        p[Keys.showFrameRate] = s.showFrameRate
        p[Keys.frameRateMode] = s.frameRateMode
        p[Keys.matchFrameRate] = s.matchFrameRate
        p[Keys.onDemandInSidebar] = s.onDemandInSidebar
        p[Keys.onDemandHomeRowEnabled] = s.onDemandHomeRowEnabled
        p[Keys.recordingsInSidebar] = s.recordingsInSidebar
        p[Keys.sideMenuOrder] = s.sideMenuOrder
        p[Keys.sideMenuHidden] = s.sideMenuHidden
        p[Keys.calendarInMenu] = s.calendarInMenu
        p[Keys.calendarUpcomingRow] = s.calendarUpcomingRow
        p[Keys.calendarNewEpisodeCards] = s.calendarNewEpisodeCards
        p[Keys.calendarHideSpoilers] = s.calendarHideSpoilers
        p[Keys.calendarCountry] = s.calendarCountry
        p[Keys.calendarSkipNewsTalk] = s.calendarSkipNewsTalk
        p[Keys.calendarView] = s.calendarView
        p[Keys.calendarOkAction] = s.calendarOkAction
        p[Keys.calendarHideWatched] = s.calendarHideWatched
        p[Keys.calendarSports] = s.calendarSports
        p[Keys.onDemandInStreams] = s.onDemandInStreams
        p[Keys.channelGrid] = s.channelGrid
        p[Keys.onDemandStreamsPosition] = s.onDemandStreamsPosition
        p[Keys.onDemandAutoPlay] = s.onDemandAutoPlay
        p[Keys.searchOrder] = s.searchOrder
        p[Keys.searchPreview] = s.searchPreview
        p[Keys.onDemandAddonPosters] = s.onDemandAddonPosters
        p[Keys.groupPlaylistHeadings] = s.groupPlaylistHeadings
        p[Keys.nameRemovals] = s.nameRemovals
        p[Keys.cleanGroupNames] = s.cleanGroupNames
        p[Keys.developerTools] = s.developerTools
        p[Keys.browseByChannelName] = s.browseByChannelName
        p[Keys.showPlaylistInInfo] = s.showPlaylistInInfo
        p[Keys.showNowLine] = s.showNowLine
        p[Keys.audioPassthrough] = s.audioPassthrough
        p[Keys.showPosters] = s.showPosters
        p[Keys.vodMergeDuplicates] = s.vodMergeDuplicates
        p[Keys.vodDefaultSort] = s.vodDefaultSort
        p[Keys.recordingStorage] = s.recordingStorage
        p[Keys.recordingSmbEnabled] = s.recordingSmbEnabled
        p[Keys.recordingSpaceRule] = s.recordingSpaceRule
        p[Keys.recordPre] = s.recordPreMinutes
        p[Keys.recordPost] = s.recordPostMinutes
        p[Keys.homeRowEnabled] = s.homeRowEnabled
        p[Keys.homeRowHiddenProfiles] = s.homeRowHiddenProfiles.map { it.toString() }.toSet()
        p[Keys.homeRowAboveContinueWatching] = s.homeRowAboveContinueWatching
        p[Keys.homeRowSource] = s.homeRowSource
        p[Keys.homeRowTitle] = s.homeRowTitle
        p[Keys.homeRowSort] = s.homeRowSort
        p[Keys.homeRowLimit] = s.homeRowLimit
        p[Keys.homeRowHidePlaceholders] = s.homeRowHidePlaceholders
        p[Keys.homeRowOpensGuide] = s.homeRowOpensGuide
        p[Keys.homeRowShowNext] = s.homeRowShowNext
        p[Keys.homeRowCompact] = s.homeRowCompact
        p[Keys.bufferSize] = s.bufferSize
        p[Keys.groupSort] = s.groupSort
        p[Keys.timeshiftEnabled] = s.timeshiftEnabled
        p[Keys.timeshiftMinutes] = s.timeshiftMinutes
        p[Keys.rewindAlways] = s.rewindAlways
        p[Keys.captionsByDefault] = s.captionsByDefault
        p[Keys.clockMode] = s.clockMode
        p[Keys.clockPosition] = s.clockPosition
        p[Keys.clockSize] = s.clockSize
        p[Keys.clockOpacity] = s.clockOpacity
        p[Keys.clockBackground] = s.clockBackground
        p[Keys.panelBackground] = s.panelBackground
        p[Keys.guideInfoBackground] = s.guideInfoBackground
        p[Keys.guideBackdrop] = s.guideBackdrop
        p[Keys.recentInPanel] = s.recentInPanel
        p[Keys.panelRow] = s.panelRow
        p[Keys.channelSurf] = s.channelSurf
        p[Keys.barHidden] = s.barHidden
        p[Keys.guideInfoHidden] = s.guideInfoHidden
        p[Keys.launcherRows] = s.launcherRows
    }

    // ---------- channel management ----------

    suspend fun setChannelName(key: String, name: String?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.channelNames]).toMutableMap()
            if (name.isNullOrBlank()) m.remove(key) else m[key] = name.trim()
            p[Keys.channelNames] = encodeStringMap(m)
        }
    }

    /** The logo picked for a channel ("Change Logo"); null puts its own back. */
    suspend fun setChannelLogo(key: String, url: String?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.channelLogos]).toMutableMap()
            if (url.isNullOrBlank()) m.remove(key) else m[key] = url.trim()
            p[Keys.channelLogos] = encodeStringMap(m)
        }
    }

    suspend fun setChannelNumber(key: String, number: Int?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.channelNumbers]).toMutableMap()
            if (number == null) m.remove(key) else m[key] = number.toString()
            p[Keys.channelNumbers] = encodeStringMap(m)
        }
    }

    suspend fun setGroupName(groupId: String, name: String?) {
        if (groupId.startsWith(com.nuvio.app.livetv.model.ChannelGroup.CUSTOM_PREFIX)) {
            updateCustomGroups { list -> list.map { if (it.id == groupId && !name.isNullOrBlank()) it.copy(name = name.trim()) else it } }
            return
        }
        store.edit { p ->
            val m = decodeStringMap(p[Keys.groupNames]).toMutableMap()
            if (name.isNullOrBlank()) m.remove(groupId) else m[groupId] = name.trim()
            p[Keys.groupNames] = encodeStringMap(m)
        }
    }

    /** Moves [groupId] within [currentOrder] (the order currently shown) and saves the result. */
    suspend fun moveGroup(groupId: String, delta: Int, currentOrder: List<String>) {
        val order = currentOrder.toMutableList()
        val i = order.indexOf(groupId)
        if (i < 0) return
        order.removeAt(i)
        order.add((i + delta).coerceIn(0, order.size), groupId)
        store.edit { it[my(Keys.groupOrder)] = encodeStringList(order) }
    }

    suspend fun createCustomGroup(name: String): String {
        val id = com.nuvio.app.livetv.model.ChannelGroup.CUSTOM_PREFIX + musicRandomId().take(8)
        updateCustomGroups { it + CustomGroup(id, name.trim().ifBlank { "My group" }) }
        return id
    }

    suspend fun deleteCustomGroup(groupId: String) = updateCustomGroups { list -> list.filterNot { it.id == groupId } }

    suspend fun addToCustomGroup(groupId: String, key: String) = updateCustomGroups { list ->
        list.map { if (it.id == groupId && key !in it.channelKeys) it.copy(channelKeys = it.channelKeys + key) else it }
    }

    suspend fun removeFromCustomGroup(groupId: String, key: String) = updateCustomGroups { list ->
        list.map { if (it.id == groupId) it.copy(channelKeys = it.channelKeys - key) else it }
    }

    suspend fun moveInCustomGroup(groupId: String, key: String, delta: Int) = updateCustomGroups { list ->
        list.map { g ->
            if (g.id != groupId) return@map g
            val keys = g.channelKeys.toMutableList()
            val i = keys.indexOf(key)
            if (i < 0) return@map g
            keys.removeAt(i)
            keys.add((i + delta).coerceIn(0, keys.size), key)
            g.copy(channelKeys = keys)
        }
    }

    suspend fun setEpgOverride(key: String, assignment: com.nuvio.app.livetv.model.EpgAssignment?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.epgOverrides]).toMutableMap()
            if (assignment == null) m.remove(key) else m[key] = assignment.sourceId + EPG_SEP + assignment.xmltvId
            p[Keys.epgOverrides] = encodeStringMap(m)
        }
    }

    /** Picture shape chosen per channel (channels left on Auto aren't listed). */
    val pictureShapes: Flow<Map<String, String>> = store.data.map { decodeStringMap(it[Keys.pictureShapes]) }

    // ---------- Sports ----------
    // Kept with Live TV's settings so Google Drive sync carries them to your other TVs too.

    /** Sports settings and channel fixes (JSON, read by the Sports page). */
    val sportsSettingsJson: Flow<String?> = store.data.map { it[Keys.sports] }.distinctUntilChanged()

    /** What this profile follows in Sports (JSON). */
    val sportsMineJson: Flow<String?> =
        kotlinx.coroutines.flow.combine(store.data, profileManager.activeProfileId) { p, id -> profileView(p, id)[Keys.sportsMine] }
            .distinctUntilChanged()

    suspend fun editSportsSettings(transform: (String?) -> String) {
        store.edit { p -> p[Keys.sports] = transform(p[Keys.sports]) }
    }

    suspend fun editSportsMine(transform: (String?) -> String) {
        store.edit { p ->
            val id = currentProfile
            p[my(Keys.sportsMine, id)] = transform(profileView(p, id)[Keys.sportsMine])
        }
    }

    /** Stores a channel's chosen picture shape name; null puts it back on Auto. */
    internal suspend fun writePictureShape(key: String, shapeName: String?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.pictureShapes]).toMutableMap()
            if (shapeName == null) m.remove(key) else m[key] = shapeName
            p[Keys.pictureShapes] = encodeStringMap(m)
        }
    }

    suspend fun clearEpgOverrides() {
        store.edit { it[Keys.epgOverrides] = encodeStringMap(emptyMap()) }
    }

    // ---------- parental controls, reminders, quality, On Demand ----------

    suspend fun setGroupLocked(groupId: String, locked: Boolean) {
        store.edit { p ->
            val cur = p[Keys.lockedGroups] ?: emptySet()
            p[Keys.lockedGroups] = if (locked) cur + groupId else cur - groupId
        }
    }

    suspend fun addReminder(r: Reminder) {
        store.edit { p ->
            val cur = decodeReminders(p[my(Keys.reminders)]).filterNot { it.channelKey == r.channelKey && it.startMs == r.startMs }
            p[my(Keys.reminders)] = encodeReminders((cur + r).sortedBy { it.startMs })
        }
    }

    suspend fun removeReminder(channelKey: String, startMs: Long) {
        store.edit { p ->
            p[my(Keys.reminders)] = encodeReminders(
                decodeReminders(p[my(Keys.reminders)]).filterNot { it.channelKey == channelKey && it.startMs == startMs }
            )
        }
    }

    /** Drops reminders for shows that started more than [graceMs] ago. */
    suspend fun pruneReminders(now: Long, graceMs: Long = 30 * 60_000L) {
        store.edit { p ->
            val cur = decodeReminders(p[my(Keys.reminders)])
            val kept = cur.filter { it.startMs + graceMs > now }
            if (kept.size != cur.size) p[my(Keys.reminders)] = encodeReminders(kept)
        }
    }

    /** The audio track picked on a channel, used every time it plays (null forgets it). */
    suspend fun setChannelAudio(key: String, audio: String?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.channelAudio]).toMutableMap()
            if (audio == null) m.remove(key) else m[key] = audio
            p[Keys.channelAudio] = encodeStringMap(m)
        }
    }

    /** Captions on or off, remembered for the channel it was chosen on (null forgets it). */
    suspend fun setChannelCaptions(key: String, captions: String?) {
        store.edit { p ->
            val m = decodeStringMap(p[Keys.channelCaptions]).toMutableMap()
            if (captions == null) m.remove(key) else m[key] = captions
            p[Keys.channelCaptions] = encodeStringMap(m)
        }
    }

    suspend fun setChannelQuality(key: String, quality: String) {
        // Older versions kept these in the main settings: move them over once.
        val legacy = store.data.first()[Keys.channelQuality]
        if (legacy != null) store.edit { it.remove(Keys.channelQuality) }
        deviceStore.edit { p ->
            val m = decodeStringMap(p[Keys.channelQuality] ?: legacy).toMutableMap()
            if (m[key] == quality && p[Keys.channelQuality] != null) return@edit
            m[key] = quality
            p[Keys.channelQuality] = encodeStringMap(m)
        }
    }

    /** On Demand: one category's sort (null = back to the default sort). */
    suspend fun setVodSort(uid: String, sort: String?) {
        store.edit { p ->
            val m = decodeStringMap(profileView(p, currentProfile)[Keys.vodSorts]).toMutableMap()
            if (sort == null) m.remove(uid) else m[uid] = sort
            p[my(Keys.vodSorts)] = encodeStringMap(m)
        }
    }

    /** On Demand: every category's sort at once (Manage VOD Groups → Done). */
    suspend fun setVodSorts(sorts: Map<String, String>) {
        store.edit { p -> p[my(Keys.vodSorts)] = encodeStringMap(sorts) }
    }

    /** Manage VOD Groups: which groups show, their order and names, saved together (Done). */
    suspend fun saveVodGroups(hidden: Set<String>, order: List<String>, names: Map<String, String>) {
        store.edit { p ->
            p[my(Keys.vodHiddenCategories)] = hidden
            p[my(Keys.vodGroupOrder)] = encodeStringList(order)
            p[Keys.vodGroupNames] = encodeStringMap(names.filterValues { it.isNotBlank() })
        }
    }

    suspend fun updateVodHiddenCategories(show: Set<String>, hide: Set<String>) {
        store.edit { p ->
            val cur = p[my(Keys.vodHiddenCategories)] ?: emptySet()
            p[my(Keys.vodHiddenCategories)] = (cur - show) + hide
        }
    }

    /** Account details per playlist (expiry, connections), as the provider last reported them. */
    val playlistAccounts: Flow<Map<String, com.nuvio.app.livetv.model.PlaylistAccount>> = deviceStore.data.map { p ->
        val out = HashMap<String, com.nuvio.app.livetv.model.PlaylistAccount>()
        runCatching {
            val o = parseJsonObject(p[Keys.playlistAccounts] ?: "{}")
            o.forEach { (id, el) ->
                val a = el as? JsonObject ?: return@forEach
                out[id] = com.nuvio.app.livetv.model.PlaylistAccount(
                    expiresAtMs = a.optLong("exp"),
                    status = a.optString("status"),
                    maxConnections = a.optInt("max"),
                    activeConnections = a.optInt("active"),
                    checkedAtMs = a.optLong("checked")
                )
            }
        }
        out
    }.distinctUntilChanged()

    suspend fun setPlaylistAccount(playlistId: String, a: com.nuvio.app.livetv.model.PlaylistAccount?) {
        deviceStore.edit { p ->
            val o = runCatching { parseJsonObject(p[Keys.playlistAccounts] ?: "{}") }.getOrDefault(JsonObject(emptyMap()))
            val next = o.toMutableMap()
            if (a == null) next.remove(playlistId)
            else next[playlistId] = buildJsonObject {
                put("exp", a.expiresAtMs)
                put("status", a.status)
                put("max", a.maxConnections)
                put("active", a.activeConnections)
                put("checked", a.checkedAtMs)
            }
            p[Keys.playlistAccounts] = JsonObject(next).toString()
        }
    }

    /** When each provider's On Demand catalog was last imported (per TV, not synced). */
    suspend fun onDemandImportTimes(): Map<String, Long> =
        decodeStringMap(deviceStore.data.first()[Keys.onDemandImports] ?: store.data.first()[Keys.onDemandImports])
            .mapValues { it.value.toLongOrNull() ?: 0L }

    suspend fun setOnDemandImportTime(playlistId: String, time: Long) {
        val legacy = store.data.first()[Keys.onDemandImports]
        if (legacy != null) store.edit { it.remove(Keys.onDemandImports) }
        deviceStore.edit { p ->
            val m = decodeStringMap(p[Keys.onDemandImports] ?: legacy).toMutableMap()
            m[playlistId] = time.toString()
            p[Keys.onDemandImports] = encodeStringMap(m)
        }
    }

    suspend fun clearVodHiddenCategories() {
        store.edit { it[my(Keys.vodHiddenCategories)] = emptySet() }
    }

    private fun decodeReminders(raw: String?): List<Reminder> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { it as? JsonObject }.map { o ->
                Reminder(o.optString("k"), o.optString("c"), o.optString("t"), o.optLong("s"))
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeReminders(list: List<Reminder>): String = buildJsonArray {
        list.forEach { r ->
            add(buildJsonObject {
                put("k", r.channelKey)
                put("c", r.channelName)
                put("t", r.title)
                put("s", r.startMs)
            })
        }
    }.toString()

    /** Saves the order of a playlist group or All channels (Reorder channels). */
    suspend fun setChannelOrder(groupId: String, keys: List<String>) {
        store.edit { p ->
            val m = decodeListMap(p[my(Keys.channelOrder)]).toMutableMap()
            m[groupId] = keys
            p[my(Keys.channelOrder)] = encodeListMap(m)
        }
    }

    suspend fun setFavoritesOrder(keys: List<String>) {
        store.edit { p ->
            val cur = decodeStringList(p[my(Keys.favorites)])
            // Keep any favorites that weren't in the list (e.g. hidden ones) at the end.
            p[my(Keys.favorites)] = encodeStringList(keys.filter { it in cur } + cur.filter { it !in keys })
        }
    }

    suspend fun setCustomGroupOrder(groupId: String, keys: List<String>) = updateCustomGroups { list ->
        list.map { g ->
            if (g.id != groupId) g
            else g.copy(channelKeys = keys.filter { it in g.channelKeys } + g.channelKeys.filter { it !in keys })
        }
    }

    /** Copies a channel into another playlist group (it stays in its own group too). */
    suspend fun copyChannel(groupId: String, key: String) {
        store.edit { p ->
            val m = decodeListMap(p[my(Keys.channelCopies)]).toMutableMap()
            val cur = m[groupId].orEmpty()
            if (key !in cur) m[groupId] = cur + key
            p[my(Keys.channelCopies)] = encodeListMap(m)
        }
    }

    suspend fun removeChannelCopy(groupId: String, key: String) {
        store.edit { p ->
            val m = decodeListMap(p[my(Keys.channelCopies)]).toMutableMap()
            m[groupId] = m[groupId].orEmpty() - key
            if (m[groupId].isNullOrEmpty()) m.remove(groupId)
            p[my(Keys.channelCopies)] = encodeListMap(m)
        }
    }

    suspend fun resetChannelOrder() {
        store.edit { it[my(Keys.channelOrder)] = encodeListMap(emptyMap()) }
    }

    suspend fun clearChannelCopies() {
        store.edit { it[my(Keys.channelCopies)] = encodeListMap(emptyMap()) }
    }

    suspend fun resetChannelEdits() {
        store.edit {
            it[Keys.channelNames] = encodeStringMap(emptyMap())
            it[Keys.channelNumbers] = encodeStringMap(emptyMap())
        }
    }

    suspend fun resetGroupEdits() {
        store.edit {
            it[Keys.groupNames] = encodeStringMap(emptyMap())
            it[my(Keys.groupOrder)] = encodeStringList(emptyList())
        }
    }

    private suspend fun updateCustomGroups(transform: (List<CustomGroup>) -> List<CustomGroup>) {
        store.edit { p -> p[my(Keys.customGroups)] = encodeCustomGroups(transform(decodeCustomGroups(p[my(Keys.customGroups)]))) }
    }

    // ---------- per-channel state ----------

    /** Shows or hides one shared playlist for this profile; the source itself is untouched. */
    suspend fun setPlaylistHidden(id: String, hidden: Boolean) {
        if (id.isBlank()) return
        store.edit { p ->
            val cur = p[my(Keys.hiddenPlaylists)] ?: emptySet()
            p[my(Keys.hiddenPlaylists)] = if (hidden) cur + id else cur - id
        }
    }

    /**
     * Removes everything a deleted playlist left behind: favourites, hidden channels and groups,
     * custom-group channels, channel order, reminders, group order, its account, and its rows in
     * the sports picks. The playlist itself is already out of [Keys.playlists].
     */
    /**
     * Settings left behind by playlists that no longer exist, as TV's forgetDeletedPlaylists does it: a playlist
     * deleted on another device still leaves its hidden groups, favourites and so on here until this runs.
     * Only what clearly belongs to a deleted playlist goes: channel keys start with the playlist's id ("<id>|")
     * and group ids with "<id>::" when there is more than one playlist. Returns how many entries were taken out.
     */
    suspend fun forgetDeletedPlaylists(existingIds: Set<String>): Int {
        var removed = 0
        fun deadOwner(owner: String) = owner.isNotEmpty() && owner !in existingIds && PLAYLIST_ID_PATTERN.matches(owner)
        fun deadChannel(key: String) = deadOwner(key.substringBefore('|', ""))
        fun deadGroup(id: String) = deadOwner(id.substringBefore("::", ""))
        fun <T> keep(list: List<T>, dead: (T) -> Boolean): List<T> = list.filterNot(dead).also { removed += list.size - it.size }
        store.edit { p ->
            for ((name, value) in p.toList()) {
                val base = name.replace(PROFILE_SUFFIX_PATTERN, "")
                if (value is Set<*>) {
                    val dead: ((String) -> Boolean) = when (base) {
                        "hidden_channels" -> ::deadChannel
                        "hidden_groups", "locked_groups" -> ::deadGroup
                        else -> continue
                    }
                    val set = value.filterIsInstance<String>()
                    val kept = keep(set, dead)
                    if (kept.size != set.size) p[stringSetKey(name)] = kept.toSet()
                    continue
                }
                val raw = value as? String ?: continue
                val strKey = stringKey(name)
                when (base) {
                    "favorites", "recent" -> {
                        val list = decodeStringList(raw)
                        val kept = keep(list, ::deadChannel)
                        if (kept.size != list.size) p[strKey] = encodeStringList(kept)
                    }
                    "group_order" -> {
                        val list = decodeStringList(raw)
                        val kept = keep(list, ::deadGroup)
                        if (kept.size != list.size) p[strKey] = encodeStringList(kept)
                    }
                    "last_channel", "previous_channel" -> if (deadChannel(raw)) { p.remove(strKey); removed++ }
                    "last_group" -> if (deadGroup(raw)) { p.remove(strKey); removed++ }
                    "custom_groups" -> {
                        val groups = decodeCustomGroups(raw)
                        val before = removed
                        val kept = groups.map { g -> g.copy(channelKeys = keep(g.channelKeys, ::deadChannel)) }
                        if (removed != before) p[strKey] = encodeCustomGroups(kept)
                    }
                    "channel_order", "channel_copies" -> {
                        val map = decodeListMap(raw)
                        val before = removed
                        val kept = LinkedHashMap<String, List<String>>()
                        map.forEach { (groupId, keys) ->
                            if (deadGroup(groupId)) removed++ else kept[groupId] = keep(keys, ::deadChannel)
                        }
                        if (removed != before) p[strKey] = encodeListMap(kept)
                    }
                    "group_names" -> {
                        val map = decodeStringMap(raw)
                        val kept = map.filterKeys { !deadGroup(it) }
                        if (kept.size != map.size) { removed += map.size - kept.size; p[strKey] = encodeStringMap(kept) }
                    }
                    "channel_names", "channel_logos", "channel_numbers", "epg_overrides", "picture_shapes",
                    "channel_quality", "channel_audio", "channel_captions" -> {
                        val map = decodeStringMap(raw)
                        val kept = map.filterKeys { !deadChannel(it) }
                        if (kept.size != map.size) { removed += map.size - kept.size; p[strKey] = encodeStringMap(kept) }
                    }
                    "reminders" -> {
                        val list = decodeReminders(raw)
                        val kept = keep(list) { deadChannel(it.channelKey) }
                        if (kept.size != list.size) p[strKey] = encodeReminders(kept)
                    }
                }
            }
        }
        return removed
    }

    suspend fun forgetPlaylist(id: String) {
        if (id.isBlank()) return
        val channelPrefix = "$id|"
        val groupPrefix = "$id::"
        store.edit { p ->
            val last = decodePlaylists(p[Keys.playlists]).isEmpty()
            fun goneChannel(key: String) = last || key.startsWith(channelPrefix)
            fun goneGroup(key: String) = last || key.startsWith(groupPrefix)

            fun cleanSet(key: LiveTvPrefsKey<Set<String>>, drop: (String) -> Boolean) {
                val cur = p[key] ?: return
                val next = cur.filterNot(drop).toSet()
                if (next != cur) {
                    if (next.isEmpty()) p.remove(key) else p[key] = next
                }
            }

            fun cleanString(key: LiveTvPrefsKey<String>, transform: (String) -> String) {
                val raw = p[key] ?: return
                val next = transform(raw)
                if (next.isBlank() || next == "[]" || next == "{}") p.remove(key) else p[key] = next
            }

            fun cleanListMap(raw: String): String = encodeListMap(
                decodeListMap(raw)
                    .filterKeys { !goneGroup(it) }
                    .mapValues { (_, keys) -> keys.filterNot(::goneChannel) }
                    .filterValues { it.isNotEmpty() }
            )

            cleanSet(Keys.lockedGroups) { goneGroup(it) }
            cleanString(Keys.groupNames) { raw ->
                encodeStringMap(decodeStringMap(raw).filterKeys { !goneGroup(it) })
            }

            for (profile in 1..MAX_PROFILES) {
                cleanSet(my(Keys.hiddenChannels, profile)) { goneChannel(it) }
                cleanSet(my(Keys.hiddenGroups, profile)) { goneGroup(it) }
                cleanSet(my(Keys.hiddenPlaylists, profile)) { it == id }
                cleanString(my(Keys.favorites, profile)) { raw ->
                    encodeStringList(decodeStringList(raw).filterNot(::goneChannel))
                }
                cleanString(my(Keys.recent, profile)) { raw ->
                    encodeStringList(decodeStringList(raw).filterNot(::goneChannel))
                }
                cleanString(my(Keys.customGroups, profile)) { raw ->
                    encodeCustomGroups(
                        decodeCustomGroups(raw).map { g ->
                            g.copy(channelKeys = g.channelKeys.filterNot(::goneChannel))
                        }
                    )
                }
                cleanString(my(Keys.reminders, profile)) { raw ->
                    encodeReminders(decodeReminders(raw).filterNot { goneChannel(it.channelKey) })
                }
                cleanString(my(Keys.channelOrder, profile), ::cleanListMap)
                cleanString(my(Keys.channelCopies, profile), ::cleanListMap)
                cleanString(my(Keys.groupOrder, profile)) { raw ->
                    encodeStringMap(decodeStringMap(raw).filterKeys { !goneGroup(it) })
                }
                for (k in listOf(Keys.lastChannel, Keys.previousChannel)) {
                    val key = my(k, profile)
                    val value = p[key]
                    if (value != null && goneChannel(value)) p.remove(key)
                }
                val lastGroup = my(Keys.lastGroup, profile)
                val group = p[lastGroup]
                if (group != null && goneGroup(group)) p.remove(lastGroup)
            }
        }
        deviceStore.edit { p ->
            val raw = p[Keys.playlistAccounts] ?: return@edit
            val accounts = runCatching { parseJsonObject(raw) }.getOrDefault(JsonObject(emptyMap()))
            if (accounts.containsKey(id)) {
                p[Keys.playlistAccounts] = JsonObject(accounts - id).toString()
            }
        }
    }

    suspend fun setChannelHidden(key: String, hidden: Boolean) {
        store.edit { p ->
            val cur = p[my(Keys.hiddenChannels)] ?: emptySet()
            p[my(Keys.hiddenChannels)] = if (hidden) cur + key else cur - key
        }
    }

    /** Applies a batch of group show/hide changes at once (Manage visibility for groups). */
    suspend fun updateHiddenGroups(show: Set<String>, hide: Set<String>) {
        store.edit { p ->
            val cur = p[my(Keys.hiddenGroups)] ?: emptySet()
            p[my(Keys.hiddenGroups)] = (cur - show) + hide
        }
    }

    /** Applies a batch of show/hide changes at once (Manage visibility). */
    suspend fun updateHiddenChannels(show: Set<String>, hide: Set<String>) {
        store.edit { p ->
            val cur = p[my(Keys.hiddenChannels)] ?: emptySet()
            p[my(Keys.hiddenChannels)] = (cur - show) + hide
        }
    }

    suspend fun clearHiddenChannels() {
        store.edit { it[my(Keys.hiddenChannels)] = emptySet() }
    }

    suspend fun clearHiddenPlaylists() {
        store.edit { it[my(Keys.hiddenPlaylists)] = emptySet() }
    }

    suspend fun setGroupHidden(groupId: String, hidden: Boolean) {
        store.edit { p ->
            val cur = p[my(Keys.hiddenGroups)] ?: emptySet()
            p[my(Keys.hiddenGroups)] = if (hidden) cur + groupId else cur - groupId
        }
    }

    suspend fun clearHiddenGroups() {
        store.edit { it[my(Keys.hiddenGroups)] = emptySet() }
    }

    /** Adds or removes one group-title tag from this profile's channel filter. */
    suspend fun setGroupTagFilter(tag: String, enabled: Boolean) {
        val value = tag.trim()
        if (value.isEmpty()) return
        store.edit { p ->
            val cur = p[my(Keys.groupTagFilters)] ?: emptySet()
            val without = cur.filterNot { it.equals(value, ignoreCase = true) }.toSet()
            p[my(Keys.groupTagFilters)] = if (enabled) without + value else without
        }
    }

    suspend fun clearGroupTagFilters() {
        store.edit { it[my(Keys.groupTagFilters)] = emptySet() }
    }

    suspend fun toggleFavorite(key: String) {
        store.edit { p ->
            val cur = decodeStringList(p[my(Keys.favorites)])
            p[my(Keys.favorites)] = encodeStringList(if (key in cur) cur - key else cur + key)
        }
    }

    /**
     * Pick favorites (several at once): of [inList], exactly [chosen] are favorites afterwards.
     * One save; favorites outside [inList] keep their place, new ones go at the end in list order.
     */
    suspend fun setFavoritesIn(inList: List<String>, chosen: Set<String>) {
        store.edit { p ->
            val cur = decodeStringList(p[my(Keys.favorites)])
            val inSet = inList.toHashSet()
            val kept = cur.filter { it !in inSet || it in chosen }
            val keptSet = kept.toHashSet()
            p[my(Keys.favorites)] = encodeStringList(kept + inList.filter { it in chosen && it !in keptSet }.distinct())
        }
    }

    suspend fun moveFavorite(key: String, delta: Int) {
        store.edit { p ->
            val cur = decodeStringList(p[my(Keys.favorites)]).toMutableList()
            val idx = cur.indexOf(key)
            if (idx < 0) return@edit
            val target = (idx + delta).coerceIn(0, cur.lastIndex)
            cur.removeAt(idx)
            cur.add(target, key)
            p[my(Keys.favorites)] = encodeStringList(cur)
        }
    }

    private fun favoritesAskedKey(id: Int) = booleanKey("favorites_asked_p$id")

    /**
     * Whether this profile can still choose how its favorites start: it has none, was not asked,
     * and the first profile has some to take over.
     */
    val favoritesOffer: Flow<Boolean> = kotlinx.coroutines.flow.combine(store.data, profileManager.activeProfileId) { p, id ->
        id > 1 && p[favoritesAskedKey(id)] != true && p[seededKey(id)] == true &&
            decodeStringList(p[my(Keys.favorites, id)]).isEmpty() && decodeStringList(p[Keys.favorites]).isNotEmpty()
    }

    suspend fun answerFavoritesOffer(takeOver: Boolean) {
        val id = currentProfile
        if (id <= 1) return
        store.edit { p ->
            p[favoritesAskedKey(id)] = true
            if (takeOver) p[Keys.favorites]?.let { p[my(Keys.favorites, id)] = it }
        }
    }

    suspend fun clearFavorites() {
        store.edit { it[my(Keys.favorites)] = encodeStringList(emptyList()) }
    }

    suspend fun clearRecent() {
        store.edit { it[my(Keys.recent)] = encodeStringList(emptyList()) }
    }

    /** [addToRecent] false: adult channels, which never go in Recently watched. */
    suspend fun recordWatched(key: String, addToRecent: Boolean = true) {
        store.edit { p ->
            val last = p[my(Keys.lastChannel)]
            if (last != null && last != key) p[my(Keys.previousChannel)] = last
            p[my(Keys.lastChannel)] = key
            if (addToRecent) {
                val recent = decodeStringList(p[my(Keys.recent)]).filter { it != key }
                p[my(Keys.recent)] = encodeStringList((listOf(key) + recent).take(30))
            }
        }
    }

    suspend fun setLastGroup(groupId: String) {
        store.edit { it[my(Keys.lastGroup)] = groupId }
    }

    // ---------- Google Drive sync ----------

    /** Fires whenever anything in Live TV's stored data changes. */
    val changes: Flow<Unit> = merge(
        store.data.map { },
        com.nuvio.app.core.sync.SharedAccounts.changes.drop(1).map { },
        // The Music library travels in the same setup (MusicLibrarySync).
        MusicSyncBridge.changes
    )

    /** Base names of every key this build knows (synced or not), minus the never-synced ones. */
    private fun knownSyncBaseKeys(): Set<String> {
        val names = HashSet<String>()
        Keys.all.forEach { names += it.name }
        names += setOf(TvAddonEnabled.KEY, "profile_seeded")
        names.removeAll(SYNC_EXCLUDED_BASE)
        names.remove(SyncManifest.KEY)
        return names
    }

    /** Profile ids whose custom-channel definitions this device carries or may receive. */
    private fun customProfileIds(extra: Collection<Int> = emptyList()): Set<Int> {
        val ids = mutableSetOf<Int>()
        profileManager.activeProfileId.value.takeIf { it > 0 }?.let { ids += it }
        extra.filterTo(ids) { it > 0 }
        runCatching { CustomChannels.existingProfileIds().filterTo(ids) { it > 0 } }
        return ids
    }

    /** Profiles this device knows: its active/profile-keyed state and 24/7 files. */
    private fun knownProfileIds(p: LiveTvPrefsData): Set<Int> {
        val ids = mutableSetOf(1)
        profileManager.activeProfileId.value.takeIf { it > 0 }?.let { ids += it }
        p.asMap.keys.forEach { name ->
            PROFILE_SUFFIX.find(name)?.value?.removePrefix("_p")?.toIntOrNull()?.takeIf { it > 0 }?.let { ids += it }
        }
        runCatching { CustomChannels.existingProfileIds().filterTo(ids) { it > 0 } }
        return ids
    }

    /** Exact manifest keys: base keys plus known profile copies and carried custom-channel keys. */
    private fun knownSyncKeys(p: LiveTvPrefsData, carriedCustomProfileIds: Collection<Int>): Set<String> =
        exactSyncManifestKeys(knownSyncBaseKeys(), knownProfileIds(p), carriedCustomProfileIds)

    /**
     * Everything worth carrying to another TV, as JSON: sources, settings, favorites, hidden
     * channels, groups, renames and EPG assignments. Left out: what this TV last watched, and
     * download status (last updated, errors, counts), which differs per TV and changes constantly.
     */
    suspend fun exportForSyncJson(): JsonObject {
        val p = store.data.first()
        val out = LinkedHashMap<String, JsonElement>()
        p.asMap.forEach { (name, value) ->
            if (name in SYNC_EXCLUDED || com.nuvio.app.core.sync.SharedSources.isOld(name) || name in com.nuvio.app.core.sync.SharedAccounts.KEYS) return@forEach
            val entry: JsonElement = when (value) {
                is Boolean -> buildJsonObject { put("t", "b"); put("v", value) }
                is Int -> buildJsonObject { put("t", "i"); put("v", value) }
                is Long -> buildJsonObject { put("t", "l"); put("v", value) }
                is Set<*> -> {
                    val items: Set<*> = value
                    buildJsonObject {
                        put("t", "s")
                        put("v", buildJsonArray { items.forEach { add(JsonPrimitive(it.toString())) } })
                    }
                }
                is String -> {
                    val v = when (name) {
                        // Download status and what this TV learned about the server (its time zone,
                        // whether HLS catch-up works) stay per TV: they differ between boxes, and
                        // syncing them made each TV look changed to the other, so both reloaded.
                        Keys.playlists.name -> encodePlaylists(decodePlaylists(value).map {
                            it.copy(
                                lastUpdatedMs = 0, lastError = null, channelCount = 0, serverTimezone = "",
                                catchupNoHlsSince = 0L, fallbackUserAgent = "",
                            )
                        })
                        Keys.epgs.name -> encodeEpgs(decodeEpgs(value).map {
                            it.copy(lastUpdatedMs = 0, lastError = null, programCount = 0)
                        })
                        else -> value
                    }
                    buildJsonObject { put("t", "str"); put("v", v) }
                }
                else -> return@forEach
            }
            out[name] = entry
        }
        // Custom 24/7 channel definitions travel as their own keys, mirrored from their separate
        // per-profile JSON files (see CustomChannels): never through the playlists payload.
        // Only profiles whose file exists are carried/claimed; an emptied file is carried as "[]".
        val carriedCustomProfileIds = mutableSetOf<Int>()
        customProfileIds().forEach { pid ->
            val raw = CustomChannels.readRaw(pid) ?: return@forEach
            val text = raw.takeIf { it.isNotBlank() } ?: "[]"
            out[CustomChannels.syncKeyName(pid)] = buildJsonObject { put("t", "str"); put("v", text) }
            carriedCustomProfileIds += pid
        }
        // Which keys (and playlist fields) this build knows, so receivers only delete
        // keys a sender actually knew about (see SyncManifest). Claims are exact key names so
        // profile 1 can never claim or delete profile 2's keys or custom-channel file.
        SyncManifest.entry(knownSyncKeys(p, carriedCustomProfileIds), SyncManifest.PLAYLIST_FIELDS)?.let { out[SyncManifest.KEY] = it }
        // Liked Songs and Music playlists (shared with the other apps too).
        out.putAll(com.nuvio.app.core.sync.SharedAccounts.export())
        MusicSyncBridge.exportForSync()
            .forEach { (k, v) -> out[k] = v }
        return JsonObject(out)
    }

    /** Whether a setup from [exportForSyncJson] has any playlist, guide or custom 24/7 channel in it. */
    fun syncHasSourcesJson(data: JsonObject?): Boolean {
        if (data == null) return false
        val root: JsonObject = data
        fun raw(key: String) = ((root[key] as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull
        val hasSources = root.keys.any { name ->
            when (name.replace(PROFILE_SUFFIX, "")) {
                Keys.playlists.name -> runCatching { decodePlaylists(raw(name)).isNotEmpty() }.getOrDefault(false)
                Keys.epgs.name -> runCatching { decodeEpgs(raw(name)).isNotEmpty() }.getOrDefault(false)
                Keys.customChannels.name -> runCatching { CustomChannels.decode(raw(name)).isNotEmpty() }.getOrDefault(false)
                else -> false
            }
        }
        return hasSources || com.nuvio.app.core.sync.SharedAccounts.any(root) || MusicSyncBridge.hasMusic(root)
    }

    /** Replaces this TV's Live TV setup with [data] from [exportForSyncJson], keeping per-TV state. */
    suspend fun importFromSyncJson(saved: JsonObject): Set<String> {
        val data = com.nuvio.app.core.sync.SharedSources.of(saved)
        com.nuvio.app.core.sync.SharedAccounts.import(data)
        // Playlists whose address or login changed: they need downloading again.
        val changed = HashSet<String>()
        store.edit { p ->
            val localPlaylists = decodePlaylists(p[Keys.playlists]).associateBy { it.id }
            val localEpgs = decodeEpgs(p[Keys.epgs]).associateBy { it.id }
            val manifest = SyncManifest.parse(data)
            // Remove synced keys the other TV doesn't have — but only keys that TV's build
            // knew about (its manifest): a snapshot from an older build must not delete
            // keys it never had. No manifest = delete nothing.
            p.keys.filter { name ->
                name !in SYNC_EXCLUDED &&
                    name !in MusicSyncBridge.keys &&
                    name != SyncManifest.KEY &&
                    manifest != null &&
                    // Exact match: a profile 1 "custom_channels" / "playlists" claim does not
                    // cover profile 2's "custom_channels_p2" / "playlists_p2".
                    name in manifest.keys &&
                    !data.containsKey(name) &&
                    name.replace(PROFILE_SUFFIX, "") != Keys.favorites.name
            }.forEach { name ->
                p.remove(stringKey(name))
            }
            data.keys.forEach { name ->
                if (name in SYNC_EXCLUDED || name == SyncManifest.KEY) return@forEach
                // The Music library is written to its own store below, not to Live TV's.
                if (name in MusicSyncBridge.keys || name in com.nuvio.app.core.sync.SharedAccounts.KEYS) return@forEach
                // Custom 24/7 definitions live in their own files, applied below — never in this store.
                if (name.replace(PROFILE_SUFFIX, "") == Keys.customChannels.name) return@forEach
                val e = data[name] as? JsonObject ?: return@forEach
                when (e.optString("t")) {
                    "b" -> p[booleanKey(name)] = e.optBoolean("v")
                    "i" -> p[intKey(name)] = e.optInt("v")
                    "l" -> p[longKey(name)] = e.optLong("v")
                    "s" -> {
                        val arr = e["v"] as? JsonArray ?: JsonArray(emptyList())
                        p[stringSetKey(name)] = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
                    }
                    "str" -> {
                        var v = e.optString("v")
                        // Keep this TV's download status for sources it already had.
                        if (name == Keys.playlists.name) {
                            v = encodePlaylists(decodePlaylists(v).map { r ->
                                localPlaylists[r.id]?.let { l ->
                                    // A sender that can't write series fields (older/mobile encoder)
                                    // must not blank this device's 24/7 entries: keep the local ones.
                                    val senderWritesSeries = manifest != null &&
                                        SyncManifest.SERIES_FIELDS.all { it in manifest.playlistFields }
                                    val base = if (!senderWritesSeries && l.isSeries) {
                                        r.copy(
                                            seriesId = l.seriesId, seriesType = l.seriesType, seriesPoster = l.seriesPoster,
                                            seriesAnchorMs = l.seriesAnchorMs, seriesEntries = l.seriesEntries
                                        )
                                    } else r
                                    if (l.url != base.url || l.xtreamServer != base.xtreamServer || l.xtreamUsername != base.xtreamUsername ||
                                        l.xtreamPassword != base.xtreamPassword || l.userAgent != base.userAgent || l.streamFormat != base.streamFormat ||
                                        l.stalkerPortal != base.stalkerPortal || l.stalkerMac != base.stalkerMac ||
                                        l.seriesId != base.seriesId || l.seriesAnchorMs != base.seriesAnchorMs ||
                                        l.seriesType != base.seriesType || l.seriesEntries != base.seriesEntries
                                    ) changed += r.id
                                    base.copy(
                                        lastUpdatedMs = l.lastUpdatedMs, lastError = l.lastError, channelCount = l.channelCount,
                                        serverTimezone = l.serverTimezone, catchupNoHlsSince = l.catchupNoHlsSince,
                                        // The learned fallback agent is per device; keep ours unless the source changed.
                                        fallbackUserAgent = if (
                                            l.url == base.url && l.xtreamServer == base.xtreamServer &&
                                            l.xtreamUsername == base.xtreamUsername && l.xtreamPassword == base.xtreamPassword &&
                                            l.stalkerPortal == base.stalkerPortal && l.stalkerMac == base.stalkerMac
                                        ) l.fallbackUserAgent else ""
                                    )
                                } ?: r
                            })
                        } else if (name == Keys.epgs.name) {
                            v = encodeEpgs(decodeEpgs(v).map { r ->
                                localEpgs[r.id]?.let { l ->
                                    r.copy(lastUpdatedMs = l.lastUpdatedMs, lastError = l.lastError, programCount = l.programCount)
                                } ?: r
                            })
                        }
                        p[stringKey(name)] = v
                    }
                }
            }
        }
        // Custom 24/7 definitions: write each in-scope profile's file when the payload has
        // non-empty definitions, or delete it on an explicit entry (including "[]") / an exact
        // manifest claim for that profile's key. A generic base claim never deletes another
        // profile's file, and a sender that never knew the key leaves local files untouched.
        val payloadManifest = SyncManifest.parse(data)
        val payloadProfileIds = data.keys.asSequence()
            .mapNotNull { CustomChannels.profileIdOfSyncKey(it) }.toList()
        var customChanged = false
        customProfileIds(payloadProfileIds).forEach { pid ->
            val keyName = CustomChannels.syncKeyName(pid)
            val entry = data[keyName] as? JsonObject
            val text = if (entry != null) entry.optString("v") else null
            val saveText = customChannelTextToSave(text)
            if (saveText != null) {
                val before = CustomChannels.readRaw(pid)
                CustomChannels.saveRaw(pid, saveText)
                if (before != saveText) customChanged = true
            } else if (
                shouldDeleteCustomChannelFile(
                    entryPresent = entry != null,
                    exactManifestClaim = customChannelManifestClaims(payloadManifest, keyName)
                )
            ) {
                if (CustomChannels.readRaw(pid) != null) customChanged = true
                CustomChannels.delete(pid)
            }
        }
        if (customChanged) _customChannelChanges.tryEmit(Unit)
        // Liked Songs and Music playlists: their own store, no Live TV reload for them.
        runCatching { MusicSyncBridge.importFromSync(data) }
        return changed
    }

    // ---------- JSON helpers ----------

    private fun JsonObject.optString(name: String, fallback: String = ""): String {
        val value = this[name] ?: return fallback
        return when (value) {
            is JsonPrimitive -> value.contentOrNull ?: fallback
            else -> value.toString()
        }
    }

    private fun JsonObject.optBoolean(name: String, fallback: Boolean = false): Boolean {
        val content = (this[name] as? JsonPrimitive)?.contentOrNull ?: return fallback
        return when {
            content.equals("true", ignoreCase = true) -> true
            content.equals("false", ignoreCase = true) -> false
            else -> fallback
        }
    }

    private fun JsonObject.optInt(name: String, fallback: Int = 0): Int =
        (this[name] as? JsonPrimitive)?.intOrNull ?: fallback

    private fun JsonObject.optLong(name: String, fallback: Long = 0L): Long =
        (this[name] as? JsonPrimitive)?.longOrNull ?: fallback

    private fun parseJsonObject(raw: String): JsonObject =
        liveTvJson.parseToJsonElement(raw) as? JsonObject ?: error("Expected a JSON object")

    private fun parseJsonArray(raw: String): JsonArray =
        liveTvJson.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")

    private fun decodePlaylists(raw: String?): List<PlaylistSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { it as? JsonObject }.map { o ->
                PlaylistSource(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    url = o.optString("url"),
                    enabled = o.optBoolean("enabled", true),
                    enabledAt = o.optLong("enabledAt", 0L),
                    userAgent = o.optString("userAgent"),
                    fallbackUserAgent = o.optString("fallbackUserAgent"),
                    useEmbeddedEpg = o.optBoolean("useEmbeddedEpg", true),
                    xtreamServer = o.optString("xtreamServer"),
                    xtreamUsername = o.optString("xtreamUsername"),
                    xtreamPassword = o.optString("xtreamPassword"),
                    lastUpdatedMs = o.optLong("lastUpdatedMs"),
                    lastError = o.optString("lastError").ifBlank { null },
                    channelCount = o.optInt("channelCount"),
                    // Logins from before On Demand existed stay off until you switch them on.
                    importVod = o.optBoolean("importVod", false),
                    importLive = o.optBoolean("importLive", true),
                    streamFormat = o.optString("streamFormat").ifBlank { "auto" },
                    serverTimezone = o.optString("serverTimezone"),
                    catchupNoHlsSince = o.optLong("catchupNoHlsSince", 0L),
                    logoSource = o.optString("logoSource").ifBlank { "playlist" },
                    stalkerPortal = o.optString("stalkerPortal"),
                    stalkerMac = o.optString("stalkerMac"),
                    sourceType = o.optString("sourceType"),
                    addonType = o.optString("addonType"),
                    addonCatalog = o.optString("addonCatalog"),
                    seriesId = o.optString("seriesId"),
                    seriesType = o.optString("seriesType").ifBlank { "series" },
                    seriesPoster = o.optString("seriesPoster"),
                    seriesAnchorMs = o.optLong("seriesAnchorMs", 0L),
                    seriesEntries = o.optString("seriesEntries")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodePlaylists(list: List<PlaylistSource>): String = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("name", s.name)
                put("url", s.url)
                put("enabled", s.enabled)
                put("enabledAt", s.enabledAt)
                put("userAgent", s.userAgent)
                if (s.fallbackUserAgent.isNotBlank()) put("fallbackUserAgent", s.fallbackUserAgent)
                put("useEmbeddedEpg", s.useEmbeddedEpg)
                put("xtreamServer", s.xtreamServer)
                put("xtreamUsername", s.xtreamUsername)
                put("xtreamPassword", s.xtreamPassword)
                put("lastUpdatedMs", s.lastUpdatedMs)
                put("lastError", s.lastError ?: "")
                put("channelCount", s.channelCount)
                put("importVod", s.importVod)
                put("importLive", s.importLive)
                put("streamFormat", s.streamFormat)
                put("serverTimezone", s.serverTimezone)
                put("catchupNoHlsSince", s.catchupNoHlsSince)
                put("logoSource", s.logoSource)
                put("stalkerPortal", s.stalkerPortal)
                put("stalkerMac", s.stalkerMac)
                put("sourceType", s.sourceType)
                put("addonType", s.addonType)
                put("addonCatalog", s.addonCatalog)
                put("seriesId", s.seriesId)
                put("seriesType", s.seriesType)
                put("seriesPoster", s.seriesPoster)
                put("seriesAnchorMs", s.seriesAnchorMs)
                put("seriesEntries", s.seriesEntries)
            })
        }
    }.toString()

    private fun decodeAddonChannels(raw: String?): List<AddonChannelSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { it as? JsonObject }.map { o ->
                AddonChannelSource(
                    id = o.optString("id"),
                    manifestUrl = o.optString("manifestUrl"),
                    addonName = o.optString("addonName"),
                    addonLogo = o.optString("addonLogo").ifBlank { null },
                    catalogId = o.optString("catalogId"),
                    catalogName = o.optString("catalogName"),
                    enabled = o.optBoolean("enabled", true),
                    lastUpdatedMs = o.optLong("lastUpdatedMs"),
                    lastError = o.optString("lastError").ifBlank { null },
                    channelCount = o.optInt("channelCount")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeAddonChannels(list: List<AddonChannelSource>): String = buildJsonArray {
        list.forEach { source ->
            add(buildJsonObject {
                put("id", source.id)
                put("manifestUrl", source.manifestUrl)
                put("addonName", source.addonName)
                put("addonLogo", source.addonLogo ?: "")
                put("catalogId", source.catalogId)
                put("catalogName", source.catalogName)
                put("enabled", source.enabled)
                put("lastUpdatedMs", source.lastUpdatedMs)
                put("lastError", source.lastError ?: "")
                put("channelCount", source.channelCount)
            })
        }
    }.toString()

    private fun decodeEpgs(raw: String?): List<EpgSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { it as? JsonObject }.map { o ->
                EpgSource(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    url = o.optString("url"),
                    enabled = o.optBoolean("enabled", true),
                    lastUpdatedMs = o.optLong("lastUpdatedMs"),
                    lastError = o.optString("lastError").ifBlank { null },
                    programCount = o.optInt("programCount")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeEpgs(list: List<EpgSource>): String = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("name", s.name)
                put("url", s.url)
                put("enabled", s.enabled)
                put("lastUpdatedMs", s.lastUpdatedMs)
                put("lastError", s.lastError ?: "")
                put("programCount", s.programCount)
            })
        }
    }.toString()

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }.getOrDefault(emptyList())
    }

    private fun encodeStringList(list: List<String>): String = buildJsonArray {
        list.forEach { add(JsonPrimitive(it)) }
    }.toString()

    private companion object {
        const val EPG_SEP = "\u0001"
        /** Per-TV keys that Google Drive sync never copies. */
        private val SYNC_EXCLUDED_BASE = setOf("last_channel", "previous_channel", "last_group", "recent", "on_demand_imports", "channel_quality", "developer_tools", "recording_storage", "recording_smb_enabled", "addon_channels", "custom_channels_wake")
        private val PROFILE_SUFFIX = Regex("""_p\d+$""")
        /** Also matches each profile's own copy ("recent_p2"). */
        val SYNC_EXCLUDED = object : AbstractSet<String>() {
            override val size get() = SYNC_EXCLUDED_BASE.size
            override fun iterator() = SYNC_EXCLUDED_BASE.iterator()
            override fun contains(element: String) = element.replace(PROFILE_SUFFIX, "") in SYNC_EXCLUDED_BASE
        }
    }

    private fun decodeListMap(raw: String?): Map<String, List<String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = parseJsonObject(raw)
            o.mapValues { (_, value) ->
                val arr = value as? JsonArray ?: JsonArray(emptyList())
                arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeListMap(map: Map<String, List<String>>): String = buildJsonObject {
        map.forEach { (k, v) ->
            put(k, buildJsonArray { v.forEach { add(JsonPrimitive(it)) } })
        }
    }.toString()

    private fun decodeStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = parseJsonObject(raw)
            o.mapValues { (key, _) -> o.optString(key) }
        }.getOrDefault(emptyMap())
    }

    private fun encodeStringMap(map: Map<String, String>): String = buildJsonObject {
        map.forEach { (k, v) -> put(k, v) }
    }.toString()

    private fun decodeCustomGroups(raw: String?): List<CustomGroup> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            parseJsonArray(raw).mapNotNull { it as? JsonObject }.map { o ->
                val keys = o["keys"] as? JsonArray
                CustomGroup(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    channelKeys = keys?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeCustomGroups(list: List<CustomGroup>): String = buildJsonArray {
        list.forEach { g ->
            add(buildJsonObject {
                put("id", g.id)
                put("name", g.name)
                put("keys", buildJsonArray { g.channelKeys.forEach { add(JsonPrimitive(it)) } })
            })
        }
    }.toString()
}

/** Each profile's hidden channels and hidden groups (see [LiveTvPreferences.hiddenEverywhere]). */
/** One profile's hidden channels and groups, and the channels it shows elsewhere anyway. */
data class HiddenView(
    val channels: Set<String>,
    val groups: Set<String>,
    val kept: Set<String> = emptySet(),
    val tags: Set<String> = emptySet()
) {
    private val tagMatcher: com.nuvio.app.livetv.model.LiveTvGroupTags.Matcher by lazy {
        com.nuvio.app.livetv.model.LiveTvGroupTags.Matcher(tags)
    }

    fun matchesTag(groupTitle: String): Boolean = tags.isNotEmpty() && tagMatcher.matches(groupTitle)
}

data class HiddenEverywhere(private val views: List<HiddenView>) {
    /**
     * True when no profile shows this channel (hidden itself, its group is, or its group
     * carries a tag this profile filters out). A channel in Favorites, in a group you made,
     * or copied into another group is shown: its listings are kept even when its own group
     * is hidden.
     */
    fun hides(channelKey: String, groupId: String, groupTitle: String): Boolean =
        views.isNotEmpty() && views.all { v ->
            channelKey !in v.kept && (
                channelKey in v.channels ||
                    groupId in v.groups ||
                    v.matchesTag(groupTitle)
                )
        }
}

private val PLAYLIST_ID_PATTERN = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")
private val PROFILE_SUFFIX_PATTERN = Regex("""_p\d+$""")
