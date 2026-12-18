package com.nuvio.app.features.usenet

import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamBadgeSettingsRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.usenet_indexer_search_failed
import nuvio.composeapp.generated.resources.usenet_indexer_search_paused
import nuvio.composeapp.generated.resources.usenet_size_pack
import nuvio.composeapp.generated.resources.usenet_size_pack_share
import nuvio.composeapp.generated.resources.usenet_size_season
import nuvio.composeapp.generated.resources.usenet_size_season_share
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter

/**
 * iOS links the engine as a static library (`NuvioUsenet.xcframework`) and runs its loopback
 * HTTP server in-process; the Swift bridge in `iosApp/iosApp/Usenet` exposes the C API. Provider
 * connection tests and tuning need raw NNTP sockets and are not available here yet
 * ([providerToolsSupported] is false, so settings hides those actions).
 */
internal actual object UsenetPlatform {
    private val sourceStorage by lazy { IosUsenetSourceStorage() }
    private val engineStorage by lazy { IosUsenetEngineSettingsStorage() }
    private val indexerStateStorage by lazy { UserDefaultsNewznabStateStorage() }
    private val unplayableStorage by lazy { UserDefaultsUnplayableReleaseStorage() }
    // Exists from the start, so screens can watch it before the stored list is first read.
    private val outcomeRevision = MutableStateFlow(0)
    private val unplayable by lazy { UnplayableReleases(unplayableStorage, outcomeRevision) }
    private val statsStorage by lazy { UserDefaultsUsenetStatsStorage() }
    private val sourceStats by lazy { UsenetSourceStats(statsStorage) }
    private val noStats = MutableStateFlow(0)
    private val client by lazy { NewznabClient(indexerStateStorage, sourceStats) { UsenetRepository.engineSettings().searchAgent } }
    private val host by lazy { IosUsenetEngineHost() }
    private val service by lazy {
        BuiltInUsenetService(client, unplayable = unplayable, labels = ::localizedLabels, stats = sourceStats,
            catalog = AppUsenetCatalogSource,
            sizeBadges = { withContext(Dispatchers.Main) { StreamBadgeSettingsRepository.showFileSizeBadgesSnapshot() } })
    }
    private val sidecar by lazy {
        UsenetSidecar(host, { UsenetRepository.engineSettings() }, unplayable, sourceStats)
    }

    private val initLock = SynchronizedObject()
    private var initialized = false

    /** Called once from `MainViewController` before Compose starts. Safe to call more than once. */
    fun initialize() {
        synchronized(initLock) {
            if (initialized) return
            UsenetStartupReports.initialize(UserDefaultsUsenetPreferences(UsenetStartupReports.PREFERENCES))
            initialized = true
        }
    }

    private fun ready(): Boolean {
        initialize()
        return true
    }

    actual val isSupported: Boolean = true

    actual val providerToolsSupported: Boolean = false

    // The statistics learn the providers' server URLs, so engine reports, which name servers by URL, count for them.
    actual fun loadSources(profileId: Int): UsenetSourceConfiguration {
        ready()
        return sourceStorage.read(profileId).also { sourceStats.knowProviders(it.providers) }
    }

    actual fun saveSources(profileId: Int, value: UsenetSourceConfiguration) {
        ready()
        sourceStorage.update(profileId, value)
        sourceStats.knowProviders(value.providers)
    }

    actual fun removeProfile(profileId: Int) {
        ready()
        sourceStorage.removeProfile(profileId)
    }

    actual fun clearAll() {
        if (!ready()) return
        sourceStorage.clear()
        indexerStateStorage.clear()
        unplayableStorage.clear()
        UsenetStartupReports.clear()
        statsStorage.clearAll()
    }

    actual fun loadEngineSettings(): UsenetConfiguration = if (ready()) engineStorage.read() else UsenetConfiguration()

    actual fun saveEngineSettings(value: UsenetConfiguration) {
        if (!ready()) return
        engineStorage.update(value)
        sidecar.settingsChanged()
    }

    actual suspend fun testProvider(provider: UsenetProvider, allowPrivateNetwork: Boolean): UsenetProviderTestResult {
        if (runCatching { provider.validate() }.isFailure) return UsenetProviderTestResult.INVALID
        // Raw NNTP sockets are not available on iOS yet; settings hides the action behind providerToolsSupported.
        return UsenetProviderTestResult.UNREACHABLE
    }

    actual suspend fun testIndexer(indexer: UsenetIndexer): Boolean = withContext(musicIoDispatcher) {
        try {
            indexer.validate()
            client.verify(indexer)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    actual suspend fun tuneProvider(
        provider: UsenetProvider,
        allowPrivateNetwork: Boolean,
        pipeline: Int,
        onProgress: (TuneProgress) -> Unit,
    ): TuneOutcome {
        if (runCatching { provider.validate() }.isFailure) return TuneOutcome.Failed(TuneFailure.CONNECT, UsenetProviderTestResult.INVALID)
        return TuneOutcome.Failed(TuneFailure.CONNECT, UsenetProviderTestResult.UNREACHABLE)
    }

    actual val indexerStatusChanges: StateFlow<Int> get() = client.statusChanges

    actual fun indexerStatus(indexer: UsenetIndexer): UsenetIndexerStatus = client.status(indexer)

    actual fun search(
        config: UsenetSourceConfiguration,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        groupName: String,
        contentId: String?,
    ): Flow<UsenetSearchUpdate> {
        if (!ready() || !config.ready) return emptyFlow()
        // The engine is likely needed soon: start Go and its trust roots while the indexers answer.
        sidecar.prewarmForSources()
        return service.search(config, type, videoId, season, episode, groupName, BUILT_IN_USENET_GROUP_ID, contentId)
            .flowOn(musicIoDispatcher)
    }

    actual val outcomeChanges: StateFlow<Int> = outcomeRevision.asStateFlow()

    actual fun arrangeOutcomes(groups: List<AddonStreamGroup>, availableFirst: Boolean): List<AddonStreamGroup> {
        if (!ready() || groups.none { it.addonId == BUILT_IN_USENET_GROUP_ID }) return groups
        return BuiltInUsenetService.arrangeOutcomes(groups, BUILT_IN_USENET_GROUP_ID, unplayable::contains,
            unplayable::played, availableFirst, unplayable::sibling)
    }

    actual suspend fun prepare(stream: StreamItem, season: Int?, episode: Int?, profileId: Int): StreamItem {
        check(ready()) { "Usenet is not initialized" }
        return try {
            sidecar.resolve(stream, season, episode, profileId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UsenetPreparationException) {
            val scope = when (e.scope) {
                UsenetPreparationException.Scope.SOURCE -> UsenetFailureScope.SOURCE
                UsenetPreparationException.Scope.PROVIDER -> UsenetFailureScope.PROVIDER
                UsenetPreparationException.Scope.ENGINE -> UsenetFailureScope.ENGINE
            }
            throw UsenetPlaybackException(e.message.orEmpty(), e.failure, scope)
        } catch (e: Exception) {
            throw UsenetPlaybackException(e.message ?: e::class.simpleName.orEmpty())
        }
    }

    actual fun release(url: String?) {
        if (ready()) sidecar.release(url)
    }

    actual fun restoredStream(nzbUrl: String, name: String, title: String?, size: Long?, publishedAt: Long?, series: Boolean): StreamItem? {
        if (!ready()) return null
        val config = UsenetRepository.sources()
        val restored = BuiltInUsenetService.restoredStream(nzbUrl, name, title, size, publishedAt, config, series)
            ?.takeUnless(unplayable::contains) ?: return null
        // No search lists it: its download and playback count for the indexer its link names.
        UsenetKeptLinks.indexerOf(nzbUrl, config)?.let { indexer ->
            sourceStats.remember(listOfNotNull(restored.nzbUrl), indexer.id, if (series) ContentKind.SHOW else ContentKind.MOVIE)
        }
        return restored
    }

    actual fun prefetch(owner: Any, stream: StreamItem, season: Int?, episode: Int?, profileId: Int) {
        if (ready()) sidecar.prefetch(owner, stream, season, episode, profileId)
    }

    actual fun cancelPrefetch(owner: Any) {
        if (ready()) sidecar.cancelPrefetch(owner)
    }

    actual fun isEngineUrl(url: String?): Boolean = url != null && UsenetEngineUrls.isSession(url)

    actual fun onFirstFrame(url: String?) {
        if (ready() && url != null && UsenetEngineUrls.isSession(url)) sidecar.firstFrame(url)
    }

    actual fun markStartup(url: String, name: String) {
        if (ready() && UsenetEngineUrls.isSession(url)) sidecar.markStartup(url, name)
    }

    actual fun markStartupValue(url: String, name: String, value: Long) {
        if (ready() && UsenetEngineUrls.isSession(url)) sidecar.markStartupValue(url, name, value)
    }

    actual val lastStartupReport: StateFlow<String>
        get() {
            ready()
            return UsenetStartupReports.latest
        }

    actual fun onPlaybackFailure(url: String?, failure: String?) {
        if (ready() && url != null && UsenetEngineUrls.isSession(url)) sidecar.playbackFailed(url, failure)
    }

    actual fun onAppForegrounded() {
        if (!ready()) return
        UsenetSidecar.appForeground = true
        // A server that stayed up through backgrounding may have lost its listening socket.
        host.onAppForegrounded()
        if (UsenetRepository.isSupported && UsenetRepository.engineSettings().prewarmOnLaunch) sidecar.prewarm()
    }

    actual fun onAppBackgrounded() {
        UsenetSidecar.appForeground = false
        if (ready()) {
            sidecar.onAppBackgrounded()
            // Counts held back from frequent saves are written before the app may be stopped.
            sourceStats.flush()
        }
    }

    actual val statsRevision: StateFlow<Int> get() = if (ready()) sourceStats.revision else noStats.asStateFlow()

    actual fun stats(indexers: List<UsenetIndexer>, providers: List<UsenetProvider>): UsenetStatsSnapshot {
        if (!ready()) return UsenetStatsSnapshot()
        sourceStats.load()
        sourceStats.flush()
        val period = sourceStats.period.value
        val content = sourceStats.content.value
        return UsenetStatsSnapshot(
            period = period,
            content = content,
            indexers = indexers.associate { indexer ->
                indexer.id to IndexerStatsUi(
                    sourceStats.indexer(indexer.id, period, content),
                    sourceStats.indexerToday(indexer.id, content),
                    sourceStats.indexerSince(indexer.id),
                )
            },
            providers = providers.associate { provider ->
                provider.id to ProviderStatsUi(sourceStats.provider(provider.id, period, content), sourceStats.providerSince(provider.id))
            },
        )
    }

    actual fun setStatsPeriod(period: StatsPeriod) {
        if (ready()) sourceStats.setPeriod(period)
    }

    actual fun setStatsContent(content: StatsContent) {
        if (ready()) sourceStats.setContent(content)
    }

    actual fun resetStats() {
        if (ready()) sourceStats.reset()
    }

    actual fun previewRanking(profile: StreamRankingProfile, samples: List<RankingSample>, mediaType: String): RankingPreview? {
        // Indexer names sort by their priority, as the indexers of real results do; equal priorities tie.
        val indexerOrder = UsenetRepository.sources().indexers.groupBy { it.name.lowercase() }
            .mapValues { (_, entries) -> entries.minOf { it.priority } }
        return RankingPreviewer.preview(profile, samples, mediaType, indexerOrder)
    }

    actual fun dateTime(epochMs: Long): String {
        val formatter = NSDateFormatter()
        formatter.dateFormat = "d MMM yyyy, HH:mm:ss"
        return formatter.stringFromDate(NSDate(timeIntervalSinceReferenceDate = epochMs / 1000.0 - 978_307_200.0))
    }

    actual fun clockTime(epochMs: Long): String {
        val formatter = NSDateFormatter()
        formatter.dateFormat = "HH:mm"
        return formatter.stringFromDate(NSDate(timeIntervalSinceReferenceDate = epochMs / 1000.0 - 978_307_200.0))
    }

    private suspend fun localizedLabels(): UsenetLabels = runCatching {
        UsenetLabels(
            indexerPaused = getString(Res.string.usenet_indexer_search_paused),
            indexerFailed = getString(Res.string.usenet_indexer_search_failed),
            sizeSeasonShare = getString(Res.string.usenet_size_season_share),
            sizePackShare = getString(Res.string.usenet_size_pack_share),
            sizeSeason = getString(Res.string.usenet_size_season),
            sizePack = getString(Res.string.usenet_size_pack),
        )
    }.getOrDefault(UsenetLabels())
}
