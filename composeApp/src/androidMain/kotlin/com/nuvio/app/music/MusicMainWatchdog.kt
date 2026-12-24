package com.nuvio.app.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches the main thread while Music is in use and writes down what it is doing when it stops answering for more
 * than two and a half seconds. A freeze that ends with the system closing the app leaves no stack behind, so the
 * stack seen here is the only record of what the thread was stuck on. Each stall is a few lines in
 * `files/main-stalls.log` (capped, oldest dropped) and in the log under the tag `MainStall`.
 */
internal object MusicMainWatchdog {
    private const val TAG = "MainStall"
    private const val BEAT_MS = 500L
    private const val STALL_MS = 2_500L
    private const val MAX_FILE_BYTES = 120_000L
    private const val MAX_FRAMES = 40

    private val started = AtomicBoolean(false)

    @Volatile
    private var lastBeat = SystemClock.uptimeMillis()

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val file = File(context.applicationContext.filesDir, "main-stalls.log")
        val main = Handler(Looper.getMainLooper())
        val mainThread = Looper.getMainLooper().thread
        val beat = object : Runnable {
            override fun run() {
                lastBeat = SystemClock.uptimeMillis()
                main.postDelayed(this, BEAT_MS)
            }
        }
        main.post(beat)
        Thread({
            var reportedFor = 0L
            while (true) {
                val before = SystemClock.uptimeMillis()
                try {
                    Thread.sleep(1_000L)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                val now = SystemClock.uptimeMillis()
                // this thread was itself held (the process was frozen in the background): nothing to learn from it
                if (now - before > 2_000L) {
                    lastBeat = now
                    continue
                }
                val silent = now - lastBeat
                if (silent >= STALL_MS && lastBeat != reportedFor) {
                    reportedFor = lastBeat
                    runCatching { record(file, mainThread, silent) }
                } else if (silent >= STALL_MS * 2 && silent % 2_000L < 1_000L) {
                    // still stuck: the stack again every couple of seconds, in case it moved
                    runCatching { record(file, mainThread, silent) }
                }
            }
        }, "music-main-watchdog").apply { isDaemon = true }.start()
    }

    private fun record(file: File, mainThread: Thread, silentMs: Long) {
        val stack = mainThread.stackTrace
        val text = buildString {
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            append("  main thread silent for ").append(silentMs).append(" ms\n")
            stack.take(MAX_FRAMES).forEach { append("    at ").append(it).append('\n') }
            append('\n')
        }
        Log.w(TAG, text)
        if (file.length() > MAX_FILE_BYTES) {
            val keep = file.readText().takeLast((MAX_FILE_BYTES / 2).toInt())
            file.writeText(keep)
        }
        file.appendText(text)
    }
}
