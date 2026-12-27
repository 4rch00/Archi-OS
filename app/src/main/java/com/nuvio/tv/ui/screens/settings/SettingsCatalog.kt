package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import com.nuvio.tv.R

/** The seven areas of the settings, in the order they are listed. */
internal enum class SettingsRailGroup(@param:StringRes val title: Int?) {
    START(null),
    YOU(R.string.settings_area_you),
    LOOK(R.string.settings_area_look),
    WATCH(R.string.settings_area_watch),
    LIVE(R.string.settings_area_live),
    DISCOVER(R.string.settings_area_discover),
    SERVICES(R.string.settings_area_services),
    SYSTEM(R.string.settings_area_system)
}

internal enum class SettingsCategory(val group: SettingsRailGroup) {
    /** The best settings for this device, and ready-made sets. */
    RECOMMENDED(SettingsRailGroup.START),
    ACCOUNT(SettingsRailGroup.YOU),
    PROFILES(SettingsRailGroup.YOU),
    WATCH_PARTY(SettingsRailGroup.YOU),
    APPEARANCE(SettingsRailGroup.LOOK),
    LAYOUT(SettingsRailGroup.LOOK),
    SIDE_MENU(SettingsRailGroup.LOOK),
    PLAYBACK(SettingsRailGroup.WATCH),
    REMOTE_BUTTONS(SettingsRailGroup.WATCH),
    /** Saved and downloaded titles: the library itself, and what a download keeps with it. */
    LIBRARY(SettingsRailGroup.WATCH),
    LIVE_TV(SettingsRailGroup.LIVE),
    ON_DEMAND(SettingsRailGroup.LIVE),
    SPORTS(SettingsRailGroup.LIVE),
    CALENDAR(SettingsRailGroup.LIVE),
    CONTENT_DISCOVERY(SettingsRailGroup.DISCOVER),
    YOUTUBE(SettingsRailGroup.DISCOVER),
    CURIO(SettingsRailGroup.DISCOVER),
    INTEGRATION(SettingsRailGroup.SERVICES),
    TRACKING(SettingsRailGroup.SERVICES),
    VPN(SettingsRailGroup.SERVICES),
    ADVANCED(SettingsRailGroup.SYSTEM),
    ABOUT(SettingsRailGroup.SYSTEM),
    DEBUG(SettingsRailGroup.SYSTEM),
    EXPERIENCE(SettingsRailGroup.SYSTEM)
}

internal fun visibleSettingsCategories(
    isPrimaryProfile: Boolean,
    isEssentialMode: Boolean,
    isDebugBuild: Boolean,
    isWatchPartyAvailable: Boolean = false
): List<SettingsCategory> = SettingsCategory.entries.filter { category ->
    when (category) {
        SettingsCategory.ACCOUNT,
        SettingsCategory.PROFILES -> isPrimaryProfile
        SettingsCategory.WATCH_PARTY -> isWatchPartyAvailable
        SettingsCategory.DEBUG -> isDebugBuild && !isEssentialMode
        SettingsCategory.EXPERIENCE -> false
        else -> true
    }
}

internal fun List<SettingsCategory>.startsNewGroup(index: Int): Boolean =
    index > 0 && this[index - 1].group != this[index].group
