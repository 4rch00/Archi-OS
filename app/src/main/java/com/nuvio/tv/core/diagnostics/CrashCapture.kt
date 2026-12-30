package com.nuvio.tv.core.diagnostics

import android.app.Application
import android.content.Context
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last uncaught crash on the device, so the debug report can show it. Before this, a
 * crash left no trace in the report: the in-memory log is gone once the process dies.
 *
 * The handler only writes a file; the crash then goes on to the normal handler, so the system's
 * crash dialog and any other crash reporting behave as before.
 */
object CrashCapture {
    private const val FILE_NAME = "last_crash.txt"

    fun install(app: Application) {
        com.nuvio.tv.livetv.data.FavoriteKeeper.init(app)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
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

    /** The last crash's details, or null when none was saved. */
    fun lastCrash(context: Context): String? = runCatching {
        File(context.filesDir, FILE_NAME).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
