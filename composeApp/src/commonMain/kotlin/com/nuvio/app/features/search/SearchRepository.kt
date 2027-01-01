package com.nuvio.app.features.search

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import nuvio.composeapp.generated.resources.*
import kotlinx.coroutines.coroutineScope
import com.nuvio.app.features.home.isChannelType
import co.touchlab.kermit.Logger
import com.nuvio.app.core.i18n.localizedMediaTypeLabel
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.firstEnabledManifestError
import com.nuvio.app.features.addons.hasPendingEnabledManifests
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.servers.ServerMediaKind
import com.nuvio.app.features.servers.serverMessage
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.catalog.CATALOG_PAGE_SIZE
import com.nuvio.app.features.catalog.CatalogPage
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.catalog.buildCatalogUrl
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.catalog.mergeCatalogItems
import com.nuvio.app.features.catalog.nextCatalogPaginationState
import com.nuvio.app.features.catalog.supportsPagination
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.filterReleasedItems
import com.nuvio.app.core.poster.withCustomPosterUrls
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

internal fun <T> canReuseRequestState(
    forceRefresh: Boolean,
    requestKey: T,
    cachedRequestKey: T?,
): Boolean = !forceRefresh && requestKey == cachedRequestKey

internal fun resolveDiscoverCatalog(
    sources: List<DiscoverCatalogOption>,
    preferredCatalogKey: String?,
    currentCatalogKey: String?,
): DiscoverCatalogOption? =
    sources.firstOrNull { it.key == preferredCatalogKey }
        ?: sources.firstOrNull { it.key == currentCatalogKey }
        ?: sources.firstOrNull()

private data class DiscoverRequestKey(
    val sources: List<DiscoverCatalogOption>,
    val hideUnreleasedContent: Boolean,
    val hasPendingAddonManifests: Boolean,
)

object SearchRepository {
    private val log = Logger.withTag("SearchRepository")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()
    private val _discoverUiState = MutableStateFlow(DiscoverUiState())
    val discoverUiState: StateFlow<DiscoverUiState> = _discoverUiState.asStateFlow()

    private var activeJob: Job? = null
    private var activeDiscoverJob: Job? = null
    private var lastRequestKey: String? = null
    private var discoverSources: List<DiscoverCatalogOption> = emptyList()
    private var lastDiscoverRequestKey: DiscoverRequestKey? = null

    fun search(
        query: String,
        addons: List<ManagedAddon>,
        forceRefresh: Boolean = false,
        filter: SearchFilter = SearchFilter(),
    ) {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isBlank()) {
            clear()
            return
        }

        val enabledAddons = addons.enabledAddons()
        val hasPendingAddonManifests = enabledAddons.hasPendingEnabledManifests()
        val addonManifestErrorMessage = enabledAddons.firstEnabledManifestError()
        val activeAddons = enabledAddons.filter { it.manifest != null }
        val serverSearches = if (filter.source == null) ServerCatalog.searchTargets() else emptyList()
        if (activeAddons.isEmpty() && serverSearches.isEmpty()) {
            activeJob?.cancel()
            lastRequestKey = null
            _uiState.value = SearchUiState(
                isLoading = hasPendingAddonManifests,
                emptyStateReason = when {
                    hasPendingAddonManifests -> null
                    addonManifestErrorMessage != null -> SearchEmptyStateReason.RequestFailed
                    else -> SearchEmptyStateReason.NoActiveAddons
                },
                errorMessage = addonManifestErrorMessage,
            )
            return
        }

        val chosenAddons = activeAddons.filter { filter.source == null || it.displayTitle == filter.source }
        val catalogs = buildSearchRequests(addons = chosenAddons, query = normalizedQuery)
        val genreSources = buildDiscoverSources(chosenAddons)
        if (catalogs.isEmpty() && serverSearches.isEmpty() && genreSources.isEmpty()) {
            activeJob?.cancel()
            lastRequestKey = null
            _uiState.value = SearchUiState(
                isLoading = hasPendingAddonManifests,
                emptyStateReason = if (hasPendingAddonManifests) null else SearchEmptyStateReason.NoSearchCatalogs,
            )
            return
        }

        val requestKey = buildString {
            append(normalizedQuery.lowercase())
            append('|')
            append(filter)
            append('|')
            append(HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent)
            append('|')
            append(hasPendingAddonManifests)
            append('|')
            append(
                catalogs.joinToString(separator = "|") { request ->
                    "${request.addon.manifestUrl}:${request.type}:${request.catalogId}"
                },
            )
            serverSearches.forEach { ref ->
                append("|server:${ref.connection.id}:${ref.kind.contentType}:")
                append(ref.connection.selectedLibraries(ref.kind).joinToString(",") { it.id })
            }
        }
        if (canReuseRequestState(forceRefresh, requestKey, lastRequestKey)) return
        lastRequestKey = requestKey

        val wish = readSearchWish(normalizedQuery, CurrentDateProvider.todayIsoDate().take(4).toInt())
            .let { if (filter.years != null) SearchWish(normalizedQuery, filter.years, SearchGenre.of(normalizedQuery)) else it }

        fun loadersFor(words: String): List<suspend () -> List<MetaPreview>> {
            val byWords: List<suspend () -> List<MetaPreview>> = if (words.isBlank()) {
                emptyList()
            } else {
                catalogs
                    .filter { it.type.mayHold(filter.area) }
                    .map { request -> suspend { request.copy(query = words).load(forceRefresh) } } +
                    serverSearches.map { ref -> suspend { ServerCatalog.searchSection(ref, words).items } }
            }
            return byWords + genreSources
                .filter { it.type.mayHold(filter.area) }
                .flatMap { source ->
                    source.optionsFor(wish).map { option -> suspend { source.loadOption(option, wish.years, forceRefresh) } }
                }
        }

        activeJob?.cancel()
        _uiState.value = SearchUiState(isLoading = true, sections = _uiState.value.sections)

        activeJob = scope.launch {
            // First what was meant, then other spellings, at last the plain text with its number.
            val attempts = buildList {
                add(wish)
                otherSpellings(wish.words).forEach { add(wish.copy(words = it)) }
                if (filter.years == null && wish.years != null) add(SearchWish(normalizedQuery))
            }
            var outcome = SearchOutcome()
            for (attempt in attempts) {
                outcome = runLoaders(
                    loaders = loadersFor(attempt.words),
                    words = attempt.words,
                    genre = attempt.genre,
                    filter = filter.copy(years = attempt.years),
                    onProgress = { _uiState.value = SearchUiState(isLoading = true, sections = it) },
                )
                if (outcome.sections.isNotEmpty()) break
            }

            _uiState.value = SearchUiState(
                isLoading = outcome.sections.isEmpty() && hasPendingAddonManifests,
                sections = outcome.sections,
                emptyStateReason = when {
                    outcome.sections.isNotEmpty() -> null
                    hasPendingAddonManifests -> null
                    outcome.failure != null -> SearchEmptyStateReason.RequestFailed
                    else -> SearchEmptyStateReason.NoResults
                },
                errorMessage = outcome.failure,
            )
        }
    }

    /** Looks a title up in all catalogues without touching the search page. */
    internal suspend fun lookUp(title: String, addons: List<ManagedAddon>): List<MetaPreview> {
        val catalogs = buildSearchRequests(addons.enabledAddons().filter { it.manifest != null }, title.trim())
        return coroutineScope {
            catalogs.map { request ->
                async {
                    withTimeoutOrNull(LOOK_UP_TIMEOUT_MS) {
                        runCatching { request.load(forceRefresh = false) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                    }.orEmpty()
                }
            }.awaitAll().flatten()
        }
    }

    private class SearchOutcome(
        val sections: List<HomeCatalogSection> = emptyList(),
        /** Set only when every single source failed. */
        val failure: String? = null,
    )

    private suspend fun runLoaders(
        loaders: List<suspend () -> List<MetaPreview>>,
        words: String,
        genre: SearchGenre?,
        filter: SearchFilter,
        onProgress: (List<HomeCatalogSection>) -> Unit,
    ): SearchOutcome = coroutineScope {
        val answers = Channel<Pair<Int, Result<List<MetaPreview>>>>(Channel.UNLIMITED)
        loaders.forEachIndexed { index, load ->
            launch {
                val answer = runCatching {
                    withTimeoutOrNull(LOOK_UP_TIMEOUT_MS) { load() } ?: error("timeout")
                }
                (answer.exceptionOrNull() as? CancellationException)?.let { throw it }
                answers.send(index to answer)
            }
        }
        val found = arrayOfNulls<List<MetaPreview>>(loaders.size)
        val errors = mutableListOf<Throwable>()
        var sections = emptyList<HomeCatalogSection>()
        repeat(loaders.size) {
            val (index, answer) = answers.receive()
            answer.onSuccess { found[index] = it }.onFailure(errors::add)
            val next = searchSections(found.toList().filterNotNull().flatten(), words.takeIf { genre == null }.orEmpty(), filter)
            if (next != sections) {
                sections = next
                onProgress(next)
            }
        }
        SearchOutcome(
            sections = sections,
            failure = errors.takeIf { loaders.isNotEmpty() && it.size == loaders.size }
                ?.firstNotNullOfOrNull { it.serverMessage() ?: it.message },
        )
    }

    private suspend fun searchSections(
        items: List<MetaPreview>,
        words: String,
        filter: SearchFilter,
    ): List<HomeCatalogSection> {
        val fitting = items.filter { it.fits(filter) }.bestFirst(words)
        val groups = fitting.groupBy { item ->
            when {
                isChannelType(item.type) -> SearchArea.Channels
                item.type.equals("movie", ignoreCase = true) -> SearchArea.Movies
                else -> SearchArea.Series
            }
        }
        // The kind with the best match stands on top.
        return groups.entries
            .sortedBy { (_, group) -> titleDistance(group.first().name, words) }
            .map { (area, group) ->
                val title = getString(
                    when (area) {
                        SearchArea.Channels -> Res.string.search_area_channels
                        SearchArea.Movies -> Res.string.search_area_movies
                        else -> Res.string.search_area_series
                    },
                )
                HomeCatalogSection(
                    key = "search:$area",
                    title = title,
                    subtitle = "",
                    addonName = "",
                    target = CatalogTarget.Addon(manifestUrl = "", contentType = group.first().type, catalogId = ""),
                    items = group.take(MAX_SEARCH_RESULTS),
                )
            }
    }

    private fun String.mayHold(area: SearchArea): Boolean = when (area) {
        SearchArea.All -> !isChannelType(this)
        SearchArea.Movies -> !equals("series", ignoreCase = true) && !isChannelType(this)
        SearchArea.Series -> !equals("movie", ignoreCase = true) && !isChannelType(this)
        SearchArea.Channels -> isChannelType(this)
    }

    /** Genres an add-on can list, and for "90er" alone also its lists by year. */
    private fun DiscoverCatalogOption.optionsFor(wish: SearchWish): List<String> = when {
        wish.genre != null -> listOfNotNull(genreOptions.firstOrNull(wish.genre::matches))
        wish.words.isBlank() && wish.years != null ->
            genreOptions.filter { it.toIntOrNull()?.let { year -> year in wish.years } == true }.take(MAX_YEAR_LISTS)
        else -> emptyList()
    }

    private suspend fun DiscoverCatalogOption.loadOption(
        option: String,
        years: IntRange?,
        forceRefresh: Boolean,
    ): List<MetaPreview> {
        val items = mutableListOf<MetaPreview>()
        var skip: Int? = null
        var pages = 0
        do {
            val page = fetchCatalogPage(
                manifestUrl = manifestUrl,
                type = type,
                catalogId = catalogId,
                genre = option,
                skip = skip,
                forceRefresh = forceRefresh,
            ).withUnreleasedFilter()
            items += page.items
            skip = page.nextSkip
            pages++
            val enough = items.count { it.fits(SearchFilter(years = years)) } >= ENOUGH_GENRE_RESULTS
        } while (!enough && supportsPagination && skip != null && pages < MAX_GENRE_PAGES)
        return items.withSearchPosters()
    }

    private fun List<MetaPreview>.withSearchPosters(): List<MetaPreview> {
        val posters = com.nuvio.app.core.poster.CustomPosterUrlRepository
        posters.ensureLoaded()
        return withCustomPosterUrls(posters.patternForScreen(com.nuvio.app.core.poster.CustomPosterScreen.SEARCH))
    }

    private const val LOOK_UP_TIMEOUT_MS = 12_000L
    private const val MAX_SEARCH_RESULTS = 60
    private const val MAX_GENRE_PAGES = 5
    private const val ENOUGH_GENRE_RESULTS = 40
    private const val MAX_YEAR_LISTS = 10

    fun clear() {
        activeJob?.cancel()
        lastRequestKey = null
        _uiState.value = SearchUiState()
    }

    fun reset() {
        activeJob?.cancel()
        activeDiscoverJob?.cancel()
        answers.value = emptyMap()
        lastRequestKey = null
        discoverSources = emptyList()
        lastDiscoverRequestKey = null
        _uiState.value = SearchUiState()
        _discoverUiState.value = DiscoverUiState()
    }

    fun refreshDiscover(
        addons: List<ManagedAddon>,
        forceRefresh: Boolean = false,
    ) {
        val enabledAddons = addons.enabledAddons()
        val hasPendingAddonManifests = enabledAddons.hasPendingEnabledManifests()
        val addonManifestErrorMessage = enabledAddons.firstEnabledManifestError()
        val activeAddons = enabledAddons.filter { it.manifest != null }
        val serverLibraries = ServerCatalog.titleLibraries()
        if (activeAddons.isEmpty() && serverLibraries.isEmpty()) {
            activeDiscoverJob?.cancel()
            discoverSources = emptyList()
            lastDiscoverRequestKey = null
            log.d { "Discover refresh aborted: no active addons" }
            _discoverUiState.value = DiscoverUiState(
                isLoading = hasPendingAddonManifests,
                emptyStateReason = when {
                    hasPendingAddonManifests -> null
                    addonManifestErrorMessage != null -> DiscoverEmptyStateReason.RequestFailed
                    else -> DiscoverEmptyStateReason.NoActiveAddons
                },
                errorMessage = addonManifestErrorMessage,
            )
            return
        }

        val sources = buildDiscoverSources(activeAddons) + serverLibraries.filter { it.library.kind != ServerMediaKind.MIXED }.map { ref ->
            DiscoverCatalogOption(
                key = ref.target.let { "server:${it.connectionId}:${it.libraryId}" },
                addonName = ServerRepository.sourceLabel(ref.connection),
                manifestUrl = "",
                type = ref.library.kind.contentType,
                catalogId = ref.library.id,
                catalogName = ref.title,
                supportsPagination = true,
                server = ref.target,
            )
        }
        val current = _discoverUiState.value
        val hideUnreleasedContent = HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent
        val requestKey = DiscoverRequestKey(
            sources = sources,
            hideUnreleasedContent = hideUnreleasedContent,
            hasPendingAddonManifests = hasPendingAddonManifests,
        )
        if (canReuseRequestState(forceRefresh, requestKey, lastDiscoverRequestKey)) {
            log.d {
                "Reusing discover state type=${current.selectedType} catalog=${current.selectedCatalogKey} " +
                    "genre=${current.selectedGenre ?: "<all>"} items=${current.items.size} nextSkip=${current.nextSkip}"
            }
            return
        }

        discoverSources = sources
        lastDiscoverRequestKey = requestKey
        if (sources.isEmpty()) {
            activeDiscoverJob?.cancel()
            log.d { "Discover refresh found no compatible discover catalogs" }
            _discoverUiState.value = DiscoverUiState(
                isLoading = hasPendingAddonManifests,
                emptyStateReason = if (hasPendingAddonManifests) null else DiscoverEmptyStateReason.NoDiscoverCatalogs,
            )
            return
        }

        val savedKeys = DiscoverSelectionStorage.loadCatalogKey().orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val preferredCatalogKey = savedKeys.firstOrNull { key -> sources.any { it.key == key } }
        val selectedCatalog = requireNotNull(
            resolveDiscoverCatalog(
                sources = sources,
                preferredCatalogKey = preferredCatalogKey,
                currentCatalogKey = current.selectedCatalogKey,
            ),
        )
        val typeOptions = sources.map { it.type }.distinct()
        val selectedType = selectedCatalog.type
        val catalogOptions = sources.filter { it.type == selectedType }
        val selectedGenre = selectedCatalog.resolveGenreSelection(current.selectedGenre)

        _discoverUiState.value = DiscoverUiState(
            typeOptions = typeOptions,
            selectedType = selectedType,
            catalogOptions = catalogOptions,
            selectedCatalogKey = selectedCatalog.key,
            alsoKeys = savedKeys.filter { key -> key != selectedCatalog.key && catalogOptions.any { it.key == key } },
            selectedGenre = selectedGenre,
            items = emptyList(),
            isLoading = false,
            nextSkip = null,
            emptyStateReason = null,
            errorMessage = null,
        )

        log.d {
            "Discover refresh prepared type=$selectedType catalog=${selectedCatalog.key} " +
                "genre=${selectedGenre ?: "<all>"} sources=${sources.size}"
        }

        loadDiscoverFeed(
            reset = true,
            forceRefresh = forceRefresh,
        )
    }

    fun selectDiscoverType(type: String) {
        val current = _discoverUiState.value
        if (current.selectedType == type) return

        val catalogOptions = discoverSources.filter { it.type == type }
        val selectedCatalog = catalogOptions.firstOrNull() ?: run {
            _discoverUiState.value = current.copy(
                selectedType = type,
                catalogOptions = emptyList(),
                selectedCatalogKey = null,
                alsoKeys = emptyList(),
                selectedGenre = null,
                items = emptyList(),
                isLoading = false,
                nextSkip = null,
                emptyStateReason = DiscoverEmptyStateReason.NoDiscoverCatalogs,
                errorMessage = null,
            )
            return
        }

        _discoverUiState.value = current.copy(
            selectedType = type,
            catalogOptions = catalogOptions,
            selectedCatalogKey = selectedCatalog.key,
            alsoKeys = emptyList(),
            selectedGenre = selectedCatalog.resolveGenreSelection(null),
            items = emptyList(),
            isLoading = false,
            nextSkip = null,
            emptyStateReason = null,
            errorMessage = null,
        )
        DiscoverSelectionStorage.saveCatalogKey(selectedCatalog.key)
        loadDiscoverFeed(
            reset = true,
            forceRefresh = false,
        )
    }

    /** Adds the catalog to the ones shown, or takes it away again. */
    fun selectDiscoverCatalog(catalogKey: String) {
        val current = _discoverUiState.value
        val before = listOfNotNull(current.selectedCatalogKey) + current.alsoKeys
        val keys = toggledCatalog(before, catalogKey)
        if (keys == before) return

        val selectedCatalog = current.catalogOptions.firstOrNull { it.key == keys.first() } ?: return
        _discoverUiState.value = current.copy(
            selectedCatalogKey = selectedCatalog.key,
            alsoKeys = keys.drop(1),
            selectedGenre = selectedCatalog.resolveGenreSelection(current.selectedGenre),
            items = emptyList(),
            isLoading = false,
            nextSkip = null,
            emptyStateReason = null,
            errorMessage = null,
        )
        DiscoverSelectionStorage.saveCatalogKey(keys.joinToString("\n"))
        loadDiscoverFeed(
            reset = true,
            forceRefresh = false,
        )
    }

    fun selectDiscoverGenre(genre: String?) {
        val current = _discoverUiState.value
        val selectedCatalog = current.selectedCatalog ?: return
        val normalizedGenre = selectedCatalog.resolveGenreSelection(genre)
        if (current.selectedGenre == normalizedGenre) return

        _discoverUiState.value = current.copy(
            selectedGenre = normalizedGenre,
            items = emptyList(),
            isLoading = false,
            nextSkip = null,
            emptyStateReason = null,
            errorMessage = null,
        )
        loadDiscoverFeed(
            reset = true,
            forceRefresh = false,
        )
    }

    fun loadMoreDiscover() {
        val current = _discoverUiState.value
        if (current.isLoading || current.nextSkip == null) return
        loadDiscoverFeed(
            reset = false,
            forceRefresh = false,
        )
    }

    private fun buildSearchRequests(
        addons: List<ManagedAddon>,
        query: String,
    ): List<SearchCatalogRequest> =
        addons.mapNotNull { addon ->
            val manifest = addon.manifest ?: return@mapNotNull null
            addon to manifest
        }.flatMap { (addon, manifest) ->
            manifest.catalogs
                .filter { catalog -> catalog.supportsSearch() }
                .map { catalog ->
                    SearchCatalogRequest(
                        addon = addon,
                        catalogId = catalog.id,
                        catalogName = catalog.name,
                        type = catalog.type,
                        query = query,
                        supportsPagination = catalog.supportsPagination(),
                    )
                }
        }

    private fun buildDiscoverSources(addons: List<ManagedAddon>): List<DiscoverCatalogOption> =
        addons.mapNotNull { addon ->
            val manifest = addon.manifest ?: return@mapNotNull null
            addon to manifest
        }.flatMap { (addon, manifest) ->
            manifest.catalogs
                .filter { catalog -> catalog.supportsDiscover() }
                .map { catalog ->
                    val genreExtra = catalog.genreExtra()
                    DiscoverCatalogOption(
                        key = "${manifest.id}:${catalog.type}:${catalog.id}",
                        addonName = addon.displayTitle,
                        manifestUrl = addon.manifestUrl,
                        type = catalog.type,
                        catalogId = catalog.id,
                        catalogName = catalog.name,
                        genreOptions = genreExtra?.options.orEmpty(),
                        genreRequired = genreExtra?.isRequired == true,
                        supportsPagination = catalog.supportsPagination(),
                    )
                }
        }

    /** What the add-ons already answered: another area, a letter back or the same words again need no internet. */
    private val answers = MutableStateFlow<Map<String, List<MetaPreview>>>(emptyMap())

    private suspend fun SearchCatalogRequest.load(forceRefresh: Boolean): List<MetaPreview> {
        val address = requireNotNull(addon.manifest).transportUrl
        val key = "$address|$type|$catalogId|${query.lowercase()}|${HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent}"
        if (!forceRefresh) answers.value[key]?.let { return it }
        val items = fetchCatalogPage(
            manifestUrl = address,
            type = type,
            catalogId = catalogId,
            search = query,
            forceRefresh = forceRefresh,
        ).withUnreleasedFilter().items.withSearchPosters()
        if (items.isNotEmpty()) answers.value = (if (answers.value.size >= MAX_ANSWERS) emptyMap() else answers.value) + (key to items)
        return items
    }

    /** The add-ons that can be searched, for choosing one of them. */
    internal fun sources(addons: List<ManagedAddon>): List<String> =
        buildSearchRequests(addons.enabledAddons(), "").map { it.addon.displayTitle }.distinct()

    private const val MAX_ANSWERS = 150

    private suspend fun DiscoverCatalogOption.page(genre: String?, skip: Int, forceRefresh: Boolean): CatalogPage =
        server?.let { ServerCatalog.page(it, skip = skip) } ?: fetchCatalogPage(
            manifestUrl = manifestUrl,
            type = type,
            catalogId = catalogId,
            genre = genre,
            skip = skip.takeIf { it > 0 },
            forceRefresh = forceRefresh,
        )

    private fun loadDiscoverFeed(
        reset: Boolean,
        forceRefresh: Boolean,
    ) {
        activeDiscoverJob?.cancel()
        val current = _discoverUiState.value
        val selectedCatalog = current.selectedCatalog ?: return
        val requestedSkip = if (reset) 0 else current.nextSkip ?: return
        val requestUrl = if (selectedCatalog.server != null) {
            selectedCatalog.key
        } else {
            buildCatalogUrl(
                manifestUrl = selectedCatalog.manifestUrl,
                type = selectedCatalog.type,
                catalogId = selectedCatalog.catalogId,
                genre = current.selectedGenre,
                search = null,
                skip = requestedSkip.takeIf { it > 0 },
            )
        }

        log.d {
            "Discover request reset=$reset addon=${selectedCatalog.addonName} type=${selectedCatalog.type} " +
                "catalogId=${selectedCatalog.catalogId} catalogKey=${selectedCatalog.key} " +
                "genre=${current.selectedGenre ?: "<all>"} skip=$requestedSkip url=$requestUrl"
        }

        _discoverUiState.value = current.copy(
            isLoading = true,
            items = if (reset) emptyList() else current.items,
            nextSkip = if (reset) null else current.nextSkip,
            consecutiveDuplicatePages = if (reset) 0 else current.consecutiveDuplicatePages,
            emptyStateReason = null,
            errorMessage = null,
        )

        activeDiscoverJob = scope.launch {
            runCatching {
                // A genre only asks the catalogs that have it.
                val also = current.alsoKeys.mapNotNull { key -> current.catalogOptions.firstOrNull { it.key == key } }
                    .filter { current.selectedGenre == null || current.selectedGenre in it.genreOptions }
                coroutineScope {
                    val others = also.map { async { runCatching { it.page(current.selectedGenre, requestedSkip, forceRefresh) }.getOrNull() } }
                    val first = selectedCatalog.page(current.selectedGenre, requestedSkip, forceRefresh)
                    val pages = listOf(first) + others.awaitAll().filterNotNull()
                    if (pages.size == 1) first else CatalogPage(
                        items = mixed(pages.map { it.items }) { "${it.type}:${it.id}" },
                        rawItemCount = pages.maxOf { it.rawItemCount },
                        nextSkip = pages.firstNotNullOfOrNull { it.nextSkip },
                    )
                }.withUnreleasedFilter()
            }.fold(
                onSuccess = { page ->
                    val latest = _discoverUiState.value
                    if (latest.selectedCatalogKey != selectedCatalog.key || latest.alsoKeys != current.alsoKeys || latest.selectedGenre != current.selectedGenre) {
                        return@fold
                    }
                    val mergedItems = if (reset) {
                        page.items
                    } else {
                        mergeCatalogItems(latest.items, page.items)
                    }.let { items ->
                        val pattern = com.nuvio.app.core.poster.CustomPosterUrlRepository.let { repo ->
                            repo.ensureLoaded()
                            repo.patternForScreen(com.nuvio.app.core.poster.CustomPosterScreen.SEARCH)
                        }
                        items.withCustomPosterUrls(pattern)
                    }
                    val supportsPagination = selectedCatalog.supportsPagination || page.rawItemCount >= CATALOG_PAGE_SIZE
                    val loadedNewItems = reset || mergedItems.size > latest.items.size
                    val paginationState = nextCatalogPaginationState(
                        supportsPagination = supportsPagination,
                        requestedSkip = requestedSkip,
                        page = page,
                        loadedNewItems = loadedNewItems,
                        consecutiveDuplicatePages = if (reset) 0 else latest.consecutiveDuplicatePages,
                    )
                    log.d {
                        "Discover response catalogKey=${selectedCatalog.key} returned=${page.items.size} " +
                            "merged=${mergedItems.size} rawItemCount=${page.rawItemCount} nextSkip=${page.nextSkip} " +
                            "sample=${page.items.previewNames()}"
                    }
                    _discoverUiState.value = latest.copy(
                        items = mergedItems,
                        isLoading = false,
                        nextSkip = paginationState.nextSkip,
                        consecutiveDuplicatePages = paginationState.consecutiveDuplicatePages,
                        emptyStateReason = if (mergedItems.isEmpty()) DiscoverEmptyStateReason.NoResults else null,
                        errorMessage = null,
                    )
                },
                onFailure = { error ->
                    if (error is CancellationException) {
                        log.d {
                            "Discover request cancelled catalogKey=${selectedCatalog.key} addon=${selectedCatalog.addonName} " +
                                "type=${selectedCatalog.type} catalogId=${selectedCatalog.catalogId} " +
                                "genre=${current.selectedGenre ?: "<all>"} skip=$requestedSkip"
                        }
                        return@fold
                    }

                    val latest = _discoverUiState.value
                    if (latest.selectedCatalogKey != selectedCatalog.key || latest.alsoKeys != current.alsoKeys || latest.selectedGenre != current.selectedGenre) {
                        return@fold
                    }
                    log.e(error) {
                        "Discover request failed catalogKey=${selectedCatalog.key} addon=${selectedCatalog.addonName} " +
                            "type=${selectedCatalog.type} catalogId=${selectedCatalog.catalogId} " +
                            "genre=${current.selectedGenre ?: "<all>"} skip=$requestedSkip url=$requestUrl"
                    }
                    _discoverUiState.value = latest.copy(
                        items = if (reset) emptyList() else latest.items,
                        isLoading = false,
                        nextSkip = null,
                        emptyStateReason = DiscoverEmptyStateReason.RequestFailed,
                        errorMessage = error.message ?: getString(Res.string.discover_empty_load_failed_message),
                    )
                },
            )
        }
    }
}

private fun CatalogPage.withUnreleasedFilter(): CatalogPage {
    if (!HomeCatalogSettingsRepository.snapshot().hideUnreleasedContent) return this
    val filteredItems = items.filterReleasedItems(CurrentDateProvider.todayIsoDate())
    return if (filteredItems.size == items.size) this else copy(items = filteredItems)
}

private data class SearchCatalogRequest(
    val addon: ManagedAddon,
    val catalogId: String,
    val catalogName: String,
    val type: String,
    val query: String,
    val supportsPagination: Boolean,
)

private fun AddonCatalog.supportsSearch(): Boolean =
    extra.any { property -> property.name == "search" } &&
        extra.none { property -> property.isRequired && property.name != "search" }

private fun AddonCatalog.supportsDiscover(): Boolean {
    if (extra.any { property -> property.name == "search" && property.isRequired }) {
        return false
    }

    return extra.none { property ->
        when (property.name) {
            "genre" -> property.isRequired && property.options.isEmpty()
            "skip" -> false
            "search" -> false
            else -> property.isRequired
        }
    }
}

private fun AddonCatalog.genreExtra(): AddonExtraProperty? =
    extra.firstOrNull { property -> property.name == "genre" }

private fun DiscoverCatalogOption.resolveGenreSelection(requestedGenre: String?): String? =
    when {
        genreOptions.isEmpty() -> null
        requestedGenre != null && genreOptions.contains(requestedGenre) -> requestedGenre
        genreRequired -> genreOptions.firstOrNull()
        else -> null
    }

private fun List<MetaPreview>.previewNames(limit: Int = 5): String {
    if (isEmpty()) return "[]"
    return take(limit).joinToString(prefix = "[", postfix = if (size > limit) ", ...]" else "]") { item ->
        item.name
    }
}

private fun String.displayLabel(): String =
    localizedMediaTypeLabel(this)

private fun String.typeSortKey(): String =
    when (lowercase()) {
        "movie" -> "0_movie"
        "series" -> "1_series"
        "anime" -> "2_anime"
        else -> "9_$this"
    }
