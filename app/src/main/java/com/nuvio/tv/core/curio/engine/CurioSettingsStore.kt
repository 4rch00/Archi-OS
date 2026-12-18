package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.CurioMood
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioSettingsSource
import com.nuvio.tv.data.local.TraktAuthDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The saved side of the contract: Curio's own switches, kept per profile in [CurioStore]. */
@Singleton
class CurioSettingsStore @Inject constructor(
    private val store: CurioStore,
    private val trakt: TraktAuthDataStore,
    private val trackerRatings: CurioTrackerRatings,
) : CurioSettingsSource {
    override val askAfterWatching: Flow<Boolean> = store.askAfterWatching
    override val traktImport: Flow<Boolean> = store.traktImport
    override val traktExport: Flow<Boolean> = store.traktExport
    override val traktConnected: Flow<Boolean> = trakt.isAuthenticated.distinctUntilChanged()
    override val trackersExport: Flow<Boolean> = store.trackersExport
    override val otherTrackers: Flow<List<String>> = trackerRatings.connectedNames

    override val lastMood: Flow<CurioMoodId> = store.mood.map { mood ->
        CurioMoodId.entries.firstOrNull { it.name == mood.name } ?: CurioMoodId.ForYou
    }

    override suspend fun setAskAfterWatching(on: Boolean) = store.setAskAfterWatching(on)
    override suspend fun setTraktImport(on: Boolean) = store.setTraktImport(on)
    override suspend fun setTraktExport(on: Boolean) = store.setTraktExport(on)
    override suspend fun setTrackersExport(on: Boolean) = store.setTrackersExport(on)

    override suspend fun setLastMood(mood: CurioMoodId) {
        store.setMood(CurioMood.entries.firstOrNull { it.name == mood.name } ?: CurioMood.ForYou)
    }
}
