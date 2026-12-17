package com.nuvio.app.livetv.data

/** Where a moment in a series channel's loop falls: which episode, and how far into it. */
data class SeriesSlot(
    val episode: SeriesEpisode,
    val index: Int,
    /** How far into [episode] this moment is. */
    val offsetMs: Long,
    /** Wall-clock start of this showing of [episode]. */
    val startsMs: Long
)
