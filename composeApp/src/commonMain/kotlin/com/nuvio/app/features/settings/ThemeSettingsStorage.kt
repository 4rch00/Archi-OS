package com.nuvio.app.features.settings

import kotlinx.serialization.json.JsonObject

internal expect object ThemeSettingsStorage {
    fun loadSelectedTheme(): String?
    fun saveSelectedTheme(themeName: String)
    fun loadCustomThemeColors(): String?
    fun saveCustomThemeColors(colors: String)
    fun loadAmoledEnabled(): Boolean?
    fun saveAmoledEnabled(enabled: Boolean)
    fun loadLiquidGlassNativeTabBarEnabled(): Boolean?
    fun saveLiquidGlassNativeTabBarEnabled(enabled: Boolean)
    fun loadTabBarBehavior(): String?
    fun saveTabBarBehavior(behaviorKey: String)
    fun isTabBarBehaviorDeviceLocal(): Boolean
    fun loadDynamicArtworkBackgroundEnabled(): Boolean?
    fun saveDynamicArtworkBackgroundEnabled(enabled: Boolean)
    fun loadShowCatalogAccentEnabled(): Boolean?
    fun saveShowCatalogAccentEnabled(enabled: Boolean)
    fun loadSelectedAppLanguage(): String?
    fun saveSelectedAppLanguage(languageCode: String)
    fun applySelectedAppLanguage(languageCode: String)
    fun loadNavBarStyle(): String?
    fun saveNavBarStyle(styleKey: String)
    fun loadNavBarPosition(): String?
    fun saveNavBarPosition(positionKey: String)
    fun loadNavBarGlowEnabled(): Boolean?
    fun saveNavBarGlowEnabled(enabled: Boolean)
    fun loadNavBarDefaultIconColorEnabled(): Boolean?
    fun saveNavBarDefaultIconColorEnabled(enabled: Boolean)
    fun loadNavBarDefaultIconColor(): String?
    fun saveNavBarDefaultIconColor(color: String)
    fun loadNavBarLiquidGlassBarEffects(): String?
    fun saveNavBarLiquidGlassBarEffects(settings: String)
    fun loadNavBarLiquidGlassSelectionEffects(): String?
    fun saveNavBarLiquidGlassSelectionEffects(settings: String)
    fun loadNavBarGlass(): String?
    fun saveNavBarGlass(value: String)
    fun loadLiquidGlassEffectsEnabled(): Boolean?
    fun saveLiquidGlassEffectsEnabled(enabled: Boolean)
    fun loadMusicTabEnabled(): Boolean?
    fun saveMusicTabEnabled(enabled: Boolean)
    fun loadYouTubeTabEnabled(): Boolean?
    fun saveYouTubeTabEnabled(enabled: Boolean)
    fun loadLiveTvTabEnabled(): Boolean?
    fun saveLiveTvTabEnabled(enabled: Boolean)
    fun loadNavMoreHidden(): Boolean?
    fun saveNavMoreHidden(hidden: Boolean)
    /** Comma-separated names of the sections pinned to the phone bar, in order. */
    fun loadNavPinnedTabs(): String?
    fun saveNavPinnedTabs(value: String)
    fun exportToSyncPayload(): JsonObject
    fun replaceFromSyncPayload(payload: JsonObject)
}
