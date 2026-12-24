package com.nuvio.app.music

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Times the steps that run while the Music section opens, so a slow start can be traced to the step that makes it
 * slow. A step that takes 40 ms or more is written to the log under `MusicLoad` and to `files/music-load.log`
 * (capped), with the thread it ran on.
 */
internal object MusicLoadTimer {
    private const val TAG = "MusicLoad"
    private const val MIN_MS = 40L
    private const val MAX_FILE_BYTES = 60_000L

    @Volatile
    private var file: File? = null

    fun attach(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "music-load.log")
    }

    inline fun <T> time(name: String, block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        try {
            return block()
        } finally {
            note(name, SystemClock.elapsedRealtime() - start)
        }
    }

    fun note(name: String, elapsedMs: Long) {
        if (elapsedMs < MIN_MS) return
        val line = "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())}  $name  $elapsedMs ms  [${Thread.currentThread().name}]\n"
        Log.i(TAG, line.trim())
        runCatching {
            val target = file ?: return
            if (target.length() > MAX_FILE_BYTES) target.writeText(target.readText().takeLast((MAX_FILE_BYTES / 2).toInt()))
            target.appendText(line)
        }
    }
}
