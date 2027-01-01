package com.nuvio.app.core.device

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.home.PosterServices
import com.nuvio.app.features.seerr.SeerrStorage

private const val KEY = "device_power"
private const val SIGNS = "poster_signs"
private var watching = false

/** Looks at the phone once and then at every picture it draws anyway; that costs next to nothing. */
internal fun watchDevice(activity: Activity) {
    val app = activity.applicationContext
    if (!watching) {
        watching = true
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        DevicePower.start(
            memoryMb = memory.totalMem / (1024 * 1024), cores = Runtime.getRuntime().availableProcessors(), weak = manager?.isLowRamDevice == true,
            version = AppVersionConfig.VERSION_NAME, saved = SeerrStorage.loadShared(KEY), save = { SeerrStorage.saveShared(KEY, it) },
        )
        com.nuvio.app.core.sync.SetupLeader.start(android.os.Build.MODEL, "mobile")
        com.nuvio.app.features.home.components.HomeStreamingChoice.start(java.util.Locale.getDefault().country)
        PosterServices.start(java.util.Locale.getDefault().country, runCatching { SeerrStorage.loadShared(SIGNS) }.getOrNull(), System.currentTimeMillis() / 86_400_000) { SeerrStorage.saveShared(SIGNS, it) }
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                // In front and short of memory; in the background it is none of our business.
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) DevicePower.memoryIsShort()
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        })
    }
    runCatching {
        activity.window.addOnFrameMetricsAvailableListener({ _, metrics, _ ->
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 1L) DevicePower.drew(metrics.getMetric(FrameMetrics.TOTAL_DURATION) > LATE_NS)
        }, Handler(Looper.getMainLooper()))
    }
}

/** More than two pictures at 60 a second: that can be seen. */
private const val LATE_NS = 40_000_000L
