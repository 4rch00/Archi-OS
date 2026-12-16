package com.nuvio.app.livetv.data

/**
 * One item in a 24/7 channel's loop: an episode, or a whole film (season/episode null). Its addon
 * video id is what streams are asked for; [parentType]/[parentId] say which title it belongs to
 * (blank on plain series channels, where the channel's own series ref supplies them), and
 * [parentTitle] is that title's name for the guide.
 */
data class SeriesEpisode(
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val title: String,
    val durationMs: Long,
    val parentType: String = "",
    val parentId: String = "",
    val parentTitle: String = ""
)
