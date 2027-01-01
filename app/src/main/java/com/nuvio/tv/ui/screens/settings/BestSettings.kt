package com.nuvio.tv.ui.screens.settings

import android.content.Context
import androidx.annotation.StringRes
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.data.local.SubtitleLanguageOption
import com.nuvio.tv.livetv.data.LiveTvPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/**
 * The settings a set may change. Add-ons, sources, sign-ins, the library and the watchlist are not
 * among them on purpose: no set can touch those.
 */
internal enum class BestSetting(@param:StringRes val title: Int, /** What it does for the viewer. */ val effect: String) {
    PRESS_PLAY(R.string.best_setting_press_play, "Press play and the film runs, without choosing a source first."),
    BEST_FIRST(R.string.best_setting_best_first, "The sharpest version stands on top. Your own order of sources counts less then."),
    NEXT_SOURCE(R.string.best_setting_next_source, "If a source fails, the next one starts without you doing anything."),
    PLAYER_SWITCH(R.string.best_setting_player_switch, "If a film does not start, the app tries its other player."),
    NEXT_EPISODE(R.string.best_setting_next_episode, "The series goes on without the remote."),
    PREPARE_EPISODE(R.string.best_setting_prepare_episode, "The next episode starts faster. Needs some memory and internet before the end."),
    SKIP_INTRO(R.string.best_setting_skip_intro, "One press and the opening is over."),
    SUBTITLES_OFF(R.string.best_setting_subtitles_off, "Films start without subtitles. You switch them on in the player."),
    FRAME_RATE(R.string.best_setting_frame_rate, "Less stutter in films. The TV may go black for a second at the start."),
    RESOLUTION(R.string.best_setting_resolution, "The picture comes exactly as it was filmed. The TV may go black for a second at the start."),
    LIVE_RECONNECT(R.string.best_setting_live_reconnect, "A channel that stops comes back by itself."),
    LIVE_BACKUP(R.string.best_setting_live_backup, "If a channel stays black, the same one from another playlist takes over."),
    LIVE_LIST(R.string.best_setting_live_list, "You see the list and the channel at the same time."),
    LIVE_FULLSCREEN(R.string.best_setting_live_fullscreen, "One press and the channel fills the screen."),
    LIVE_LARGE_BUFFER(R.string.best_setting_live_large_buffer, "Fewer interruptions with weak internet. Changing channels takes a little longer and needs more memory."),
    TRAILERS(R.string.best_setting_trailers, "A trailer plays when you stay on a film. Uses a lot of power on sticks."),
    BLUR(R.string.best_setting_blur, "Looks softer. Uses a lot of power on sticks.")
}

/** How much a device is asked to do. [AUTO] looks at the device itself and takes the one of the three that fits. */
internal enum class SettingsSet(val title: String, val text: String, private val own: Map<BestSetting, Boolean>?) {
    AUTO("Auto optimization", "Looks at this device and takes the best it can do without stuttering", null),
    MINIMAL(
        "Minimal", "For sticks and older devices: no trailers, no blur, no switching of the picture",
        reliable + mapOf(
            BestSetting.TRAILERS to false, BestSetting.BLUR to false, BestSetting.FRAME_RATE to false, BestSetting.PREPARE_EPISODE to false,
            BestSetting.RESOLUTION to false, BestSetting.LIVE_LARGE_BUFFER to false
        )
    ),
    BALANCED(
        "Balanced", "A smooth picture and all the comfort, without straining the device",
        reliable + mapOf(BestSetting.TRAILERS to true, BestSetting.FRAME_RATE to true, BestSetting.RESOLUTION to false, BestSetting.LIVE_LARGE_BUFFER to false)
    ),
    MAXIMUM(
        "Maximum", "The TV follows every film exactly, Live TV loads further ahead, everything is on",
        reliable + mapOf(
            BestSetting.TRAILERS to true, BestSetting.BLUR to true, BestSetting.FRAME_RATE to true,
            BestSetting.RESOLUTION to true, BestSetting.LIVE_LARGE_BUFFER to true
        )
    );

    /** What this set switches on [device]; what it doesn't name stays as it is. */
    fun values(device: SettingsSet): Map<BestSetting, Boolean> = own ?: device.own.orEmpty()

    /** What this set would change, from [current]. */
    fun changes(current: Map<BestSetting, Boolean>, device: SettingsSet): Map<BestSetting, Boolean> =
        values(device).filter { (setting, on) -> current[setting] != on }

    companion object {
        fun forThisDevice(lowMemory: Boolean, memoryMb: Long): SettingsSet = when {
            lowMemory || memoryMb < 1_700 || memoryMb < 3_400 && slowProcessor() -> MINIMAL
            memoryMb >= 3_400 -> MAXIMUM
            else -> BALANCED
        }
    }
}

/** Many televisions have enough memory but a small processor; then everything that only looks nice stays off. */
private fun slowProcessor(): Boolean = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
    runCatching { java.io.File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
}.maxOrNull()?.let { it <= 1_700_000L } ?: false

private val reliable: Map<BestSetting, Boolean>
    get() = mapOf(
        BestSetting.BEST_FIRST to true,
        BestSetting.NEXT_SOURCE to true,
        // Both at once get in each other's way: another source helps more often than another player.
        BestSetting.PLAYER_SWITCH to false,
        BestSetting.NEXT_EPISODE to true,
        BestSetting.PREPARE_EPISODE to true,
        BestSetting.SKIP_INTRO to true,
        BestSetting.SUBTITLES_OFF to true,
        BestSetting.LIVE_RECONNECT to true,
        BestSetting.LIVE_BACKUP to true,
        BestSetting.LIVE_LIST to true,
        BestSetting.LIVE_FULLSCREEN to true
    )

/** Reads and writes the switches above, and remembers what was there before, exactly. */
@Singleton
class BestSettingsStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val player: PlayerSettingsDataStore,
    private val live: LiveTvPreferences,
    private val layout: LayoutPreferenceDataStore,
    private val profiles: ProfileManager
) {
    /** Every profile is fitted once, when it is used for the first time. */
    internal val profile get() = profiles.activeProfileId

    private val saved by lazy { context.getSharedPreferences("best_settings", Context.MODE_PRIVATE) }

    /** Every switch as it is saved now: "true", or the exact choice behind it. */
    private val raw: Flow<Map<BestSetting, String>> = combine(
        player.playerSettings, live.settings, layout.focusedPosterBackdropTrailerEnabled, layout.modernSidebarBlurEnabled
    ) { p, l, trailers, blur ->
        BestSetting.entries.associateWith { setting ->
            when (setting) {
                BestSetting.PRESS_PLAY -> p.streamAutoPlayMode.name
                BestSetting.BEST_FIRST -> p.streamListSort.name
                BestSetting.NEXT_SOURCE -> p.streamAutoPlayFallbackOnFailure.toString()
                BestSetting.PLAYER_SWITCH -> p.autoSwitchInternalPlayerOnError.toString()
                BestSetting.NEXT_EPISODE -> p.streamAutoPlayNextEpisodeEnabled.toString()
                BestSetting.PREPARE_EPISODE -> p.preloadNextEpisodeSources.toString()
                BestSetting.SKIP_INTRO -> p.skipIntroEnabled.toString()
                BestSetting.SUBTITLES_OFF -> p.subtitleStyle.preferredLanguage
                BestSetting.FRAME_RATE -> p.frameRateMatchingMode.name
                BestSetting.RESOLUTION -> p.resolutionMatchingEnabled.toString()
                BestSetting.LIVE_RECONNECT -> l.autoReconnect.toString()
                BestSetting.LIVE_BACKUP -> l.autoBackupChannel.toString()
                BestSetting.LIVE_LIST -> l.overlayMode.toString()
                BestSetting.LIVE_FULLSCREEN -> l.openFullscreenOnSelect.toString()
                BestSetting.LIVE_LARGE_BUFFER -> l.bufferSize
                BestSetting.TRAILERS -> trailers.toString()
                BestSetting.BLUR -> blur.toString()
            }
        }
    }

    internal val current: Flow<Map<BestSetting, Boolean>> = raw.map { all -> all.mapValues { (setting, value) -> isOn(setting, value) } }

    private suspend fun write(setting: BestSetting, value: String) {
        val on = value.toBoolean()
        when (setting) {
            BestSetting.PRESS_PLAY -> player.setStreamAutoPlayMode(StreamAutoPlayMode.valueOf(value))
            BestSetting.BEST_FIRST -> player.setStreamListSort(StreamListSort.valueOf(value))
            BestSetting.NEXT_SOURCE -> player.setStreamAutoPlayFallbackOnFailure(on)
            BestSetting.PLAYER_SWITCH -> player.setAutoSwitchInternalPlayerOnError(on)
            BestSetting.NEXT_EPISODE -> player.setStreamAutoPlayNextEpisodeEnabled(on)
            BestSetting.PREPARE_EPISODE -> player.setPreloadNextEpisodeSources(on)
            BestSetting.SKIP_INTRO -> player.setSkipIntroEnabled(on)
            BestSetting.SUBTITLES_OFF -> player.setSubtitlePreferredLanguage(value)
            BestSetting.FRAME_RATE -> player.setFrameRateMatchingMode(FrameRateMatchingMode.valueOf(value))
            BestSetting.RESOLUTION -> player.setResolutionMatchingEnabled(on)
            BestSetting.LIVE_RECONNECT -> live.updateSettings { it.copy(autoReconnect = on) }
            BestSetting.LIVE_BACKUP -> live.updateSettings { it.copy(autoBackupChannel = on) }
            BestSetting.LIVE_LIST -> live.updateSettings { it.copy(overlayMode = on) }
            BestSetting.LIVE_FULLSCREEN -> live.updateSettings { it.copy(openFullscreenOnSelect = on) }
            BestSetting.LIVE_LARGE_BUFFER -> live.updateSettings { it.copy(bufferSize = value) }
            BestSetting.TRAILERS -> {
                layout.setFocusedPosterBackdropTrailerEnabled(on)
                if (on) layout.setFocusedPosterBackdropTrailerMuted(false)
            }
            BestSetting.BLUR -> layout.setModernSidebarBlurEnabled(on)
        }
    }

    internal suspend fun turn(setting: BestSetting, on: Boolean) = write(setting, valueFor(setting, on))

    private val undoKey get() = "before_p${profiles.activeProfileId.value}"

    fun canUndo(): Boolean = saved.contains(undoKey)

    private val modeKey get() = "mode_p${profiles.activeProfileId.value}"

    /** What was chosen last on this device. It stays here and is never shared. */
    internal fun mode(): SettingsSet? = saved.getString(modeKey, null)?.let { name -> SettingsSet.entries.firstOrNull { it.name == name } }

    internal suspend fun apply(set: SettingsSet, device: SettingsSet) {
        val before = raw.first()
        saved.edit().putString(modeKey, set.name).apply()
        val changes = set.changes(before.mapValues { (setting, value) -> isOn(setting, value) }, device)
        if (changes.isEmpty()) return
        // Written down first: an app closed in the middle can still go back.
        val note = JSONObject()
        changes.keys.forEach { note.put(it.name, before.getValue(it)) }
        saved.edit().putString(undoKey, note.toString()).apply()
        changes.forEach { (setting, on) -> write(setting, valueFor(setting, on)) }
    }

    /**
     * The first start on a device: what it can't do without stuttering is switched off by itself, and
     * channels and sources help themselves. Taste (order, subtitles, trailers that are off) stays as it is.
     */
    internal suspend fun fitOnce(device: SettingsSet) {
        if (mode() != null || saved.getBoolean(fittedKey, false)) return
        val before = raw.first()
        val changes = automatic(before.mapValues { (setting, value) -> isOn(setting, value) }, device)
        if (changes.isNotEmpty()) {
            val note = JSONObject()
            changes.keys.forEach { note.put(it.name, before.getValue(it)) }
            saved.edit().putString(undoKey, note.toString()).apply()
            changes.forEach { (setting, on) -> write(setting, valueFor(setting, on)) }
        }
        saved.edit().putBoolean(fittedKey, true).apply()
    }

    /** It stutters although the device looked strong enough: once per version the heavy things go off. What somebody chose as a whole set stays. */
    internal suspend fun easeOff() {
        val key = "eased_p${profiles.activeProfileId.value}"
        if (mode() != null || saved.getInt(key, 0) == com.nuvio.tv.BuildConfig.VERSION_CODE) return
        saved.edit().putInt(key, com.nuvio.tv.BuildConfig.VERSION_CODE).apply()
        val before = raw.first()
        val changes = automatic(before.mapValues { (setting, value) -> isOn(setting, value) }, SettingsSet.MINIMAL).filterKeys { it in heavy }
        if (changes.isEmpty()) return
        val note = JSONObject()
        changes.keys.forEach { note.put(it.name, before.getValue(it)) }
        saved.edit().putString(undoKey, note.toString()).apply()
        changes.forEach { (setting, on) -> write(setting, valueFor(setting, on)) }
    }

    private val fittedKey get() = "fitted_p${profiles.activeProfileId.value}"

    suspend fun undo() {
        val note = saved.getString(undoKey, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        saved.edit().remove(undoKey).remove(modeKey).apply()
        note ?: return
        BestSetting.entries.forEach { setting ->
            if (note.has(setting.name)) runCatching { write(setting, note.getString(setting.name)) }
        }
    }

    internal companion object {
        private val helpful = setOf(BestSetting.NEXT_SOURCE, BestSetting.LIVE_RECONNECT, BestSetting.LIVE_BACKUP)
        private val heavy = setOf(BestSetting.TRAILERS, BestSetting.BLUR, BestSetting.RESOLUTION, BestSetting.LIVE_LARGE_BUFFER, BestSetting.PREPARE_EPISODE)

        /** What changes without anybody being asked: heavy things only ever go off, helpful ones on. */
        fun automatic(current: Map<BestSetting, Boolean>, device: SettingsSet): Map<BestSetting, Boolean> =
            SettingsSet.AUTO.changes(current, device).filter { (setting, on) -> if (on) setting in helpful else setting in heavy }

        fun isOn(setting: BestSetting, value: String): Boolean = when (setting) {
            // Any way of starting by itself counts, and so does any picture-rate matching.
            BestSetting.PRESS_PLAY, BestSetting.FRAME_RATE -> value != valueFor(setting, false)
            BestSetting.LIVE_LARGE_BUFFER -> value == "large" || value == "xlarge"
            else -> value == valueFor(setting, true)
        }

        fun valueFor(setting: BestSetting, on: Boolean): String = when (setting) {
            BestSetting.PRESS_PLAY -> (if (on) StreamAutoPlayMode.QUALITY_RANK else StreamAutoPlayMode.MANUAL).name
            BestSetting.BEST_FIRST -> (if (on) StreamListSort.BEST_QUALITY_FIRST else StreamListSort.SOURCE_ORDER).name
            BestSetting.FRAME_RATE -> (if (on) FrameRateMatchingMode.START_STOP else FrameRateMatchingMode.OFF).name
            BestSetting.SUBTITLES_OFF -> if (on) "none" else SubtitleLanguageOption.DEVICE
            BestSetting.LIVE_LARGE_BUFFER -> if (on) "large" else "normal"
            else -> on.toString()
        }
    }
}
