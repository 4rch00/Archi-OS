package com.nuvio.tv.ui.screens.detail

data class DetailEntryEpisodeFocus(val videoId: String, val season: Int, val episode: Int) {
    companion object {
        internal fun fromRouteArgs(videoId: String?, season: String?, episode: String?): DetailEntryEpisodeFocus? {
            return DetailEntryEpisodeFocus(
                videoId.orEmpty(),
                season?.toIntOrNull() ?: return null,
                episode?.toIntOrNull() ?: return null
            )
        }
    }
}
