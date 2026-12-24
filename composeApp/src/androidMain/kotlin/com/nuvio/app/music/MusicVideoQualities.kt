package com.nuvio.app.music

import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The part of one format that decides whether its picture height can be played here. */
internal data class VideoFormatShape(
    val mimeType: String?,
    val height: Int,
    val isOtf: Boolean,
    val isSabr: Boolean,
)

/**
 * The picture heights a video really comes in, tallest first. Only video formats that can be played count: live
 * (OTF) and SABR-only formats are left out, and so are formats that carry no height.
 */
internal fun videoHeightsOf(formats: List<VideoFormatShape>): List<Int> =
    formats
        .asSequence()
        .filter { (it.mimeType ?: "").startsWith("video/") && it.height > 0 && !it.isOtf && !it.isSabr }
        .map { it.height }
        .distinct()
        .sortedDescending()
        .toList()

/**
 * The heights [videoId] comes in on YouTube, tallest first, read from the engine's format list. One request, no
 * client switching: it never changes the stream the player is using. Empty when the engine answers without video
 * formats, or for a local, addon or other non-YouTube id.
 *
 * Needs [MusicStreamResolver.init] to have run, as it does before any music plays.
 */
suspend fun availableVideoHeights(videoId: String): List<Int> = withContext(Dispatchers.IO) {
    // YouTube ids are eleven characters with no colon; local:, webdav:, navidrome: and addon ids all have one
    if (videoId.isBlank() || videoId.contains(':')) return@withContext emptyList()
    try {
        val manager: ServiceManager = YouTubeServiceManager.instance()
        val info = manager.mediaItemService.getFormatInfoObserve(videoId).blockingFirst()
        val shapes = (info.adaptiveFormats.orEmpty() + info.urlFormats.orEmpty()).map { format ->
            VideoFormatShape(
                mimeType = format.mimeType,
                height = format.height,
                isOtf = format.isOtf,
                isSabr = format.formatType == MediaFormat.FORMAT_TYPE_SABR,
            )
        }
        videoHeightsOf(shapes)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        emptyList()
    }
}
