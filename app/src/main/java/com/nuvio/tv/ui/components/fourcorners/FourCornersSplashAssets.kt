package com.nuvio.tv.ui.components.fourcorners

import android.content.Context
import android.graphics.BitmapFactory
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppIconOption

/**
 * One-launch cache for the start-up animation. MainActivity prewarms it on a background thread, so
 * decoding the name does not stall the first frames.
 */
object FourCornersSplashAssets {
    // The active composition owns the strong reference; a finished intro must not pin its bitmap.
    private var cached: java.lang.ref.WeakReference<FourCornersSplashRenderer>? = null

    fun prewarm(context: Context, option: AppIconOption) {
        prepare(context)
    }

    @Suppress("UNUSED_PARAMETER")
    @Synchronized
    fun renderer(context: Context, option: AppIconOption): FourCornersSplashRenderer? {
        // Transfer ownership. A second activity must never share the same paints.
        val result = prepare(context)
        cached = null
        return result
    }

    @Synchronized
    private fun prepare(context: Context): FourCornersSplashRenderer? {
        cached?.get()?.let { return it }
        val options = BitmapFactory.Options().apply { inScaled = false }
        val word = BitmapFactory.decodeResource(
            context.applicationContext.resources, R.drawable.nuvio_one_splash_type, options
        ) ?: return null
        return FourCornersSplashRenderer(word).also { cached = java.lang.ref.WeakReference(it) }
    }
}
