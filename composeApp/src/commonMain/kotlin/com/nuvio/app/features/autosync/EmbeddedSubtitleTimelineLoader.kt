package com.nuvio.app.features.autosync

import kotlinx.coroutines.CoroutineScope

/**
 * Player-independent embedded subtitle timeline loader. The Android actual reads Matroska/MP4
 * indexes over HTTP ranges; other platforms no-op (their players index natively).
 */
internal expect object EmbeddedSubtitleTimelineLoader {
    /**
     * Starts loading the index in [scope] so a later [load] finds it cached or joins the
     * in-flight download instead of starting from zero when AutoSync runs.
     */
    fun prefetch(
        scope: CoroutineScope,
        sourceUrl: String,
        sourceHeaders: Map<String, String> = emptyMap(),
    )

    suspend fun load(
        sourceUrl: String,
        sourceHeaders: Map<String, String> = emptyMap(),
    ): IndexedEmbeddedTimeline?
}

internal data class IndexedEmbeddedTimeline(
    val tracks: List<ReferenceTrack>,
    val source: String,
    val bytesDownloaded: Long,
    val rangeRequests: Int,
    val loadMs: Long,
    val skipLiveFallbackWait: Boolean = false,
    val noSubtitleTracks: Boolean = false,
)
