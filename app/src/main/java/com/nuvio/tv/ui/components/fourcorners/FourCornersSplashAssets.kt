package com.nuvio.tv.ui.components.fourcorners

import android.content.Context
import com.nuvio.tv.domain.model.AppIconOption

/**
 * One-launch cache for the selected palette's renderer. MainActivity prewarms this on a
 * background thread right after startup so decoding type.png, tinting it, building geometry
 * and constructing glow masks do not stall the first animated frames.
 */
object FourCornersSplashAssets {
    // Called only from background work. The active composition owns the strong
    // reference; a finished intro must not pin bitmaps for the process lifetime.
    private var cachedOption: AppIconOption? = null
    private var cachedRenderer: java.lang.ref.WeakReference<FourCornersSplashRenderer>? = null

    fun prewarm(context: Context, option: AppIconOption) {
        prepare(context, option)
    }

    @Synchronized
    fun renderer(context: Context, option: AppIconOption): FourCornersSplashRenderer? {
        // Transfer ownership. A second activity must never mutate the same paths or paints.
        val result = prepare(context, option)
        cachedRenderer = null
        return result
    }

    @Synchronized
    private fun prepare(context: Context, option: AppIconOption): FourCornersSplashRenderer? {
        if (cachedOption == option) cachedRenderer?.get()?.let { return it }
        val palette = FourCornersPalettes.forOption(option)
        FourCornersGeometry.warmUp()
        val bitmap = prepareFourCornersWordmark(context.applicationContext, palette) ?: return null
        val renderer = FourCornersSplashRenderer(palette, bitmap)
        cachedOption = option
        cachedRenderer = java.lang.ref.WeakReference(renderer)
        return renderer
    }
}
