package com.nuvio.app.music

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * One counted play. [timeMs] is the moment the play was counted (epoch milliseconds); the hour of day
 * and the weekday are worked out from it when the stats are read, in the phone's time zone at that
 * moment, so nothing about the zone is stored. [heardMs] is the time actually played for this song.
 */
internal data class MusicListenEvent(
    val timeMs: Long,
    val videoId: String,
    val artist: String,
    val title: String,
    val heardMs: Long,
)

/**
 * The play-by-play history behind the hour-of-day and per-period stats. It lives in one file in the
 * app's private storage, one JSON array per line: `[timeMs, videoId, artist, title, heardMs]`. The
 * newest [cap] plays are kept; the oldest are dropped.
 *
 * Writes never run on the caller's thread when the default delay is used: new lines are collected
 * and appended in a batch a few seconds later by a background thread. The file is rewritten in full
 * (to a temporary file that then replaces it) when plays were dropped, when a bad line was found, or
 * when it has grown well past the cap. A line that repeats the previous play's time and id replaces it,
 * which is how the time heard of the latest play is brought up to date after it was first written.
 *
 * A negative [flushDelayMs] turns the background thread off; [flushNow] still writes. Tests use that.
 */
internal class MusicListenEventLog(
    private val file: File,
    private val cap: Int = DEFAULT_CAP,
    private val flushDelayMs: Long = DEFAULT_FLUSH_DELAY_MS,
) {
    private val lock = Any()
    private val events = ArrayDeque<MusicListenEvent>()
    private val pendingLines = ArrayList<String>()
    private var loaded = false
    private var fileLines = 0
    private var needRewrite = false

    // The play still being listened to: time heard keeps being added to it, up to its length.
    private var openActive = false
    private var openCapMs = 0L
    private var openDirty = false

    // Time heard on the song that has not been counted yet, so its first seconds are not lost.
    private var trackVideoId: String? = null
    private var trackHeardMs = 0L

    private var flushTask: ScheduledFuture<*>? = null
    private val scheduler by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "music-listen-log").apply { isDaemon = true }
        }
    }

    /** Reads the file on the background thread so the first stats page does not wait for it. */
    fun warmUp() {
        if (flushDelayMs < 0L) return
        scheduler.execute { runCatching { synchronized(lock) { ensureLoaded() } } }
    }

    /** Every play kept, oldest first. */
    fun snapshot(): List<MusicListenEvent> = synchronized(lock) {
        ensureLoaded()
        events.toList()
    }

    val size: Int
        get() = synchronized(lock) {
            ensureLoaded()
            events.size
        }

    /**
     * Notes [deltaMs] of playing time on [videoId]. When it belongs to the play still open it is added
     * there, up to the song's length; otherwise it is held for the play that will be counted next.
     */
    fun noteHeard(videoId: String, deltaMs: Long) {
        if (deltaMs <= 0L || videoId.isBlank()) return
        synchronized(lock) {
            val last = events.lastOrNull()
            if (openActive && last != null && last.videoId == videoId) {
                trackVideoId = videoId
                trackHeardMs = 0L
                if (last.heardMs < openCapMs) {
                    events[events.lastIndex] = last.copy(heardMs = minOf(openCapMs, last.heardMs + deltaMs))
                    openDirty = true
                    schedule(flushDelayMs * TICK_DELAY_FACTOR, replace = false)
                }
                return
            }
            if (trackVideoId != videoId) {
                trackVideoId = videoId
                trackHeardMs = 0L
            }
            trackHeardMs += deltaMs
        }
    }

    /**
     * Adds a counted play. [MusicListenEvent.heardMs] is what to credit when nothing was noted for this
     * song beforehand; [capMs] is the most the play may be credited with in all (the song's length).
     */
    fun add(event: MusicListenEvent, capMs: Long) {
        synchronized(lock) {
            ensureLoaded()
            var heard = event.heardMs.coerceAtLeast(0L)
            if (trackVideoId == event.videoId && trackHeardMs > 0L) heard = trackHeardMs
            if (capMs > 0L) heard = heard.coerceAtMost(capMs)
            val stored = event.copy(heardMs = heard)
            if (openDirty && events.isNotEmpty()) {
                pendingLines.add(encode(events.last()))
                openDirty = false
            }
            events.addLast(stored)
            pendingLines.add(encode(stored))
            while (events.size > cap) {
                events.removeFirst()
                needRewrite = true
            }
            openActive = true
            openCapMs = capMs.coerceAtLeast(heard)
            trackVideoId = event.videoId
            trackHeardMs = 0L
            schedule(flushDelayMs, replace = true)
        }
    }

    /** Writes everything that is waiting. Safe to call from any thread; does disk work on that thread. */
    fun flushNow() {
        synchronized(lock) {
            if (!loaded) return
            flushTask = null
            if (openDirty && events.isNotEmpty()) {
                pendingLines.add(encode(events.last()))
                openDirty = false
            }
            if (!needRewrite && pendingLines.isEmpty()) return
            if (needRewrite || fileLines + pendingLines.size > cap + cap / 4 + 16) {
                rewrite()
            } else {
                append()
            }
        }
    }

    /** Forgets every play and removes the file. */
    fun clear() {
        synchronized(lock) {
            flushTask?.cancel(false)
            flushTask = null
            events.clear()
            pendingLines.clear()
            loaded = true
            fileLines = 0
            needRewrite = false
            openActive = false
            openDirty = false
            trackVideoId = null
            trackHeardMs = 0L
            runCatching { file.delete() }
            runCatching { tempFile().delete() }
        }
    }

    private fun schedule(delayMs: Long, replace: Boolean) {
        if (flushDelayMs < 0L) return
        val pending = flushTask
        if (pending != null && !pending.isDone) {
            if (!replace) return
            pending.cancel(false)
        }
        flushTask = scheduler.schedule(
            Runnable { runCatching { flushNow() } },
            delayMs,
            TimeUnit.MILLISECONDS
        )
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val text = try {
            if (file.exists()) file.readText(Charsets.UTF_8) else return
        } catch (_: Exception) {
            return
        }
        var lines = 0
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            lines++
            val event = decode(line)
            if (event == null) {
                needRewrite = true
                return@forEach
            }
            val last = events.lastOrNull()
            if (last != null && last.timeMs == event.timeMs && last.videoId == event.videoId) {
                events[events.lastIndex] = event
            } else {
                events.addLast(event)
            }
        }
        if (text.isNotEmpty() && !text.endsWith('\n')) needRewrite = true
        while (events.size > cap) {
            events.removeFirst()
            needRewrite = true
        }
        fileLines = lines
    }

    private fun tempFile(): File = File(file.parentFile, file.name + ".tmp")

    private fun append() {
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8).use { writer ->
                pendingLines.forEach { line ->
                    writer.write(line)
                    writer.write("\n")
                }
            }
            fileLines += pendingLines.size
            pendingLines.clear()
        } catch (_: Exception) {
            // A failed append may have left half a line behind; the next flush starts the file again.
            pendingLines.clear()
            needRewrite = true
        }
    }

    private fun rewrite() {
        val temp = tempFile()
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(temp).bufferedWriter(Charsets.UTF_8).use { writer ->
                events.forEach { event ->
                    writer.write(encode(event))
                    writer.write("\n")
                }
            }
            // Renaming over the old file is atomic on the phone; where it refuses (an existing target on
            // some desktop systems) the old file is removed first.
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) error("could not replace the event file")
            }
            fileLines = events.size
            pendingLines.clear()
            needRewrite = false
        } catch (_: Exception) {
            runCatching { temp.delete() }
            needRewrite = true
        }
    }

    companion object {
        /** How many plays are kept. */
        const val DEFAULT_CAP = 50_000
        const val DEFAULT_FLUSH_DELAY_MS = 10_000L

        /** Time added to the open play is written this many times less often than a new play. */
        private const val TICK_DELAY_FACTOR = 6L

        private const val MAX_TITLE = 120
        private const val MAX_ARTIST = 80

        internal fun encode(event: MusicListenEvent): String =
            JsonArray(
                listOf(
                    JsonPrimitive(event.timeMs),
                    JsonPrimitive(event.videoId),
                    JsonPrimitive(event.artist.take(MAX_ARTIST)),
                    JsonPrimitive(event.title.take(MAX_TITLE)),
                    JsonPrimitive(event.heardMs)
                )
            ).toString()

        internal fun decode(line: String): MusicListenEvent? = try {
            val array = Json.parseToJsonElement(line) as? JsonArray
            if (array == null || array.size < 5) {
                null
            } else {
                MusicListenEvent(
                    timeMs = array[0].jsonPrimitive.content.toLong(),
                    videoId = array[1].jsonPrimitive.content,
                    artist = array[2].jsonPrimitive.content,
                    title = array[3].jsonPrimitive.content,
                    heardMs = array[4].jsonPrimitive.content.toLong()
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}
