package com.nuvio.app.livetv.iosapp

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.livetv.data.LiveTvChannelStore
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvProfile
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.LiveTvStatus
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.data.createEpgStore
import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.EpgSourceChannels
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.livetv.ondemand.OnDemandRepository
import com.nuvio.app.livetv.ondemand.OnDemandStore
import com.nuvio.app.livetv.ondemand.createOnDemandStore
import com.nuvio.app.livetv.record.LiveTvRecorder
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.LiveTvRecordingScheduler
import com.nuvio.app.livetv.record.LiveTvRecordings
import com.nuvio.app.livetv.reminders.LiveTvReminders
import com.nuvio.app.livetv.sports.SportsAuto
import com.nuvio.app.livetv.sports.SportsLive
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.livetv.sync.LiveTvCloudSync
import com.nuvio.app.livetv.sync.LiveTvDriveSync
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/**
 * The shared Live TV stack for the iOS app, built once on first use (the counterpart of the
 * Android-only `LiveTv` singleton). All the real work lives in the shared commonMain classes:
 * [LiveTvProfile], [LiveTvPreferences], the platform guide store, [LiveTvRepository] and
 * [LiveTvChannelStore]. Storage is NSUserDefaults + the Live TV files/cache folders on iOS.
 */
object IosLiveTvSession {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    val profile = LiveTvProfile()
    val prefs = LiveTvPreferences(profile)
    val guideDb = createEpgStore()
    val repository = LiveTvRepository(prefs, guideDb, profile)
    val store = LiveTvChannelStore(repository, prefs)

    /** The On Demand index store for iOS (in-memory catalog with JSON cache snapshots). */
    val onDemandStore: OnDemandStore = createOnDemandStore()

    /**
     * Movies and series from the user's Xtream and M3U sources (the On Demand tab). Same wiring as
     * Android's `LiveTv.onDemand`; `onDemand.start()` runs once below from the session initialiser.
     */
    val onDemand: OnDemandRepository = OnDemandRepository(onDemandStore, prefs, repository)

    /**
     * Recordings and scheduled recordings: the shared recorder + scheduler wired to iOS actuals
     * (files under `<Documents>/LiveTvRecordings`, in-process timers, local notifications).
     * Started once in `init` below (loads saved recordings, re-arms schedules and notifications).
     */
    val recordings: LiveTvRecordings = LiveTvRecordings(repository, prefs)

    /** The recording engine: recordings list, Record now, stop/delete/combine, playback URLs. */
    val recorder: LiveTvRecorder get() = recordings.recorder

    /** Scheduled recordings and series rules (the Guide's record toggles and catch-up downloads). */
    val scheduler: LiveTvRecordingScheduler get() = recordings.scheduler

    /**
     * Sports: scores, teams, and which of your channels show each game (the Sports tab). Same
     * wiring as Android's `LiveTv.sports`: built on the shared Live TV stack and started once here
     * so scores and the channel matcher run in the background.
     */
    val sports: SportsRepository = SportsRepository(prefs, repository, store, guideDb).also { it.start() }

    /**
     * Google Drive sync of the Live TV setup: the same backup Android's `LiveTvDriveSync` keeps in
     * the user's own Google Drive. Started at session start-up (like Android's `LiveTv.init`): it
     * pulls a newer copy when the app opens and backs up changes shortly after they are made while
     * the app is open. Restores reuse the local restore cleanup below through the import hooks.
     */
    val driveSync: LiveTvDriveSync by lazy {
        LiveTvDriveSync(
            prefs = prefs,
            repository = repository,
            applyImport = { data -> importBackupState(data) },
            afterReload = { onDemand.refreshSoon() },
        ).also { it.start() }
    }

    /**
     * Nuvio Cloud sync (Setup Sync): keeps the Live TV setup in step through the signed-in Nuvio
     * account (the same saved copy the Android app and TV app use). Started at session start-up
     * like Android's `LiveTv.init`; restores reuse the same import cleanup as Google Drive sync
     * (forget deleted playlists, forget their recordings, clear PIN unlocks, refresh On Demand).
     */
    val cloudSync: LiveTvCloudSync by lazy {
        // The sync watches AuthRepository.state; make sure it is initialized even if Live TV opens
        // before the app gate has run its start-up effect (initialize() is idempotent).
        runCatching { AuthRepository.initialize() }
        LiveTvCloudSync(
            prefs = prefs,
            repository = repository,
            applyImport = { data -> importBackupState(data) },
            afterReload = { onDemand.refreshSoon() },
        ).also { it.start() }
    }

    /** Channels with the user's renames, numbers and logos applied (backed by [LiveTvChannelStore.displayChannels]). */
    val channels: StateFlow<List<LiveChannel>> get() = store.displayChannels

    private val _unlockedGroups = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Group ids opened with the parental PIN during this app session. Kept in memory only: they
     * are forgotten when the app restarts, when the group is unlocked / deleted, when "Lock now"
     * is tapped in Settings → Parental controls, or when the PIN is removed.
     */
    val unlockedGroups: StateFlow<Set<String>> = _unlockedGroups.asStateFlow()

    /** Marks [ids] as opened with the PIN for the rest of this app session. */
    fun unlockGroups(ids: Collection<String>) {
        if (ids.isNotEmpty()) _unlockedGroups.value = _unlockedGroups.value + ids
    }

    /** Locks one group again (drops its session unlock and/or its saved lock). */
    fun lockGroup(id: String) {
        _unlockedGroups.value = _unlockedGroups.value - id
    }

    /** Re-locks every group opened with the PIN this session. */
    fun clearUnlockedGroups() {
        _unlockedGroups.value = emptySet()
    }

    /** Repository status: loading flag, the current step's message and whether the first load finished. */
    val status: StateFlow<LiveTvStatus> get() = repository.status

    /** Guide listings by channel key (empty until a guide has been loaded). */
    val programs: StateFlow<Map<String, List<EpgProgram>>> get() = repository.programs

    /** The raw playlists flow from preferences. */
    val playlistsFlow: Flow<List<PlaylistSource>> get() = prefs.playlists

    /**
     * Saved playlists as a [StateFlow]. Starts as `null` until the stored preferences have been
     * read, so the screen can tell "still reading" apart from "no sources yet".
     */
    val playlists: StateFlow<List<PlaylistSource>?> =
        prefs.playlists.stateIn<List<PlaylistSource>?>(scope, SharingStarted.Eagerly, null)

    /** Saved Live TV settings (defaults until the stored preferences have been read). */
    val settings: StateFlow<LiveTvSettings> =
        prefs.settings.stateIn(scope, SharingStarted.Eagerly, LiveTvSettings())

    /**
     * Saved guide (EPG) sources as a [StateFlow]. Starts as `null` until the stored preferences
     * have been read, then holds the list (possibly empty).
     */
    val epgSources: StateFlow<List<EpgSource>?> =
        prefs.epgSources.stateIn<List<EpgSource>?>(scope, SharingStarted.Eagerly, null)

    /**
     * Favorites, recently watched channels and hidden channels for the active profile, as a
     * [StateFlow]. Starts as `null` until the stored preferences have been read, so the screen
     * can tell "still reading" apart from "no favorites / recent / hidden channels yet".
     */
    val userState: StateFlow<LiveUserState?> =
        prefs.userState.stateIn<LiveUserState?>(scope, SharingStarted.Eagerly, null)

    init {
        // Where you'd got to in recordings follows you between TVs and phones (account sync),
        // like Android's `LiveTv.init` and the TV app's startup.
        runCatching {
            com.nuvio.app.livetv.record.RecordingWatchedSync.start(
                prefs.recordingWatched, prefs::editRecordingWatched
            )
        }
        // Same as Android's LiveTv.onDemand: load the saved On Demand catalog and import/refresh
        // movies and series in the background (idempotent; start() is a no-op if already started).
        onDemand.start()
        // Google Drive sync: start shortly after the session is built (like Android's LiveTv.init).
        scope.launch {
            delay(5_000)
            runCatching { driveSync }
        }
        // Nuvio Cloud sync: start shortly after the session is built (like Android's LiveTv.init).
        scope.launch {
            delay(6_000)
            runCatching { cloudSync }
        }
        // Keep Stalker portals' addresses and MACs current so saved stalker:// channel links resolve.
        scope.launch {
            prefs.playlists.collect { StalkerLinks.configure(it) }
        }
        // Same as Android's LiveTv init: reminders for followed teams (and their games' channels),
        // even when the Sports tab isn't open. SportsAuto.run waits 20 s, then checks every 10 min.
        scope.launch {
            SportsAuto.run(prefs) { sports }
        }
        // A team you follow scored, or a game you asked about finished: show it as a notification.
        scope.launch {
            SportsLive.alerts.collect { alert ->
                if (alert != null) {
                    val sides = alert.event.sides
                    val title = if (alert.final) "Full time" else "${alert.team.name} scored"
                    LiveTvReminders.alert(
                        title,
                        sides.joinToString("  \u2013  ") {
                            "${it.team.abbr.ifBlank { it.team.name }} ${it.score.orEmpty()}"
                        } + "  \u00B7  ${alert.league.name}",
                    )
                    SportsLive.done(alert)
                }
            }
        }
        // Keep iOS local notifications in step with the profile's show/game reminders: prune ones
        // that started more than 30 minutes ago and (re)schedule the rest.
        scope.launch {
            userState.collect { state ->
                val reminders = state?.reminders ?: return@collect
                val now = Clock.System.now().toEpochMilliseconds()
                val stale = reminders.any { it.startMs + 30 * 60_000L < now }
                if (stale) {
                    prefs.pruneReminders(now)
                } else {
                    LiveTvReminders.scheduleAll(reminders)
                }
            }
        }
        // Same start-up path as the Android app: load the saved channels/guide from cache, refresh
        // anything stale (new M3U / Xtream / Stalker playlists have no saved file yet, so they are
        // downloaded and imported here) and keep checking every 30 minutes while the app is open.
        repository.ensureLoaded()
        // Recordings: loads the saved recordings from disk, re-arms scheduled recordings and
        // their local notifications, and keeps looking for new series airings.
        recordings.start()
    }

    /** Called when the Live TV screen opens: updates playlists/guide if their refresh interval has passed. */
    fun refreshIfStale() {
        repository.refreshIfStale()
    }

    /** Explicit refresh ("Update now" / refresh button): re-downloads every enabled playlist and guide. */
    fun refresh() {
        repository.refreshAll(force = true)
        // Movies and series too (they otherwise update once a day), like Android's Live TV refresh.
        onDemand.refreshNow()
    }

    // ---- Local backup and restore ----

    /**
     * The Live TV setup as JSON for a local backup (the same snapshot the app syncs between
     * devices): playlists, guide sources, settings, favorites, hidden channels and groups,
     * renames and edits, reminders, parental PIN, On Demand/Sports preferences, custom 24/7
     * channels and the Music library. Per-TV state (last watched, recent, download status,
     * recordings and recording schedules) is not part of it.
     */
    suspend fun exportBackupJson(): JsonObject = prefs.exportForSyncJson()

    /**
     * Restores a backup made by [exportBackupJson] (validated by the caller first). Replaces this
     * device's Live TV sources and settings via [LiveTvPreferences.importFromSyncJson], cleans up
     * what deleted playlists left behind (saved favorites/hidden channels/reminders, scheduled and
     * series recordings), forgets this session's parental unlocks (the PIN or locks may differ),
     * then rebuilds the channel list and guide and refreshes On Demand. Returns the playlist ids
     * whose address or login changed (they are downloaded again).
     */
    suspend fun importBackupJson(data: JsonObject): Set<String> {
        val changed = importBackupState(data)
        // Rebuild channels/guide from the restored sources and download new or changed ones.
        repository.reloadAfterSync(changed)
        // Movies and series: import restored logins and drop the ones that were removed.
        onDemand.refreshSoon()
        return changed
    }

    /**
     * Restores a backup's sources/settings into preferences and runs the cleanup a restore needs:
     * favorites/hidden entries/reminders left behind by playlists the backup doesn't have, scheduled
     * and series recordings of playlists that are gone, and session PIN unlocks (the PIN or locks may
     * differ). The caller reloads the repository with [LiveTvRepository.reloadAfterSync].
     */
    private suspend fun importBackupState(data: JsonObject): Set<String> {
        val beforeIds = prefs.currentPlaylists().mapTo(HashSet()) { it.id }
        val changed = prefs.importFromSyncJson(data)
        val afterIds = prefs.currentPlaylists().mapTo(HashSet()) { it.id }
        // Favorites, hidden channels, reminders and so on left behind by playlists the backup doesn't have.
        runCatching { prefs.forgetDeletedPlaylists(afterIds) }
        // Scheduled and series recordings of playlists that are gone.
        beforeIds.filter { it !in afterIds }.forEach { id -> scheduler.forgetPlaylist(id) }
        // The backup may carry a different PIN or group locks: ask for the PIN again.
        clearUnlockedGroups()
        return changed
    }

    suspend fun addPlaylist(name: String, url: String, userAgent: String = ""): String =
        repository.addPlaylist(name, url, userAgent)

    suspend fun addXtream(name: String, server: String, username: String, password: String): String =
        repository.addXtream(name, server, username, password)

    suspend fun addStalker(name: String, portal: String, mac: String): String =
        repository.addStalker(name, portal, mac)

    suspend fun removePlaylist(id: String) {
        repository.removePlaylist(id)
        // Drops manual and series recordings for the removed playlist, like Android's
        // LiveTvViewModel.removePlaylist.
        scheduler.forgetPlaylist(id)
    }

    suspend fun setPlaylistEnabled(id: String, enabled: Boolean) {
        repository.setPlaylistEnabled(id, enabled)
    }

    suspend fun updatePlaylist(input: PlaylistSource) {
        repository.updatePlaylist(input)
        // An Xtream login's movies and series are re-imported in the background with it.
        if (input.isXtream) onDemand.refreshNow(input.id)
    }

    /** Adds a standalone XMLTV guide link; the repository fetches its listings in the background. */
    suspend fun addEpg(name: String, url: String): String = repository.addEpg(name, url)

    suspend fun removeEpg(id: String) {
        repository.removeEpg(id)
    }

    /**
     * Turns a guide source on or off and rebuilds the guide from the saved guide files (no
     * download unless one is missing or stale), the same path the Android app uses for its switch.
     */
    suspend fun setEpgEnabled(id: String, enabled: Boolean) {
        repository.setEpgEnabled(id, enabled)
    }

    /** Re-downloads every enabled guide (playlists' own and standalone EPG sources) and re-matches it. */
    fun refreshEpgOnly() {
        repository.refreshEpgOnly()
    }

    // ---- Per-channel guide assignment (EPG overrides) ----

    /** Every loaded guide source with its channel list (for the "Change guide" picker). */
    val guideSources: StateFlow<List<EpgSourceChannels>> get() = repository.epgSources

    /** True while the "Change guide" picker's guide channel lists are being read. */
    val guideSourcesLoading: StateFlow<Boolean> get() = repository.epgListsLoading

    /** Prepares the guide channel lists for the "Change guide" picker (reads them if not loaded yet). */
    fun prepareGuidePicker() {
        repository.ensureEpgDetails()
        repository.ensureSourceLists()
    }

    /**
     * Saves a channel's hand-picked guide (null = automatic matching, [EpgAssignment.None] = no guide
     * at all, or a guide source's channel) and applies it to the stored guide and the listings on
     * screen straight away through [LiveTvRepository.applyEpgChanges]. A channel with no guide
     * has its listings dropped; a hand-picked one reads just that guide channel; automatic goes
     * back through the same matching a full update uses (or a full re-match if the guide channel
     * lists aren't ready).
     */
    suspend fun setEpgOverride(key: String, assignment: EpgAssignment?) {
        prefs.setEpgOverride(key, assignment)
        repository.applyEpgChanges(mapOf(key to assignment))
    }

    /** Clears every channel's hand-picked guide and re-matches the whole guide from the sources. */
    suspend fun resetEpgOverrides() {
        prefs.clearEpgOverrides()
        repository.rematchEpg()
    }

    suspend fun updateSettings(transform: (LiveTvSettings) -> LiveTvSettings) {
        prefs.updateSettings(transform)
    }

    // ---- Per-profile channel lists (favorites, recently watched, hidden) ----

    /** Adds or removes [key] from the profile's favorites (new favorites go at the end). */
    suspend fun toggleFavorite(key: String) {
        prefs.toggleFavorite(key)
    }

    /** Moves a favorite by [delta] places in the saved favorite order. */
    suspend fun moveFavorite(key: String, delta: Int) {
        prefs.moveFavorite(key, delta)
    }

    suspend fun clearFavorites() {
        prefs.clearFavorites()
    }

    /** Remembers [key] as the channel that was last watched; [addToRecent] adds it to Recents. */
    suspend fun recordWatched(key: String, addToRecent: Boolean = true) {
        prefs.recordWatched(key, addToRecent)
    }

    suspend fun clearRecent() {
        prefs.clearRecent()
    }

    suspend fun setLastGroup(groupId: String) {
        prefs.setLastGroup(groupId)
    }

    suspend fun setChannelHidden(key: String, hidden: Boolean) {
        prefs.setChannelHidden(key, hidden)
    }

    suspend fun clearHiddenChannels() {
        prefs.clearHiddenChannels()
    }

    // ---- Channel edits (names, numbers, logos) ----

    /** Renames a channel; null or blank puts the playlist's name back. */
    suspend fun setChannelName(key: String, name: String?) {
        prefs.setChannelName(key, name)
    }

    /** Sets a channel's logo address; null or blank puts the playlist's / guide's logo back. */
    suspend fun setChannelLogo(key: String, url: String?) {
        prefs.setChannelLogo(key, url)
    }

    /** Renumbers a channel; null puts the playlist's number back. */
    suspend fun setChannelNumber(key: String, number: Int?) {
        prefs.setChannelNumber(key, number)
    }

    /** Preferred audio track for a channel ("language|label|channels"); null or blank puts it back on default. */
    suspend fun setChannelAudio(key: String, audio: String?) {
        prefs.setChannelAudio(key, audio?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Captions choice for a channel ("on"/"off" or a language code); null or blank puts it back on default. */
    suspend fun setChannelCaptions(key: String, captions: String?) {
        prefs.setChannelCaptions(key, captions?.trim()?.takeIf { it.isNotEmpty() })
    }

    /**
     * Picture-quality label saved for a channel ("4K", "FHD", "HD", "SD"). The shared setter has no
     * remove, so a blank value resets it to an empty label (no badge, counts as unset).
     */
    suspend fun setChannelQuality(key: String, quality: String) {
        prefs.setChannelQuality(key, quality.trim())
    }

    /**
     * Puts every channel's edits back: names and numbers to the playlist's (the shared
     * `resetChannelEdits`), changed logos, preferred audio and captions cleared, and the saved
     * quality label blanked. Guide assignments are reset separately with [resetEpgOverrides].
     */
    suspend fun resetAllChannelEdits() {
        val state = prefs.userState.first()
        val logoKeys = state.channelLogos.keys.toList()
        val audioKeys = state.channelAudio.keys.toList()
        val captionKeys = state.channelCaptions.keys.toList()
        val qualityKeys = state.channelQuality.keys.toList()
        prefs.resetChannelEdits()
        logoKeys.forEach { key -> prefs.setChannelLogo(key, null) }
        audioKeys.forEach { key -> prefs.setChannelAudio(key, null) }
        captionKeys.forEach { key -> prefs.setChannelCaptions(key, null) }
        qualityKeys.forEach { key -> prefs.setChannelQuality(key, "") }
    }

    // ---- Groups (rename, order, hide, lock, custom groups) ----

    /** Renames a group; null or blank puts the playlist's group name back (custom groups keep theirs). */
    suspend fun setGroupName(groupId: String, name: String?) {
        prefs.setGroupName(groupId, name)
    }

    /** Moves [groupId] by [delta] places inside [currentOrder] (the order currently shown). */
    suspend fun moveGroup(groupId: String, delta: Int, currentOrder: List<String>) {
        prefs.moveGroup(groupId, delta, currentOrder)
    }

    suspend fun setGroupHidden(groupId: String, hidden: Boolean) {
        prefs.setGroupHidden(groupId, hidden)
    }

    suspend fun clearHiddenGroups() {
        prefs.clearHiddenGroups()
    }

    /** Locks or unlocks a group; unlocking also forgets any session unlock for it. */
    suspend fun setGroupLocked(groupId: String, locked: Boolean) {
        prefs.setGroupLocked(groupId, locked)
        if (!locked) lockGroup(groupId)
    }

    /** Puts every group's name and the custom group order back to the playlist's. */
    suspend fun resetGroupEdits() {
        prefs.resetGroupEdits()
    }

    /** Creates a custom group and returns its id. */
    suspend fun createCustomGroup(name: String): String = prefs.createCustomGroup(name)

    /** Deletes a custom group and forgets its lock, hidden flag and session unlock. */
    suspend fun deleteCustomGroup(groupId: String) {
        prefs.deleteCustomGroup(groupId)
        prefs.setGroupLocked(groupId, false)
        prefs.setGroupHidden(groupId, false)
        lockGroup(groupId)
    }

    suspend fun addToCustomGroup(groupId: String, key: String) {
        prefs.addToCustomGroup(groupId, key)
    }

    suspend fun removeFromCustomGroup(groupId: String, key: String) {
        prefs.removeFromCustomGroup(groupId, key)
    }

    /** Moves a channel by [delta] places inside a custom group. */
    suspend fun moveInCustomGroup(groupId: String, key: String, delta: Int) {
        prefs.moveInCustomGroup(groupId, key, delta)
    }

    // ---- On Demand categories, names, order and sorts ----

    /** On Demand: one category's sort (null puts it back on the default sort). */
    suspend fun setVodSort(uid: String, sort: String?) {
        prefs.setVodSort(uid, sort)
    }

    /** On Demand: every category's sort at once (empty map = back to the default sort). */
    suspend fun setVodSorts(sorts: Map<String, String>) {
        prefs.setVodSorts(sorts)
    }

    /** On Demand: hidden categories, their order and your names, saved together (Edit categories → Done). */
    suspend fun saveVodGroups(hidden: Set<String>, order: List<String>, names: Map<String, String>) {
        prefs.saveVodGroups(hidden = hidden, order = order, names = names)
    }

    /** On Demand: shows the given categories again and/or hides others. */
    suspend fun updateVodHiddenCategories(show: Set<String>, hide: Set<String>) {
        prefs.updateVodHiddenCategories(show = show, hide = hide)
    }

    /** On Demand: shows every hidden category again. */
    suspend fun clearVodHiddenCategories() {
        prefs.clearVodHiddenCategories()
    }

    /** Locks or unlocks one On Demand category with the parental PIN ("vod:" + the category's uid). */
    suspend fun setVodCategoryLocked(uid: String, locked: Boolean) {
        prefs.setGroupLocked("vod:$uid", locked)
    }

    // ---- Parental controls ----

    /** Saves a 4-digit parental PIN (blank is handled by [removeParentalPin]). */
    suspend fun setParentalPin(pin: String) {
        prefs.updateSettings { it.copy(parentalPin = pin.trim()) }
    }

    /** Removes the PIN, unlocks every locked group and forgets session unlocks. */
    suspend fun removeParentalPin() {
        val locked = prefs.userState.first().lockedGroups
        prefs.updateSettings { it.copy(parentalPin = "") }
        locked.forEach { id -> prefs.setGroupLocked(id, false) }
        clearUnlockedGroups()
    }

    /** Saves a show reminder and schedules its local notification (two minutes before start). */
    suspend fun addReminder(reminder: Reminder) {
        prefs.addReminder(reminder)
        LiveTvReminders.schedule(reminder)
    }

    /** Removes a show reminder and cancels its pending local notification. */
    suspend fun removeReminder(channelKey: String, startMs: Long) {
        prefs.removeReminder(channelKey, startMs)
        LiveTvReminders.cancel(Reminder(channelKey, "", "", startMs))
    }

    // ---- Recordings and scheduled recordings ----

    /** Starts recording [channel] from now for [minutes]; null when the channel can't be recorded. */
    fun recordNow(channel: LiveChannel, title: String, minutes: Int): LiveTvRecording? =
        recorder.recordNow(channel, title, minutes)

    /** Stops a recording now; what has been recorded so far is kept. */
    fun stopRecording(id: String) {
        recorder.stop(id)
    }

    /** Deletes a recording (stopping it first if it's still going). */
    fun deleteRecording(id: String) {
        recorder.delete(id)
    }

    /** Joins a finished recording's pieces into one file (local Exports folder; no SMB on iOS). */
    fun combineRecording(id: String, toShare: Boolean = false) {
        recorder.combine(id, toShare = toShare)
    }

    /** Re-reads the recordings folders (called when the Recordings tab opens / Refresh is tapped). */
    fun refreshRecordings() {
        recorder.refresh()
    }

    /** Sets [program] on [channel] to record; returns the message to show. */
    fun scheduleProgram(channel: LiveChannel, program: EpgProgram): String =
        scheduler.add(channel, program)

    /** Takes a scheduled show on [channelKey] that starts at [startMs] off the schedule. */
    fun cancelProgram(channelKey: String, startMs: Long) {
        scheduler.cancel(channelKey, startMs)
    }

    /** Cancels one scheduled recording by its schedule id. */
    fun cancelSchedule(id: String) {
        scheduler.cancel(id)
    }

    /** Records every airing of [program]'s show on [channel]; returns the message to show. */
    fun addSeries(channel: LiveChannel, program: EpgProgram): String =
        scheduler.addSeries(channel, program)

    /** Stops a series rule (and cancels the airings it set that haven't started). */
    fun removeSeries(id: String) {
        scheduler.removeSeries(id)
    }

    /** "Keep the last N" for a series rule (0 keeps them all). */
    fun setSeriesKeepLast(id: String, keepLast: Int) {
        scheduler.setKeep(id, keepLast)
    }

    /** Starts any scheduled recordings whose time passed while the app wasn't running timers. */
    fun fireOverdueSchedules() {
        scheduler.fireOverdue()
    }

    /**
     * Turns a channel's saved link into the real stream link: Stalker portals hand out short-lived
     * links (stalker://… links are exchanged for them through [StalkerLinks]); other links pass through.
     */
    suspend fun resolveStreamUrl(url: String): String = StalkerLinks.resolveAsync(url)
}
