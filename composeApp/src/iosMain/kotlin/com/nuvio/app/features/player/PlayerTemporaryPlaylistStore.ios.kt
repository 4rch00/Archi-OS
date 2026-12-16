package com.nuvio.app.features.player

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.writeToFile

/** Writes a sanitized HLS master playlist to a temp file; null when it can't be written. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun writeTemporaryHlsPlaylist(playlistText: String): String? = runCatching {
    val path = NSTemporaryDirectory().trimEnd('/') +
        "/nuvio_player_quality_${NSUUID().UUIDString}.m3u8"
    val written = NSString.create(string = playlistText)
        .writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    if (!written) error("Unable to write HLS playlist")
    NSURL.fileURLWithPath(path).absoluteString ?: "file://$path"
}.getOrNull()
