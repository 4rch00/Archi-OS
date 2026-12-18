package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class OnDemandContinueWatchingInput(
    val progress: List<WatchProgress>,
    val enabled: Boolean,
    val hasContent: Boolean,
    val dismissedNextUpKeys: Set<String>
)

/**
 * The On Demand titles you started, for their own Continue Watching row on Nuvio's Home.
 *
 * On Demand playback stores progress under the `nuviovod:<uid>` content id. Nuvio's normal
 * Continue Watching pipeline cannot resolve those ids through addons, so this maps them back
 * to the provider's own items instead (and the normal row leaves them to this one). Completed
 * series episodes become provider Next Up cards; in-progress entries stay as they are.
 */
internal fun HomeViewModel.observeOnDemandContinueWatching() {
    viewModelScope.launch {
        combine(
            watchProgressRepository.allProgress,
            liveTvPreferences.settings
                .map { it.onDemandEnabled && it.onDemandHomeRowEnabled }
                .distinctUntilChanged(),
            // Nuvio's own master switch for Continue Watching applies to this row too.
            layoutPreferenceDataStore.continueWatchingEnabled,
            combine(
                onDemandRepository.hasContent,
                traktSettingsDataStore.dismissedNextUpKeys
            ) { hasContent, dismissed -> hasContent to dismissed }
        ) { progress, onDemandEnabled, continueWatchingEnabled, contentAndDismissed ->
            OnDemandContinueWatchingInput(
                progress = progress,
                enabled = onDemandEnabled && continueWatchingEnabled,
                hasContent = contentAndDismissed.first,
                dismissedNextUpKeys = contentAndDismissed.second
            )
        }
            .map { input ->
                if (!input.enabled || !input.hasContent) {
                    emptyList()
                } else {
                    buildOnDemandContinueWatchingItems(
                        progressList = input.progress,
                        dismissedNextUpKeys = input.dismissedNextUpKeys,
                        itemForUid = { uid -> onDemandRepository.itemByUid(uid) },
                        infoForItem = { item -> onDemandRepository.info(item) }
                    )
                }
            }
            .flowOn(Dispatchers.IO)
            .collect { items ->
                _uiState.update { state ->
                    if (state.onDemandContinueWatchingItems == items) state
                    else state.copy(onDemandContinueWatchingItems = items)
                }
            }
    }
}
