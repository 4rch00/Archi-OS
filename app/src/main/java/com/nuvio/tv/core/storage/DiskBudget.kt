package com.nuvio.tv.core.storage

import android.content.Context
import android.util.Log

/**
 * How much disk the app's own caches may take. Many TVs sell with 8 GB and keep half of it for
 * themselves, so there the caches stay small and leave the room to the owner's apps.
 */
object DiskBudget {
    private const val MB = 1024L * 1024L
    private const val SMALL_TOTAL_BYTES = 10L * 1024L * MB
    private const val LOW_FREE_BYTES = 1024L * MB

    @Volatile
    private var small: Boolean? = null

    fun isSmall(context: Context): Boolean = small ?: runCatching {
        val dir = context.applicationContext.filesDir
        isSmall(dir.totalSpace, dir.usableSpace)
    }.getOrDefault(false).also {
        small = it
        if (it) Log.i("DiskBudget", "Little storage on this device: small caches")
    }

    /** [normalMb] with room to spare, [smallMb] on a device that is short of it. */
    fun bytes(context: Context, normalMb: Int, smallMb: Int): Long =
        (if (isSmall(context)) smallMb else normalMb) * MB

    internal fun isSmall(totalBytes: Long, freeBytes: Long): Boolean =
        totalBytes in 1 until SMALL_TOTAL_BYTES || (totalBytes > 0 && freeBytes < LOW_FREE_BYTES)
}
