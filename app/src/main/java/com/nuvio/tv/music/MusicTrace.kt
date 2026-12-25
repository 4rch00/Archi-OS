package com.nuvio.tv.music

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short running note of what the music engines did (which one served a song, why a lookup failed, what the player
 * did when a stream ended early), kept in one small file so a problem can be looked at after it happened. It holds
 * ids, engine names and reasons only: never a link, a token or a name.
 */
internal object MusicTrace {
    private const val MAX_BYTES = 192 * 1024L

    @Volatile
    private var file: File? = null
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        file = context.applicationContext.let { File(it.getExternalFilesDir(null) ?: it.filesDir, "music-trace.log") }
    }

    @Synchronized
    fun note(tag: String, message: String) {
        Log.i("MusicTrace", "$tag $message")
        val target = file ?: return
        runCatching {
            if (target.length() > MAX_BYTES) {
                val kept = target.readText().takeLast((MAX_BYTES / 2).toInt())
                target.writeText(kept.substringAfter('\n', kept))
            }
            target.appendText("${stamp.format(Date())} $tag $message\n")
        }
    }
}
