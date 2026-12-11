package com.nuvio.tv.youtube

/** Avoids making OneTube VOD playback wait on the general-purpose player's larger startup buffer. */
internal object OneTubeStartupBufferPolicy {
    const val MAX_INITIAL_BUFFER_MS = 2_500
    /**
     * Steady-state caps for OneTube VOD. googlevideo answers segment requests near the playhead
     * reliably; letting the loader race far ahead (the general player's 50s+ window, hundreds of
     * MB on high-bitrate representations) gets requests rejected with HTTP 403 on some videos.
     */
    const val MAX_BUFFER_MS = 20_000
    const val MAX_TARGET_BUFFER_BYTES = 24 * 1024 * 1024
    const val MAX_TARGET_BUFFER_MB = 24

    fun initialBufferMs(configuredMs: Int): Int =
        configuredMs.coerceAtLeast(1).coerceAtMost(MAX_INITIAL_BUFFER_MS)

    fun maxBufferMs(configuredMs: Int): Int =
        configuredMs.coerceAtLeast(1).coerceAtMost(MAX_BUFFER_MS)

    fun targetBufferBytes(configuredBytes: Long): Long =
        configuredBytes.coerceAtLeast(1L).coerceAtMost(MAX_TARGET_BUFFER_BYTES.toLong())
}
