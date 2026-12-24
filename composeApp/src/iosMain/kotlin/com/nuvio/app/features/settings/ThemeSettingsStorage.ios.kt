package com.nuvio.app.features.settings

import com.nuvio.app.core.sync.decodeSyncBoolean
import com.nuvio.app.core.sync.decodeSyncString
import com.nuvio.app.core.sync.encodeSyncBoolean
import com.nuvio.app.core.sync.encodeSyncString
import com.nuvio.app.core.storage.ProfileScopedKey
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSUserDefaults

actual object ThemeSettingsStorage {
    private const val selectedThemeKey = "selected_theme"
    private const val customThemeColorsKey = "custom_theme_colors"
    private const val amoledEnabledKey = "amoled_enabled"
    private const val liquidGlassNativeTabBarEnabledKey = "liquid_glass_native_tab_bar_enabled"
    private const val selectedAppLanguageKey = "selected_app_language"
    private const val navBarStyleKey = "nav_bar_style"
    private const val navBarGlowEnabledKey = "nav_bar_glow_enabled"
    private const val musicTabEnabledKey = "music_tab_enabled"
    private const val navMoreHiddenKey = "nav_more_hidden"
    private const val youtubeTabEnabledKey = "youtube_tab_enabled"
    private const val liveTvTabEnabledKey = "live_tv_tab_enabled"
    private const val navPinnedTabsKey = "nav_pinned_tabs"
    private const val navNewPinsKey = "nav_new_pins"
    private const val navHintSeenKey = "nav_new_hint_seen"
    private val profileScopedSyncKeys = listOf(
        selectedThemeKey,
        customThemeColorsKey,
        amoledEnabledKey,
        navBarGlowEnabledKey,
        liquidGlassNativeTabBarEnabledKey,
        navBarStyleKey,
    )

    actual fun loadSelectedTheme(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(selectedThemeKey))

    actual fun saveSelectedTheme(themeName: String) {
        NSUserDefaults.standardUserDefaults.setObject(themeName, forKey = ProfileScopedKey.of(selectedThemeKey))
    }

    actual fun loadCustomThemeColors(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(customThemeColorsKey))

    actual fun saveCustomThemeColors(colors: String) {
        NSUserDefaults.standardUserDefaults.setObject(colors, forKey = ProfileScopedKey.of(customThemeColorsKey))
    }

    actual fun loadAmoledEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(amoledEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveAmoledEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(amoledEnabledKey))
    }

    actual fun loadNavBarGlowEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(navBarGlowEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveNavBarGlowEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(navBarGlowEnabledKey))
    }

    actual fun loadLiquidGlassNativeTabBarEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(liquidGlassNativeTabBarEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveLiquidGlassNativeTabBarEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(liquidGlassNativeTabBarEnabledKey),
        )
    }

    actual fun loadSelectedAppLanguage(): String? {
        val value = NSUserDefaults.standardUserDefaults.stringForKey(selectedAppLanguageKey)
        if (value != null) return value
        val legacy = NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(selectedAppLanguageKey))
        if (legacy != null) saveSelectedAppLanguage(legacy)
        return legacy
    }

    actual fun saveSelectedAppLanguage(languageCode: String) {
        NSUserDefaults.standardUserDefaults.setObject(languageCode, forKey = selectedAppLanguageKey)
    }

    actual fun applySelectedAppLanguage(languageCode: String) {
        if (languageCode.equals("device", ignoreCase = true)) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey("AppleLanguages")
            NSUserDefaults.standardUserDefaults.synchronize()
            return
        }
        val normalizedCode = languageCode
            .trim()
            .takeIf { it.isNotBlank() }
            ?: AppLanguage.ENGLISH.code
        NSUserDefaults.standardUserDefaults.setObject(
            listOf(normalizedCode),
            forKey = "AppleLanguages",
        )
        NSUserDefaults.standardUserDefaults.synchronize()
    }

    actual fun loadMusicTabEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(musicTabEnabledKey)
        return if (defaults.objectForKey(key) != null) defaults.boolForKey(key) else null
    }

    actual fun saveMusicTabEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(musicTabEnabledKey))
    }

    actual fun loadNavMoreHidden(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(navMoreHiddenKey)
        return if (defaults.objectForKey(key) != null) defaults.boolForKey(key) else null
    }

    actual fun saveNavMoreHidden(hidden: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(hidden, forKey = ProfileScopedKey.of(navMoreHiddenKey))
    }

    actual fun loadNavPinnedTabs(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navPinnedTabsKey))

    actual fun saveNavPinnedTabs(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = ProfileScopedKey.of(navPinnedTabsKey))
    }

    actual fun loadNavNewPins(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navNewPinsKey))

    actual fun saveNavNewPins(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = ProfileScopedKey.of(navNewPinsKey))
    }

    // per device, not per profile: the hint teaches the bar, not a profile
    actual fun loadNavHintSeen(): Boolean = NSUserDefaults.standardUserDefaults.boolForKey(navHintSeenKey)

    actual fun saveNavHintSeen() {
        NSUserDefaults.standardUserDefaults.setBool(true, forKey = navHintSeenKey)
    }

    actual fun loadYouTubeTabEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(youtubeTabEnabledKey)
        return if (defaults.objectForKey(key) != null) defaults.boolForKey(key) else null
    }

    actual fun saveYouTubeTabEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(youtubeTabEnabledKey))
    }

    actual fun loadLiveTvTabEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(liveTvTabEnabledKey)
        return if (defaults.objectForKey(key) != null) defaults.boolForKey(key) else null
    }

    actual fun saveLiveTvTabEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(liveTvTabEnabledKey))
    }

    actual fun loadNavBarStyle(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarStyleKey))

    actual fun saveNavBarStyle(styleKey: String) {
        NSUserDefaults.standardUserDefaults.setObject(styleKey, forKey = ProfileScopedKey.of(navBarStyleKey))
    }

    actual fun exportToSyncPayload(): JsonObject = buildJsonObject {
        loadSelectedTheme()?.let { put(selectedThemeKey, encodeSyncString(it)) }
        loadCustomThemeColors()?.let { put(customThemeColorsKey, encodeSyncString(it)) }
        loadNavBarGlowEnabled()?.let { put(navBarGlowEnabledKey, encodeSyncBoolean(it)) }
        loadAmoledEnabled()?.let { put(amoledEnabledKey, encodeSyncBoolean(it)) }
        loadLiquidGlassNativeTabBarEnabled()?.let { put(liquidGlassNativeTabBarEnabledKey, encodeSyncBoolean(it)) }
        loadNavBarStyle()?.let { put(navBarStyleKey, encodeSyncString(it)) }
    }

    actual fun replaceFromSyncPayload(payload: JsonObject) {
        profileScopedSyncKeys.forEach { key ->
            NSUserDefaults.standardUserDefaults.removeObjectForKey(ProfileScopedKey.of(key))
        }

        payload.decodeSyncString(selectedThemeKey)?.let(::saveSelectedTheme)
        payload.decodeSyncString(customThemeColorsKey)?.let(::saveCustomThemeColors)
        payload.decodeSyncBoolean(navBarGlowEnabledKey)?.let(::saveNavBarGlowEnabled)
        payload.decodeSyncBoolean(amoledEnabledKey)?.let(::saveAmoledEnabled)
        payload.decodeSyncBoolean(liquidGlassNativeTabBarEnabledKey)?.let(::saveLiquidGlassNativeTabBarEnabled)
        payload.decodeSyncString(navBarStyleKey)?.let(::saveNavBarStyle)
        applySelectedAppLanguage(loadSelectedAppLanguage() ?: AppLanguage.DEVICE.code)
    }

    private const val tabBarBehaviorKey = "tab_bar_behavior"
    private const val dynamicArtworkBackgroundEnabledKey = "dynamic_artwork_background_enabled"
    private const val showCatalogAccentEnabledKey = "show_catalog_accent_enabled"
    private const val navBarPositionKey = "nav_bar_position"
    private const val navBarDefaultIconColorEnabledKey = "nav_bar_default_icon_color_enabled"
    private const val navBarDefaultIconColorKey = "nav_bar_default_icon_color"
    private const val navBarLiquidGlassBarEffectsKey = "nav_bar_liquid_glass_bar_effects"
    private const val navBarLiquidGlassSelectionEffectsKey = "nav_bar_liquid_glass_selection_effects"
    private const val navBarGlassKey = "nav_bar_glass"
    private const val liquidGlassEffectsEnabledKey = "liquid_glass_effects_enabled"

    actual fun loadTabBarBehavior(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(tabBarBehaviorKey))

    actual fun saveTabBarBehavior(behaviorKey: String) {
        NSUserDefaults.standardUserDefaults.setObject(behaviorKey, forKey = ProfileScopedKey.of(tabBarBehaviorKey))
    }

    actual fun isTabBarBehaviorDeviceLocal(): Boolean = false

    actual fun loadDynamicArtworkBackgroundEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(dynamicArtworkBackgroundEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveDynamicArtworkBackgroundEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(dynamicArtworkBackgroundEnabledKey))
    }

    actual fun loadShowCatalogAccentEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(showCatalogAccentEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveShowCatalogAccentEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(showCatalogAccentEnabledKey))
    }

    actual fun loadNavBarPosition(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarPositionKey))

    actual fun saveNavBarPosition(positionKey: String) {
        NSUserDefaults.standardUserDefaults.setObject(positionKey, forKey = ProfileScopedKey.of(navBarPositionKey))
    }

    actual fun loadNavBarDefaultIconColorEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(navBarDefaultIconColorEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveNavBarDefaultIconColorEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(navBarDefaultIconColorEnabledKey))
    }

    actual fun loadNavBarDefaultIconColor(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarDefaultIconColorKey))

    actual fun saveNavBarDefaultIconColor(color: String) {
        NSUserDefaults.standardUserDefaults.setObject(color, forKey = ProfileScopedKey.of(navBarDefaultIconColorKey))
    }

    actual fun loadNavBarLiquidGlassBarEffects(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarLiquidGlassBarEffectsKey))

    actual fun saveNavBarLiquidGlassBarEffects(settings: String) {
        NSUserDefaults.standardUserDefaults.setObject(settings, forKey = ProfileScopedKey.of(navBarLiquidGlassBarEffectsKey))
    }

    actual fun loadNavBarLiquidGlassSelectionEffects(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarLiquidGlassSelectionEffectsKey))

    actual fun saveNavBarLiquidGlassSelectionEffects(settings: String) {
        NSUserDefaults.standardUserDefaults.setObject(settings, forKey = ProfileScopedKey.of(navBarLiquidGlassSelectionEffectsKey))
    }

    actual fun loadNavBarGlass(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(navBarGlassKey))

    actual fun saveNavBarGlass(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = ProfileScopedKey.of(navBarGlassKey))
    }

    actual fun loadLiquidGlassEffectsEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(liquidGlassEffectsEnabledKey)
        return if (defaults.objectForKey(key) != null) {
            defaults.boolForKey(key)
        } else {
            null
        }
    }

    actual fun saveLiquidGlassEffectsEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(enabled, forKey = ProfileScopedKey.of(liquidGlassEffectsEnabledKey))
    }
}
