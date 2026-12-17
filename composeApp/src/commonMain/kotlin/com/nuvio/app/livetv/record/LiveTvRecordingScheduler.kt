package com.nuvio.app.livetv.record

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.data.CatchupUrlBuilder
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.model.CatchupInfo
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.jsonDouble
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonLong
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.livetv.record.platform.RecordingPlatform
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.musicRandomId
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** The channel a recording is set for, saved with it so it can start without loading Live TV. */
data class ChannelSnapshot(
    val key: String,
    val sourceId: String,
    val name: String,
    val logo: String?,
    val url: String,
    val headers: Map<String, String>,
    val catchup: CatchupInfo?
) {
    fun toChannel(): LiveChannel = LiveChannel(
        key = key, sourceId = sourceId, sourceName = "", name = name, tvgId = null, tvgName = null,
        logo = logo, groupId = "", group = "", number = 0, url = url, headers = headers, catchup = catchup
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("key", key); put("sourceId", sourceId); put("name", name); put("logo", logo ?: "")
        put("url", url)
        put("headers", buildJsonObject { headers.forEach { (k, v) -> put(k, v) } })
        catchup?.let { c ->
            put("catchup", buildJsonObject {
                put("type", c.type); put("source", c.source ?: ""); put("days", c.days); put("correction", c.correctionHours)
            })
        }
    }

    companion object {
        fun of(c: LiveChannel) = ChannelSnapshot(c.key, c.sourceId, c.name, c.logo, c.url, c.headers, c.catchup)

        fun fromJson(o: JsonObject): ChannelSnapshot {
            val h = o.jsonObject("headers")
            val headers = HashMap<String, String>()
            h?.forEach { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { headers[k] = it } }
            val c = o.jsonObject("catchup")?.let {
                CatchupInfo(it.jsonString("type"), it.jsonString("source").ifBlank { null }, it.jsonInt("days"), it.jsonDouble("correction", 0.0))
            }
            return ChannelSnapshot(
                o.jsonString("key"), o.jsonString("sourceId"), o.jsonString("name"), o.jsonString("logo").ifBlank { null },
                o.jsonString("url"), headers, c
            )
        }
    }
}

/** A show set to record. */
data class RecordingSchedule(
    val id: String,
    val channel: ChannelSnapshot,
    val title: String,
    val episode: String?,
    val description: String?,
    val startMs: Long,
    val stopMs: Long,
    /** Downloaded from the provider's catch-up after it ends (the reliable way), not recorded live. */
    val useCatchup: Boolean,
    /** Set by a series rule (its id), or null for a single show. */
    val seriesId: String? = null,
    val attempts: Int = 0,
    /** Next time to try (catch-up downloads retry a few times). */
    val nextTryMs: Long = 0L,
    /** Extra time before and after, from the settings when it was set (-1: the old 2 and 5 min). */
    val preMs: Long = -1L,
    val postMs: Long = -1L
) {
    val pre: Long get() = if (preMs >= 0) preMs else LiveTvRecordingScheduler.PRE_MS
    val post: Long get() = if (postMs >= 0) postMs else LiveTvRecordingScheduler.POST_MS

    fun toJson(): JsonObject = buildJsonObject {
        put("id", id); put("channel", channel.toJson()); put("title", title)
        put("episode", episode ?: ""); put("description", description ?: "")
        put("startMs", startMs); put("stopMs", stopMs); put("useCatchup", useCatchup)
        put("seriesId", seriesId ?: ""); put("attempts", attempts); put("nextTryMs", nextTryMs)
        put("preMs", preMs); put("postMs", postMs)
    }

    companion object {
        fun fromJson(o: JsonObject) = RecordingSchedule(
            id = o.jsonString("id"),
            channel = ChannelSnapshot.fromJson(o.jsonObject("channel") ?: JsonObject(emptyMap())),
            title = o.jsonString("title"),
            episode = o.jsonString("episode").ifBlank { null },
            description = o.jsonString("description").ifBlank { null },
            startMs = o.jsonLong("startMs"),
            stopMs = o.jsonLong("stopMs"),
            useCatchup = o.jsonBooleanSafe("useCatchup"),
            seriesId = o.jsonString("seriesId").ifBlank { null },
            attempts = o.jsonInt("attempts"),
            nextTryMs = o.jsonLong("nextTryMs"),
            preMs = o.jsonLong("preMs", -1L),
            postMs = o.jsonLong("postMs", -1L)
        )
    }
}

/** "Record series": every airing of [title] on this channel. */
data class SeriesRule(
    val id: String,
    val channel: ChannelSnapshot,
    val title: String,
    /** Keep only the newest this many episodes (0 = keep them all). */
    val keepLast: Int = 0,
    /**
     * Episodes this series has recorded (see [LiveTvRecordingScheduler.episodeKey]), kept even
     * after a recording is deleted or dropped by "keep the last N", so a repeat later in the
     * week is never recorded again.
     */
    val seen: List<String> = emptyList()
) {
    val norm: String get() = LiveTvRepository.normalize(title)

    fun toJson(): JsonObject = buildJsonObject {
        put("id", id); put("channel", channel.toJson()); put("title", title); put("keepLast", keepLast)
        put("seen", buildJsonArray { seen.forEach { add(JsonPrimitive(it)) } })
    }

    companion object {
        fun fromJson(o: JsonObject) = SeriesRule(
            o.jsonString("id"), ChannelSnapshot.fromJson(o.jsonObject("channel") ?: JsonObject(emptyMap())), o.jsonString("title"), o.jsonInt("keepLast"),
            (o["seen"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.filter { it.isNotBlank() }.orEmpty()
        )
    }
}

private fun JsonObject.jsonBooleanSafe(key: String): Boolean {
    val content = (this[key] as? JsonPrimitive)?.contentOrNull ?: return false
    return when {
        content.equals("true", ignoreCase = true) -> true
        content.equals("false", ignoreCase = true) -> false
        else -> false
    }
}

/**
 * Scheduled recordings: shows set to record from the guide, and series rules.
 *  - Channels with catch-up: after the show ends, the whole show is downloaded from the
 *    provider's catch-up (the device doesn't have to be on at air time, and nothing's lost to a
 *    dropped connection). Tried again later if the provider hasn't got it yet.
 *  - Other channels: recorded live, from 2 minutes before until 5 minutes after.
 *  - Series rules add each new airing they find in the guide.
 *
 * Schedules are saved in `<filesDir>/livetv/recording_schedules.json`. In-process coroutine
 * timers fire them while the app is open (both platforms); on Android `RecordingPlatform` also
 * sets an AlarmManager alarm, and on iOS it schedules a local notification at the same time.
 * Connection-return retries use the Android network callback; on iOS [RecordingPlatform.isOnline]
 * is always true so offline retries don't apply.
 */
class LiveTvRecordingScheduler(
    private val recorder: LiveTvRecorder,
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val mutex = Mutex()
    private val timerLock = SynchronizedObject()
    private val timers = HashMap<String, Job>()
    /** Schedule ids whose fire is already running (an alarm and an in-process timer can both arrive). */
    private val firing = HashSet<String>()

    private val _schedules = MutableStateFlow<List<RecordingSchedule>>(emptyList())
    val schedules: StateFlow<List<RecordingSchedule>> = _schedules.asStateFlow()
    private val _series = MutableStateFlow<List<SeriesRule>>(emptyList())
    val series: StateFlow<List<SeriesRule>> = _series.asStateFlow()

    @Volatile private var started = false
    /** Extra time before and after recordings (Settings → Live TV → Recordings), kept up to date. */
    @Volatile private var padPreMs = PRE_MS
    @Volatile private var padPostMs = POST_MS

    /** Loads the schedules and sets their alarms (called when the app starts, or by an alarm). */
    @OptIn(FlowPreview::class)
    fun start() {
        synchronized(timerLock) {
            if (started) return
            started = true
        }
        scope.launch {
            prefs.settings.collect { st ->
                padPreMs = st.recordPreMinutes.coerceAtLeast(0) * 60_000L
                padPostMs = st.recordPostMinutes.coerceAtLeast(0) * 60_000L
            }
        }
        scope.launch {
            load()
            armAll()
            watchNetwork()
            // New guide listings: look for new airings of series.
            repository.programs.debounce(10_000).collect { if (_series.value.isNotEmpty()) expandSeries() }
        }
    }

    // ------------------------------------------------------------------ setting recordings

    /** Extra time before and after recordings (Settings → Live TV → Recordings), in ms. */
    fun padding(): Pair<Long, Long> = padPreMs to padPostMs

    /** True if [program] on [channelKey] is set to record. */
    fun isScheduled(channelKey: String, program: EpgProgram): Boolean =
        _schedules.value.any { it.channel.key == channelKey && it.startMs == program.startMs }

    fun seriesFor(channelKey: String, title: String): SeriesRule? {
        val n = LiveTvRepository.normalize(title)
        return _series.value.firstOrNull { it.channel.key == channelKey && it.norm == n }
    }

    /**
     * A recording set by hand (Schedule a Recording): [title] from [startMs] to [stopMs] on
     * [channel], for channels with no listings. Recorded like a show from the guide.
     */
    fun addManual(channel: LiveChannel, title: String, startMs: Long, stopMs: Long): String =
        add(channel, EpgProgram(startMs = startMs, stopMs = stopMs, title = title))

    /**
     * Sets [program] on [channel] to record. A show on now on a channel without catch-up starts
     * recording straight away. Returns a message to show.
     */
    fun add(channel: LiveChannel, program: EpgProgram, seriesId: String? = null): String {
        // Custom 24/7 series channels play episodes from the add-ons: not recordable (episodes
        // can be downloaded from their series page instead), as on TV.
        if (com.nuvio.app.livetv.data.SeriesChannels.is24Ref(channel.url)) {
            return "Series channels can't be recorded. Download the episode from its series page instead."
        }
        val now = nowMs()
        val useCatchup = channel.catchup != null && (channel.catchup.days > 0)
        val title = cleanTitle(program.title)
        if (!useCatchup && now >= program.startMs && now < program.stopMs) {
            // On now, no catch-up: record from now.
            if (recorder.activeFor(channel.key) == null) {
                recorder.start(channel, channel.url, title, program.episode, program.description,
                    program.startMs, program.stopMs, program.stopMs + padPostMs)
            }
            return "Recording \"$title\" now"
        }
        if (program.stopMs <= now && !useCatchup) return "That show has already been on"
        val s = RecordingSchedule(
            id = newId("s"),
            channel = ChannelSnapshot.of(channel),
            title = title,
            episode = program.episode,
            description = program.description,
            startMs = program.startMs,
            stopMs = program.stopMs,
            useCatchup = useCatchup,
            seriesId = seriesId,
            preMs = padPreMs,
            postMs = padPostMs
        )
        scope.launch {
            mutex.withLock {
                if (_schedules.value.none { it.channel.key == channel.key && it.startMs == program.startMs }) {
                    _schedules.value = (_schedules.value + s).sortedBy { it.startMs }
                    save()
                }
            }
            arm(s)
        }
        val clash = clashWith(s)
        val whenText = timeLabel(program.startMs)
        return when {
            clash != null -> "Set to record \"$title\" ($whenText). It overlaps \"${clash.title}\"; your account may only allow one at a time."
            useCatchup && program.stopMs <= now -> "Saving \"$title\" from catch-up"
            useCatchup -> "Set to record \"$title\" ($whenText). It's saved from catch-up after it ends."
            else -> "Set to record \"$title\" ($whenText)"
        }
    }

    /** Cancels a scheduled show. */
    fun cancel(channelKey: String, startMs: Long) {
        scope.launch {
            mutex.withLock {
                val gone = _schedules.value.filter { it.channel.key == channelKey && it.startMs == startMs }
                gone.forEach { disarm(it) }
                _schedules.value = _schedules.value - gone.toSet()
                save()
            }
        }
    }

    fun cancel(id: String) {
        scope.launch {
            mutex.withLock {
                _schedules.value.firstOrNull { it.id == id }?.let { disarm(it) }
                _schedules.value = _schedules.value.filterNot { it.id == id }
                save()
            }
        }
    }

    /** Record series: every airing of this show's title on this channel. */
    fun addSeries(channel: LiveChannel, program: EpgProgram): String {
        val title = cleanTitle(program.title)
        seriesFor(channel.key, title)?.let { return "\"$title\" is already set to record" }
        val rule = SeriesRule(newId("r"), ChannelSnapshot.of(channel), title)
        scope.launch {
            mutex.withLock {
                _series.value = _series.value + rule
                save()
            }
            // The airing you picked: record that one now instead of waiting for a later repeat.
            if (program.stopMs > nowMs()) add(channel, program, seriesId = rule.id)
            expandSeries()
        }
        return "Recording every \"$title\" on ${channel.name}"
    }

    /** Stops a series rule (and cancels the airings it set that haven't started). */
    fun removeSeries(id: String) {
        scope.launch {
            mutex.withLock {
                _series.value = _series.value.filterNot { it.id == id }
                val gone = _schedules.value.filter { it.seriesId == id }
                gone.forEach { disarm(it) }
                _schedules.value = _schedules.value - gone.toSet()
                save()
            }
        }
    }

    /** Drops manual and series recordings for a playlist that has been deleted. */
    fun forgetPlaylist(id: String) {
        val prefix = "$id|"
        scope.launch {
            mutex.withLock {
                val gone = _schedules.value.filter { it.channel.key.startsWith(prefix) }
                gone.forEach { disarm(it) }
                _schedules.value = _schedules.value - gone.toSet()
                _series.value = _series.value.filterNot { it.channel.key.startsWith(prefix) }
                save()
            }
        }
    }

    /** "Keep the last N" for a series. */
    fun setKeep(seriesId: String, keepLast: Int) {
        scope.launch {
            mutex.withLock {
                _series.value = _series.value.map { if (it.id == seriesId) it.copy(keepLast = keepLast) else it }
                save()
            }
            keepOnlyNewest(seriesId)
        }
    }

    /** Deletes a series' older recordings past its "keep the last N". */
    private fun keepOnlyNewest(seriesId: String) {
        val keep = _series.value.firstOrNull { it.id == seriesId }?.keepLast ?: return
        if (keep <= 0) return
        recorder.recordings.value
            .filter { it.seriesId == seriesId && !it.isRecording }
            .sortedByDescending { it.programStartMs.takeIf { s -> s > 0 } ?: it.startedAtMs }
            .drop(keep)
            .forEach { recorder.delete(it.id) }
    }

    /** Another live recording on the same provider at the same time, if any. */
    private fun clashWith(s: RecordingSchedule): RecordingSchedule? {
        if (s.useCatchup) return null
        return _schedules.value.firstOrNull {
            it.id != s.id && !it.useCatchup && it.channel.sourceId == s.channel.sourceId &&
                it.startMs < s.stopMs && s.startMs < it.stopMs
        }
    }

    // ------------------------------------------------------------------ series

    private suspend fun expandSeries() {
        val rules = _series.value
        if (rules.isEmpty()) return
        val now = nowMs()
        for (rule in rules) {
            val listings = runCatching { repository.upcomingListings(rule.channel.key, days = 7) }.getOrDefault(emptyList())
            val channel = repository.channels.value.firstOrNull { it.key == rule.channel.key } ?: rule.channel.toChannel()
            listings.filter { LiveTvRepository.normalize(cleanTitle(it.title)) == rule.norm && it.stopMs > now }.forEach { p ->
                // The episode by its season and episode number from the guide, however the guide
                // writes it ("S02E05", "S2 E5", "1.4."): a repeat of one recorded before (even
                // one deleted since) or already set is skipped. Airings without an episode
                // number are all recorded, as before.
                val ep = episodeKey(p.episode)
                val current = _series.value.firstOrNull { it.id == rule.id } ?: rule
                val already = _schedules.value.any { it.channel.key == rule.channel.key && it.startMs == p.startMs } ||
                    recorder.recordings.value.any { it.channelKey == rule.channel.key && it.programStartMs == p.startMs } ||
                    (ep != null && (ep in current.seen ||
                        _schedules.value.any { it.seriesId == rule.id && episodeKey(it.episode) == ep } ||
                        recorder.recordings.value.any {
                            (it.seriesId == rule.id || it.channelKey == rule.channel.key) && episodeKey(it.episode) == ep &&
                                LiveTvRepository.normalize(cleanTitle(it.title)) == rule.norm
                        }))
                if (!already && p.startMs > now) add(channel, p, seriesId = rule.id)
            }
        }
    }

    // ------------------------------------------------------------------ timers and alarms

    private fun fireTime(s: RecordingSchedule): Long =
        if (s.nextTryMs > 0) s.nextTryMs
        else if (s.useCatchup) s.stopMs + CATCHUP_DELAY_MS
        else s.startMs - s.pre

    private fun armAll() {
        val now = nowMs()
        _schedules.value.forEach { s ->
            if (!s.useCatchup && s.stopMs < now) {
                // Missed while the device was off.
                scope.launch { drop(s, "\"${s.title}\" was missed (the box was off or asleep)") }
            } else arm(s)
        }
    }

    /** When a schedule will start: recording, or saving from catch-up (for the Recordings screen). */
    fun startsAt(s: RecordingSchedule): Long = fireTime(s)

    /**
     * Anything whose time has already passed but is still waiting (its alarm came late or not at
     * all: the device was asleep, the app was force stopped, or the alarm was held back) starts
     * now. Called when the Recordings screen opens.
     */
    fun fireOverdue() {
        val now = nowMs()
        _schedules.value.filter { fireTime(it) < now - 60_000L }.forEach { fire(it.id) }
    }

    private fun arm(s: RecordingSchedule) {
        val at = fireTime(s)
        val id = s.id
        if (at <= nowMs()) {
            disarmTimer(id)
            RecordingPlatform.disarmAlarm(id)
            scope.launch { fire(id) }
            return
        }
        // In-process timer: fires while the app is open (and promptly on iOS, where a suspended
        // app's notification only alerts the user). Deduplicated with platform alarms by [firing].
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val waitMs = at - nowMs()
            if (waitMs > 0) delay(waitMs)
            fire(id)
        }
        val previous = synchronized(timerLock) { timers.put(id, job) }
        previous?.cancel()
        job.start()
        RecordingPlatform.armAlarm(id, at, s.title, s.channel.name)
    }

    private fun disarm(s: RecordingSchedule) {
        disarmTimer(s.id)
        RecordingPlatform.disarmAlarm(s.id)
    }

    private fun disarmTimer(id: String) {
        val job = synchronized(timerLock) { timers.remove(id) }
        job?.cancel()
    }

    /** An alarm went off (or a time already passed): start the recording or the download. */
    fun fire(id: String) {
        scope.launch {
            val claimed = synchronized(timerLock) { firing.add(id) }
            if (!claimed) return@launch
            try {
                fireInternal(id)
            } finally {
                synchronized(timerLock) { firing.remove(id) }
            }
        }
    }

    private suspend fun fireInternal(id: String) {
        if (!started) { load() }
        val s = _schedules.value.firstOrNull { it.id == id } ?: run { recorder.stopServiceIfIdle(); return }
        val now = nowMs()
        // A retry waiting for its next try (or a duplicate fire from the timer and the platform alarm).
        if (s.nextTryMs > now) { arm(s); return }
        if (!s.useCatchup) {
            if (now >= s.stopMs) { drop(s, "\"${s.title}\" was missed"); return }
            // Too early (the alarm came early): set it again.
            if (now < s.startMs - s.pre - 60_000L) { arm(s); recorder.stopServiceIfIdle(); return }
            val channel = freshChannel(s.channel)
            // Custom 24/7 series channels are not recorded (see add()).
            if (com.nuvio.app.livetv.data.SeriesChannels.is24Ref(channel.url)) {
                drop(s, "\"${s.title}\" can't be recorded: series channels play from the add-ons. Download the episode from its series page instead.")
                return
            }
            markSeen(s)
            recorder.start(channel, channel.url, s.title, s.episode, s.description, s.startMs, s.stopMs, s.stopMs + s.post,
                onFinished = { _ -> s.seriesId?.let { keepOnlyNewest(it) } }, seriesId = s.seriesId)
            remove(s)
            LiveTvNotice.show("Recording \"${s.title}\" on ${channel.name}")
            RecordingPlatform.notifyRecordingStarted(s.title, channel.name)
            return
        }
        // Catch-up: download the whole show.
        val channel = freshChannel(s.channel)
        // Custom 24/7 series channels are not recorded (see add()).
        if (com.nuvio.app.livetv.data.SeriesChannels.is24Ref(channel.url)) {
            drop(s, "\"${s.title}\" can't be recorded: series channels play from the add-ons. Download the episode from its series page instead.")
            return
        }
        val catchup = channel.catchup ?: s.channel.catchup
        val settings = prefs.currentSettings()
        val zone = prefs.currentPlaylists().firstOrNull { it.id == channel.sourceId }?.serverTimezone
        // As when watching catch-up: the guide's shift off, the catch-up shift on.
        val shift = settings.epgOffsetMinutes * 60_000L - settings.catchupShiftMinutes * 60_000L
        val url = catchup?.let {
            CatchupUrlBuilder.build(channel.url, it, s.startMs - s.pre - shift, s.stopMs + s.post - shift, now,
                preferHls = settings.catchupPreferHls, serverTimezone = zone)
        }
        if (url == null) {
            // No catch-up link after all: nothing to download.
            drop(s, "\"${s.title}\" couldn't be saved: this channel's catch-up isn't available")
            return
        }
        // One catch-up download per provider at a time, oldest show first: most accounts allow
        // one connection, and a second download made the provider close the first part way.
        val sourceId = channel.sourceId
        val proceed = synchronized(catchupLock) {
            val now2 = nowMs()
            val earlierWaiting = _schedules.value.any { o ->
                o.id != s.id && o.useCatchup && o.channel.sourceId == sourceId &&
                    o.startMs < s.startMs && o.stopMs + CATCHUP_DELAY_MS <= now2 &&
                    fireTime(o) <= now2 + QUEUE_WAIT_MS
            }
            if (recorder.catchupBusy(sourceId) || sourceId in catchupStarting || earlierWaiting) {
                false
            } else {
                catchupStarting += sourceId
                true
            }
        }
        if (!proceed) {
            // Another download from this provider first: check again in a minute (not a try used up).
            val wait = s.copy(nextTryMs = nowMs() + QUEUE_WAIT_MS)
            mutex.withLock {
                _schedules.value = _schedules.value.map { if (it.id == s.id) wait else it }
                save()
            }
            arm(wait)
            recorder.stopServiceIfIdle()
            return
        }
        try {
            remove(s)
            markSeen(s)
            recorder.start(
                channel, url, s.title, s.episode, s.description, s.startMs, s.stopMs,
                stopAtMs = now + (s.stopMs - s.startMs) * 3 + 30 * 60_000L,
                finite = true,
                fallbacks = CatchupUrlBuilder.alternatives(url, zone),
                seriesId = s.seriesId,
                // Cut off part way: the rest of the show, from a little before where it got to
                // (catch-up links often go by the minute, so a few seconds may repeat).
                resumeFrom = { doneMs ->
                    catchup?.let {
                        val from = s.startMs - s.pre - shift + doneMs - 30_000L
                        CatchupUrlBuilder.build(channel.url, it, from, s.stopMs + s.post - shift, nowMs(),
                            preferHls = false, serverTimezone = zone)
                            // Carrying on happens in the TS download: an m3u8 channel's link in its TS form.
                            ?.let { link -> CatchupUrlBuilder.tsFallback(link) ?: link }
                    }
                },
                expectedSec = (s.stopMs + s.post - (s.startMs - s.pre)) / 1000.0,
                onFinished = { rec ->
                    if (rec.status != RecordingStatus.FAILED) s.seriesId?.let { keepOnlyNewest(it) }
                    // No connection (the device asleep in standby, Wi-Fi off overnight): that's not the
                    // show's fault, so it doesn't use up a try. It's tried again while the provider
                    // still keeps the show, and straight away once the connection is back.
                    val offline = rec.status == RecordingStatus.FAILED && (!RecordingPlatform.isOnline() || looksOffline(rec.problem))
                    val keptUntil = s.stopMs + (catchup?.days ?: 1).coerceAtLeast(1) * 24 * 60 * 60_000L - 60 * 60_000L
                    val retryable = offline || s.attempts < MAX_TRIES
                    if (rec.status == RecordingStatus.FAILED && retryable && nowMs() < keptUntil) {
                        // Not ready at the provider yet (or a hiccup): try again in a while.
                        recorder.delete(rec.id)
                        if (offline) LiveTvLoadReport.add("\"${s.title}\": no connection, so it's saved once the connection is back")
                        val retry = s.copy(attempts = if (offline) s.attempts else s.attempts + 1, nextTryMs = nowMs() + RETRY_MS)
                        scope.launch {
                            mutex.withLock { _schedules.value = (_schedules.value + retry).sortedBy { it.startMs }; save() }
                            arm(retry)
                        }
                    }
                }
            )
        } finally {
            synchronized(catchupLock) { catchupStarting -= sourceId }
        }
    }

    /** Providers whose catch-up download is just being started (before the recorder reports it). */
    private val catchupLock = SynchronizedObject()
    private val catchupStarting = HashSet<String>()

    // ------------------------------------------------------------------ connection

    /** Failures that mean "no connection at all", not "the provider said no". */
    private fun looksOffline(problem: String?): Boolean {
        val p = problem?.lowercase() ?: return false
        return listOf("unable to resolve host", "unknownhost", "failed to connect", "network is unreachable",
            "connectexception", "no address associated", "software caused connection abort").any { it in p }
    }

    @Volatile private var watchingNetwork = false

    /**
     * When the connection comes back (the device woke up), catch-up saves that are waiting for
     * their next try go now instead of at their set time.
     */
    private fun watchNetwork() {
        if (watchingNetwork) return
        watchingNetwork = true
        runCatching { RecordingPlatform.watchNetwork { retryWaitingSoon() } }
            .onFailure { InAppLogger.warn(TAG, "Couldn't watch the connection: ${it.message}") }
    }

    @Volatile private var retryJob: Job? = null

    private fun retryWaitingSoon() {
        // Several "connection back" signals in a row start it once.
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(20_000) // let the connection settle
            val now = nowMs()
            val waiting = _schedules.value.filter { it.useCatchup && it.nextTryMs > now }
            if (waiting.isEmpty()) return@launch
            mutex.withLock {
                _schedules.value = _schedules.value.map { s -> if (s in waiting) s.copy(nextTryMs = now) else s }
                save()
            }
            waiting.forEach { fire(it.id) }
        }
    }

    /** The channel as it is now (its link may have changed), or as saved. */
    private fun freshChannel(saved: ChannelSnapshot): LiveChannel =
        repository.channels.value.firstOrNull { it.key == saved.key } ?: saved.toChannel()

    /** A series episode is being recorded: remember it, so its repeats are skipped from now on. */
    private suspend fun markSeen(s: RecordingSchedule) {
        val id = s.seriesId ?: return
        val ep = episodeKey(s.episode) ?: return
        mutex.withLock {
            _series.value = _series.value.map { r ->
                if (r.id == id && ep !in r.seen) r.copy(seen = (r.seen + ep).takeLast(500)) else r
            }
            save()
        }
    }

    private suspend fun remove(s: RecordingSchedule) {
        mutex.withLock {
            _schedules.value = _schedules.value.filterNot { it.id == s.id }
            save()
        }
        disarm(s)
    }

    private suspend fun drop(s: RecordingSchedule, message: String) {
        remove(s)
        recorder.stopServiceIfIdle()
        LiveTvNotice.show(message)
        LiveTvLoadReport.add(message)
    }

    // ------------------------------------------------------------------ saving

    private fun save() {
        runCatching {
            val o = buildJsonObject {
                put("schedules", buildJsonArray { _schedules.value.forEach { add(it.toJson()) } })
                put("series", buildJsonArray { _series.value.forEach { add(it.toJson()) } })
            }
            LiveTvFiles.write(SCHEDULES_FILE, o.toString())
        }
    }

    private suspend fun load() = mutex.withLock {
        val raw = LiveTvFiles.read(SCHEDULES_FILE) ?: return@withLock
        val o = runCatching { liveTvJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return@withLock
        val s = o["schedules"] as? JsonArray
        val r = o["series"] as? JsonArray
        _schedules.value = (s ?: JsonArray(emptyList())).mapNotNull { element ->
            runCatching { RecordingSchedule.fromJson(element as JsonObject) }.getOrNull()
        }.sortedBy { it.startMs }
        _series.value = (r ?: JsonArray(emptyList())).mapNotNull { element ->
            runCatching { SeriesRule.fromJson(element as JsonObject) }.getOrNull()
        }
    }

    /** A show's name without the marks guides add ("[NEW]", "(Live)", "HD"). */
    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("""\s*[\[(](new|live|hd|repeat|rpt|r)[\])]""", RegexOption.IGNORE_CASE), "").trim().ifBlank { raw.trim() }

    private fun timeLabel(ms: Long): String {
        val sameDay = localDateKey(ms) == localDateKey(nowMs())
        val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.currentSystemDefault())
        val hour12 = if (dt.hour % 12 == 0) 12 else dt.hour % 12
        val minute = dt.minute.toString().padStart(2, '0')
        val suffix = if (dt.hour < 12) "AM" else "PM"
        val day = if (sameDay) "" else SHORT_WEEKDAYS[dt.dayOfWeek.ordinal.coerceIn(0, 6)] + " "
        return "$day$hour12:$minute $suffix"
    }

    private fun newId(prefix: String): String = prefix + Clock.System.now().toEpochMilliseconds() + musicRandomId().take(4)

    companion object {
        private const val TAG = "LiveTvRecScheduler"
        private const val SCHEDULES_FILE = "recording_schedules.json"
        const val ACTION_FIRE = "com.nuvio.app.livetv.RECORD"
        const val EXTRA_ID = "id"
        /** Live recordings start this early and run this late. */
        const val PRE_MS = 2 * 60_000L
        const val POST_MS = 5 * 60_000L
        /** Catch-up downloads start this long after the show ends (providers need a moment). */
        const val CATCHUP_DELAY_MS = 10 * 60_000L
        /** A catch-up download waiting for another from the same provider checks again this often. */
        const val QUEUE_WAIT_MS = 60_000L
        const val RETRY_MS = 30 * 60_000L
        const val MAX_TRIES = 3

        private val SHORT_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val SE = Regex("""(?i)\bS(?:eason)?\s*0*(\d{1,3})\s*[\-.:,x]?\s*E(?:p(?:isode)?)?\s*0*(\d{1,4})\b""")
        private val SXE = Regex("""\b0*(\d{1,2})\s*x\s*0*(\d{1,4})\b""")
        private val XMLTV_NS = Regex("""^\s*(\d{1,3})\s*(?:/\s*\d+)?\s*\.\s*(\d{1,4})""")
        private val EP_ONLY = Regex("""(?i)^\s*(?:e|ep|episode)\.?\s*0*(\d{1,4})\s*$""")

        /**
         * One key per episode, whatever way the guide writes its number: "S02E05", "S2 E5",
         * "Season 2 Episode 5", "2x05" and XMLTV's "1.4." (counted from 0) all give "s2e5".
         * Other episode codes (a guide's own ids) are kept as they are. Null: no episode number.
         */
        fun episodeKey(episode: String?): String? {
            val e = episode?.trim().orEmpty()
            if (e.isEmpty()) return null
            SE.find(e)?.let { return "s${it.groupValues[1].toInt()}e${it.groupValues[2].toInt()}" }
            XMLTV_NS.find(e)?.let { return "s${it.groupValues[1].toInt() + 1}e${it.groupValues[2].toInt() + 1}" }
            SXE.find(e)?.let { return "s${it.groupValues[1].toInt()}e${it.groupValues[2].toInt()}" }
            EP_ONLY.find(e)?.let { return "e${it.groupValues[1].toInt()}" }
            return "x:" + e.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { return null }
        }
    }
}
