package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.domain.model.catalogTypeKey
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.stableKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun HomeViewModel.catalogKey(addonId: String, type: String, catalogId: String): String {
    return catalogRowLegacyKey(addonId, type, catalogId)
}

internal fun HomeViewModel.buildHomeCatalogLoadSignature(addons: List<Addon>): String {
    val addonCatalogSignature = addons
        .flatMap { addon ->
            addon.catalogs.map { catalog ->
                val extraSignature = catalog.extra.joinToString(";") { extra ->
                    listOf(
                        extra.name,
                        extra.isRequired.toString(),
                        extra.options.orEmpty().joinToString("|"),
                        extra.defaultValue.orEmpty(),
                        extra.optionsLimit?.toString().orEmpty()
                    ).joinToString(":")
                }
                listOf(
                    addon.id,
                    addon.baseUrl,
                    addon.version,
                    addon.configVersion?.toString().orEmpty(),
                    addon.manifestLanguage.orEmpty(),
                    addon.rawTypes.joinToString("|"),
                    addon.resources.joinToString("|") { resource ->
                        listOf(
                            resource.name,
                            resource.types.joinToString("/"),
                            resource.idPrefixes.orEmpty().joinToString("/")
                        ).joinToString(":")
                    },
                    addon.idPrefixes.joinToString("|"),
                    catalog.apiType,
                    catalog.id,
                    catalog.name,
                    catalog.showInHome.toString(),
                    catalog.hasExplicitShowInHome.toString(),
                    catalog.pageSize?.toString().orEmpty(),
                    catalog.extraSupported.joinToString("|"),
                    catalog.extraRequired.joinToString("|"),
                    extraSignature
                ).joinToString("|")
            }
        }
        .sorted()
        .joinToString(separator = ",")
    val disabledSignature = disabledHomeCatalogKeys
        .asSequence()
        .sorted()
        .joinToString(separator = ",")
    return "$addonCatalogSignature::$disabledSignature"
}

internal fun HomeViewModel.registerCatalogLoadJob(job: Job) {
    synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.add(job)
    }
    job.invokeOnCompletion {
        synchronized(activeCatalogLoadJobs) {
            activeCatalogLoadJobs.remove(job)
        }
    }
}

internal fun HomeViewModel.cancelInFlightCatalogLoads() {
    val jobsToCancel = synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.toList().also { activeCatalogLoadJobs.clear() }
    }
    jobsToCancel.forEach { it.cancel() }
    // Canceled jobs release their own token in finally; clearing now also drops any
    // owner recorded by a job that has not unwound yet, so stale keys cannot block sweeps.
    catalogLoadInFlightOwners.clear()
}

internal fun HomeViewModel.cancelCatalogMaintenanceJobs() {
    catalogSweepJob?.cancel()
    catalogSweepJob = null
    catalogSweepGeneration = -1L
    synchronized(catalogFailureLock) {
        failedCatalogRetryJob?.cancel()
        failedCatalogRetryJob = null
        failedCatalogRetryGeneration = -1L
        failedCatalogStates.clear()
        failedCatalogKeys.clear()
    }
}

internal fun HomeViewModel.clearFailedCatalogKeys() {
    synchronized(catalogFailureLock) {
        failedCatalogStates.clear()
        failedCatalogKeys.clear()
    }
}

/** Per-key retry state: attempt count and when the next retry is due. */
internal data class FailedCatalogState(
    val generation: Long,
    val failures: Int,
    val nextDueAtMs: Long,
    val inFlightToken: Long = 0L
)

private fun HomeViewModel.catalogDescriptorFor(key: String): Pair<Addon, CatalogDescriptor>? =
    addonsCache.firstNotNullOfOrNull { addon ->
        addon.catalogs.firstOrNull { catalog ->
            catalogKey(addon.id, catalog.apiType, catalog.id) == key
        }?.let { catalog -> addon to catalog }
    }

private fun HomeViewModel.isCatalogObsolete(key: String): Boolean =
    addonsCache.isNotEmpty() && catalogDescriptorFor(key) == null

/** Removes entries for old generations and catalogs no longer present. Caller holds lock. */
private fun HomeViewModel.pruneFailedCatalogStatesLocked(generation: Long) {
    val iterator = failedCatalogStates.entries.iterator()
    while (iterator.hasNext()) {
        val (key, state) = iterator.next()
        if (state.generation != generation || isCatalogObsolete(key)) {
            iterator.remove()
            if (state.generation == catalogLoadGeneration) failedCatalogKeys.remove(key)
        }
    }
    // Keep the mirror honest for callers/tests that inspect it.
    failedCatalogKeys.retainAll(failedCatalogStates.keys)
}

internal fun HomeViewModel.markCatalogLoadFailed(key: String, generation: Long = catalogLoadGeneration) {
    val schedule: Boolean
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return
        pruneFailedCatalogStatesLocked(generation)
        if (isCatalogObsolete(key)) return
        val previous = failedCatalogStates[key]?.takeIf { it.generation == generation }
        val failures = (previous?.failures ?: 0) + 1
        val due = failedCatalogRetryClock() + failedCatalogRetryDelayMs(failures - 1)
        failedCatalogStates[key] = FailedCatalogState(generation, failures, due)
        failedCatalogKeys += key
        schedule = true
    }
    if (schedule) rescheduleFailedCatalogRetryScheduler()
}

internal fun HomeViewModel.clearCatalogLoadFailure(key: String, generation: Long = catalogLoadGeneration) {
    val schedule: Boolean
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return
        val removed = failedCatalogStates.remove(key) != null
        failedCatalogKeys.remove(key)
        schedule = removed
    }
    if (schedule) rescheduleFailedCatalogRetryScheduler()
}

/** Clears all failed keys for [generation] and returns them (legacy helper). */
internal fun HomeViewModel.drainFailedCatalogKeys(generation: Long): List<String> =
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return@synchronized emptyList()
        val keys = failedCatalogStates.keys.filterTo(ArrayList()) { failedCatalogStates.getValue(it).generation == generation }
        failedCatalogStates.clear()
        failedCatalogKeys.clear()
        keys
    }

/**
 * Schedules one retry loop for the earliest due key. Any state change cancels/replaces the
 * previous loop so it always wakes at the true earliest deadline.
 */
internal fun HomeViewModel.rescheduleFailedCatalogRetryScheduler() {
    val generation = catalogLoadGeneration
    var jobToStart: Job? = null
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return
        pruneFailedCatalogStatesLocked(generation)
        val previous = failedCatalogRetryJob
        failedCatalogRetryJob = null
        if (previous != null) previous.cancel()
        val ready = failedCatalogStates.any {
            it.value.generation == generation && it.value.inFlightToken == 0L
        }
        val inFlight = failedCatalogStates.any {
            it.value.generation == generation && it.value.inFlightToken != 0L
        }
        failedCatalogRetryGeneration = if (ready || inFlight) generation else -1L
        if (!ready) return
        lateinit var job: Job
        job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            failedCatalogRetryScheduler(generation, job)
        }
        failedCatalogRetryJob = job
        jobToStart = job
    }
    jobToStart?.start()
}

/** Kept for callers/tests: ensures the single scheduler is running for current failures. */
internal fun HomeViewModel.scheduleFailedCatalogRetryPipeline() {
    rescheduleFailedCatalogRetryScheduler()
}

private suspend fun HomeViewModel.failedCatalogRetryScheduler(generation: Long, job: Job) {
    var waitingOnExternalLoad = false
    try {
        while (true) {
            var waitMs = -1L
            val due = ArrayList<Pair<String, Long>>()
            synchronized(catalogFailureLock) {
                if (generation != catalogLoadGeneration) return
                pruneFailedCatalogStatesLocked(generation)
                val ready = failedCatalogStates.entries.filter {
                    it.value.generation == generation && it.value.inFlightToken == 0L
                }
                if (ready.isEmpty()) return
                val now = failedCatalogRetryClock()
                val earliest = ready.minOf { it.value.nextDueAtMs }
                if (earliest > now) {
                    waitMs = earliest - now
                    return@synchronized
                }
                val candidates = ready.filter { it.value.nextDueAtMs <= now }
                for ((key, state) in candidates) {
                    if (key in catalogLoadInFlightKeys) continue
                    val token = catalogRetryTokenSequence.incrementAndGet()
                    failedCatalogStates[key] = state.copy(inFlightToken = token)
                    due += key to token
                }
                // Due keys currently loading elsewhere will report success/failure, which
                // reschedules this loop; don't spin while waiting for them.
                if (due.isEmpty()) {
                    waitingOnExternalLoad = true
                    return
                }
            }
            if (waitMs > 0) {
                kotlinx.coroutines.delay(waitMs)
                continue
            }
            if (due.isEmpty()) return
            for ((key, token) in due) launchFailedCatalogRetry(generation, key, token)
        }
    } finally {
        var reschedule = false
        synchronized(catalogFailureLock) {
            val wasCurrent = failedCatalogRetryJob === job
            if (wasCurrent) failedCatalogRetryJob = null
            reschedule = wasCurrent && !waitingOnExternalLoad && generation == catalogLoadGeneration &&
                failedCatalogStates.any { it.value.generation == generation && it.value.inFlightToken == 0L }
        }
        if (reschedule) rescheduleFailedCatalogRetryScheduler()
    }
}

private fun HomeViewModel.removeFailedCatalogKey(key: String, generation: Long, token: Long = 0L) {
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return
        val state = failedCatalogStates[key] ?: return
        if (state.generation != generation) return
        if (token != 0L && state.inFlightToken != token) return
        failedCatalogStates.remove(key)
        failedCatalogKeys.remove(key)
    }
}

private fun HomeViewModel.launchFailedCatalogRetry(generation: Long, key: String, token: Long) {
    if (generation != catalogLoadGeneration) return
    val pair = catalogDescriptorFor(key)
    if (pair == null) {
        // The catalog disappeared (or input tests provided none); remove the obsolete key
        // rather than retrying forever.
        removeFailedCatalogKey(key, generation, token)
        return
    }
    pendingCatalogLoads += 1
    loadCatalogPipeline(pair.first, pair.second, generation, retryToken = token)
}

/**
 * Called when a retry-owned load ends without recording success/failure (cancellation, stale
 * ownership): does not count as a failure and releases the in-flight mark so the key retries.
 */
internal fun HomeViewModel.finishCatalogRetryAttempt(
    key: String,
    generation: Long,
    token: Long,
    handled: Boolean
) {
    var reschedule = false
    synchronized(catalogFailureLock) {
        if (generation != catalogLoadGeneration) return
        val state = failedCatalogStates[key]
        if (state == null || state.generation != generation || state.inFlightToken != token) return
        if (handled) return
        // Cancelled/skipped: not a failure; keep backoff count, retry as soon as possible.
        failedCatalogStates[key] = state.copy(
            inFlightToken = 0L,
            nextDueAtMs = minOf(state.nextDueAtMs, failedCatalogRetryClock())
        )
        reschedule = true
    }
    if (reschedule) rescheduleFailedCatalogRetryScheduler()
}

/** Marks this retry attempt as finished (success/failure already updated state). */
internal fun HomeViewModel.completeCatalogRetryAttempt(generation: Long, key: String, token: Long) {
    // Success removes the key; failure rewrites it with inFlightToken = 0. If a different
    // attempt owns it, leave that state untouched.
    synchronized(catalogFailureLock) {
        val state = failedCatalogStates[key]
        if (state != null && state.generation == generation && state.inFlightToken == token) {
            failedCatalogStates[key] = state.copy(inFlightToken = 0L)
        }
    }
}

internal fun HomeViewModel.resetCatalogPipelineStateForProfileSwitch() {
    catalogLoadGeneration += 1
    resetRowWork()
    cancelCatalogMaintenanceJobs()
    cancelInFlightCatalogLoads()
    discardOpeningCatalogLoad()
    clearFailedCatalogKeys()
    pendingCatalogLoads = 0
    catalogsLoadInProgress = false
    activeCatalogLoadSignature = null
    lastHomeCatalogRefreshAtMs = 0L
    hasRenderedFirstCatalog = false
    catalogLastFetchedAtMs.clear()
    posterStatusReconcileJob?.cancel()
    posterStatusReconcileJob = null
    reconcilePosterStatusObserversPipeline(emptyList())
    _fullCatalogRows.value = emptyList()
    synchronized(catalogStateLock) {
        catalogOrder.clear()
    }
    clearCatalogData()
    curioCatalogFeed.publish(emptyList())
    _uiState.update {
        it.copy(
            catalogRows = emptyList(),
            heroItems = emptyList(),
            homeRows = emptyList(),
            gridItems = emptyList(),
            isLoading = true,
            error = null
        )
    }
}

/**
 * Reloads the new profile's catalogs after an explicit profile switch. If the profile-scoped
 * addon flow publishes a different list, that emission wins and this waits for it; when two
 * profiles share the same addons the flow stays silent, so fall back to the cached list.
 */
internal fun HomeViewModel.reloadCatalogsAfterProfileSwitch(expectedProfileId: Int) {
    val generationAtSwitch = catalogLoadGeneration
    viewModelScope.launch {
        val switchedAddons = withTimeoutOrNull(500L) {
            addonRepository.getInstalledAddons().drop(1).first()
        }
        if (catalogLoadGeneration != generationAtSwitch ||
            profileManager.activeProfileId.value != expectedProfileId
        ) {
            return@launch
        }
        val addons = switchedAddons ?: addonsCache
        if (switchedAddons != null) addonsCache = addons
        loadAllCatalogsPipeline(addons, forceReload = true)
    }
}

private fun HomeViewModel.reindexCatalogRow(
    key: String,
    previousRow: CatalogRow?,
    updatedRow: CatalogRow?
) {
    previousRow?.items?.forEach { item ->
        val keys = catalogItemKeyIndex[item.id] ?: return@forEach
        keys.remove(key)
        if (keys.isEmpty()) {
            catalogItemKeyIndex.remove(item.id)
        }
    }

    updatedRow?.items?.forEach { item ->
        catalogItemKeyIndex.getOrPut(item.id) { LinkedHashSet() }.add(key)
    }
}

internal fun HomeViewModel.hasAnyCatalogRows(): Boolean = synchronized(catalogStateLock) {
    catalogsMap.isNotEmpty()
}

internal fun HomeViewModel.isCatalogOrderEmpty(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isEmpty()
}

internal fun HomeViewModel.hasCatalogOrderEntries(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isNotEmpty()
}

internal fun HomeViewModel.readCatalogRow(key: String): CatalogRow? = synchronized(catalogStateLock) {
    catalogsMap[key]
}

internal fun HomeViewModel.replaceCatalogRow(key: String, row: CatalogRow) {
    synchronized(catalogStateLock) {
        val previousRow = catalogsMap[key]
        val previousById = previousRow?.items?.associateBy { it.id }
        val mergedItems = if (previousById != null) {
            row.items.map { newItem ->
                val prev = previousById[newItem.id]
                if (prev?.mdbListRatings != null && newItem.mdbListRatings == null) {
                    newItem.copy(
                        mdbListRatings = prev.mdbListRatings,
                        mdbListRatingOrder = prev.mdbListRatingOrder,
                        imdbRating = prev.mdbListRatings.imdb?.toFloat() ?: newItem.imdbRating
                    )
                } else newItem
            }
        } else row.items
        val mergedRow = if (mergedItems !== row.items) row.copy(items = mergedItems) else row
        if (previousRow == mergedRow) return
        catalogsMap.put(key, mergedRow)
        reindexCatalogRow(key, previousRow, mergedRow)
    }
}

internal inline fun HomeViewModel.updateCatalogRow(
    key: String,
    transform: (CatalogRow) -> CatalogRow
): CatalogRow? {
    return synchronized(catalogStateLock) {
        val currentRow = catalogsMap[key] ?: return@synchronized null
        val updatedRow = transform(currentRow)
        if (updatedRow != currentRow) {
            catalogsMap[key] = updatedRow
            reindexCatalogRow(key, currentRow, updatedRow)
        }
        updatedRow
    }
}

internal fun HomeViewModel.clearCatalogData() {
    synchronized(catalogStateLock) {
        catalogsMap.clear()
        catalogItemKeyIndex.clear()
        truncatedRowCache.clear()
        pendingLazyCatalogs.clear()
        placeholderDescriptors.clear()
    }
    lazyLoadRequestedKeys.clear()
}

internal fun HomeViewModel.removeCatalogRow(key: String) {
    synchronized(catalogStateLock) {
        val previous = catalogsMap.remove(key)
        reindexCatalogRow(key, previous, null)
        truncatedRowCache.remove(key)
    }
}

internal fun HomeViewModel.discardOpeningCatalogLoad() {
    openingCatalogJob?.cancel()
    openingCatalogJob = null
    openingCatalogWriteJob?.cancel()
    openingCatalogWriteJob = null
    openingCatalogLoad?.provisional?.forEach(::removeCatalogRow)
    openingCatalogLoad = null
}

internal fun HomeViewModel.snapshotCatalogKeys(): Set<String> = synchronized(catalogStateLock) {
    catalogsMap.keys.toSet()
}

internal fun HomeViewModel.snapshotCatalogState(): Pair<List<String>, Map<String, CatalogRow>> = synchronized(catalogStateLock) {
    catalogOrder.toList() to catalogsMap.toMap()
}

// A title can be in several rows with different data: prefer the row the user is on.
internal fun HomeViewModel.findCatalogItemById(itemId: String): MetaPreview? = synchronized(catalogStateLock) {
    val rows = catalogItemKeyIndex[itemId]?.toList().orEmpty().mapNotNull { catalogsMap[it] }
    val focusedRow = liveFocusedRowKey?.let { key -> rows.firstOrNull { it.stableKey() == key } }
    (listOfNotNull(focusedRow) + rows).firstNotNullOfOrNull { row ->
        row.items.firstOrNull { it.id == itemId }
    }
}

internal inline fun HomeViewModel.updateIndexedCatalogItem(
    itemId: String,
    transform: (MetaPreview) -> MetaPreview
): Boolean {
    return synchronized(catalogStateLock) {
        val rowKeys = catalogItemKeyIndex[itemId]?.toList().orEmpty()
        var changed = false

        rowKeys.forEach { key ->
            val row = catalogsMap[key] ?: return@forEach
            val itemIndex = row.items.indexOfFirst { it.id == itemId }
            if (itemIndex < 0) return@forEach

            val updatedItem = transform(row.items[itemIndex])
            if (updatedItem == row.items[itemIndex]) return@forEach

            val mutableItems = row.items.toMutableList()
            mutableItems[itemIndex] = updatedItem
            catalogsMap[key] = row.copy(items = mutableItems)
            truncatedRowCache.remove(key)
            changed = true
        }

        changed
    }
}

internal fun HomeViewModel.getTruncatedRowCacheEntry(key: String): HomeViewModel.TruncatedRowCacheEntry? = synchronized(catalogStateLock) {
    truncatedRowCache[key]
}

internal fun HomeViewModel.putTruncatedRowCacheEntry(key: String, entry: HomeViewModel.TruncatedRowCacheEntry) {
    synchronized(catalogStateLock) {
        truncatedRowCache[key] = entry
    }
}

internal fun HomeViewModel.removeTruncatedRowCacheEntry(key: String) {
    synchronized(catalogStateLock) {
        truncatedRowCache.remove(key)
    }
}

internal fun HomeViewModel.rebuildCatalogOrder(addons: List<Addon>) {
    val defaultOrder = buildDefaultCatalogOrder(addons)
    val collectionKeys = collectionsCache.map { "collection_${it.id}" } + liveRowsCache.map { it.first }
    // Curio's mood rows for the moods switched on in Curio settings. They start at the top of the
    // catalogs, under Continue watching, and Reorder Home Catalogs can move them.
    val curioKeys = curioHomePicks?.homeRowKeys?.value.orEmpty()
    val allAvailable = (defaultOrder + collectionKeys + curioKeys).toSet()

    if (followAddonsOrderEnabled) {
        // In follow addons order mode, addon catalogs always stay in manifest order.
        // Collections are positioned based on their relative position in saved order.
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val collectionKeysSet = collectionKeys.toSet()

        if (savedValid.isNotEmpty()) {
            val result = mutableListOf<String>()
            var addonPointer = 0

            for (savedKey in savedValid) {
                if (savedKey in collectionKeysSet) {
                    result.add(savedKey)
                } else {
                    // Addon catalog - advance manifest pointer to include all up to this one
                    val targetIdx = defaultOrder.indexOf(savedKey)
                    if (targetIdx >= 0) {
                        while (addonPointer <= targetIdx) {
                            val ak = defaultOrder[addonPointer]
                            if (ak !in result) {
                                result.add(ak)
                            }
                            addonPointer++
                        }
                    }
                }
            }
            // Append remaining addon keys
            while (addonPointer < defaultOrder.size) {
                val ak = defaultOrder[addonPointer]
                if (ak !in result) {
                    result.add(ak)
                }
                addonPointer++
            }
            // Append any collections not in saved order
            for (ck in collectionKeys) {
                if (ck !in result) {
                    result.add(ck)
                }
            }

            // Curio rows not placed yet go to the top, under Continue watching.
            result.addAll(0, curioKeys.filterNot { it in result })

            // Normalize: push collections that ended up mid-addon-block to the block boundary
            val addonKeyToOwner = buildAddonKeyOwnerMap(addons)
            val normalized = normalizeCollectionBoundaries(result, addonKeyToOwner)

            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(com.nuvio.tv.livetv.home.HomeLiveRow.placeFranchises(normalized, savedValid))
            }
        } else {
            // No saved order - manifest order + collections at end
            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(com.nuvio.tv.livetv.home.HomeLiveRow.placeFranchises(curioKeys + defaultOrder + collectionKeys, emptyList()))
            }
        }
    } else {
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val savedSet = savedValid.toSet()
        val unsavedCatalogs = defaultOrder.filterNot { it in savedSet }
        val unsavedCollections = collectionKeys.filterNot { it in savedSet }
        val unsavedCurio = curioKeys.filterNot { it in savedSet }
        val mergedOrder = unsavedCurio + savedValid + unsavedCatalogs + unsavedCollections

        synchronized(catalogStateLock) {
            catalogOrder.clear()
            catalogOrder.addAll(com.nuvio.tv.livetv.home.HomeLiveRow.placeFranchises(mergedOrder, savedValid))
        }
    }
}

private fun HomeViewModel.buildDefaultCatalogOrder(addons: List<Addon>): List<String> {
    val orderedKeys = mutableListOf<String>()
    addons.forEach { addon ->
        addon.catalogs
            .filterNot {
                !it.shouldShowOnHome() || isCatalogDisabled(
                    addonBaseUrl = addon.baseUrl,
                    addonId = addon.id,
                    type = it.apiType,
                    catalogId = it.id,
                    catalogName = it.name
                )
            }
            .forEach { catalog ->
                val key = catalogKey(
                    addonId = addon.id,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                if (key !in orderedKeys) {
                    orderedKeys.add(key)
                }
            }
    }
    return orderedKeys
}

internal fun HomeViewModel.isCatalogDisabled(
    addonBaseUrl: String,
    addonId: String,
    type: String,
    catalogId: String,
    catalogName: String
): Boolean {
    if (disableCatalogKey(addonBaseUrl, type, catalogId, catalogName) in disabledHomeCatalogKeys) {
        return true
    }
    // Backward compatibility with previously stored keys.
    return catalogKey(addonId, type, catalogId) in disabledHomeCatalogKeys
}

internal fun HomeViewModel.disableCatalogKey(
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): String {
    return "${addonBaseUrl}_${catalogTypeKey(type)}_${catalogId}_${catalogName}"
}

internal fun CatalogDescriptor.shouldShowOnHome(): Boolean {
    if (isSearchOnlyCatalog()) return false
    return !hasExplicitShowInHome || showInHome
}

internal fun MetaPreview.hasHeroArtwork(): Boolean {
    return !background.isNullOrBlank()
}

internal fun HomeViewModel.extractYear(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return Regex("\\b(19|20)\\d{2}\\b").find(releaseInfo)?.value
}

private fun buildAddonKeyOwnerMap(addons: List<Addon>): Map<String, String> {
    val map = mutableMapOf<String, String>()
    addons.forEach { addon ->
        addon.catalogs.forEach { catalog ->
            val key = catalogRowLegacyKey(addon.id, catalog.apiType, catalog.id)
            map[key] = addon.id
        }
    }
    return map
}

private fun normalizeCollectionBoundaries(
    order: List<String>,
    addonKeyToOwner: Map<String, String>
): List<String> {
    val result = order.toMutableList()
    var changed = true
    while (changed) {
        changed = false
        var i = 0
        while (i < result.size) {
            val key = result[i]
            if (!key.startsWith("collection_")) {
                i++
                continue
            }
            val prevOwner = findOwnerBefore(result, i, addonKeyToOwner)
            val nextOwner = findOwnerAfter(result, i, addonKeyToOwner)
            if (prevOwner != null && nextOwner != null && prevOwner == nextOwner) {
                // Collection is mid-block, push to end of this addon block
                result.removeAt(i)
                var insertPos = i
                while (insertPos < result.size &&
                    !result[insertPos].startsWith("collection_") &&
                    addonKeyToOwner[result[insertPos]] == prevOwner
                ) {
                    insertPos++
                }
                result.add(insertPos, key)
                if (insertPos != i) changed = true
                i++
            } else {
                i++
            }
        }
    }
    return result
}

private fun findOwnerBefore(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index - 1 downTo 0) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}

private fun findOwnerAfter(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index + 1 until order.size) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}
