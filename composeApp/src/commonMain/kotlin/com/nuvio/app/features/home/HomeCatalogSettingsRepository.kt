package com.nuvio.app.features.home

import com.nuvio.app.features.addons.AddonRepository
import androidx.compose.ui.text.intl.Locale
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.servers.ServerRepository
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

data class HomeCatalogSettingsItem(
    val key: String,
    val defaultTitle: String,
    val addonName: String,
    val customTitle: String = "",
    val enabled: Boolean = true,
    val heroSourceEnabled: Boolean = true,
    val order: Int = 0,
    val isCollection: Boolean = false,
    val collectionId: String? = null,
    val isPinnedToTop: Boolean = false,
) {
    val displayTitle: String
        get() = customTitle.ifBlank { defaultTitle }
}

internal data class HomeCatalogSettingsUiState(
    val heroEnabled: Boolean = true,
    val heroStyle: HomeHeroStyle = HomeHeroStyle.FULL_BLEED,
    val heroTrailerPlaybackEnabled: Boolean = false,
    val heroTrailerStartDelaySeconds: Int = HomeCatalogSettingsRepository.DEFAULT_HERO_TRAILER_START_DELAY_SECONDS,
    val heroTrailerStartUnmuted: Boolean = false,
    val showCatalogType: Boolean = true,
    val hideUnreleasedContent: Boolean = false,
    val removed: Map<String, String> = emptyMap(),
    val items: List<HomeCatalogSettingsItem> = emptyList(),
) {
    val signature: String
        get() = buildString {
            append(heroEnabled)
            append('|')
            append(heroStyle.storageValue)
            append('|')
            append(heroTrailerPlaybackEnabled)
            append('|')
            append(heroTrailerStartDelaySeconds)
            append('|')
            append(heroTrailerStartUnmuted)
            append('|')
            append(showCatalogType)
            append('|')
            append(hideUnreleasedContent)
            append('|')
            append(
                items.joinToString(separator = "|") { item ->
                    "${item.key}:${item.order}:${item.enabled}:${item.heroSourceEnabled}:${item.customTitle}"
                }
            )
        }
}

/**
 * Not a user setting: the hero derives this from the layout (portrait -> poster,
 * landscape/tablet -> backdrop). See heroUsesWideArtwork in HomeHeroSection.
 */
internal enum class HomeHeroArtworkSource(
    val storageValue: String,
) {
    BACKDROP("backdrop"),
    POSTER("poster"),
    ;

    companion object {
        fun fromStorageValue(value: String?): HomeHeroArtworkSource =
            entries.firstOrNull { it.storageValue == value } ?: BACKDROP
    }
}

/**
 * Full-bleed keeps the original edge-to-edge hero. Card renders the artwork inside a rounded
 * TMDB-poster-ratio card inset from the screen edges, below the status bar.
 */
internal enum class HomeHeroStyle(
    val storageValue: String,
) {
    FULL_BLEED("full_bleed"),
    CARD("card"),
    ;

    companion object {
        fun fromStorageValue(value: String?): HomeHeroStyle =
            entries.firstOrNull { it.storageValue == value } ?: FULL_BLEED
    }
}

internal data class HomeCatalogPreference(
    val customTitle: String,
    val enabled: Boolean,
    val heroSourceEnabled: Boolean,
    val order: Int,
)

internal data class HomeCatalogSettingsSnapshot(
    val heroEnabled: Boolean,
    val heroStyle: HomeHeroStyle,
    val showCatalogType: Boolean,
    val hideUnreleasedContent: Boolean,
    val preferences: Map<String, HomeCatalogPreference>,
)

@Serializable
private data class StoredHomeCatalogPreference(
    val key: String,
    val customTitle: String = "",
    val enabled: Boolean = true,
    val heroSourceEnabled: Boolean = true,
    val order: Int = 0,
)

@Serializable
private data class StoredHomeCatalogSettingsPayload(
    val heroEnabled: Boolean = true,
    val heroStyle: String = HomeHeroStyle.FULL_BLEED.storageValue,
    val heroTrailerPlaybackEnabled: Boolean = false,
    val heroTrailerStartDelaySeconds: Int = HomeCatalogSettingsRepository.DEFAULT_HERO_TRAILER_START_DELAY_SECONDS,
    val heroTrailerStartUnmuted: Boolean = false,
    val showCatalogType: Boolean = true,
    val hideUnreleasedContent: Boolean = false,
    val items: List<StoredHomeCatalogPreference> = emptyList(),
    /** Catalogs taken out of the app altogether: key to name. */
    val removed: Map<String, String> = emptyMap(),
    /** The places of the big picture have been given to all catalogs there is room for. */
    val heroFilled: Boolean = false,
)

object HomeCatalogSettingsRepository {
    const val HERO_SOURCE_SELECTION_LIMIT = 6

    /** Once: where only two catalogs had been chosen by themselves, the free places go to the next ones. */
    private var filling = true

    /** Bounds for the "start hero trailer after N seconds" preference. */
    const val MIN_HERO_TRAILER_START_DELAY_SECONDS = 0
    const val MAX_HERO_TRAILER_START_DELAY_SECONDS = 10
    const val DEFAULT_HERO_TRAILER_START_DELAY_SECONDS = 0

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _uiState = MutableStateFlow(HomeCatalogSettingsUiState())
    internal val uiState: StateFlow<HomeCatalogSettingsUiState> = _uiState.asStateFlow()

    private var hasLoaded = false
    private var definitions: List<HomeCatalogDefinition> = emptyList()
    private var collectionDefinitions: List<CollectionCatalogDefinition> = emptyList()
    private var lastCatalogSync: CatalogSyncInput? = null
    private var lastCollectionSync: Pair<List<Collection>, String>? = null
    private val preferencesRef = atomic<Map<String, StoredHomeCatalogPreference>>(emptyMap())
    private var preferences: Map<String, StoredHomeCatalogPreference>
        get() = preferencesRef.value
        set(value) {
            preferencesRef.value = value
        }
    private var heroEnabled = true
    private var heroStyle = HomeHeroStyle.FULL_BLEED
    private var heroTrailerPlaybackEnabled = false
    private var heroTrailerStartDelaySeconds = DEFAULT_HERO_TRAILER_START_DELAY_SECONDS
    private var heroTrailerStartUnmuted = false
    private var showCatalogType = true
    private var hideUnreleasedContent = false

    @kotlin.concurrent.Volatile
    private var removed: Map<String, String> = emptyMap()

    /** Out of the app altogether: neither on Home nor in the search or the categories. */
    internal fun removedCatalogs(): Set<String> {
        ensureLoaded()
        return removed.keys
    }

    fun removeCatalogs(keys: Set<String>) {
        ensureLoaded()
        setRemoved(removed + _uiState.value.items.filter { it.key in keys && !it.isCollection }.associate { it.key to "${it.displayTitle} · ${it.addonName}" })
    }

    fun restoreCatalog(key: String) {
        ensureLoaded()
        setRemoved(removed - key)
    }

    private fun setRemoved(next: Map<String, String>) {
        removed = next
        publish()
        persist()
        AddonRepository.applyRemovedCatalogs()
    }

    /** Moves these rows together, in the order they have, to the top or the end. */
    fun moveTogether(keys: Set<String>, toTop: Boolean) {
        ensureLoaded()
        val pinned = collectionDefinitions.filter { it.isPinnedToTop }.mapTo(mutableSetOf()) { it.key }
        val (fixed, free) = allOrderedKeys().partition { it in pinned }
        val (chosen, others) = free.partition { it in keys }
        setOrder(fixed + if (toTop) chosen + others else others + chosen)
    }

    /** The rows in this order; what is not named keeps its place behind them. */
    fun setOrder(keys: List<String>) {
        ensureLoaded()
        val updated = preferences.toMutableMap()
        (keys + allOrderedKeys().filterNot(keys.toSet()::contains)).forEachIndexed { index, key ->
            updated[key]?.let { updated[key] = it.copy(order = index) }
        }
        preferences = updated
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun onProfileChanged() {
        hasLoaded = false
        filling = true
        preferences = emptyMap()
        heroEnabled = true
        heroStyle = HomeHeroStyle.FULL_BLEED
        heroTrailerPlaybackEnabled = false
        heroTrailerStartDelaySeconds = DEFAULT_HERO_TRAILER_START_DELAY_SECONDS
        heroTrailerStartUnmuted = false
        showCatalogType = true
        hideUnreleasedContent = false
        definitions = emptyList()
        collectionDefinitions = emptyList()
        lastCatalogSync = null
        lastCollectionSync = null
        removed = emptyMap()
        _uiState.value = HomeCatalogSettingsUiState()
        AddonRepository.applyRemovedCatalogs()
    }

    fun clearLocalState() {
        hasLoaded = false
        filling = true
        definitions = emptyList()
        collectionDefinitions = emptyList()
        lastCatalogSync = null
        lastCollectionSync = null
        removed = emptyMap()
        preferences = emptyMap()
        heroEnabled = true
        heroStyle = HomeHeroStyle.FULL_BLEED
        heroTrailerPlaybackEnabled = false
        heroTrailerStartDelaySeconds = DEFAULT_HERO_TRAILER_START_DELAY_SECONDS
        heroTrailerStartUnmuted = false
        showCatalogType = true
        hideUnreleasedContent = false
        _uiState.value = HomeCatalogSettingsUiState()
    }

    fun syncCatalogs(addons: List<ManagedAddon>) {
        ensureLoaded()
        val collections = CollectionRepository.collections.value
        val syncInput = CatalogSyncInput(addons, collections, Locale.current.toLanguageTag(), ServerRepository.uiState.value.revision)
        if (lastCatalogSync == syncInput) return
        definitions = buildHomeCatalogDefinitions(addons)
        collectionDefinitions = buildCollectionDefinitions(collections)
        lastCatalogSync = syncInput
        lastCollectionSync = lastCollectionSync?.takeIf {
            it.first == collections && it.second == syncInput.locale
        }
        if (definitions.isEmpty() && collectionDefinitions.isEmpty()) {
            publish()
            return
        }
        normalizePreferences()
        publish()
        persist()
    }

    fun syncCollections(collections: List<Collection>) {
        ensureLoaded()
        val syncInput = collections to Locale.current.toLanguageTag()
        if (lastCollectionSync == syncInput) return
        collectionDefinitions = buildCollectionDefinitions(collections)
        lastCatalogSync = lastCatalogSync?.takeIf {
            it.collections == collections && it.locale == syncInput.second
        }
        lastCollectionSync = syncInput
        normalizePreferences()
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
    }

    internal fun snapshot(): HomeCatalogSettingsSnapshot {
        ensureLoaded()
        return HomeCatalogSettingsSnapshot(
            heroEnabled = heroEnabled,
            heroStyle = heroStyle,
            showCatalogType = showCatalogType,
            hideUnreleasedContent = hideUnreleasedContent,
            preferences = preferences.mapValues { (_, value) ->
                HomeCatalogPreference(
                    customTitle = value.customTitle,
                    enabled = value.enabled,
                    heroSourceEnabled = value.heroSourceEnabled,
                    order = value.order,
                )
            },
        )
    }

    fun setHeroEnabled(enabled: Boolean) {
        ensureLoaded()
        heroEnabled = enabled
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
    }

    internal fun setHeroStyle(style: HomeHeroStyle) {
        ensureLoaded()
        if (heroStyle == style) return
        heroStyle = style
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun setHeroTrailerPlaybackEnabled(enabled: Boolean) {
        ensureLoaded()
        if (heroTrailerPlaybackEnabled == enabled) return
        heroTrailerPlaybackEnabled = enabled
        publish()
        persist()
    }

    /**
     * How long the hero waits, after an item becomes the active page, before its trailer starts.
     * Clamped to [MIN_HERO_TRAILER_START_DELAY_SECONDS]..[MAX_HERO_TRAILER_START_DELAY_SECONDS].
     */
    fun setHeroTrailerStartUnmuted(enabled: Boolean) {
        ensureLoaded()
        if (heroTrailerStartUnmuted == enabled) return
        heroTrailerStartUnmuted = enabled
        publish()
        persist()
    }

    fun setHeroTrailerStartDelaySeconds(seconds: Int) {
        ensureLoaded()
        val clamped = seconds.coerceIn(
            MIN_HERO_TRAILER_START_DELAY_SECONDS,
            MAX_HERO_TRAILER_START_DELAY_SECONDS,
        )
        if (heroTrailerStartDelaySeconds == clamped) return
        heroTrailerStartDelaySeconds = clamped
        publish()
        persist()
    }

    fun setShowCatalogType(enabled: Boolean) {
        ensureLoaded()
        if (showCatalogType == enabled) return
        showCatalogType = enabled
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun setHideUnreleasedContent(enabled: Boolean) {
        ensureLoaded()
        if (hideUnreleasedContent == enabled) return
        hideUnreleasedContent = enabled
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun setHeroSourceEnabled(key: String, enabled: Boolean) {
        filling = false
        updatePreference(key, pushRemote = false) { preference ->
            if (!enabled) {
                preference.copy(heroSourceEnabled = false)
            } else if (selectedHeroSourceCount(excludingKey = key) >= HERO_SOURCE_SELECTION_LIMIT) {
                preference
            } else {
                preference.copy(heroSourceEnabled = true)
            }
        }
    }

    /** One place up or down among the rows that are really on show. */
    fun moveVisible(key: String, direction: Int) {
        ensureLoaded()
        val keys = allOrderedKeys()
        val from = keys.indexOf(key)
        if (from < 0) return
        val steps = if (direction < 0) (from - 1 downTo 0) else (from + 1..keys.lastIndex)
        val to = steps.firstOrNull { preferences[keys[it]]?.enabled != false } ?: return
        moveByIndex(from, to)
    }

    fun moveToTop(key: String) {
        ensureLoaded()
        val keys = allOrderedKeys()
        val pinned = collectionDefinitions.filter { it.isPinnedToTop }.mapTo(mutableSetOf()) { it.key }
        moveByIndex(keys.indexOf(key), keys.indexOfFirst { it !in pinned })
    }

    /** Works before the rows of a new source are known, so they never flash up on the start page. */
    fun setRowsShown(rows: Map<String, Boolean>) {
        ensureLoaded()
        var nextOrder = (preferences.values.maxOfOrNull { it.order } ?: -1) + 1
        preferences = preferences + rows.map { (key, shown) ->
            key to (preferences[key]?.copy(enabled = shown)
                ?: StoredHomeCatalogPreference(key = key, enabled = shown, heroSourceEnabled = false, order = nextOrder++))
        }
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun setEnabled(key: String, enabled: Boolean) {
        updatePreference(key) { preference ->
            preference.copy(enabled = enabled)
        }
    }

    fun setCustomTitle(key: String, title: String) {
        updatePreference(key) { preference ->
            preference.copy(customTitle = title)
        }
    }

    fun resetToDefaults() {
        ensureLoaded()
        heroEnabled = true
        heroStyle = HomeHeroStyle.FULL_BLEED
        heroTrailerPlaybackEnabled = false
        heroTrailerStartDelaySeconds = DEFAULT_HERO_TRAILER_START_DELAY_SECONDS
        heroTrailerStartUnmuted = false
        showCatalogType = true
        hideUnreleasedContent = false
        preferences = emptyMap()
        normalizePreferences()
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun moveUp(key: String) {
        move(key = key, direction = -1)
    }

    fun moveDown(key: String) {
        move(key = key, direction = 1)
    }

    fun moveByIndex(fromIndex: Int, toIndex: Int) {
        ensureLoaded()
        val allKeys = allOrderedKeys()
        if (allKeys.isEmpty()) return
        if (fromIndex !in allKeys.indices || toIndex !in allKeys.indices) return
        if (fromIndex == toIndex) return
        val orderedKeys = allKeys.toMutableList()
        orderedKeys.add(toIndex, orderedKeys.removeAt(fromIndex))
        val updatedPreferences = preferences.toMutableMap()
        orderedKeys.forEachIndexed { index, itemKey ->
            val current = updatedPreferences[itemKey] ?: return@forEachIndexed
            updatedPreferences[itemKey] = current.copy(order = index)
        }
        preferences = updatedPreferences
        enforcePinnedCollectionsAtTop()
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    private fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true

        val payload = HomeCatalogSettingsStorage.loadPayload().orEmpty().trim()
        if (payload.isEmpty()) return

        val parsedPayload = runCatching {
            json.decodeFromString<StoredHomeCatalogSettingsPayload>(payload)
        }.getOrNull()

        if (parsedPayload != null) {
            heroEnabled = parsedPayload.heroEnabled
            filling = !parsedPayload.heroFilled
            heroStyle = HomeHeroStyle.fromStorageValue(parsedPayload.heroStyle)
            heroTrailerPlaybackEnabled = parsedPayload.heroTrailerPlaybackEnabled
            heroTrailerStartDelaySeconds = parsedPayload.heroTrailerStartDelaySeconds.coerceIn(
                MIN_HERO_TRAILER_START_DELAY_SECONDS,
                MAX_HERO_TRAILER_START_DELAY_SECONDS,
            )
            heroTrailerStartUnmuted = parsedPayload.heroTrailerStartUnmuted
            showCatalogType = parsedPayload.showCatalogType
            hideUnreleasedContent = parsedPayload.hideUnreleasedContent
            preferences = parsedPayload.items.associateBy { it.key }
            removed = parsedPayload.removed
            publish()
            return
        }

        val legacyItems = runCatching {
            json.decodeFromString<List<StoredHomeCatalogPreference>>(payload)
        }.getOrDefault(emptyList())

        preferences = legacyItems.associateBy { it.key }
        publish()
    }

    private fun normalizePreferences() {
        val current = preferences
        data class UnifiedEntry(val key: String, val isCollection: Boolean)
        val catalogEntries = definitions.map { UnifiedEntry(it.key, false) }
        val collectionEntries = collectionDefinitions.map { UnifiedEntry(it.key, true) }
        val allEntries = catalogEntries + collectionEntries
        val knownKeys = allEntries.mapTo(linkedSetOf(), UnifiedEntry::key)
        var nextOrder = (current.values.maxOfOrNull(StoredHomeCatalogPreference::order) ?: -1) + 1

        val orderedEntries = allEntries.mapIndexed { defaultIndex, entry ->
            Triple(
                entry,
                current[entry.key]?.order ?: (nextOrder + defaultIndex),
                defaultIndex,
            )
        }.sortedWith(
            compareBy<Triple<UnifiedEntry, Int, Int>>(
                { it.second },
                { it.third },
            ),
        ).map { it.first }

        val normalized = current
            .filterKeys { it !in knownKeys }
            .toMutableMap()
        val channelKeys = definitions.filter { isChannelType(it.type) }.mapTo(mutableSetOf()) { it.key }
        var enabledHeroSourceCount = 0
        orderedEntries.forEach { entry ->
            val stored = current[entry.key]
            val heroSourceEnabled = if (entry.isCollection) {
                false
            } else {
                val wanted = stored?.heroSourceEnabled ?: (entry.key !in channelKeys)
                (wanted || (filling && entry.key !in channelKeys && stored?.enabled != false && others(current, entry.key, knownKeys) < HERO_SOURCE_SELECTION_LIMIT - enabledHeroSourceCount)) &&
                    enabledHeroSourceCount < HERO_SOURCE_SELECTION_LIMIT
            }
            if (heroSourceEnabled) {
                enabledHeroSourceCount += 1
            }
            normalized[entry.key] = StoredHomeCatalogPreference(
                key = entry.key,
                customTitle = stored?.customTitle.orEmpty(),
                // New TV channels stay in Live TV until somebody wants them on the start page.
                enabled = stored?.enabled ?: (entry.key !in channelKeys),
                heroSourceEnabled = heroSourceEnabled,
                order = stored?.order ?: nextOrder++,
            )
        }
        preferences = normalized.toMap()
        enforcePinnedCollectionsAtTop()
    }

    /** Catalogs further down that are chosen already and keep their place. */
    private fun others(current: Map<String, StoredHomeCatalogPreference>, after: String, known: Set<String>): Int {
        val order = current[after]?.order ?: return 0
        return current.values.count { it.heroSourceEnabled && it.order > order && it.key in known }
    }

    private fun publish() {
        val collectionMap = collectionDefinitions.associateBy { it.key }
        val catalogItems = definitions
            .map { definition ->
                val preference = preferences[definition.key]
                HomeCatalogSettingsItem(
                    key = definition.key,
                    defaultTitle = definition.defaultTitle,
                    addonName = definition.addonName,
                    customTitle = preference?.customTitle.orEmpty(),
                    enabled = preference?.enabled ?: true,
                    heroSourceEnabled = preference?.heroSourceEnabled ?: true,
                    order = preference?.order ?: 0,
                )
            }

        val collectionItems = collectionDefinitions.map { colDef ->
            val preference = preferences[colDef.key]
            HomeCatalogSettingsItem(
                key = colDef.key,
                defaultTitle = colDef.title,
                addonName = colDef.subtitle,
                customTitle = preference?.customTitle.orEmpty(),
                enabled = preference?.enabled ?: true,
                heroSourceEnabled = false,
                order = preference?.order ?: 0,
                isCollection = true,
                collectionId = colDef.collectionId,
                isPinnedToTop = colDef.isPinnedToTop,
            )
        }

        val items = (catalogItems + collectionItems)
            .sortedBy { it.order }

        _uiState.value = HomeCatalogSettingsUiState(
            removed = removed,
            heroEnabled = heroEnabled,
            heroStyle = heroStyle,
            heroTrailerPlaybackEnabled = heroTrailerPlaybackEnabled,
            heroTrailerStartDelaySeconds = heroTrailerStartDelaySeconds,
            heroTrailerStartUnmuted = heroTrailerStartUnmuted,
            showCatalogType = showCatalogType,
            hideUnreleasedContent = hideUnreleasedContent,
            items = items,
        )
    }

    private fun persist() {
        HomeCatalogSettingsStorage.savePayload(
            json.encodeToString(
                StoredHomeCatalogSettingsPayload(
                    heroEnabled = heroEnabled,
                    heroStyle = heroStyle.storageValue,
                    heroTrailerPlaybackEnabled = heroTrailerPlaybackEnabled,
                    heroTrailerStartDelaySeconds = heroTrailerStartDelaySeconds,
                    heroTrailerStartUnmuted = heroTrailerStartUnmuted,
                    showCatalogType = showCatalogType,
                    hideUnreleasedContent = hideUnreleasedContent,
                    removed = removed,
                    heroFilled = true,
                items = preferences.values.sortedBy { it.order },
                ),
            ),
        )
    }

    private fun updatePreference(
        key: String,
        pushRemote: Boolean = true,
        transform: (StoredHomeCatalogPreference) -> StoredHomeCatalogPreference,
    ) {
        ensureLoaded()
        val current = preferences[key] ?: defaultPreferenceForMissingKey(key) ?: return
        val updated = transform(current)
        if (updated == current) return
        preferences = preferences + (key to updated)
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        if (pushRemote) {
            HomeCatalogSettingsSyncService.triggerPush()
        }
    }

    private fun selectedHeroSourceCount(excludingKey: String? = null): Int {
        val catalogKeys = definitions.mapTo(mutableSetOf()) { it.key }
        return preferences.count { (itemKey, preference) ->
            itemKey != excludingKey && itemKey in catalogKeys && preference.heroSourceEnabled
        }
    }

    private fun move(
        key: String,
        direction: Int,
    ) {
        ensureLoaded()
        val orderedKeys = allOrderedKeys().toMutableList()
        if (orderedKeys.isEmpty()) return

        val currentIndex = orderedKeys.indexOf(key)
        if (currentIndex == -1) return

        val targetIndex = currentIndex + direction
        if (targetIndex !in orderedKeys.indices) return

        val movingKey = orderedKeys.removeAt(currentIndex)
        orderedKeys.add(targetIndex, movingKey)

        val updatedPreferences = preferences.toMutableMap()
        orderedKeys.forEachIndexed { index, itemKey ->
            val current = updatedPreferences[itemKey] ?: return@forEachIndexed
            updatedPreferences[itemKey] = current.copy(order = index)
        }
        preferences = updatedPreferences
        enforcePinnedCollectionsAtTop()

        publish()
        persist()
        HomeRepository.applyCurrentSettings()
        HomeCatalogSettingsSyncService.triggerPush()
    }

    fun exportToSyncPayload(): SyncHomeCatalogPayload {
        ensureLoaded()
        val catalogDefinitionsByKey = definitions.associateBy { it.key }
        val collectionDefinitionsByKey = collectionDefinitions.associateBy { it.key }
        val items = preferences.values.filterNot { ServerCatalog.isServerKey(it.key) }.sortedBy { it.order }.map { pref ->
            val catalogDefinition = catalogDefinitionsByKey[pref.key]
            val collectionDefinition = collectionDefinitionsByKey[pref.key]
            val isCollection = collectionDefinition != null || pref.key.startsWith("collection_")
            if (isCollection) {
                SyncCatalogItem(
                    addonId = "",
                    type = "",
                    catalogId = "",
                    enabled = pref.enabled,
                    order = pref.order,
                    customTitle = pref.customTitle,
                    isCollection = true,
                    collectionId = collectionDefinition?.collectionId ?: pref.key.removePrefix("collection_"),
                    key = pref.key,
                )
            } else {
                val legacyParts = pref.key.split(':', limit = 3)
                SyncCatalogItem(
                    addonId = catalogDefinition?.addonIdForSync() ?: legacyParts.getOrElse(0) { "" },
                    type = catalogDefinition?.type ?: legacyParts.getOrElse(1) { "" },
                    catalogId = catalogDefinition?.catalogId ?: legacyParts.getOrElse(2) { "" },
                    enabled = pref.enabled,
                    order = pref.order,
                    customTitle = pref.customTitle,
                    isCollection = false,
                    key = pref.key,
                )
            }
        }
        return SyncHomeCatalogPayload(
            showCatalogType = showCatalogType,
            hideUnreleasedContent = hideUnreleasedContent,
            items = items,
        )
    }

    fun applyFromRemote(payload: SyncHomeCatalogPayload) {
        ensureLoaded()
        showCatalogType = payload.showCatalogType
        hideUnreleasedContent = payload.hideUnreleasedContent
        if (payload.items.isNotEmpty()) {
            val existingHeroState = preferences.mapValues { it.value.heroSourceEnabled }
            val remotePreferences = payload.items.associate { item ->
                val key = item.preferenceKey()
                key to StoredHomeCatalogPreference(
                    key = key,
                    customTitle = item.customTitle,
                    enabled = item.enabled,
                    heroSourceEnabled = existingHeroState[key] ?: true,
                    order = item.order,
                )
            }
            val remoteKeys = remotePreferences.keys
            val knownKeys = knownPreferenceKeys()
            val preservedPreferences = preferences.filterKeys { key ->
                key !in remoteKeys && (key in knownKeys || key.requiresExplicitSyncKey())
            }
            preferences = preservedPreferences + remotePreferences
            normalizePreferences()
        }
        hasLoaded = true
        publish()
        persist()
        HomeRepository.applyCurrentSettings()
    }

    private fun allOrderedKeys(): List<String> {
        val catalogKeys = definitions.map { it.key }
        val collectionKeys = collectionDefinitions.map { it.key }
        return (catalogKeys + collectionKeys)
            .sortedBy { key -> preferences[key]?.order ?: Int.MAX_VALUE }
    }

    private fun enforcePinnedCollectionsAtTop() {
        val orderedKeys = allOrderedKeys()
        if (orderedKeys.isEmpty()) return

        val pinnedCollectionKeys = collectionDefinitions
            .asSequence()
            .filter { it.isPinnedToTop }
            .map { it.key }
            .toSet()
        if (pinnedCollectionKeys.isEmpty()) return

        val pinnedKeys = orderedKeys.filter { it in pinnedCollectionKeys }
        if (pinnedKeys.isEmpty()) return

        val nonPinnedKeys = orderedKeys.filterNot { it in pinnedCollectionKeys }
        val reorderedKeys = pinnedKeys + nonPinnedKeys
        if (reorderedKeys == orderedKeys) return

        val updatedPreferences = preferences.toMutableMap()
        reorderedKeys.forEachIndexed { index, itemKey ->
            val current = updatedPreferences[itemKey] ?: return@forEachIndexed
            updatedPreferences[itemKey] = current.copy(order = index)
        }
        preferences = updatedPreferences
    }

    private fun defaultPreferenceForMissingKey(key: String): StoredHomeCatalogPreference? {
        val isCollection = collectionDefinitions.any { it.key == key }
        val isCatalog = definitions.any { it.key == key }
        if (!isCollection && !isCatalog) return null

        return StoredHomeCatalogPreference(
            key = key,
            enabled = true,
            heroSourceEnabled = isCatalog &&
                selectedHeroSourceCount(excludingKey = key) < HERO_SOURCE_SELECTION_LIMIT,
            order = _uiState.value.items.firstOrNull { it.key == key }?.order
                ?: ((preferences.values.maxOfOrNull { it.order } ?: -1) + 1),
        )
    }

    private fun knownPreferenceKeys(): Set<String> =
        definitions.mapTo(mutableSetOf()) { it.key }.also { keys ->
            keys.addAll(collectionDefinitions.map { it.key })
        }

    private fun HomeCatalogDefinition.addonIdForSync(): String {
        val suffix = ":$type:$catalogId"
        return key.removeSuffix(suffix)
    }

    private fun SyncCatalogItem.preferenceKey(): String =
        key.ifBlank {
            if (isCollection) {
                "collection_$collectionId"
            } else {
                "$addonId:$type:$catalogId"
            }
        }

    private fun String.requiresExplicitSyncKey(): Boolean =
        !startsWith("collection_") && count { it == ':' } > 2
}

internal data class CollectionCatalogDefinition(
    val key: String,
    val collectionId: String,
    val title: String,
    val subtitle: String,
    val isPinnedToTop: Boolean,
)

internal fun visibleCollectionsWithUniqueIds(collections: List<Collection>): List<Collection> =
    collections
        .filter { collection -> collection.folders.isNotEmpty() }
        .distinctBy(Collection::id)

internal fun buildCollectionDefinitions(collections: List<Collection>): List<CollectionCatalogDefinition> =
    visibleCollectionsWithUniqueIds(collections).map { collection ->
        CollectionCatalogDefinition(
            key = "collection_${collection.id}",
            collectionId = collection.id,
            title = collection.title,
            subtitle = runBlocking { getString(Res.string.collections_folder_count, collection.folders.size) },
            isPinnedToTop = collection.pinToTop,
        )
    }

private data class CatalogSyncInput(
    val addons: List<ManagedAddon>,
    val collections: List<Collection>,
    val locale: String,
    val serverRevision: Int,
)
