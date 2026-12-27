package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.debrid.toastMessage
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.features.streams.StreamAutoPlaySource
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.watching.domain.isShortPlaceholderDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun PlayerScreenRuntime.isAtNextEpisodeThreshold(): Boolean {
    if (playbackSnapshotKey != activePlaybackKey || playbackSnapshot.isLoading ||
        !initialSeekApplied || isScrubbingTimeline || errorMessage != null ||
        isShortPlaceholderDuration(playbackSnapshot.durationMs)
    ) return false
    // Preload: trigger source fetch before the button appears
    if (playerSettingsUiState.preloadNextEpisodeSources && nextEpisodeInfo?.videoId != nextEpisodePreloadedFor) {
        // Early enough to look for another source, late enough for the links to still be fresh.
        val preloadLeadMs = minOf(5 * 60_000L, playbackSnapshot.durationMs / 4)
        val shouldPreloadByCard = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = playbackSnapshot.positionMs + preloadLeadMs,
            durationMs = playbackSnapshot.durationMs,
            skipIntervals = skipIntervals,
            thresholdMode = playerSettingsUiState.nextEpisodeThresholdMode,
            thresholdPercent = playerSettingsUiState.nextEpisodeThresholdPercent,
            thresholdMinutesBeforeEnd = playerSettingsUiState.nextEpisodeThresholdMinutesBeforeEnd,
        )
        val shouldPreloadByEnd = playbackSnapshot.durationMs > 0L &&
            (playbackSnapshot.durationMs - playbackSnapshot.positionMs) <= preloadLeadMs
        val postCreditsSkipStartMs = PlayerNextEpisodeRules.postCreditsSkipStartMs(
            skipIntervals = skipIntervals,
            durationMs = playbackSnapshot.durationMs,
        )
        val shouldPreloadByPostCreditsSkip = postCreditsSkipStartMs != null &&
            playbackSnapshot.positionMs + preloadLeadMs >= postCreditsSkipStartMs
        if (shouldPreloadByCard || shouldPreloadByEnd || shouldPreloadByPostCreditsSkip) {
            preloadNextEpisodeSources()
        }
    }
    return playbackSnapshot.isEnded || PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = playbackSnapshot.positionMs,
        durationMs = playbackSnapshot.durationMs,
        skipIntervals = skipIntervals,
        thresholdMode = playerSettingsUiState.nextEpisodeThresholdMode,
        thresholdPercent = playerSettingsUiState.nextEpisodeThresholdPercent,
        thresholdMinutesBeforeEnd = playerSettingsUiState.nextEpisodeThresholdMinutesBeforeEnd,
    )
}

internal fun PlayerScreenRuntime.cancelNextEpisodeAutoPlay() {
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    nextEpisodeAutoPlayAutomatic = false
    nextEpisodeAutoPlaySearching = false
    nextEpisodeAutoPlaySourceName = null
    nextEpisodeAutoPlayCountdown = null
}

internal fun CoroutineScope.launchPlayerNextEpisodeAutoPlay(
    previousJob: Job?,
    nextEpisodeInfo: NextEpisodeInfo?,
    allEpisodes: List<MetaVideo>,
    parentMetaId: String,
    parentMetaType: String,
    contentType: String?,
    settings: PlayerSettingsUiState,
    selection: NextEpisodeSelection,
    onDownloadedEpisodeSelected: (DownloadItem, MetaVideo) -> Unit,
    /** The source auto-play picked, the episode, and the sources tried before the source. */
    onEpisodeStreamSelected: (StreamItem, MetaVideo, PlayerSourceFallbackTried) -> Unit,
    onManualSelectionRequired: (MetaVideo) -> Unit,
    onSearchingChanged: (Boolean) -> Unit,
    onSourceNameChanged: (String?) -> Unit,
    onCountdownChanged: (Int?) -> Unit,
    onNextEpisodeCardVisibleChanged: (Boolean) -> Unit,
): Job? {
    val nextVideoId = nextEpisodeInfo?.videoId ?: return null
    val nextVideo = allEpisodes.firstOrNull { video -> video.id == nextVideoId } ?: return null
    if (nextEpisodeInfo.hasAired != true) return null

    val downloadedNextEpisode = DownloadsRepository.findPlayableDownload(
        parentMetaId = parentMetaId,
        seasonNumber = nextVideo.season,
        episodeNumber = nextVideo.episode,
        videoId = nextVideo.id,
    )
    if (downloadedNextEpisode != null) {
        onDownloadedEpisodeSelected(downloadedNextEpisode, nextVideo)
        return null
    }

    // Offline: the auto-play fan-out is a network search, so skip it entirely.
    if (isNetworkOffline()) return null

    previousJob?.cancel()
    onSearchingChanged(true)
    onSourceNameChanged(null)
    onCountdownChanged(null)

    val type = contentType ?: parentMetaType
    return launch {
        // Connectivity may have dropped between the request and the actual search.
        if (isNetworkOffline()) {
            onSearchingChanged(false)
            return@launch
        }

        PlayerStreamsRepository.loadEpisodeStreams(
            type = type,
            parentMetaId = parentMetaId,
            videoId = nextVideo.id,
            season = nextVideo.season,
            episode = nextVideo.episode,
        )

        if (selection.manual) {
            onSearchingChanged(false)
            onNextEpisodeCardVisibleChanged(false)
            onManualSelectionRequired(nextVideo)
            return@launch
        }

        val timeoutSeconds = settings.streamAutoPlayTimeoutSeconds
        var autoSelectTriggered = false
        var timeoutElapsed = false
        var selectedStream: StreamItem? = null
        val autoSelectSettled = CompletableDeferred<Unit>()

        fun settleAutoSelect() {
            if (!autoSelectSettled.isCompleted) {
                autoSelectSettled.complete(Unit)
            }
        }

        fun selectStream(stream: StreamItem) {
            autoSelectTriggered = true
            selectedStream = stream
            settleAutoSelect()
        }

        fun finishWithoutSelection() {
            autoSelectTriggered = true
            settleAutoSelect()
        }

        val innerJob = launch {
            PlayerStreamsRepository.episodeStreamsState.collectLatest { state ->
                if (state.groups.isEmpty() && state.isAnyLoading) return@collectLatest

                val allStreams = state.groups.flatMap { it.streams }

                if (autoSelectTriggered) {
                    // Already resolved.
                } else if (timeoutElapsed) {
                    if (allStreams.isNotEmpty()) {
                        val candidate = selection.pick(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                } else if (allStreams.isNotEmpty()) {
                    val earlyMatch = selection.pickSameRelease(allStreams)
                    if (earlyMatch != null) {
                        selectStream(earlyMatch)
                    }
                }

                if (!autoSelectTriggered && !state.isAnyLoading) {
                    if (allStreams.isNotEmpty()) {
                        val candidate = selection.pick(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                    if (!autoSelectTriggered) {
                        finishWithoutSelection()
                    }
                    return@collectLatest
                }

                if (autoSelectTriggered) return@collectLatest
            }
        }

        val timeoutMs = timeoutSeconds * 1_000L
        val isBoundedTimeout = timeoutSeconds in 1..30

        if (isBoundedTimeout) {
            // If streams are already cached (preload), autoSelectSettled
            // completes immediately. Don't wait the full timeout in that case.
            val settled = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { autoSelectSettled.await() }
            if (settled == null) {
                timeoutElapsed = true
                if (!autoSelectTriggered) {
                    val allStreams = PlayerStreamsRepository.episodeStreamsState.value.groups.flatMap { it.streams }
                    if (allStreams.isNotEmpty()) {
                        val candidate = selection.pick(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                }
            }
            innerJob.cancel()
            if (selectedStream == null && !autoSelectTriggered) {
                finishWithoutSelection()
            }
        } else {
            timeoutElapsed = true
            if (!autoSelectTriggered) {
                val allStreams = PlayerStreamsRepository.episodeStreamsState.value.groups.flatMap { it.streams }
                if (allStreams.isNotEmpty()) {
                    selection.pick(allStreams)?.let(::selectStream)
                }
            }
            val completed = withTimeoutOrNull(NEXT_EPISODE_HARD_TIMEOUT_MS) { autoSelectSettled.await() }
            innerJob.cancel()
            if (completed == null && !autoSelectTriggered) {
                val allStreams = PlayerStreamsRepository.episodeStreamsState.value.groups.flatMap { it.streams }
                if (allStreams.isNotEmpty()) {
                    selectedStream = selection.pick(allStreams)
                }
                finishWithoutSelection()
            }
        }

        // A debrid result that cannot be played (expired, no longer cached, a failed resolve) moves
        // on to the next source auto selection would pick when falling back is on, the way the
        // stream screen does. Only the last failure is shown.
        val resolveRun = selectedStream?.let { stream ->
            resolveWithSourceFallback<StreamItem, DirectDebridPlayableResult>(
                first = stream,
                maxSources = if (settings.sourceFallbackEnabled && settings.streamAutoPlayMode != StreamAutoPlayMode.MANUAL) settings.streamAutoPlayFallbackMaxSources else 0,
                resolve = { candidate ->
                    when (
                        val result = DirectDebridPlaybackResolver.resolveToPlayableStream(
                            candidate,
                            nextVideo.season,
                            nextVideo.episode,
                        )
                    ) {
                        is DirectDebridPlayableResult.Success -> PlayerSourceResolveAttempt.Resolved(result.stream)
                        else -> PlayerSourceResolveAttempt.Failed(result)
                    }
                },
                nextCandidate = { failed, triedKeys ->
                    nextSourceFallbackCandidate(
                        streams = PlayerStreamsRepository.episodeStreamsState.value.groups.flatMap { it.streams },
                        settings = settings,
                        triedKeys = triedKeys,
                        failedAddonId = failed.addonId,
                        failedInfoHash = failed.p2pInfoHash,
                    )
                },
            )
        }
        resolveRun?.failure?.let { result ->
            result.toastMessage()?.let { NuvioToastController.show(it) }
            PlayerStreamsRepository.loadEpisodeStreams(
                type = type,
                parentMetaId = parentMetaId,
                videoId = nextVideo.id,
                season = nextVideo.season,
                episode = nextVideo.episode,
                forceRefresh = true,
            )
        }
        val selected = resolveRun?.resolved
        onSearchingChanged(false)
        if (selected != null) {
            onSourceNameChanged((selected.name?.takeIf { it.isNotBlank() } ?: selected.addonName).trim())
            for (i in 3 downTo 1) {
                onCountdownChanged(i)
                delay(1000)
            }
            onEpisodeStreamSelected(selected, nextVideo, resolveRun.tried)
            onNextEpisodeCardVisibleChanged(false)
            onCountdownChanged(null)
            onSourceNameChanged(null)
        } else {
            onManualSelectionRequired(nextVideo)
            onNextEpisodeCardVisibleChanged(false)
        }
    }
}

/** How auto-play picks the next episode's source: the same answer for the search ahead and for the start itself. */
internal class NextEpisodeSelection(
    private val settings: PlayerSettingsUiState,
    currentStreamBingeGroup: String?,
    /** What you are listening to now; null when the file does not say. */
    private val language: String?,
    private val title: String?,
) {
    // Mirrors StreamAutoPlayPolicy.isEffectivelyEnabled: a user whose initial-playback source
    // gets auto-picked via "reuse last link" (or a reused binge group) shouldn't be prompted to
    // choose a source again just because they hit Next Episode instead of starting fresh.
    private val shouldAutoSelectInManualMode =
        settings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL &&
            (
                settings.streamAutoPlayNextEpisodeEnabled ||
                    settings.streamAutoPlayPreferBingeGroup ||
                    settings.streamReuseLastLinkEnabled
                )

    private val bingeGroupOnlyManualMode =
        shouldAutoSelectInManualMode &&
            (!settings.streamAutoPlayNextEpisodeEnabled ||
                !settings.streamAutoPlayNextEpisodeFallbackEnabled) &&
            settings.streamAutoPlayPreferBingeGroup

    private val effectiveMode = if (shouldAutoSelectInManualMode) {
        StreamAutoPlayMode.FIRST_STREAM
    } else {
        settings.streamAutoPlayMode
    }
    private val effectiveSource = if (shouldAutoSelectInManualMode) {
        StreamAutoPlaySource.ALL_SOURCES
    } else {
        settings.streamAutoPlaySource
    }
    private val effectiveSelectedAddons = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        settings.streamAutoPlaySelectedAddons
    }
    private val effectiveSelectedPlugins = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        settings.streamAutoPlaySelectedPlugins
    }
    private val effectiveRegex = if (shouldAutoSelectInManualMode) {
        ""
    } else {
        settings.streamAutoPlayRegex
    }
    private val preferredBingeGroup = if (settings.streamAutoPlayPreferBingeGroup) {
        currentStreamBingeGroup
    } else {
        null
    }

    private val installedAddonNames = AddonRepository.uiState.value.addons
        .enabledAddons()
        .map { it.displayTitle }
        .toSet() + UsenetPlayback.autoPlayAddonNames()
    private val debridSettings = DebridSettingsRepository.snapshot()

    /** You choose the source yourself. */
    val manual: Boolean get() = effectiveMode == StreamAutoPlayMode.MANUAL

    fun pick(streams: List<StreamItem>): StreamItem? =
        NextEpisodeCheck.pick(streams, language, title) { select(it, bingeGroupOnlyManualMode) }

    /** Only the same release as now: worth taking before all the others have answered. */
    fun pickSameRelease(streams: List<StreamItem>): StreamItem? =
        if (preferredBingeGroup == null) null
        else NextEpisodeCheck.pick(streams, language, title, onlyGood = true) { select(it, true) }

    private fun select(streams: List<StreamItem>, sameReleaseOnly: Boolean): StreamItem? =
        StreamAutoPlaySelector.selectAutoPlayStream(
            streams = streams,
            mode = effectiveMode,
            regexPattern = effectiveRegex,
            source = effectiveSource,
            installedAddonNames = installedAddonNames,
            selectedAddons = effectiveSelectedAddons,
            selectedPlugins = effectiveSelectedPlugins,
            preferredBingeGroup = preferredBingeGroup,
            preferBingeGroupInSelection = settings.streamAutoPlayPreferBingeGroup,
            bingeGroupOnly = sameReleaseOnly,
            debridEnabled = debridSettings.canResolvePlayableLinks,
            activeResolverProviderId = debridSettings.activeResolverProviderId,
        )
}

internal fun PlayerScreenRuntime.nextEpisodeSelection(): NextEpisodeSelection = NextEpisodeSelection(
    settings = playerSettingsUiState,
    currentStreamBingeGroup = currentStreamBingeGroup,
    language = audioTracks.firstOrNull { it.index == selectedAudioIndex }?.let(::selectedAudioLanguageTarget),
    title = title,
)

/** Some minutes ahead: the next episode's source is found, tried and, if it does not answer, replaced. */
internal fun PlayerScreenRuntime.preloadNextEpisodeSources() {
    val nextEp = nextEpisodeInfo ?: return
    if (nextEpisodePreloadedFor == nextEp.videoId || nextEp.hasAired != true) return
    val type = contentType ?: return
    // Offline: preloading streams is a network search; retry once connectivity returns.
    // With the episode list open, the search belongs to whoever is choosing there.
    if (isNetworkOffline() || showEpisodesPanel) return

    nextEpisodePreloadedFor = nextEp.videoId
    nextEpisodePreloadJob?.cancel()
    nextEpisodePreloadJob = scope.launch { secureNextEpisode(type, nextEp) }
}

private suspend fun PlayerScreenRuntime.secureNextEpisode(type: String, nextEp: NextEpisodeInfo) {
    val downloaded = DownloadsRepository.findPlayableDownload(
        parentMetaId = parentMetaId,
        seasonNumber = nextEp.season,
        episodeNumber = nextEp.episode,
        videoId = nextEp.videoId,
    )
    if (downloaded != null) return
    NextEpisodeCheck.forget()
    val selection = nextEpisodeSelection()
    for (round in 0 until SECURE_ROUNDS) {
        delay(round * SECURE_PAUSE_MS)
        if (isNetworkOffline() || showEpisodesPanel) continue
        PlayerStreamsRepository.loadEpisodeStreams(
            type = type,
            parentMetaId = parentMetaId,
            videoId = nextEp.videoId,
            season = nextEp.season,
            episode = nextEp.episode,
            forceRefresh = round > 0,
        )
        withTimeoutOrNull(SECURE_SEARCH_MS) { PlayerStreamsRepository.episodeStreamsState.first { !it.isAnyLoading } }
        if (!PlayerStreamsRepository.holdsEpisode(nextEp.videoId)) return
        val streams = PlayerStreamsRepository.episodeStreamsState.value.groups.flatMap { it.streams }
        if (selection.manual && streams.isNotEmpty()) return
        var tried = 0
        while (tried < SECURE_SOURCES) {
            val candidate = selection.pick(streams)?.takeUnless(NextEpisodeCheck::knownDead) ?: break
            tried++
            val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(candidate, nextEp.season, nextEp.episode)
            if (resolved is DirectDebridPlayableResult.Success && NextEpisodeCheck.reachable(resolved.stream)) return
            NextEpisodeCheck.markDead(candidate)
        }
        // Sources there, but none of the kind you want: asking again would not change that.
        if (tried == 0 && streams.isNotEmpty()) return
    }
}

internal fun PlayerScreenRuntime.cancelNextEpisodePreload() {
    nextEpisodePreloadJob?.cancel()
    nextEpisodePreloadJob = null
}

private const val SECURE_ROUNDS = 3
private const val SECURE_SOURCES = 4
private const val SECURE_PAUSE_MS = 20_000L
private const val SECURE_SEARCH_MS = 60_000L
