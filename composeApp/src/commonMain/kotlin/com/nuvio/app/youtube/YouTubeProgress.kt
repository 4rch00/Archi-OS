package com.nuvio.app.youtube

import com.nuvio.app.music.engine.data.SyncMap
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.TimeSource

/** Reports watch progress to the signed-in YouTube account. Android uses its YouTube engine; iOS has no sign-in yet. */
internal expect fun reportYouTubeProgress(videoId: String, positionMs: Long)

/**
 * Watch progress for YouTube videos.
 *
 * Nuvio's player calls [record] as a video plays. That keeps a local copy (for the bar on each
 * card, signed in or not) and, when signed in, tells YouTube too, so the video shows up in your
 * YouTube history and carries its watched bar on your other devices.
 */
object YouTubeProgress {
    private const val PREFS = "youtube_progress"
    private const val META_PREFS = "youtube_progress_meta"
    private const val META_PREFIX = "meta:"
    private const val AT_PREFIX = "at:"
    private const val MAX_CONTINUE_ITEMS = 12
    const val ID_PREFIX = "youtube:"

    /** Each report to YouTube is a few requests; once every this often is plenty. */
    private const val REPORT_EVERY_MS = 20_000L

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val lastReported = SyncMap<String, Long>()
    private val processStart = TimeSource.Monotonic.markNow()
    private val _changes = MutableStateFlow(0L)
    @Volatile private var lastChangeAt = 0L

    /** Bumped when local progress or the saved video details change. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun monoMs(): Long = processStart.elapsedNow().inWholeMilliseconds

    /** Each YouTube account has its own progress, kept the same way as its songs. */
    private val progressPrefsName: String get() = YouTubePrefs.accountName(PREFS)
    private val metaPrefsName: String get() = YouTubePrefs.accountName(META_PREFS)

    /** Another account is in use: the bars and Continue Watching are read again. */
    internal fun accountChanged() {
        lastReported.clear()
        changed(force = true)
    }

    private fun changed(force: Boolean = false) {
        val now = monoMs()
        if (!force && now - lastChangeAt < 5_000L) return
        lastChangeAt = now
        _changes.value = Clock.System.now().toEpochMilliseconds()
    }

    /** A video that has been started but not finished, with enough details to draw a card. */
    data class YouTubeContinueEntry(
        val videoId: String,
        val title: String,
        val poster: String?,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAtMs: Long,
    )

    /**
     * Remember the video's title and thumbnail, so Home can show it after a restart. The player
     * still supplies the position; this only covers the details.
     */
    fun remember(videoId: String?, title: String?, poster: String?) {
        val id = videoId?.takeIf { it.isNotBlank() } ?: return
        val name = title?.trim()?.takeIf { it.isNotBlank() } ?: return
        val meta = buildJsonObject {
            put("title", name)
            put("poster", poster.orEmpty())
        }.toString()
        YouTubePrefs.putString(metaPrefsName, META_PREFIX + id, meta)
        YouTubePrefs.putLong(metaPrefsName, AT_PREFIX + id, Clock.System.now().toEpochMilliseconds())
        changed(force = true)
    }

    fun isYouTubeId(contentId: String?) = contentId?.startsWith(ID_PREFIX) == true

    /** Called by the player with where it's got to. Safe to call often. */
    fun record(contentId: String?, positionMs: Long, durationMs: Long) {
        val videoId = contentId?.removePrefix(ID_PREFIX)?.takeIf { it.isNotBlank() } ?: return
        if (positionMs < 1000) return
        runCatching {
            YouTubePrefs.putString(progressPrefsName, videoId, "$positionMs,$durationMs")
            YouTubePrefs.putLong(metaPrefsName, AT_PREFIX + videoId, Clock.System.now().toEpochMilliseconds())
        }
        changed()

        val now = monoMs()
        val last = lastReported[videoId] ?: 0L
        // Always report the end of a video; otherwise keep to the interval.
        val finished = durationMs > 0 && positionMs >= durationMs - 5_000L
        if (!finished && now - last < REPORT_EVERY_MS) return
        lastReported[videoId] = now

        scope.launch {
            runCatching { reportYouTubeProgress(videoId, positionMs) }
        }
    }

    /** Where this device got to in a video, and how long the video is, in milliseconds; null if it hasn't played it. */
    fun localState(videoId: String?): Pair<Long, Long>? {
        if (videoId == null) return null
        val v = runCatching { YouTubePrefs.getString(progressPrefsName, videoId) }.getOrNull() ?: return null
        val parts = v.split(',')
        val pos = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val dur = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return if (dur > 0) pos to dur else null
    }

    /** How much of the video you've watched, 0 to 100, from this device. */
    fun localPercent(videoId: String?): Int {
        if (videoId == null) return 0
        val v = runCatching { YouTubePrefs.getString(progressPrefsName, videoId) }.getOrNull() ?: return 0
        val parts = v.split(',')
        val pos = parts.getOrNull(0)?.toLongOrNull() ?: return 0
        val dur = parts.getOrNull(1)?.toLongOrNull() ?: return 0
        if (dur <= 0) return 0
        return (pos * 100 / dur).toInt().coerceIn(0, 100)
    }

    /** Videos started but not finished, newest first, with the details needed for a Home card. */
    fun localEntries(): List<YouTubeContinueEntry> {
        val out = ArrayList<YouTubeContinueEntry>()
        for (videoId in YouTubePrefs.keys(progressPrefsName)) {
            val raw = YouTubePrefs.getString(progressPrefsName, videoId) ?: continue
            val parts = raw.split(',')
            val pos = parts.getOrNull(0)?.toLongOrNull() ?: continue
            val dur = parts.getOrNull(1)?.toLongOrNull() ?: continue
            if (dur <= 0 || pos < 1_000L || pos >= dur - 5_000L) continue
            val metaRaw = YouTubePrefs.getString(metaPrefsName, META_PREFIX + videoId) ?: continue
            val obj = runCatching { json.parseToJsonElement(metaRaw) as? JsonObject }.getOrNull() ?: continue
            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val poster = (obj["poster"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            val at = YouTubePrefs.getLong(metaPrefsName, AT_PREFIX + videoId, 0L)
            out += YouTubeContinueEntry(
                videoId = videoId,
                title = title,
                poster = poster,
                positionMs = pos,
                durationMs = dur,
                updatedAtMs = at,
            )
        }
        return out.sortedByDescending { it.updatedAtMs }.take(MAX_CONTINUE_ITEMS)
    }

    /** Forget a video's local progress and details. */
    fun clear(videoId: String) {
        YouTubePrefs.remove(progressPrefsName, videoId)
        YouTubePrefs.remove(metaPrefsName, META_PREFIX + videoId)
        YouTubePrefs.remove(metaPrefsName, AT_PREFIX + videoId)
        changed(force = true)
    }
}
