package com.nuvio.app.livetv.iosapp

import com.nuvio.app.livetv.data.LiveTvChannelStore
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvProfile
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.LiveTvStatus
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.data.createEpgStore
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.livetv.ondemand.OnDemandRepository
import com.nuvio.app.livetv.ondemand.OnDemandStore
import com.nuvio.app.livetv.ondemand.createOnDemandStore
import com.nuvio.app.livetv.reminders.LiveTvReminders
import com.nuvio.app.livetv.sports.SportsAuto
import com.nuvio.app.livetv.sports.SportsLive
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
     * Sports: scores, teams, and which of your channels show each game (the Sports tab). Same
     * wiring as Android's `LiveTv.sports`: built on the shared Live TV stack and started once here
     * so scores and the channel matcher run in the background.
     */
    val sports: SportsRepository = SportsRepository(prefs, repository, store, guideDb).also { it.start() }

    /** Channels with the user's renames, numbers and logos applied (backed by [LiveTvChannelStore.displayChannels]). */
    val channels: StateFlow<List<LiveChannel>> get() = store.displayChannels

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
        // Same as Android's LiveTv.onDemand: load the saved On Demand catalog and import/refresh
        // movies and series in the background (idempotent; start() is a no-op if already started).
        onDemand.start()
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

    suspend fun addPlaylist(name: String, url: String, userAgent: String = ""): String =
        repository.addPlaylist(name, url, userAgent)

    suspend fun addXtream(name: String, server: String, username: String, password: String): String =
        repository.addXtream(name, server, username, password)

    suspend fun addStalker(name: String, portal: String, mac: String): String =
        repository.addStalker(name, portal, mac)

    suspend fun removePlaylist(id: String) {
        repository.removePlaylist(id)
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

    /**
     * Turns a channel's saved link into the real stream link: Stalker portals hand out short-lived
     * links (stalker://… links are exchanged for them through [StalkerLinks]); other links pass through.
     */
    suspend fun resolveStreamUrl(url: String): String = StalkerLinks.resolveAsync(url)
}
