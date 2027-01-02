package com.nuvio.tv.core.diagnostics

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeoutException

/**
 * Keeps the last uncaught crash on the device, so the debug report can show it. Before this, a
 * crash left no trace in the report: the in-memory log is gone once the process dies.
 *
 * The handler only writes a file; the crash then goes on to the normal handler, so the system's
 * crash dialog and any other crash reporting behave as before.
 *
 * One kind is not passed on, see [isSystemStall].
 */
object CrashCapture {
    private const val FILE_NAME = "last_crash.txt"

    fun install(app: Application) {
        com.nuvio.tv.livetv.data.FavoriteKeeper.init(app)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (isSystemStall(thread.name, error)) {
                runCatching { LiveTvLoadReport.add("Ignored a system clean-up timeout: ${error.message.orEmpty().take(120)}") }
                return@setDefaultUncaughtExceptionHandler
            }
            runCatching {
                val text = buildString {
                    appendLine("time=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                    appendLine("thread=${thread.name}")
                    appendLine("uptimeMs=${SystemClock.uptimeMillis()}")
                    append(error.stackTraceToString().take(12_000))
                }
                File(app.filesDir, FILE_NAME).writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Android closes an app when one of its own clean-up steps takes longer than 10 seconds, which
     * happens on a box that is short of memory or was paused for a moment. Nothing in the app has
     * failed then, and the clean-up simply goes on, so the app stays open. Android's watching thread
     * ends after this, so it happens at most once per start.
     */
    internal fun isSystemStall(threadName: String, error: Throwable): Boolean =
        threadName == "FinalizerWatchdogDaemon" && error is TimeoutException

    /** The last crash's details, or null when none was saved. */
    fun lastCrash(context: Context): String? = runCatching {
        File(context.filesDir, FILE_NAME).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
