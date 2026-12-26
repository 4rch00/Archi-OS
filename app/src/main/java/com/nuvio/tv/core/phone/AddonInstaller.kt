package com.nuvio.tv.core.phone

import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.screens.home.isChannelType
import com.nuvio.tv.ui.screens.home.shouldShowOnHome
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Adds an add-on without filling the start page with all of its rows. */
@Singleton
class AddonInstaller @Inject constructor(
    private val addonRepository: AddonRepository,
    private val layoutPreferences: LayoutPreferenceDataStore,
    private val homeCatalogSync: HomeCatalogSettingsSyncService,
) {
    /** How many of the add-on's rows are on the start page now, out of how many. */
    data class Rows(val shown: Int, val all: Int)

    suspend fun install(url: String, addon: Addon): Rows {
        val rows = addon.catalogs.filter { it.shouldShowOnHome() }
        val hidden = rowsHiddenForNewSource(rows)
        if (hidden.isNotEmpty()) {
            layoutPreferences.setDisabledHomeCatalogKeys(
                (layoutPreferences.disabledHomeCatalogKeys.first() +
                    hidden.map { homeCatalogKey(addon.id, it.apiType, it.id) }).distinct()
            )
            homeCatalogSync.triggerPush()
        }
        addonRepository.addAddon(url)
        return Rows(rows.size - hidden.size, rows.size)
    }
}

/** A new source puts only its first rows on the start page, and no TV channels. */
internal fun rowsHiddenForNewSource(rows: List<CatalogDescriptor>): List<CatalogDescriptor> {
    val shown = rows.filterNot { isChannelType(it.apiType) }.take(NEW_SOURCE_HOME_ROWS)
    return rows - shown.toSet()
}

private const val NEW_SOURCE_HOME_ROWS = 3
