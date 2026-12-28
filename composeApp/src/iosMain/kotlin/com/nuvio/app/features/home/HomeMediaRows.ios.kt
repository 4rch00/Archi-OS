package com.nuvio.app.features.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal actual object HomeYouTubeContinueWatchingSource {
    private val enabledState = MutableStateFlow(false)
    private val itemState = MutableStateFlow(emptyList<HomeYouTubeContinueWatchingItem>())
    actual val enabled: StateFlow<Boolean> = enabledState
    actual val items: StateFlow<List<HomeYouTubeContinueWatchingItem>> = itemState
    actual fun setEnabled(enabled: Boolean) = Unit
    actual suspend fun refresh() = Unit
    actual fun hide(videoId: String) = Unit
}

internal actual object HomeLiveTvFavoritesSource {
    private val itemState = MutableStateFlow(emptyList<HomeLiveTvFavoriteChannel>())
    actual val items: StateFlow<List<HomeLiveTvFavoriteChannel>> = itemState
    actual val shown: StateFlow<Boolean> = MutableStateFlow(false)
    actual fun setShown(shown: Boolean) = Unit
    actual fun refresh() = Unit
}
