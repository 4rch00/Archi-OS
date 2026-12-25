package com.nuvio.tv.livetv.data

/**
 * Memory choices for Live TV on small-heap boxes. A single playlist can be far larger than a
 * TV's heap can hold comfortably, so guide reads and listings tighten when the heap is small
 * and the playlist is large. The full guide always stays in SQLite; only the in-memory extras
 * and background fill are limited.
 */
internal object LiveTvMemoryPolicy {
    const val LOW_HEAP_MAX_MB = 512L
    const val LARGE_PLAYLIST_CHANNELS = 50_000
    const val LOW_HEAP_GUIDE_CHANNELS = 64
    const val LOW_HEAP_GUIDE_PROGRAMS = 6_000
    const val CONSTRAINED_GUIDE_CHANNELS = 64
    const val CONSTRAINED_GUIDE_PROGRAMS = 6_000
    const val CONSTRAINED_BACKGROUND_GUIDE_CHANNELS = 1_024
    const val NORMAL_GUIDE_CHANNELS = 400
    const val NORMAL_GUIDE_PROGRAMS = 80_000
    const val LOW_HEAP_IMAGE_CACHE_PERCENT = 0.10

    // Leave more headroom before a retry than the 85% stop threshold during parsing.
    fun deferGuideRetry(used: Long, max: Long, channels: Int): Boolean =
        isSmallLiveTvHeap(max) && channels >= LARGE_PLAYLIST_CHANNELS && used >= max * 0.75

    data class Limits(
        val lowHeap: Boolean,
        val largePlaylist: Boolean,
        val constrained: Boolean,
        /** Channels whose whole guide window may be prefetched for the open group. */
        val guidePrefetchChannels: Int,
        /** Channels of extra browsed hours kept in memory. */
        val guideRangeChannels: Int,
        /** Programs of extra browsed hours kept in memory. */
        val guideRangePrograms: Int,
        /** Channels filled with now/next in the background; the rest load as they come on screen. */
        val backgroundGuideChannels: Int,
        /** Coil memory-cache share for low-heap boxes; null keeps the device-RAM choice. */
        val imageCachePercent: Double?,
    )

    fun limits(heapMb: Long, channelCount: Int): Limits {
        val lowHeap = heapMb in 1 until LOW_HEAP_MAX_MB
        val largePlaylist = channelCount >= LARGE_PLAYLIST_CHANNELS
        val constrained = lowHeap && largePlaylist
        val rangeChannels = when {
            constrained -> CONSTRAINED_GUIDE_CHANNELS
            lowHeap -> LOW_HEAP_GUIDE_CHANNELS
            else -> NORMAL_GUIDE_CHANNELS
        }
        val rangePrograms = when {
            constrained -> CONSTRAINED_GUIDE_PROGRAMS
            lowHeap -> LOW_HEAP_GUIDE_PROGRAMS
            else -> NORMAL_GUIDE_PROGRAMS
        }
        return Limits(
            lowHeap = lowHeap,
            largePlaylist = largePlaylist,
            constrained = constrained,
            guidePrefetchChannels = when {
                constrained -> CONSTRAINED_GUIDE_CHANNELS
                lowHeap -> 128
                else -> NORMAL_GUIDE_CHANNELS
            },
            guideRangeChannels = rangeChannels,
            guideRangePrograms = rangePrograms,
            backgroundGuideChannels = if (constrained) CONSTRAINED_BACKGROUND_GUIDE_CHANNELS else Int.MAX_VALUE,
            imageCachePercent = if (lowHeap) LOW_HEAP_IMAGE_CACHE_PERCENT else null,
        )
    }
}
