package com.nuvio.tv.core.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/**
 * Old sticks have 1 GB for everything, the system included. There nothing runs beside the page that is open:
 * no lists fetched ahead, no rows for the launcher, no jobs after switching on. The same on every device where
 * the app broke down twice in a row right after opening. Not a setting: nobody has to know about it.
 */
internal object SafeStart {
    private const val OPEN = "opened_without_success"
    private const val SETTLED_MS = 60_000L
    private var store: SharedPreferences? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    var active: Boolean = false
        private set

    fun init(context: Context) {
        val kept = context.getSharedPreferences("safe_start", Context.MODE_PRIVATE)
        store = kept
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
        active = memory.totalMem in 1L..1_400_000_000L || kept.getInt(OPEN, 0) >= 2
    }

    /** Written down before anything can go wrong; taken back once the app has run for a minute or was left in peace. */
    fun opened() {
        val kept = store ?: return
        kept.edit().putInt(OPEN, kept.getInt(OPEN, 0) + 1).commit()
        main.removeCallbacksAndMessages(null)
        main.postDelayed(::fine, SETTLED_MS)
    }

    fun fine() {
        main.removeCallbacksAndMessages(null)
        store?.edit()?.putInt(OPEN, 0)?.apply()
    }
}
