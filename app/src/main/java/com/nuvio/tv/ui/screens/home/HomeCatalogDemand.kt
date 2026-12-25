package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import kotlinx.coroutines.flow.collectLatest

internal data class HomeCatalogDemand(val visible: List<String>, val ahead: List<String>)

internal fun homeCatalogDemand(
    first: Int, last: Int, lowRam: Boolean, placeholderAt: (Int) -> String?
): HomeCatalogDemand {
    if (first < 0 || last < first) return HomeCatalogDemand(emptyList(), emptyList())
    val ahead = if (lowRam) 2 else 4
    return HomeCatalogDemand(
        (first..last).mapNotNull(placeholderAt),
        (last + 1..last + ahead).mapNotNull(placeholderAt)
    )
}

@Composable
internal fun ObserveHomeCatalogDemand(
    state: LazyListState,
    request: (String) -> Unit,
    prefetch: suspend (List<String>) -> Unit,
    placeholderAt: (Int) -> String?
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestRow = rememberUpdatedState(placeholderAt)
    val latestRequest = rememberUpdatedState(request)
    val latestPrefetch = rememberUpdatedState(prefetch)
    LaunchedEffect(state, lifecycle) {
        val lowRam = MemoryBudget.isLowRamTier
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Observe the keys as well as indices. An empty or failed row can expose
            // another placeholder without moving the viewport at all.
            snapshotFlow {
                val visible = state.layoutInfo.visibleItemsInfo
                homeCatalogDemand(visible.firstOrNull()?.index ?: -1,
                    visible.lastOrNull()?.index ?: -1, lowRam, latestRow.value)
            }.collectLatest { demand ->
                demand.visible.forEach(latestRequest.value)
                latestPrefetch.value(demand.ahead)
            }
        }
    }
}
