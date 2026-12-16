package com.nuvio.app.features.autosync

import kotlinx.coroutines.CoroutineScope

/** No embedded-timeline prefetch on desktop: parsing the container is left to the player. */
internal actual object EmbeddedSubtitleTimelineLoader {
    actual fun prefetch(
        scope: CoroutineScope,
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
    ) = Unit

    actual suspend fun load(
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
    ): IndexedEmbeddedTimeline? = null
}
