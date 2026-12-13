package com.nuvio.tv.core

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Whether any of the app's activities is started. Background work that only matters while the
 * user can see it (the Trakt progress ticker) checks this instead of running around the clock.
 */
object AppForeground : Application.ActivityLifecycleCallbacks {
    @Volatile var isForeground = true
        private set

    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        synchronized(this) {
            started += 1
            isForeground = true
        }
    }

    override fun onActivityStopped(activity: Activity) {
        synchronized(this) {
            started = (started - 1).coerceAtLeast(0)
            if (started == 0 && !activity.isChangingConfigurations) isForeground = false
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
