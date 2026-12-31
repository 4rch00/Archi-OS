package com.nuvio.tv.livetv.data

/** Live TV buffering and Sports refreshes share the same Java heap limit. */
internal fun isSmallLiveTvHeap(maxHeapBytes: Long): Boolean =
    maxHeapBytes in 1L..(384L shl 20)

/**
 * What Live TV may count on. A stick with 2 GB lets the app grow to 512 MB, but the picture, the decoder and the
 * system need the same memory: long before that limit it stalls and Android closes the app. So Live TV starts
 * saving there as if it had 384 MB.
 */
internal fun liveTvHeapBytes(): Long {
    val max = Runtime.getRuntime().maxMemory()
    if (!com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier) return max
    return minOf(max, 384L shl 20, com.nuvio.tv.ui.screens.settings.MemoryBudget.heapMb shl 20)
}
