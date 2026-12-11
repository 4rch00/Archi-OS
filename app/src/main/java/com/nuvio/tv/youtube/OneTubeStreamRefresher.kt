package com.nuvio.tv.youtube

/**
 * Lets the shared player ask OneTube for fresh stream links when YouTube rejects the ones it is
 * playing (HTTP 403). The view model owns the format cache, so the player goes through this
 * holder instead of holding the view model itself.
 */
internal object OneTubeStreamRefresher {
    @Volatile private var owner: YouTubeViewModel? = null
    @Volatile private var refreshImpl: (suspend (videoId: String, title: String) -> YtPlayable?)? = null

    fun register(viewModel: YouTubeViewModel) {
        owner = viewModel
        refreshImpl = { videoId, title -> viewModel.refreshPlayable(videoId, title) }
    }

    fun unregister(viewModel: YouTubeViewModel) {
        if (owner === viewModel) {
            owner = null
            refreshImpl = null
        }
    }

    val isRegistered: Boolean get() = refreshImpl != null

    suspend fun refresh(videoId: String, title: String): YtPlayable? =
        refreshImpl?.invoke(videoId, title)
}
