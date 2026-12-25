package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.LiveTvPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** The saved Sports settings, together with whether they have really been read yet. */
data class SportsSettingsState(
    val loaded: Boolean = false,
    val settings: SportsSettings = SportsSettings()
)

/**
 * Lightweight access to the Sports settings for every place that only needs to know whether
 * Sports is on (or to switch it). It never constructs [SportsRepository], so turning Sports off
 * keeps the Sports data engine, its disk cache reads and its background updates dormant.
 */
@Singleton
class SportsSettingsStore @Inject constructor(
    private val prefs: LiveTvPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One atomic snapshot so callers never see "loaded" with the default placeholder settings. */
    val state: StateFlow<SportsSettingsState> = prefs.sportsSettingsJson
        .map { SportsSettingsState(loaded = true, settings = SportsSettings.fromJson(it)) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, SportsSettingsState())

    val settings: StateFlow<SportsSettings> = state
        .map { it.settings }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, SportsSettings())

    val loaded: StateFlow<Boolean> = state
        .map { it.loaded }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** True only once the settings are loaded and either the Sports page or Scoring Alerts is on. */
    val active: StateFlow<Boolean> = state
        .map { it.loaded && (it.settings.showInSidebar || it.settings.scoringAlerts) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** True only once the settings are loaded and the Sports page (showInSidebar) is on. */
    val showInSidebar: StateFlow<Boolean> = state
        .map { it.loaded && it.settings.showInSidebar }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    fun updateSettings(transform: (SportsSettings) -> SportsSettings) {
        scope.launch {
            prefs.editSportsSettings { raw -> transform(SportsSettings.fromJson(raw)).toJson() }
        }
    }
}
