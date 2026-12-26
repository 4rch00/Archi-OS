package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.FilenameEpisodeMatcher
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video

/** How auto-play picks the next episode's source: the same answer for the search ahead and for the start itself. */
internal class NextEpisodeSelection(
    private val playerSettings: PlayerSettings,
    private val currentStreamBingeGroup: String?,
    private val installedAddonNames: Set<String>,
    val sourceOrder: List<String>,
    private val preferredServerNames: Set<String>,
    /** The file name the next episode of this release should have. */
    private val nextFilename: String?,
    /** What you are listening to now; null when the file does not say. */
    private val language: String?,
    private val title: String?,
) {
    private val shouldAutoSelectInManualMode =
        playerSettings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL &&
            (
                playerSettings.streamAutoPlayNextEpisodeEnabled ||
                    playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode
                )
    private val bingeGroupOnlyManualMode =
        shouldAutoSelectInManualMode &&
            (!playerSettings.streamAutoPlayNextEpisodeEnabled ||
                !playerSettings.streamAutoPlayNextEpisodeFallbackEnabled) &&
            playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode
    private val effectiveMode = if (shouldAutoSelectInManualMode) {
        StreamAutoPlayMode.FIRST_STREAM
    } else {
        playerSettings.streamAutoPlayMode
    }
    private val effectiveSource = if (shouldAutoSelectInManualMode) {
        StreamAutoPlaySource.ALL_SOURCES
    } else {
        playerSettings.streamAutoPlaySource
    }
    private val effectiveSelectedAddons = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        playerSettings.streamAutoPlaySelectedAddons
    }
    private val effectiveSelectedPlugins = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        playerSettings.streamAutoPlaySelectedPlugins
    }
    private val effectiveRegex = if (shouldAutoSelectInManualMode) {
        ""
    } else {
        playerSettings.streamAutoPlayRegex
    }

    /** You choose the source yourself. */
    val manual: Boolean get() = effectiveMode == StreamAutoPlayMode.MANUAL

    fun pick(data: List<AddonStreams>): Stream? =
        NextEpisodeCheck.pick(ordered(data), language, title) {
            select(it, sameRelease = playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode, sameReleaseOnly = bingeGroupOnlyManualMode)
        }

    /** Only the same release as now: worth taking before all the others have answered. */
    fun pickSameRelease(data: List<AddonStreams>): Stream? {
        if (currentStreamBingeGroup == null || !playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode) return null
        return NextEpisodeCheck.pick(ordered(data), language, title, onlyGood = true) { streams ->
            // Release and file name together are the most precise.
            StreamAutoPlaySelector.selectEarlyBingeGroupMatch(streams.filter(::isNextFile), currentStreamBingeGroup)
                ?: select(streams, sameRelease = true, sameReleaseOnly = true)
        }
    }

    fun pickSameFile(data: List<AddonStreams>): Stream? =
        NextEpisodeCheck.pick(ordered(data), language, title, onlyGood = true) { it.firstOrNull(::isNextFile) }

    private fun isNextFile(stream: Stream): Boolean =
        nextFilename != null && !stream.isExternal() && FilenameEpisodeMatcher.matches(stream.behaviorHints?.filename, nextFilename)

    private fun ordered(data: List<AddonStreams>): List<Stream> = StreamAutoPlaySelector.orderAddonStreams(
        data.withoutAddonsWhenContinuingPlugin(currentStreamBingeGroup),
        sourceOrder,
        preferredServerNames
    ).flatMap { it.streams }

    private fun select(streams: List<Stream>, sameRelease: Boolean, sameReleaseOnly: Boolean): Stream? =
        StreamAutoPlaySelector.selectAutoPlayStream(
            streams = streams,
            mode = effectiveMode,
            regexPattern = effectiveRegex,
            source = effectiveSource,
            installedAddonNames = installedAddonNames,
            selectedAddons = effectiveSelectedAddons,
            selectedPlugins = effectiveSelectedPlugins,
            preferredBingeGroup = currentStreamBingeGroup.takeIf { sameRelease },
            preferBingeGroupInSelection = sameRelease,
            bingeGroupOnly = sameReleaseOnly,
            qualityRules = playerSettings.streamQualityRules,
            lowQualityGroups = playerSettings.streamLowQualityGroups
        )
}

internal suspend fun PlayerRuntimeController.nextEpisodeSelection(
    playerSettings: PlayerSettings,
    nextVideo: Video,
    type: String
): NextEpisodeSelection {
    val addons = streamAddonsFor(nextVideo.id)
    val state = _uiState.value
    return NextEpisodeSelection(
        playerSettings = playerSettings,
        currentStreamBingeGroup = currentStreamBingeGroup,
        installedAddonNames = addons.map { it.displayName }.toSet(),
        sourceOrder = streamSourceOrder(addons),
        preferredServerNames = serverStreams.preferredSourceNames(type, nextVideo.id),
        nextFilename = FilenameEpisodeMatcher.buildNextFilename(
            filename = currentFilename.orEmpty(),
            currentSeason = state.currentSeason,
            currentEpisode = state.currentEpisode ?: 0,
            nextSeason = nextVideo.season,
            nextEpisode = nextVideo.episode ?: 0
        ) ?: currentFilename?.takeIf { it.isNotBlank() },
        language = state.audioTracks.getOrNull(state.selectedAudioTrackIndex)?.language
            ?.let(PlayerSubtitleUtils::normalizeLanguageCode),
        title = contentName
    )
}
