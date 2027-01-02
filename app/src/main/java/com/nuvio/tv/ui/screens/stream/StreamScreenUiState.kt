package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus

data class StreamScreenUiState(
    val isLoading: Boolean = true,
    val isDirectAutoPlayFlow: Boolean = false,
    val showDirectAutoPlayOverlay: Boolean = false,
    val autoPlayDecided: Boolean = false,
    val externalPlayerOverlayVisible: Boolean = false,
    val directAutoPlayMessage: String? = null,
    val directAutoPlayProgress: Float? = null,
    val videoId: String = "",
    val contentType: String = "",
    val title: String = "",
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    // Episode-specific fields
    val season: Int? = null,
    val episode: Int? = null,
    val episodeName: String? = null,
    val runtime: Int? = null,
    // Movie-specific fields
    val genres: String? = null,
    val year: String? = null,
    val rating: String? = null,
    val ageRating: String? = null,
    /** What the episode or the film is about. */
    val about: String? = null,
    val addonStreams: List<AddonStreams> = emptyList(),
    val allStreams: List<Stream> = emptyList(),
    val selectedAddonFilter: String? = null, // null means "All"
    val filteredStreams: List<Stream> = emptyList(),
    val availableAddons: List<String> = emptyList(),
    val sourceChips: List<SourceChipItem> = emptyList(),
    /** So many sources have not been asked yet. */
    val moreSources: Int = 0,
    // Smart-style list controls: sort, Instant only filter, and whether those choices are saved for every title.
    val listSort: com.nuvio.tv.data.local.StreamListSort = com.nuvio.tv.data.local.StreamListSort.SOURCE_ORDER,
    val instantOnly: Boolean = false,
    // Play best on: the list stays in add-on order (no quality sort).
    val playBestEnabled: Boolean = true,
    val listFilters: com.nuvio.tv.core.player.StreamListFilters = com.nuvio.tv.core.player.StreamListFilters(),
    val rememberListChoices: Boolean = true,
    val autoPlayStream: Stream? = null,
    val autoPlayPlaybackInfo: StreamPlaybackInfo? = null,
    val error: String? = null,
    val playbackErrorMessage: String? = null
) {
    val isEpisode: Boolean get() = season != null && episode != null
}

sealed class StreamScreenEvent {
    data class OnAddonFilterSelected(val addonName: String?) : StreamScreenEvent()
    data class OnListSortSelected(val sort: com.nuvio.tv.data.local.StreamListSort) : StreamScreenEvent()
    data class OnInstantOnlyChanged(val enabled: Boolean) : StreamScreenEvent()
    data class OnListFiltersChanged(val filters: com.nuvio.tv.core.player.StreamListFilters) : StreamScreenEvent()
    data class OnRememberListChoicesChanged(val enabled: Boolean) : StreamScreenEvent()
    data object OnClearListFilters : StreamScreenEvent()
    data class OnStreamSelected(val stream: Stream) : StreamScreenEvent()
    data object OnAutoPlayConsumed : StreamScreenEvent()
    data object OnRefresh : StreamScreenEvent()
    data object OnMoreSources : StreamScreenEvent()
    data object OnRetry : StreamScreenEvent()
    data object OnBackPress : StreamScreenEvent()
    data object OnResume : StreamScreenEvent()
}

data class SharedStream(
    val hostName: String,
    val stream: Stream
)
