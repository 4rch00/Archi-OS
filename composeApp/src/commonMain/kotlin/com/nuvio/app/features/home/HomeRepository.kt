package com.nuvio.app.features.home

import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.reapplyCustomPosterUrls
import com.nuvio.app.core.poster.withCustomPosterUrls
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.catalog.mergeCatalogItems
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.catalogRouteKey
import com.nuvio.app.features.collection.findCollectionCatalog
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.trakt.TraktPublicListSourceResolver
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.isDesktop
import kotlin.math.absoluteValue
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

object HomeRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var activeRequestKey: String? = null
    private var currentRequestKey: String? = null
    private var currentDefinitions: List<HomeCatalogDefinition> = emptyList()
    private var cachedSections: Map<String, HomeCatalogSection> = emptyMap()
    private var cachedCollectionHeroItems: List<MetaPreview> = emptyList()
    private var collectionHeroJob: Job? = null
    private var collectionHeroRequestKey: String? = null
    private var lastPublishedCatalogHeroEmpty: Boolean = true
    private var lastErrorMessage: String? = null
    private var loadedAt: Map<String, TimeMark> = emptyMap()

    /** So many rows are fetched and shown; the rest waits until somebody wants it. */
    val rowsWanted = MutableStateFlow(FIRST_HOME_ROWS)
    private var latestAddons: List<ManagedAddon> = emptyList()

    fun showMoreRows() {
        rowsWanted.value += MORE_HOME_ROWS
        activeRequestKey = null
        refresh(latestAddons)
    }

    fun refresh(addons: List<ManagedAddon>, force: Boolean = false) {
        latestAddons = addons
        val activeAddons = addons.enabledAddons()
        val requests = buildHomeCatalogDefinitions(activeAddons)
        currentDefinitions = requests
        val requestCacheKeys = requests.mapTo(mutableSetOf(), HomeCatalogDefinition::cacheKey)
        cachedSections = cachedSections.filterKeys(requestCacheKeys::contains)
        val requestKey = requests.joinToString(separator = "|", transform = HomeCatalogDefinition::cacheKey)
        currentRequestKey = requestKey

        if (!force && activeRequestKey == requestKey && _uiState.value.isLoading) return
        activeRequestKey = requestKey

        if (requests.isEmpty()) {
            activeJob?.cancel()
            activeJob = null
            activeRequestKey = null
            cachedSections = emptyMap()
            lastErrorMessage = null
            publishCurrentState(
                isLoading = false,
                requestKey = requestKey,
            )
            ensureCollectionHeroFallback(
                addons = activeAddons,
                forceRefresh = force,
                refreshSources = true,
                requestKey = requestKey,
            )
            return
        }

        activeJob?.cancel()
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        activeJob = scope.launch {
            val profileId = ProfileRepository.activeProfileId
            val settings = HomeCatalogSettingsRepository.snapshot()
            val ordered = prioritizeDefinitions(definitions = requests, snapshot = settings)
            if (cachedSections.isEmpty() && restoreRemembered(profileId, requests)) {
                publishCurrentState(isLoading = true, requestKey = requestKey)
            }

            // Rows that were loaded a moment ago stay as they are when another add-on answers.
            // Only what is shown is fetched: the first rows, more when asked for, and what the big picture needs.
            val wanted = ordered.withIndex().filter { (place, request) -> place < rowsWanted.value || settings.preferences[request.key]?.heroSourceEnabled == true }.map { it.value }
            val pending = wanted.filter { force || !isFresh(it.cacheKey) }
            val lock = Mutex()
            val changes = MutableStateFlow(0)
            var firstErrorMessage: String? = null

            suspend fun store(request: HomeCatalogDefinition, load: suspend () -> HomeCatalogSection) {
                val result = runCatching { load() }
                (result.exceptionOrNull() as? CancellationException)?.let { throw it }
                lock.withLock {
                    if (activeRequestKey != requestKey) return
                    result.onSuccess { section ->
                        cachedSections = cachedSections + (request.cacheKey to section)
                        loadedAt = loadedAt + (request.cacheKey to TimeSource.Monotonic.markNow())
                    }.onFailure { error ->
                        firstErrorMessage = firstErrorMessage ?: error.message
                        lastErrorMessage = firstErrorMessage
                    }
                }
                changes.update { it + 1 }
            }

            // Every row appears as soon as it is there, a slow add-on holds up nobody else.
            val publisher = launch {
                changes.collect { count ->
                    if (count == 0) return@collect
                    publishCurrentState(isLoading = true, requestKey = requestKey)
                    delay(HOME_PUBLISH_PAUSE_MS)
                }
            }
            val permits = Semaphore(HOME_CATALOG_PARALLEL_REQUESTS)
            coroutineScope {
                pending.forEach { request ->
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        permits.withPermit { store(request) { request.toSection(forceRefresh = force) } }
                    }
                }
            }
            if (isDesktop) {
                // The wide rows of the desktop are filled up afterwards, row by row.
                val morePermits = Semaphore(HOME_MORE_PARALLEL_REQUESTS)
                coroutineScope {
                    pending.forEach { request ->
                        val section = cachedSections[request.cacheKey] ?: return@forEach
                        if (!section.hasMore || request.serverConnectionId != null) return@forEach
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            morePermits.withPermit { store(request) { request.fillUp(section, force) } }
                        }
                    }
                }
            }
            publisher.cancelAndJoin()
            if (activeRequestKey != requestKey) return@launch

            lastErrorMessage = firstErrorMessage
            activeRequestKey = null
            publishCurrentState(
                isLoading = false,
                requestKey = requestKey,
            )
            if (pending.isNotEmpty()) remember(profileId, ordered)
            ensureCollectionHeroFallback(
                addons = activeAddons,
                forceRefresh = force,
                refreshSources = true,
                requestKey = requestKey,
            )
        }
    }

    private fun isFresh(cacheKey: String): Boolean =
        cacheKey in cachedSections && loadedAt[cacheKey]?.let { it.elapsedNow() < HOME_ROW_FRESH } == true

    private fun restoreRemembered(profileId: Int, definitions: List<HomeCatalogDefinition>): Boolean {
        val home = HomeMemory.load(profileId) ?: return false
        val rows = home.rows.associateBy(RememberedRow::key)
        cachedSections = definitions.mapNotNull { definition ->
            val row = rows[definition.key] ?: return@mapNotNull null
            definition.cacheKey to definition.section(row.items, row.availableItemCount, row.hasMore)
        }.toMap()
        if (cachedSections.isEmpty()) return false
        if (home.hero.isNotEmpty()) _uiState.update { it.copy(heroItems = home.hero) }
        return true
    }

    /** The banner for the next start is drawn now: always a new one, and nothing jumps while loading. */
    private fun remember(profileId: Int, ordered: List<HomeCatalogDefinition>) {
        val snapshot = HomeCatalogSettingsRepository.snapshot()
        HomeMemory.save(
            profileId,
            RememberedHome(
                rows = ordered.mapNotNull { definition ->
                    val section = cachedSections[definition.cacheKey]?.takeIf { it.items.isNotEmpty() }
                        ?: return@mapNotNull null
                    RememberedRow(definition.key, section.items, section.availableItemCount, section.hasMore)
                },
                hero = heroPool(snapshot).shuffled().take(HOME_HERO_ITEM_LIMIT),
            ),
        )
    }

    private fun HomeCatalogDefinition.section(
        items: List<MetaPreview>,
        availableItemCount: Int,
        hasMore: Boolean,
    ): HomeCatalogSection = HomeCatalogSection(
        key = key,
        title = defaultTitle,
        subtitle = addonName,
        addonName = addonName,
        target = serverConnectionId?.let { connectionId -> CatalogTarget.Server(connectionId, catalogId, type) }
            ?: CatalogTarget.Addon(
                manifestUrl = manifestUrl,
                contentType = type,
                catalogId = catalogId,
                supportsPagination = supportsPagination,
            ),
        items = items,
        availableItemCount = availableItemCount,
        hasMore = hasMore,
    )

    private fun heroPool(snapshot: HomeCatalogSettingsSnapshot): List<MetaPreview> =
        heroSources(snapshot).flatten().distinctBy { item -> "${item.type}:${item.id}" }

    /** The titles of every catalog chosen for the hero, one list each. */
    private fun heroSources(snapshot: HomeCatalogSettingsSnapshot): List<List<MetaPreview>> {
        if (!snapshot.heroEnabled) return emptyList()
        val todayIsoDate = if (snapshot.hideUnreleasedContent) CurrentDateProvider.todayIsoDate() else null
        val pattern = CustomPosterUrlRepository.patternForScreen(com.nuvio.app.core.poster.CustomPosterScreen.HOME)
        return currentDefinitions
            .filter { definition -> snapshot.preferences[definition.key]?.heroSourceEnabled != false }
            .mapNotNull { definition -> cachedSections[definition.cacheKey] }
            .map { section ->
                val shown = section.copy(items = section.items.reapplyCustomPosterUrls(pattern))
                (if (todayIsoDate == null) shown else shown.filterReleasedItems(todayIsoDate)).items
            }
            .filter { it.isNotEmpty() }
    }

    /** Titles that are already on show stay, only gaps are filled. */
    private fun heroItems(
        snapshot: HomeCatalogSettingsSnapshot,
        requestKey: String?,
        isLoading: Boolean,
    ): List<MetaPreview> {
        val sources = heroSources(snapshot)
        if (sources.isEmpty()) return emptyList()
        val pool = sources.flatten()
        val byKey = pool.associateBy(MetaPreview::stableKey)
        val kept = _uiState.value.heroItems.mapNotNull { shown ->
            byKey[shown.stableKey()] ?: shown.takeIf { isLoading }
        }
        val random = Random((requestKey?.hashCode() ?: 0).absoluteValue + 1)
        return fairHero(sources, kept, random)
    }

    fun applyCurrentSettings() {
        publishCurrentState(
            isLoading = _uiState.value.isLoading,
            requestKey = currentRequestKey,
        )
        ensureCollectionHeroFallback(
            addons = AddonRepository.uiState.value.addons.enabledAddons(),
            forceRefresh = false,
            refreshSources = false,
            requestKey = currentRequestKey,
        )
    }

    fun clear() {
        activeJob?.cancel()
        activeJob = null
        activeRequestKey = null
        currentRequestKey = null
        currentDefinitions = emptyList()
        cachedSections = emptyMap()
        cachedCollectionHeroItems = emptyList()
        collectionHeroJob?.cancel()
        collectionHeroJob = null
        collectionHeroRequestKey = null
        lastPublishedCatalogHeroEmpty = true
        lastErrorMessage = null
        loadedAt = emptyMap()
        _uiState.value = HomeUiState()
    }

    private fun publishCurrentState(
        isLoading: Boolean,
        requestKey: String?,
    ) {
        val snapshot = HomeCatalogSettingsRepository.snapshot()
        val preferences = snapshot.preferences
        val todayIsoDate = if (snapshot.hideUnreleasedContent) CurrentDateProvider.todayIsoDate() else null
        CustomPosterUrlRepository.ensureLoaded()
        val posterPattern = CustomPosterUrlRepository.patternForScreen(com.nuvio.app.core.poster.CustomPosterScreen.HOME)
        fun HomeCatalogSection.withReleaseFilter(): HomeCatalogSection =
            if (todayIsoDate == null) this else filterReleasedItems(todayIsoDate)
        fun HomeCatalogSection.withPosterOverlay(): HomeCatalogSection =
            copy(items = items.reapplyCustomPosterUrls(posterPattern))

        val sections = currentDefinitions
            .sortedBy { definition -> preferences[definition.key]?.order ?: Int.MAX_VALUE }
            .mapNotNull { definition ->
                val preference = preferences[definition.key]
                if (preference?.enabled == false) return@mapNotNull null

                val section = cachedSections[definition.cacheKey]
                    ?.withPosterOverlay()
                    ?.withReleaseFilter()
                    ?: return@mapNotNull null
                if (section.items.isEmpty()) return@mapNotNull null
                val customTitle = preference?.customTitle.orEmpty()
                section.copy(
                    title = customTitle.ifBlank { definition.titleFor(snapshot.showCatalogType) },
                )
            }
            .withoutCopies()

        val catalogHeroItems = if (snapshot.heroEnabled) heroItems(snapshot, requestKey, isLoading) else emptyList()
        lastPublishedCatalogHeroEmpty = snapshot.heroEnabled && catalogHeroItems.isEmpty()
        val heroItems = if (snapshot.heroEnabled) {
            catalogHeroItems.ifEmpty { cachedCollectionHeroItems }
        } else {
            emptyList()
        }

        val nextState = HomeUiState(
            isLoading = isLoading,
            heroItems = heroItems,
            sections = sections,
            errorMessage = if (sections.isEmpty()) lastErrorMessage else null,
        )
        if (_uiState.value != nextState) _uiState.value = nextState
    }

    private suspend fun HomeCatalogDefinition.toSection(forceRefresh: Boolean): HomeCatalogSection {
        serverConnectionId?.let { connectionId ->
            val target = CatalogTarget.Server(connectionId, catalogId, type)
            val page = ServerCatalog.page(target, skip = 0, limit = HOME_CATALOG_PREVIEW_FETCH_LIMIT)
            return section(page.items, page.rawItemCount, hasMore = page.nextSkip != null)
        }
        val page = fetchCatalogPage(
            manifestUrl = manifestUrl,
            type = type,
            catalogId = catalogId,
            maxItems = if (isDesktop) DESKTOP_HOME_CATALOG_PREVIEW_FETCH_LIMIT else HOME_CATALOG_PREVIEW_FETCH_LIMIT,
            forceRefresh = forceRefresh,
        )
        return section(
            items = page.items.withHomePosters(),
            availableItemCount = page.rawItemCount,
            hasMore = supportsPagination && page.nextSkip != null,
        )
    }

    private suspend fun HomeCatalogDefinition.fillUp(
        section: HomeCatalogSection,
        forceRefresh: Boolean,
    ): HomeCatalogSection {
        var items = section.items
        var nextSkip: Int? = section.availableItemCount
        var pagesFetched = 1
        while (
            nextSkip != null && items.size < DESKTOP_HOME_CATALOG_PREVIEW_FETCH_LIMIT &&
            pagesFetched < DESKTOP_HOME_CATALOG_PREVIEW_MAX_PAGES
        ) {
            val page = fetchCatalogPage(
                manifestUrl = manifestUrl,
                type = type,
                catalogId = catalogId,
                skip = nextSkip,
                maxItems = DESKTOP_HOME_CATALOG_PREVIEW_FETCH_LIMIT - items.size,
                forceRefresh = forceRefresh,
            )
            items = mergeCatalogItems(items, page.items.withHomePosters())
            nextSkip = page.nextSkip
            pagesFetched++
        }
        return section(
            items = items.take(DESKTOP_HOME_CATALOG_PREVIEW_FETCH_LIMIT),
            availableItemCount = nextSkip ?: items.size,
            hasMore = nextSkip != null,
        )
    }

    private fun List<MetaPreview>.withHomePosters(): List<MetaPreview> {
        CustomPosterUrlRepository.ensureLoaded()
        val pattern = CustomPosterUrlRepository.patternForScreen(com.nuvio.app.core.poster.CustomPosterScreen.HOME)
        return if (pattern.isNotBlank()) withCustomPosterUrls(pattern) else this
    }

    private fun ensureCollectionHeroFallback(
        addons: List<ManagedAddon>,
        forceRefresh: Boolean,
        refreshSources: Boolean,
        requestKey: String?,
    ) {
        if (!lastPublishedCatalogHeroEmpty) return
        val snapshot = HomeCatalogSettingsRepository.snapshot()
        if (!snapshot.heroEnabled) return
        val collections = enabledCollectionsForHero(snapshot)
        if (collections.isEmpty()) {
            cachedCollectionHeroItems = emptyList()
            collectionHeroRequestKey = null
            return
        }

        val nextRequestKey = collectionHeroRequestKey(
            collections = collections,
            addons = addons,
            snapshot = snapshot,
            requestKey = requestKey,
        )
        if (!refreshSources && collectionHeroRequestKey == nextRequestKey) return

        collectionHeroJob?.cancel()
        collectionHeroRequestKey = nextRequestKey
        cachedCollectionHeroItems = emptyList()
        publishCurrentState(
            isLoading = _uiState.value.isLoading,
            requestKey = requestKey,
        )

        collectionHeroJob = scope.launch {
            val sources = collectionHeroSources(collections)
            val sourceResults = sources.map { source ->
                async {
                    runCatching {
                        source.resolveCollectionHeroItems(
                            addons = addons,
                            forceRefresh = forceRefresh,
                        )
                    }.getOrDefault(emptyList())
                }
            }.awaitAll()
            val random = Random((nextRequestKey.hashCode()).absoluteValue + 7)
            cachedCollectionHeroItems = roundRobinCollectionHeroItems(sourceResults)
                .distinctBy { item -> item.stableKey() }
                .shuffled(random)
                .take(HOME_HERO_ITEM_LIMIT)
            publishCurrentState(
                isLoading = _uiState.value.isLoading,
                requestKey = requestKey,
            )
        }
    }

    private fun enabledCollectionsForHero(snapshot: HomeCatalogSettingsSnapshot): List<Collection> {
        val preferences = snapshot.preferences
        return CollectionRepository.collections.value
            .filter { collection ->
                collection.folders.isNotEmpty() &&
                    preferences["collection_${collection.id}"]?.enabled != false
            }
            .sortedBy { collection ->
                preferences["collection_${collection.id}"]?.order ?: Int.MAX_VALUE
            }
    }

    private fun collectionHeroSources(collections: List<Collection>): List<CollectionSource> =
        collections
            .flatMap { collection -> collection.folders }
            .flatMap { folder -> folder.resolvedSources }
            .take(HOME_COLLECTION_HERO_SOURCE_LIMIT)

    private suspend fun CollectionSource.resolveCollectionHeroItems(
        addons: List<ManagedAddon>,
        forceRefresh: Boolean,
    ): List<MetaPreview> {
        val page = when {
            isTmdb -> TmdbCollectionSourceResolver.resolve(source = this, page = 1)
            isTrakt -> TraktPublicListSourceResolver.resolve(source = this, page = 1)
            else -> {
                val catalogSource = addonCatalogSource() ?: return emptyList()
                val resolvedCatalog = addons.findCollectionCatalog(catalogSource) ?: return emptyList()
                fetchCatalogPage(
                    manifestUrl = resolvedCatalog.addon.manifestUrl,
                    type = catalogSource.type,
                    catalogId = catalogSource.catalogId,
                    genre = catalogSource.genre,
                    maxItems = HOME_COLLECTION_HERO_SOURCE_ITEM_LIMIT,
                    forceRefresh = forceRefresh,
                )
            }
        }
        val items = page.items
        return if (HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent) {
            items.filterReleasedItems(CurrentDateProvider.todayIsoDate())
        } else {
            items
        }
    }

    private fun roundRobinCollectionHeroItems(sourceResults: List<List<MetaPreview>>): List<MetaPreview> {
        val iterators = sourceResults.filter { it.isNotEmpty() }.map { it.iterator() }
        if (iterators.isEmpty()) return emptyList()
        val merged = mutableListOf<MetaPreview>()
        var hasMore = true
        while (hasMore && merged.size < HOME_COLLECTION_HERO_SOURCE_LIMIT * HOME_COLLECTION_HERO_SOURCE_ITEM_LIMIT) {
            hasMore = false
            iterators.forEach { iterator ->
                if (iterator.hasNext()) {
                    merged.add(iterator.next())
                    hasMore = true
                }
            }
        }
        return merged
    }

    private fun collectionHeroRequestKey(
        collections: List<Collection>,
        addons: List<ManagedAddon>,
        snapshot: HomeCatalogSettingsSnapshot,
        requestKey: String?,
    ): String = buildString {
        append(requestKey.orEmpty())
        append("|hideUnreleased=")
        append(snapshot.hideUnreleasedContent)
        append("|collections=")
        collections.forEach { collection ->
            val preference = snapshot.preferences["collection_${collection.id}"]
            append(collection.id)
            append(":")
            append(preference?.order ?: Int.MAX_VALUE)
            append(":")
            collection.folders.forEach { folder ->
                append(folder.id)
                append("[")
                folder.resolvedSources.forEach { source ->
                    append(collectionSourceKey(source))
                    append(",")
                }
                append("]")
            }
            append(";")
        }
        append("|addons=")
        addons.forEach { addon ->
            append(addon.manifest?.id.orEmpty())
            append(":")
            append(addon.manifestUrl)
            append(":")
            append(addon.manifest?.catalogs?.size ?: 0)
            append(";")
        }
    }

    private fun collectionSourceKey(source: CollectionSource): String =
        source.catalogRouteKey()
}

private const val FIRST_HOME_ROWS = 6
private const val MORE_HOME_ROWS = 4
private const val HOME_HERO_ITEM_LIMIT = 8
private const val HOME_COLLECTION_HERO_SOURCE_LIMIT = 6
private const val HOME_COLLECTION_HERO_SOURCE_ITEM_LIMIT = 8
private const val HOME_CATALOG_PARALLEL_REQUESTS = 8
private const val HOME_MORE_PARALLEL_REQUESTS = 4
private const val HOME_PUBLISH_PAUSE_MS = 200L
private val HOME_ROW_FRESH = 10.minutes
private const val HOME_CATALOG_PREVIEW_FETCH_LIMIT = 18
private const val DESKTOP_HOME_CATALOG_PREVIEW_FETCH_LIMIT = 64
private const val DESKTOP_HOME_CATALOG_PREVIEW_MAX_PAGES = 4

private fun prioritizeDefinitions(
    definitions: List<HomeCatalogDefinition>,
    snapshot: HomeCatalogSettingsSnapshot,
): List<HomeCatalogDefinition> {
    val orderedDefinitions = definitions.sortedBy { definition ->
        snapshot.preferences[definition.key]?.order ?: Int.MAX_VALUE
    }
    fun rank(definition: HomeCatalogDefinition): Int {
        val preference = snapshot.preferences[definition.key]
        return when {
            preference == null || preference.enabled -> 0
            snapshot.heroEnabled && preference.heroSourceEnabled -> 1
            else -> 2
        }
    }
    return orderedDefinitions.sortedBy(::rank)
}

/** Every catalog gets its share of the hero: the one that loads first must not take all the places. */
internal fun fairHero(sources: List<List<MetaPreview>>, kept: List<MetaPreview>, random: Random, limit: Int = HOME_HERO_ITEM_LIMIT): List<MetaPreview> {
    val shownKeys = kept.map(MetaPreview::stableKey)
    val queues = sources.map { items ->
        val byKey = items.associateBy(MetaPreview::stableKey)
        ArrayDeque(shownKeys.mapNotNull(byKey::get) + items.filter { it.stableKey() !in shownKeys }.shuffled(random))
    }
    val chosen = LinkedHashMap<String, MetaPreview>()
    while (chosen.size < limit && queues.any { it.isNotEmpty() }) {
        for (queue in queues) {
            if (chosen.size >= limit) break
            while (queue.isNotEmpty()) {
                val item = queue.removeFirst()
                if (item.stableKey() !in chosen) { chosen[item.stableKey()] = item; break }
            }
        }
    }
    // What is on show already keeps its place, so nothing jumps while the rest is loading.
    return kept.mapNotNull { chosen.remove(it.stableKey()) } + chosen.values
}

/** Two add-ons bringing the very same titles in the same order: one row is enough, both add-ons stay on. */
internal fun List<HomeCatalogSection>.withoutCopies(): List<HomeCatalogSection> {
    val shown = HashMap<String, String>()
    return filter { section ->
        if (section.items.size < 5) return@filter true
        shown.getOrPut(section.items.take(15).joinToString("|") { it.stableKey() }) { section.addonName } == section.addonName
    }
}
