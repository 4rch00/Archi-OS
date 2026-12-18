package com.nuvio.tv.livetv.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CurioCatalogFeed
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.withAppLocale
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.livetv.data.CustomChannelDef
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.SeriesEpisode
import com.nuvio.tv.livetv.data.toCustomEntry
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.data.LiveTvStatus
import com.nuvio.tv.livetv.data.addonListBase
import com.nuvio.tv.livetv.data.liveCatalogType
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.livetv.model.EpgSource
import com.nuvio.tv.livetv.model.LiveTvGroupTags
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.model.PlaylistSource
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject

@HiltViewModel
class LiveTvSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    val driveSync: com.nuvio.tv.livetv.sync.LiveTvDriveSync,
    private val profileDrive: com.nuvio.tv.livetv.sync.ProfileDriveSyncManager,
    val cloudSync: com.nuvio.tv.livetv.sync.LiveTvCloudSync,
    val onDemand: com.nuvio.tv.livetv.ondemand.OnDemandRepository,
    private val posterResolver: com.nuvio.tv.livetv.data.LiveTvPosterResolver,
    private val matcher247: com.nuvio.tv.livetv.data.LiveTv247Matcher,
    private val addonRepository: com.nuvio.tv.domain.repository.AddonRepository,
    private val metaRepository: MetaRepository,
    private val catalogFeed: CurioCatalogFeed
) : ViewModel() {

    val isPrimaryProfileActive: StateFlow<Boolean> = profileManager.activeProfileId
        .map { it == 1 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** The Google Drive sync of the active profile: the main one for profile 1, the profile's own otherwise. */
    val drive: com.nuvio.tv.livetv.sync.DriveSyncController
        get() = profileDrive.controllerFor(profileManager.activeProfileId.value)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val driveState: StateFlow<com.nuvio.tv.livetv.sync.DriveSyncState> = profileManager.activeProfileId
        .flatMapLatest { profileDrive.controllerFor(it).state }
        .stateIn(viewModelScope, SharingStarted.Eagerly, driveSync.state.value)

    val playlists: StateFlow<List<PlaylistSource>> =
        prefs.playlists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Build-your-own 24/7 channels for the active profile (see CustomChannels). */
    private val _customChannels = MutableStateFlow<List<CustomChannelDef>>(emptyList())
    val customChannels: StateFlow<List<CustomChannelDef>> = _customChannels.asStateFlow()

    /** Titles the channel builder can pick from: what the catalogues already loaded. */
    val catalogTitles: StateFlow<List<MetaPreview>> = catalogFeed.rows
        .map { rows -> rows.flatMap { it.items }.distinctBy { "${it.type}:${it.id}" } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            profileManager.activeProfileId.collect { refreshCustomChannels() }
        }
        viewModelScope.launch {
            prefs.setupChanges.collect { refreshCustomChannels() }
        }
        viewModelScope.launch {
            prefs.customChannelChanges.collect { refreshCustomChannels() }
        }
    }

    fun refreshCustomChannels() {
        _customChannels.value = runCatching { repository.customChannels() }.getOrDefault(emptyList())
    }

    /** Full meta for a catalog title (primary add-on first), for the season picker. */
    suspend fun metaFor(item: MetaPreview): Meta? {
        val type = if (item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        ) "series" else item.apiType
        fun NetworkResult<Meta>.successData(): Meta? =
            if (this is NetworkResult.Success) data else null
        val primary = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                metaRepository.getMetaFromPrimaryAddon(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
        if (primary != null) return primary
        return runCatching {
            kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                metaRepository.getMetaFromAllAddons(type, item.id)
                    .first { it.successData() != null }
            }
        }.getOrNull()?.successData()
    }

    fun createCustomChannel(name: String, poster: String?, shuffle: Boolean, entries: List<SeriesEpisode>) {
        viewModelScope.launch {
            runCatching {
                repository.createCustomChannel(name, poster, shuffle, entries.map { it.toCustomEntry() })
            }
            refreshCustomChannels()
        }
    }

    fun addEntriesToCustomChannel(channelId: String, entries: List<SeriesEpisode>) {
        viewModelScope.launch {
            runCatching {
                repository.addEntriesToCustomChannel(channelId, entries.map { it.toCustomEntry() })
            }
            refreshCustomChannels()
        }
    }

    fun updateCustomChannel(def: CustomChannelDef) {
        viewModelScope.launch {
            runCatching { repository.updateCustomChannel(def) }
            refreshCustomChannels()
        }
    }

    fun removeCustomChannel(channelId: String) {
        viewModelScope.launch {
            runCatching { repository.removeCustomChannel(channelId) }
            refreshCustomChannels()
        }
    }
    val epgSources: StateFlow<List<EpgSource>> =
        prefs.epgSources.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val installedAddons: StateFlow<List<Addon>> =
        addonRepository.getInstalledAddons().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        // Add-on lists saved before their catalog was kept can never load again: remove them.
        viewModelScope.launch {
            prefs.currentPlaylists()
                .filter { it.isAddon && it.addonCatalog.isBlank() }
                .forEach { repository.removePlaylist(it.id) }
            // Add-on lists are playlists only now. The old per-catalog rows are read by nothing, so they are
            // cleared here; otherwise they would keep syncing to the other devices.
            if (prefs.currentAddonChannelSources().isNotEmpty()) prefs.updateAddonChannelSources { emptyList() }
        }
    }
    val settings: StateFlow<LiveTvSettings> =
        prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())
    val userState: StateFlow<LiveUserState> =
        prefs.userState.stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())
    val status: StateFlow<LiveTvStatus> = repository.status
    /** Expiry and connections per playlist, when the provider gives them. */
    val accounts: StateFlow<Map<String, com.nuvio.tv.livetv.model.PlaylistAccount>> =
        prefs.playlistAccounts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _groupTags = MutableStateFlow<List<LiveTvGroupTags.Tag>>(emptyList())
    internal val groupTags: StateFlow<List<LiveTvGroupTags.Tag>> = _groupTags.asStateFlow()
    private val _scanningGroupTags = MutableStateFlow(false)
    val scanningGroupTags: StateFlow<Boolean> = _scanningGroupTags.asStateFlow()
    val groupTagChannelCount: StateFlow<Int> = repository.channels
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repository.channels.value.size)

    init {
        repository.ensureLoaded()
        driveSync.start()
        profileDrive.start()
        cloudSync.start()
    }

    fun update(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch { prefs.updateSettings(transform) }
    }

    /** Picking a channel sort: Favorites and your own groups follow it again, even if you'd arranged them by hand. */
    fun setChannelSort(sort: com.nuvio.tv.livetv.model.ChannelSort) {
        viewModelScope.launch {
            prefs.updateSettings { it.copy(channelSort = sort) }
            prefs.clearOwnOrder()
        }
    }

    /** Custom 24/7 settings: take a series channel back out of Live TV. */
    fun removeSeriesChannel(seriesId: String) {
        viewModelScope.launch { repository.removeSeriesChannel(setOf(seriesId)) }
    }

    /** "Hide Stray Entries": the channel list is made again once the switch is saved. */
    fun toggleHideStrayEntries() {
        viewModelScope.launch {
            prefs.updateSettings { it.copy(hideStrayEntries = !it.hideStrayEntries) }
            repository.rebuildChannelList()
        }
    }

    /** Catch-up limit (0 = provider default): the channel list is made again with the new cap. */
    fun setCatchupDaysCap(days: Int) {
        viewModelScope.launch {
            prefs.updateSettings { it.copy(catchupDaysCap = days.coerceIn(0, 7)) }
            repository.rebuildChannelList()
        }
    }

    /** Settings that change which programs are kept need the guide re-read. */
    /** The fill-in country guides on offer (loaded when their dialog opens). */
    private val _fallbackIndex = kotlinx.coroutines.flow.MutableStateFlow<List<com.nuvio.tv.livetv.data.CountryGuides.Country>>(emptyList())
    internal val fallbackIndex: kotlinx.coroutines.flow.StateFlow<List<com.nuvio.tv.livetv.data.CountryGuides.Country>> = _fallbackIndex

    /** The countries this TV fills in from (device-local). */
    private val _fallbackSelected = kotlinx.coroutines.flow.MutableStateFlow(repository.fallbackCountries())
    val fallbackSelected: kotlinx.coroutines.flow.StateFlow<Set<String>> = _fallbackSelected

    fun loadFallbackIndex() {
        viewModelScope.launch {
            _fallbackIndex.value = runCatching { repository.fallbackIndex() }.getOrDefault(emptyList())
        }
    }

    fun setFallbackCountries(codes: Set<String>) {
        _fallbackSelected.value = codes.toSet()
        repository.setFallbackCountries(codes)
    }

    fun updateAndReloadEpg(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch {
            prefs.updateSettings(transform)
            repository.refreshEpgOnly()
        }
    }

    /**
     * Restores a Live TV backup copied from Google Drive (or another TV) as a .json file.
     * Accepts both the Drive envelope (with `data` inside) and a bare setup object.
     */
    fun restoreFromFile(uri: Uri) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
        }
        toast(applyBackupText(text))
    }

    /** Restores the backup text the phone sent through the QR page. */
    fun restoreFromBackupText(text: String) = viewModelScope.launch {
        toast(applyBackupText(text))
    }

    private suspend fun applyBackupText(text: String?): Int {
        val clean = text?.trim()?.removePrefix("\uFEFF")
        val root = runCatching { JSONObject(clean.orEmpty()) }.getOrNull()
        val data = root?.optJSONObject("data") ?: root
        return when {
            clean.isNullOrEmpty() -> R.string.iptv_settings_restore_file_failed
            root == null || data == null -> R.string.iptv_settings_restore_file_invalid
            !prefs.syncHasSources(data) -> R.string.iptv_settings_restore_file_empty
            else -> runCatching { drive.applyLocally(data) }
                .fold({ R.string.iptv_settings_restore_file_done }, { R.string.iptv_settings_restore_file_failed })
        }
    }

    private fun toast(@androidx.annotation.StringRes id: Int) {
        Toast.makeText(context, context.withAppLocale().getString(id), Toast.LENGTH_LONG).show()
    }

    fun addPlaylist(name: String, url: String, userAgent: String, epgUrl: String = "") =
        viewModelScope.launch { repository.addPlaylist(name, url, userAgent, epgUrl) }

    fun addXtream(name: String, server: String, user: String, pass: String, importVod: Boolean = true, importLive: Boolean = true, epgUrl: String = "") =
        viewModelScope.launch {
            repository.addXtream(name, server, user, pass, importVod, importLive, epgUrl)
            onDemand.refreshSoon()
        }

    fun addStalker(name: String, config: com.nuvio.stalker.StalkerConfig, importVod: Boolean = true, importLive: Boolean = true, useEmbeddedEpg: Boolean = true, epgUrl: String = "") =
        viewModelScope.launch {
            repository.addStalker(name, config, importVod, importLive, useEmbeddedEpg, epgUrl)
            onDemand.refreshSoon()
        }

    /** A playlist's Guides switch for an added guide or another playlist's built-in guide. */
    fun setPlaylistGuide(playlistId: String, guideKey: String, on: Boolean) =
        viewModelScope.launch { repository.setPlaylistGuide(playlistId, guideKey, on) }

    fun playlistsWithOwnGuide(playlists: List<PlaylistSource>): Set<String> = repository.playlistsWithOwnGuide(playlists)

    fun savePlaylist(source: PlaylistSource) = viewModelScope.launch {
        val before = playlists.value.firstOrNull { it.id == source.id }
        repository.updatePlaylist(source)
        // Movies & series just switched on: import this provider now, whenever it was last
        // imported (switched off earlier, it had its titles removed but still counted as
        // "imported recently", so nothing came back for up to a day).
        if (source.hasVod && source.importVod && source.enabled && (before?.importVod == false || before?.stalkerConfig != source.stalkerConfig)) onDemand.refreshNow(source.id)
        else onDemand.refreshSoon()
    }
    /**
     * "Update now" on a playlist. A login with TV channels off only has On Demand to update, so
     * its movies and series are re-imported straight away (and Live TV isn't touched).
     */
    fun updatePlaylistNow(source: PlaylistSource) = viewModelScope.launch {
        repository.updatePlaylist(source)
        if (source.hasCatalog && source.importVod && !source.liveEnabled) onDemand.refreshNow(source.id)
        else onDemand.refreshSoon()
    }
    fun removePlaylist(id: String) = viewModelScope.launch {
        repository.removePlaylist(id)
        onDemand.refreshSoon() // its movies and series go too
    }
    fun setPlaylistCatchupZone(id: String, zone: String) =
        viewModelScope.launch { repository.setPlaylistCatchupZone(id, zone) }

    fun setPlaylistLogoSource(id: String, logoSource: String) =
        viewModelScope.launch { repository.setPlaylistLogoSource(id, logoSource) }
    fun setPlaylistEnabled(id: String, enabled: Boolean) = viewModelScope.launch {
        repository.setPlaylistEnabled(id, enabled)
        // Its movies and series go away with it, and come back (imported again) when re-enabled.
        val pl = playlists.value.firstOrNull { it.id == id }
        if (enabled && pl != null && pl.hasVod && pl.importVod) onDemand.refreshNow(id) else onDemand.refreshSoon()
    }

    fun movePlaylist(id: String, delta: Int) = viewModelScope.launch { repository.movePlaylist(id, delta) }
    fun setPlaylistGuideShift(id: String, minutes: Int) = viewModelScope.launch { repository.setPlaylistGuideShift(id, minutes) }
    fun setPlaylistCatchupShift(id: String, minutes: Int) = viewModelScope.launch { repository.setPlaylistCatchupShift(id, minutes) }
    fun setEpgShift(id: String, minutes: Int) = viewModelScope.launch { repository.setEpgShift(id, minutes) }

    /**
     * Turns one addon's Live TV catalog on or off in the guide. The add-on's list is a playlist
     * (see [LiveTvRepository.addAddonList]) and its switch is that playlist's own enabled flag, so
     * the toggle is the playlist: nothing else is stored, and the two can't disagree.
     */
    fun setAddonCatalogEnabled(addon: Addon, catalog: CatalogDescriptor, enabled: Boolean) {
        viewModelScope.launch {
            val existing = addonCatalogList(prefs.currentPlaylists(), addon, catalog)
            if (existing != null) {
                repository.setPlaylistEnabled(existing.id, enabled)
            } else if (enabled) {
                repository.addAddonList(
                    name = "${addon.displayName} · ${catalog.name}",
                    addonUrl = addon.baseUrl,
                    type = liveCatalogType(catalog.rawType),
                    catalogId = catalog.id
                )
            }
        }
    }

    fun addEpg(name: String, url: String) = viewModelScope.launch { repository.addEpg(name, url) }

    /**
     * A guide uploaded from a phone. Blocks until the bytes are stored, because the caller has to
     * answer the phone before the connection closes; the read that follows runs in the background
     * like any other guide's.
     */
    fun importEpgFile(
        name: String,
        fileName: String?,
        bytes: java.io.InputStream,
        onDone: (Result<Unit>) -> Unit
    ) {
        // Phone guide upload is not carried over yet (see the phone backup server cut); refuse cleanly.
        runCatching { bytes.close() }
        onDone(Result.failure(IllegalStateException("Guide upload from a phone isn't available yet")))
    }
    fun saveEpg(source: EpgSource) = viewModelScope.launch { repository.updateEpg(source) }
    fun removeEpg(id: String) = viewModelScope.launch { repository.removeEpg(id) }
    fun setEpgEnabled(id: String, enabled: Boolean) = viewModelScope.launch { repository.setEpgEnabled(id, enabled) }

    fun refreshAll() = repository.refreshAll(force = true)

    fun unhideChannel(key: String) = viewModelScope.launch { prefs.setChannelHidden(key, false) }
    fun unhideAllChannels() = viewModelScope.launch { prefs.clearHiddenChannels() }
    fun unhideGroup(id: String) = viewModelScope.launch { prefs.setGroupHidden(id, false) }
    fun unhideAllGroups() = viewModelScope.launch { prefs.clearHiddenGroups() }

    /** Shows or hides one shared playlist for the active profile. */
    fun setPlaylistVisible(id: String, visible: Boolean) =
        viewModelScope.launch { prefs.setPlaylistHidden(id, !visible) }

    /**
     * Manual scan: reads the loaded channel groups and lists the tags they use.
     * [countriesOnly] lists country names/codes from the groups instead of every word.
     */
    fun scanGroupTags(countriesOnly: Boolean = true) {
        if (_scanningGroupTags.value) return
        _scanningGroupTags.value = true
        viewModelScope.launch {
            val channels = repository.channels.value
            _groupTags.value = withContext(Dispatchers.Default) {
                LiveTvGroupTags.scan(channels, countriesOnly = countriesOnly)
            }
            _scanningGroupTags.value = false
        }
    }

    fun setGroupTagFilter(tag: String, enabled: Boolean) =
        viewModelScope.launch { prefs.setGroupTagFilter(tag, enabled) }

    fun clearGroupTagFilters() = viewModelScope.launch { prefs.clearGroupTagFilters() }
    fun clearFavorites() = viewModelScope.launch { prefs.clearFavorites() }
    fun clearRecent() = viewModelScope.launch { prefs.clearRecent() }
    fun resetChannelEdits() = viewModelScope.launch { prefs.resetChannelEdits() }
    fun resetGroupEdits() = viewModelScope.launch { prefs.resetGroupEdits() }
    fun resetChannelOrder() = viewModelScope.launch { prefs.resetChannelOrder() }
    fun clearVodHidden() = viewModelScope.launch { prefs.clearVodHiddenCategories() }

    val posterTest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Settings → "Test poster lookup". */
    /** Forgets every Live TV poster and show info, so they're fetched again from your addons. */
    fun clearPosterData() {
        posterResolver.clearAll() // also empties the saved posters, 24/7 matches included
        matcher247.clear()
    }

    fun testPoster(title: String) = viewModelScope.launch {
        posterTest.value = context.withAppLocale().getString(R.string.iptv_settings_support_poster_searching)
        posterTest.value = runCatching { posterResolver.diagnose(title) }.getOrElse {
            context.withAppLocale().getString(R.string.iptv_settings_support_poster_test_failed, it.message ?: it.javaClass.simpleName)
        }
    }
    fun removeReminder(channelKey: String, startMs: Long) = viewModelScope.launch { prefs.removeReminder(channelKey, startMs) }
    fun clearChannelCopies() = viewModelScope.launch { prefs.clearChannelCopies() }
    fun resetEpgAssignments() = viewModelScope.launch {
        prefs.clearEpgOverrides()
        repository.rematchEpg()
    }
    fun deleteCustomGroup(id: String) = viewModelScope.launch { prefs.deleteCustomGroup(id) }

    /** Readable name for a hidden channel key, even if its playlist is currently disabled. */
    fun channelLabel(key: String): String {
        repository.channels.value.firstOrNull { it.key == key }?.let { return "${it.number}  ${it.name}" }
        return key.substringAfterLast('|').substringBefore('#')
    }

    /** Every group that can go in Quick Channels (see [buildRowGroupOptions]). */
    fun rowGroupOptions(): List<RowGroupOption> =
        buildRowGroupOptions(userState.value, playlists.value, repository.channels.value,
            context.withAppLocale().getString(R.string.iptv_settings_support_playlist_fallback))

    fun groupLabel(id: String): String {
        userState.value.customGroups.firstOrNull { it.id == id }?.let { return it.name }
        userState.value.groupNames[id]?.let { return it }
        repository.channels.value.firstOrNull { it.groupId == id }?.let { return it.group }
        return id.substringAfter("::")
    }
}

/**
 * The playlist made from one of an add-on's Live TV catalogs, if it has been added. The same
 * match [LiveTvRepository.addAddonList] uses, so the picker's ticks and the guide always agree.
 */
internal fun addonCatalogList(lists: List<PlaylistSource>, addon: Addon, catalog: CatalogDescriptor): PlaylistSource? {
    val base = addonListBase(addon.baseUrl)
    val type = liveCatalogType(catalog.rawType)
    return lists.firstOrNull {
        it.isAddon && addonListBase(it.url) == base && liveCatalogType(it.addonType) == type && it.addonCatalog == catalog.id
    }
}

/** A group that can be added to Quick Channels: [playlist] is null for your own groups. */
data class RowGroupOption(val id: String, val name: String, val playlist: String?, val count: Int)

/**
 * Every group that can go in Quick Channels (the row under the play bar): your own groups first,
 * then each playlist's groups (in the playlist's order), with the playlist's name and how many
 * channels. Used by Settings and by the play bar's gear panel.
 */
internal fun buildRowGroupOptions(
    user: LiveUserState,
    lists: List<PlaylistSource>,
    channels: List<com.nuvio.tv.livetv.model.LiveChannel>,
    fallbackPlaylistName: String = "Playlist"
): List<RowGroupOption> {
    val names = lists.associate { it.id to it.name }
    val order = lists.withIndex().associate { (i, p) -> p.id to i }
    val found = LinkedHashMap<String, Triple<String, String, Int>>()
    channels.forEach { c ->
        val cur = found[c.groupId]
        found[c.groupId] = Triple(cur?.first ?: c.group, cur?.second ?: c.sourceId, (cur?.third ?: 0) + 1)
    }
    val playlistGroups = found.entries
        .sortedBy { order[it.value.second] ?: Int.MAX_VALUE }
        .map { (id, v) -> RowGroupOption(id, user.groupNames[id] ?: v.first, names[v.second] ?: fallbackPlaylistName, v.third) }
    return user.customGroups.map { RowGroupOption(it.id, it.name, null, it.channelKeys.size) } + playlistGroups
}
