package com.nuvio.app.livetv.record

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.platform.RecordingPlatform
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.musicRandomId
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_ui_combine_busy
import nuvio.composeapp.generated.resources.live_tv_ui_combine_done
import nuvio.composeapp.generated.resources.live_tv_ui_combine_failed
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_config
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_pieces
import nuvio.composeapp.generated.resources.live_tv_ui_combine_stop_first
import nuvio.composeapp.generated.resources.live_tv_ui_smb_no_share
import nuvio.composeapp.generated.resources.live_tv_ui_smb_upload_failed
import org.jetbrains.compose.resources.getString

/**
 * Records Live TV channels to the device, and keeps the list of recordings.
 *
 * Each recording is a folder of short pieces with a playlist (the same format as an HLS
 * channel), so it can be watched, paused and skipped through while it's still recording. TS
 * channels are cut into pieces as they arrive ([TsSegmenter]); HLS channels' own pieces are
 * saved as they appear; a direct MP4 stream is saved whole as `<name>.mp4`. A dropped
 * connection is retried until the stop time, with the gap marked so playback carries on
 * across it.
 *
 * Shared by Android (where [RecordingPlatform] adds a foreground service, AlarmManager alarms,
 * USB storage choices and SMB) and iOS (files under Documents/LiveTvRecordings, in-process
 * scheduling, local notifications).
 */
class LiveTvRecorder(
    private val prefs: LiveTvPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val lock = SynchronizedObject()
    private val jobs = HashMap<String, Job>()
    private val sessions = RecordingSessions()
    private val stopRequested = HashSet<String>()
    /** Ended here because the job didn't stop in time: when the job does end, it just goes quietly. */
    private val forced = HashSet<String>()
    /** Deleted by hand: their folder must not be written again when their job ends (save() would recreate it). */
    private val deletedIds = HashSet<String>()
    private val smbMirrors = HashMap<String, com.nuvio.app.livetv.record.platform.RecordingMirror>()
    /** Catch-up downloads going on: recording id -> the provider (playlist) it's from. */
    private val catchupSources = HashMap<String, String>()

    private val client: HttpClient = HttpClient(createMusicHttpClientEngine()) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000L
            socketTimeoutMillis = 30_000L
            // A live recording streams for hours; per-read timeouts come from the socket timeout.
            requestTimeoutMillis = Long.MAX_VALUE
        }
    }

    /**
     * A catch-up download from this provider is going on. Most accounts allow one connection at
     * a time, so a second one would make the provider close the first part way through.
     */
    fun catchupBusy(sourceId: String?): Boolean =
        sourceId != null && synchronized(lock) { catchupSources.values.any { it == sourceId } }

    private val _recordings = MutableStateFlow<List<LiveTvRecording>>(emptyList())
    /** Every recording, newest first. */
    val recordings: StateFlow<List<LiveTvRecording>> = _recordings.asStateFlow()

    /** The Recordings settings (where to save, what to do when space runs low), kept up to date. */
    @Volatile private var settings = LiveTvSettings()

    /** Where new recordings go: the chosen drive, or this device if it isn't plugged in. */
    fun currentStorage(): RecordingStorage.Choice = RecordingStorage.resolve(settings.recordingStorage)

    init {
        scope.launch {
            settings = runCatching { prefs.currentSettings() }.getOrDefault(settings)
            load()
            prefs.settings.collect { settings = it }
        }
        // A drive plugged in or taken out: its recordings appear or go from the list.
        runCatching { RecordingPlatform.watchStorageChanges { scope.launch { delay(1_500); load() } } }
    }

    /** The recording running on [channelKey], if any. */
    fun activeFor(channelKey: String): LiveTvRecording? =
        _recordings.value.firstOrNull { it.channelKey == channelKey && it.isRecording }

    /** The recording's live playlist (`index.m3u8`) inside its folder. */
    fun playlistPath(rec: LiveTvRecording): String = pathJoin(rec.dir, RecordingMedia.PLAYLIST)

    /**
     * What plays a recording: the playlist, which the join rewrites to name the joined file (or
     * which still lists the pieces while it is being made).
     */
    fun mediaPath(rec: LiveTvRecording): String = RecordingMedia.mediaPath(rec)

    /**
     * The best local file for players that open a path directly: the joined file once there is
     * one (or a direct `.mp4` recording), otherwise the playlist.
     */
    fun playbackPath(rec: LiveTvRecording): String = RecordingMedia.joinedPath(rec) ?: mediaPath(rec)

    /**
     * A link the player can open. On Android recordings are served to the player on this device
     * only (or read from the share); on iOS this is a `file://` URL of [playbackPath].
     */
    fun playUrl(rec: LiveTvRecording): String =
        RecordingPlatform.playUrl(rec, rec.dir, RecordingMedia.PLAYLIST)

    /** Re-reads local folders and the share (Recordings tab opened). */
    fun refresh() {
        scope.launch {
            load()
            refreshRemote(force = true)
        }
    }

    @Volatile private var remoteScanAt = 0L

    /**
     * Recordings made on another device are complete folders on the share. Read every
     * `info.json` (the phone's `recordings/` folder and the TV's root layout) and merge them
     * in; a recording that also exists locally always wins.
     */
    private fun refreshRemote(force: Boolean = false) {
        val smb = RecordingPlatform.smb ?: return
        if (!smb.isConfigured()) return
        val now = nowMs()
        if (!force && now - remoteScanAt < 30_000) return
        remoteScanAt = now
        scope.launch {
            val scanned = runCatching { smb.scanRemote() }.getOrNull() ?: return@launch
            // Only a recording this device is actually making is "recording now". Settling waits
            // until its scheduled stop has passed (plus the upload grace), see RecordingMedia.
            val settledScanned = scanned.map { rec ->
                RecordingMedia.settledAfterReRead(rec, isRecordingHere = sessions.get(rec.id) != null) ?: rec
            }
            val remoteRoot = smb.remoteRoot().trimEnd('/') + "/"
            synchronized(lock) {
                _recordings.value = RecordingCatalog.merge(
                    _recordings.value, settledScanned, remoteRoot, sessions.snapshot()
                ).filterNot { it.id in deletedIds }
            }
        }
    }

    /** Roughly how much room there is for the local copy of new recordings. */
    fun freeBytes(): Long = currentStorage().freeBytes

    /**
     * Records [channel] right now for [minutes] (the "Record now" action). Returns the new
     * recording, or null when the channel is a 24/7 series channel (not recordable).
     */
    fun recordNow(channel: LiveChannel, title: String, minutes: Int): LiveTvRecording? {
        if (com.nuvio.app.livetv.data.SeriesChannels.is24Ref(channel.url)) {
            LiveTvNotice.show("24/7 channels can't be recorded. Download the episode from its page instead.")
            return null
        }
        val now = nowMs()
        val stop = now + minutes.coerceAtLeast(1) * 60_000L
        return start(channel, channel.url, title, null, null, now, stop, stop)
    }

    /**
     * Starts recording [channel] from [url] until [stopAtMs]. Returns the new recording, or the
     * one already running on that channel.
     */
    fun start(
        channel: LiveChannel,
        url: String,
        title: String,
        episode: String?,
        description: String?,
        programStartMs: Long,
        programStopMs: Long,
        stopAtMs: Long,
        /** A catch-up download: it ends by itself (end of file / end of playlist); no reconnecting. */
        finite: Boolean = false,
        /** Other links to try if the first doesn't work (catch-up variants). */
        fallbacks: List<String> = emptyList(),
        /** Called once it's finished (done or failed). */
        onFinished: (LiveTvRecording) -> Unit = {},
        seriesId: String? = null,
        /** The player has just let go of this channel's connection: wait this long before connecting. */
        startDelayMs: Long = 0L,
        /**
         * Catch-up only: the link for the rest of the show, from this far in (ms). A download that
         * gets cut off carries on from there instead of stopping with part of the show.
         */
        resumeFrom: ((doneMs: Long) -> String?)? = null,
        /** Catch-up only: how long the whole download should be (show plus extra time), in seconds. */
        expectedSec: Double? = null
    ): LiveTvRecording {
        if (!finite) activeFor(channel.key)?.let { return it }
        val now = nowMs()
        val id = "rec$now" + musicRandomId().take(4)
        val storage = currentStorage()
        if (storage.id != settings.recordingStorage) {
            LiveTvNotice.show(
                if (settings.recordingStorage == RecordingStorage.SMB_ID) "The network share isn't set up, so \"$title\" is saved to this device"
                else "The drive for recordings isn't plugged in, so \"$title\" is saved to this device"
            )
        }
        val dir = pathJoin(storage.dirPath, id)
        RecordingPlatform.ensureDir(dir)
        // Kept on the network share when that is the place for recordings (as the TV app), or when the share mirror is on.
        val smbHost = RecordingPlatform.smb
        if (smbHost != null && settings.recordingSmbEnabled && !smbHost.isConfigured()) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_smb_no_share, title) })
        }
        val smb = if (smbHost != null && (storage.isSmb || settings.recordingSmbEnabled) && smbHost.isConfigured()) smbHost else null
        val rec = LiveTvRecording(
            id = id,
            channelKey = channel.key,
            channelName = channel.name,
            channelLogo = channel.logo,
            title = title,
            episode = episode,
            description = description,
            programStartMs = programStartMs,
            programStopMs = programStopMs,
            startedAtMs = now,
            stopAtMs = stopAtMs,
            dir = dir,
            seriesId = seriesId,
            fromCatchup = finite,
            smb = smb != null,
            smbDir = if (smb != null) RecordingMedia.showName(title, now) else null,
        )
        // Not enough room to start: make room (if allowed) or say so.
        if (!ensureSpace(dir, protect = id)) {
            val failed = rec.copy(status = RecordingStatus.FAILED, endedAtMs = now, problem = "Not enough storage space to record")
            save(failed); update(failed)
            LiveTvNotice.show("Not enough storage space to record \"$title\"")
            runCatching { onFinished(failed) }
            return failed
        }
        sessions.start(rec)
        save(rec)
        update(rec)
        // One file per show: the index records where each piece went once they're joined. This
        // applies wherever the recording is kept, a drive or a share alike.
        JoinIndex.start(dir)
        if (smb != null) {
            val mirror = smb.startMirror(dir, RecordingMedia.showName(title, now) + "/") { problem ->
                InAppLogger.warn(TAG, "SMB mirror $id: $problem")
            }
            synchronized(lock) { smbMirrors[id] = mirror }
            mirror.start()
        }
        if (finite) {
            val sourceId = channel.sourceId
            synchronized(lock) { catchupSources[id] = sourceId }
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Accounts with one connection can refuse a new one while the old is still closing.
                if (startDelayMs > 0) delay(startDelayMs)
                // An add-on channel has no link until one is asked for, as the player asks: get it from the add-on now.
                val resolved = if (url.isBlank() && channel.addon != null) addonStreamFor(channel) else null
                if (url.isBlank() && resolved == null) {
                    val failedRec = rec.copy(
                        status = RecordingStatus.FAILED,
                        endedAtMs = nowMs(),
                        problem = "The add-on gave no stream for this channel",
                    )
                    save(failedRec); update(failedRec)
                    synchronized(lock) { jobs.remove(id); stopRequested.remove(id) }
                    stopServiceIfIdle()
                    runCatching { onFinished(failedRec) }
                    return@launch
                }
                record(rec, resolved?.first ?: url, resolved?.second ?: channel.headers, finite, fallbacks, onFinished, channel.sourceId, resumeFrom, expectedSec)
            } finally {
                synchronized(lock) { catchupSources.remove(id) }
                // The job ended without finalising (cancelled in its start delay, an error
                // outside record()'s own handling): end it here rather than leave it marked
                // recording with nothing making it.
                if (sessions.get(id)?.isRecording == true && !isDeleted(id)) forceFinish(id)
                sessions.finish(id)
                synchronized(lock) { jobs.remove(id) }
                stopServiceIfIdle()
            }
        }
        synchronized(lock) { jobs[id] = job }
        RecordingPlatform.startRecordingService()
        job.start()
        LiveTvLoadReport.add("Recording \"$title\" on ${channel.name} until ${localDateDotTime(stopAtMs)}")
        return rec
    }

    /**
     * The link and headers for an add-on channel, from the add-on's stream list (the same request the player makes when
     * it opens the channel). Null when the add-on gives no playable link.
     */
    private suspend fun addonStreamFor(channel: LiveChannel): Pair<String, Map<String, String>>? {
        val addon = channel.addon ?: return null
        return runCatching {
            val manifestId = com.nuvio.app.features.addons.AddonRepository.uiState.value.addons
                .firstOrNull { it.manifestUrl == addon.manifestUrl }?.manifest?.id.orEmpty()
            val streamUrl = com.nuvio.app.features.addons.buildAddonResourceUrl(
                manifestUrl = addon.manifestUrl,
                resource = "stream",
                type = addon.channelType,
                id = addon.channelId,
            )
            val payload = com.nuvio.app.features.addons.fetchAddonResponseText(streamUrl, forceRefresh = true)
            val stream = com.nuvio.app.features.streams.StreamParser.parse(
                payload = payload,
                addonName = addon.addonName,
                addonId = manifestId,
                addonLogo = addon.addonLogo,
            ).firstOrNull { it.playableDirectUrl?.startsWith("http", ignoreCase = true) == true } ?: return@runCatching null
            stream.playableDirectUrl!! to stream.behaviorHints.proxyHeaders?.request.orEmpty()
        }.getOrNull()
    }

    /** A share-scan entry: its dir is a placeholder with no files here, unlike our own recordings. */
    private fun isRemotePlaceholder(rec: LiveTvRecording): Boolean {
        val smb = RecordingPlatform.smb ?: return false
        val root = smb.remoteRoot().trimEnd('/') + "/"
        return root.length > 1 && rec.dir.startsWith(root)
    }

    /** Stops a recording now (what's recorded is kept). */
    fun stop(id: String) {
        // A remote recording belongs to another device; don't fake-stop it here. Ours is identified
        // by its local folder: a recording made here whose job has ended but whose entry still
        // says RECORDING is stuck, not remote — stop it here (forceFinish below settles it).
        val remote = _recordings.value.firstOrNull { it.id == id }
        if (remote != null && remote.smb && remote.isRecording && isRemotePlaceholder(remote) && !hasJob(id)) {
            LiveTvNotice.show("This recording is being made on another device; stop it there")
            return
        }
        val job = synchronized(lock) {
            stopRequested += id
            jobs[id]
        }
        // A recording stuck waiting on a dead connection (or one whose job was lost) can ignore
        // the stop: if it is still "recording" a few seconds later, end it here.
        job?.cancel()
        scope.launch {
            delay(4_000)
            val stuck = _recordings.value.firstOrNull { it.id == id }?.isRecording == true
            if (stuck) forceFinish(id)
        }
    }

    private fun forceFinish(id: String) {
        val latest = sessions.get(id) ?: _recordings.value.firstOrNull { it.id == id } ?: return
        val dir = latest.dir
        val playlist = playlistFileOf(dir)
        val hasPieces = RecordingPlatform.isFile(playlist)
        if (hasPieces) runCatching { ensureEnded(playlist) }
        val sizeBeforeMirror = dirSize(dir)
        val done = latest.copy(
            status = if (hasPieces) RecordingStatus.DONE else RecordingStatus.FAILED,
            endedAtMs = nowMs(),
            sizeBytes = sizeBeforeMirror,
            problem = if (hasPieces) null else "Stopped before anything was recorded"
        )
        synchronized(lock) { forced += id }
        save(done); update(done)
        joinPieces(done, dir)
        finishJoin(done, dir)
        val mirror = synchronized(lock) { smbMirrors.remove(id) }
        val mirrored = mirror?.finish() == true
        if (mirrored) removeLocalMedia(dir)
        val settled = _recordings.value.firstOrNull { it.id == id }
        // Status and problem stay as computed above: the join may have saved its own copy, but it
        // never decides whether the recording finished. Taking them from the stored one would
        // leave a finished recording reading as "recording now" whenever the join did nothing.
        val final = done.copy(
            sizeBytes = if (mirrored) sizeBeforeMirror else dirSize(dir),
            joinedFile = settled?.joinedFile ?: done.joinedFile,
        )
        save(final); update(final)
        synchronized(lock) {
            jobs.remove(id)?.cancel()
            catchupSources.remove(id)
            stopRequested.remove(id)
        }
        stopServiceIfIdle()
        LiveTvLoadReport.add("Recording \"${final.title}\" was stuck; ended by hand: ${final.status}")
    }

    /** Removes local media files from [dir], keeping metadata and playlists (after a full SMB mirror). */
    private fun removeLocalMedia(dir: String) {
        runCatching {
            for (name in RecordingPlatform.listDir(dir)) {
                if (name.endsWith(".json", ignoreCase = true) || name.endsWith(".m3u8", ignoreCase = true)) continue
                val path = pathJoin(dir, name)
                if (RecordingPlatform.isFile(path)) RecordingPlatform.delete(path)
            }
        }
    }

    /**
     * One file per show while it records: the finished pieces are appended onto the joined file
     * and removed, so a folder holds one `.ts` from the start rather than a pile of segments.
     *
     * The first pieces decide whether it can be done at all (plain TS of one stream); separate
     * picture and sound is kept as pieces. Every outcome is written to the recording report,
     * including doing nothing, so a folder of segments can be explained rather than guessed at.
     */
    private fun joinPieces(rec: LiveTvRecording, dir: String) {
        val outcome = runCatching<String?> {
            val idx = JoinIndex.decide(dir, rec) ?: return@runCatching "no index"
            when (idx.mode) {
                JoinIndex.Mode.PIECES -> "kept as pieces (separate picture and sound)"
                JoinIndex.Mode.JOIN -> {
                    val after = JoinIndex.join(dir, idx)
                    val added = after.pieces.size - idx.pieces.size
                    if (added > 0) "joined $added piece(s), ${after.pieces.size} in all" else null
                }
                null -> "waiting for the first pieces"
            }
        }
        outcome.onSuccess { line -> if (line != null) LiveTvLoadReport.add("Recording \"${rec.title}\": $line") }
            .onFailure {
                LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't join its pieces " +
                        "(${it.message ?: it::class.simpleName})"
                )
            }
    }

    /** Gives the joined file its final name, and says how it went. */
    private fun finishJoin(rec: LiveTvRecording, dir: String) {
        runCatching { JoinIndex.finish(dir, rec) }
            .onSuccess { idx ->
                val file = idx?.files?.firstOrNull { it.done }?.path
                    ?: idx?.files?.firstOrNull()?.path
                // Point the recording at its one file. Without this it would keep offering
                // index.m3u8, whose pieces the join has removed: the player asks for segments
                // that aren't there any more and waits on "Loading" for ever.
                if (file != null && rec.joinedFile != file) {
                    val updated = rec.copy(joinedFile = file)
                    save(updated)
                    update(updated)
                }
                LiveTvLoadReport.add("Recording \"${rec.title}\": one file, ${file ?: "nothing joined"}")
            }
            .onFailure {
                LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't name its joined file " +
                        "(${it.message ?: it::class.simpleName})"
                )
            }
    }

    /** Deletes a recording (stopping it first if it's still going). */
    fun delete(id: String) {
        synchronized(lock) { deletedIds += id }
        val before = _recordings.value.firstOrNull { it.id == id }
        if (before != null && before.smb && before.isRecording && isRemotePlaceholder(before) && !hasJob(id)) {
            LiveTvNotice.show("This recording is being made on another device; stop it there first")
            return
        }
        stop(id)
        RecordingResume.clear(id)
        val rec = _recordings.value.firstOrNull { it.id == id }
        synchronized(lock) { _recordings.value = _recordings.value.filterNot { it.id == id } }
        sessions.finish(id)
        rec?.let { r ->
            // Let the mirror thread exit first (it must not upload the folder back after it
            // is deleted) and the job's finalisation finish, then remove both copies.
            val mirror = synchronized(lock) { smbMirrors.remove(id) }
            val job = synchronized(lock) { jobs[id] }
            scope.launch {
                mirror?.stopAndWait(120_000L)
                runCatching { job?.join() }
                InAppLogger.info(TAG, "Deleting recording $id: smb=${r.smb}, shareDir=${r.shareDir}")
                if (r.smb) {
                    val smb = RecordingPlatform.smb
                    if (smb != null && smb.isConfigured()) {
                        val removed = runCatching { smb.deleteRemote(r.shareDir) }.getOrDefault(false)
                        if (!removed) {
                            InAppLogger.warn(TAG, "SMB folder for recording $id could not be removed")
                            LiveTvNotice.show("\"${r.title}\" is deleted here, but its copy on the network share could not be removed. Delete it from the share.")
                        }
                    }
                }
                runCatching { RecordingPlatform.delete(r.dir) }
            }
        }
        stopServiceIfIdle()
    }

    /** Changes when a running recording stops. */
    fun extend(id: String, stopAtMs: Long) {
        val rec = sessions.get(id) ?: _recordings.value.firstOrNull { it.id == id } ?: return
        val r = rec.copy(stopAtMs = stopAtMs)
        save(r); update(r)
    }

    // ------------------------------------------------------------------ recording

    private suspend fun record(
        start: LiveTvRecording,
        firstUrl: String,
        headers: Map<String, String>,
        finite: Boolean = false,
        fallbacks: List<String> = emptyList(),
        onFinished: (LiveTvRecording) -> Unit = {},
        sourceId: String? = null,
        resumeFrom: ((doneMs: Long) -> String?)? = null,
        expectedSec: Double? = null
    ) {
        val links = ArrayDeque((listOf(firstUrl) + fallbacks).distinct())
        /** Why a connection failed, in words, and whether watching may have caused it. */
        fun dropped(what: String): String =
            if (sourceId != null && RecordingPlatform.watchingSourceId() == sourceId)
                "$what while this box was playing another channel from the same provider (many accounts allow only one connection at a time)"
            else what
        var url = links.removeFirst()
        val dir = start.dir
        var rec = start
        var problem: String? = null
        val isHls = url.lowercase().substringBefore('?').endsWith(".m3u8") || url.contains("m3u8", ignoreCase = true)
        try {
            if (isHls) {
                problem = recordHls(rec, url, headers, dir, finite, { dropped(it) }) { d, size -> rec = progress(rec, d, size) }
            } else {
                val segmenter = TsSegmenter(dir) { _ -> }
                var first = true
                var tries = 0
                var mp4Handled = false
                while (currentCoroutineContext().isActive && !isStopRequested(rec.id) && nowMs() < currentStop(rec.id)) {
                    if (!first) {
                        if (finite) {
                            // A catch-up download that got cut off carries on from where it got to
                            // (a new link starting there); one that never started gets a few tries.
                            if (++tries > (if (segmenter.totalSec > 0) 10 else 3)) break
                            if (segmenter.totalSec > 0) {
                                url = resumeFrom?.invoke((segmenter.totalSec * 1000).toLong()) ?: break
                            }
                            segmenter.reconnected(); delay(3_000L * tries.coerceAtMost(5))
                        } else {
                            // A live recording reconnects until its end.
                            segmenter.reconnected(); delay(3_000)
                        }
                    }
                    first = false
                    val hadSec = segmenter.totalSec
                    var switchedToMp4 = false
                    var httpCode = 0
                    try {
                        follow(url, headers) { response, _ ->
                            httpCode = response.status.value
                            if (httpCode !in 200..299) return@follow
                            val channel = response.bodyAsChannel()
                            val buf = ByteArray(64 * 1024)
                            var lastSave = 0L
                            var sniffed = false
                            while (currentCoroutineContext().isActive && !isStopRequested(rec.id) && nowMs() < currentStop(rec.id)) {
                                val n = channel.readAvailable(buf, 0, buf.size)
                                if (n < 0) break
                                if (n == 0) {
                                    if (!channel.awaitContent()) break
                                    continue
                                }
                                if (!sniffed) {
                                    sniffed = true
                                    // A direct MP4 file (not MPEG-TS): save it whole instead of cutting TS packets.
                                    if (segmenter.totalSec <= 0.0 && looksLikeMp4(buf, n)) {
                                        switchedToMp4 = true
                                        return@follow
                                    }
                                }
                                segmenter.write(buf, 0, n)
                                val now = nowMs()
                                if (now - lastSave > 5_000) {
                                    lastSave = now
                                    rec = progress(rec, segmenter.totalSec, dirSize(dir))
                                    // Keep the folder to one growing file instead of a pile of
                                    // segments, so it's playable as it records.
                                    runCatching { joinPieces(rec, dir) }
                                    if (!ensureSpace(dir, protect = rec.id)) {
                                        problem = "Storage ran out, so it stopped early"
                                        markStopRequested(rec.id)
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (!RecordingPlatform.isDirectory(dir)) {
                            // The drive it was recording to was taken out.
                            problem = "The drive it was recording to was removed"
                            break
                        }
                        problem = dropped("The connection dropped (${e.message ?: e::class.simpleName})") + "; it reconnected where it could"
                        rec = noteProblem(rec, problem)
                        InAppLogger.warn(TAG, "Recording ${rec.id}: ${e.message}")
                        continue
                    }
                    if (switchedToMp4) {
                        problem = recordMp4(rec, url, headers, dir, finite) { d, size -> rec = progress(rec, d, size) }
                        mp4Handled = true
                        break
                    }
                    if (httpCode !in 200..299) {
                        problem = dropped("The provider answered HTTP $httpCode")
                        rec = noteProblem(rec, problem)
                        // Catch-up: try the other link forms.
                        if (finite && links.isNotEmpty()) url = links.removeFirst()
                        continue
                    }
                    problem = null
                    if (finite) {
                        // The provider closed the download. That's the end only if the whole
                        // show came in: providers also close one early (another connection
                        // on the account, often the next catch-up download), and that looks
                        // the same. Short: carry on from where it got to, unless a carry-on
                        // link brought nothing new (the provider has no more of it).
                        val got = segmenter.totalSec
                        val short = expectedSec != null && got < expectedSec - SHORT_SLACK_SEC
                        val nothingNew = tries > 0 && got - hadSec < 60.0
                        if (!short || nothingNew || isStopRequested(rec.id)) break
                        problem = dropped("The provider closed the download early") + "; it carried on from where it got to"
                        rec = noteProblem(rec, problem)
                        LiveTvLoadReport.add(
                            "Recording \"${rec.title}\": the provider closed the download at ${got.toInt() / 60} of ${(expectedSec ?: 0.0).toInt() / 60} min; carrying on from there"
                        )
                    }
                }
                if (!mp4Handled) {
                    segmenter.finish(ended = true)
                    rec = progress(rec, segmenter.totalSec, dirSize(dir))
                }
            }
        } catch (e: CancellationException) {
            // Stopped by hand: finish below.
        } catch (e: Exception) {
            problem = e.message ?: e::class.simpleName
        } finally {
            finalizeRecording(rec, dir, problem, onFinished)
        }
    }

    /** The `finally` part of [record]: settles the recording's final state, joins its pieces and reports it. */
    private fun finalizeRecording(
        rec: LiveTvRecording,
        dir: String,
        problem: String?,
        onFinished: (LiveTvRecording) -> Unit
    ) {
        // Already ended by [forceFinish] (and maybe deleted since): nothing more to do.
        if (synchronized(lock) { forced.remove(rec.id) }) {
            synchronized(lock) { stopRequested.remove(rec.id) }
            stopServiceIfIdle()
            return
        }
        if (isDeleted(rec.id)) {
            synchronized(lock) { smbMirrors.remove(rec.id) }?.stop()
            synchronized(lock) { stopRequested.remove(rec.id) }
            stopServiceIfIdle()
            return
        }
        val latest = sessions.get(rec.id) ?: rec
        val playlist = playlistFileOf(dir)
        val hasPieces = RecordingPlatform.isFile(playlist)
        if (hasPieces) runCatching { ensureEnded(playlist) }
        val sizeBeforeMirror = dirSize(dir)
        val done = latest.copy(
            status = if (hasPieces) RecordingStatus.DONE else RecordingStatus.FAILED,
            endedAtMs = nowMs(),
            sizeBytes = sizeBeforeMirror,
            problem = if (hasPieces) {
                problem?.takeIf { latest.durationSec < (latest.stopAtMs - latest.startedAtMs) / 1000.0 * 0.9 }
            } else {
                problem ?: "Nothing could be recorded from this channel"
            },
        )
        // Joined and named before the mirror's last sync, so the share gets the one file
        // and loses the pieces it replaced.
        save(done); update(done)
        joinPieces(done, dir)
        finishJoin(done, dir)
        val mirror = synchronized(lock) { smbMirrors.remove(rec.id) }
        val mirrored = mirror?.finish() == true
        if (mirrored) removeLocalMedia(dir)
        val settled = _recordings.value.firstOrNull { it.id == done.id }
        // Status, end time and problem come from [done]: the join saves its own copy, and
        // reading those back from it would leave a finished recording marked as running
        // whenever the join had nothing to do.
        val final = done.copy(
            sizeBytes = if (mirrored) sizeBeforeMirror else dirSize(dir),
            joinedFile = settled?.joinedFile ?: done.joinedFile,
            problem = if (done.problem == null && latest.smb && !mirrored) {
                runBlocking { getString(Res.string.live_tv_ui_smb_upload_failed) }
            } else {
                done.problem
            },
        )
        if (_recordings.value.any { it.id == final.id }) { save(final); update(final) }
        synchronized(lock) { jobs.remove(rec.id) }
        synchronized(lock) { stopRequested.remove(rec.id) }
        stopServiceIfIdle()
        LiveTvLoadReport.add("Recording \"${final.title}\" finished: ${final.status}" + (final.problem?.let { " ($it)" } ?: ""))
        runCatching { onFinished(final) }
    }

    private fun currentStop(id: String): Long = sessions.get(id)?.stopAtMs ?: 0L

    /** Shows what's going wrong while it's still recording (Recordings shows it under the title). */
    private fun noteProblem(rec: LiveTvRecording, problem: String?): LiveTvRecording {
        val latest = sessions.get(rec.id) ?: rec
        val r = latest.copy(problem = problem)
        update(r)
        return r
    }

    private fun progress(rec: LiveTvRecording, durationSec: Double, size: Long): LiveTvRecording {
        val latest = sessions.get(rec.id) ?: rec
        val r = latest.copy(durationSec = durationSec, sizeBytes = size, problem = if (durationSec > latest.durationSec) null else latest.problem)
        save(r); update(r)
        return r
    }

    /** HLS channel: saves each piece as it appears. Returns a problem, or null. */
    private suspend fun recordHls(
        rec: LiveTvRecording,
        url: String,
        headers: Map<String, String>,
        dir: String,
        finite: Boolean,
        dropped: (String) -> String,
        onProgress: (Double, Long) -> Unit
    ): String? {
        var mediaUrl = url
        var text = fetchText(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines()
            var best = -1L
            var bestUri: String? = null
            lines.forEachIndexed { i, l ->
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                    if (uri != null && bw >= best) { best = bw; bestUri = uri }
                }
            }
            mediaUrl = resolveUrl(mediaUrl, bestUri ?: return "This channel's stream couldn't be read")
            text = fetchText(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
        }
        if (text.contains("#EXT-X-KEY") && !text.contains("METHOD=NONE")) return "This channel is encrypted and can't be recorded"
        data class Seg(val seq: Long, val dur: Double, val name: String, val disc: Boolean)
        val saved = ArrayList<Seg>()
        var lastSeq = -1L
        var mapLine: String? = null
        var target = 6
        var total = 0.0
        var gap = false
        val playlist = playlistFileOf(dir)
        fun writePlaylist(ended: Boolean) {
            if (saved.isEmpty()) return
            val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:").append(target + 1).append('\n')
            sb.append("#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:EVENT\n")
            mapLine?.let { sb.append(it).append('\n') }
            saved.forEach { s ->
                if (s.disc) sb.append("#EXT-X-DISCONTINUITY\n")
                sb.append("#EXTINF:").append(formatFixed3(s.dur)).append(",\n").append(s.name).append('\n')
            }
            if (ended) sb.append("#EXT-X-ENDLIST\n")
            LiveTvPlatform.writeTextFile(playlist, sb.toString())
        }
        var problem: String? = null
        var n = 0L
        val tries = if (finite) 3 else 1
        var shownAt = nowMs()
        while (currentCoroutineContext().isActive && !isStopRequested(rec.id) && nowMs() < currentStop(rec.id)) {
            val lines = text.lines()
            var seq = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            target = Regex("""#EXT-X-TARGETDURATION:(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: target
            if (mapLine == null) {
                Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(text)?.groupValues?.get(1)?.let { m ->
                    download(resolveUrl(mediaUrl, m), headers, pathJoin(dir, "init.mp4"))
                    mapLine = "#EXT-X-MAP:URI=\"init.mp4\""
                }
            }
            var dur = 0.0
            for (l in lines) {
                when {
                    l.startsWith("#EXTINF:") -> dur = l.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: target.toDouble()
                    l.isNotBlank() && !l.startsWith("#") -> {
                        if (seq > lastSeq) {
                            val ext = if (mapLine != null) "m4s" else "ts"
                            val name = "seg$n.$ext"
                            var savedPiece = false
                            for (t in 1..tries.coerceAtLeast(1)) {
                                savedPiece = download(resolveUrl(mediaUrl, l), headers, pathJoin(dir, name))
                                if (savedPiece || isStopRequested(rec.id)) break
                                delay(1_000L * t)
                            }
                            if (savedPiece) {
                                saved += Seg(n, dur, name, gap)
                                gap = false
                                n++
                                total += dur
                                lastSeq = seq
                                // A long catch-up list shows (and plays) its saved part as it comes in.
                                val tNow = nowMs()
                                if (finite && tNow - shownAt > 5_000) {
                                    shownAt = tNow
                                    writePlaylist(ended = false)
                                    onProgress(total, dirSize(dir))
                                }
                            }
                        }
                        seq++
                    }
                }
            }
            writePlaylist(ended = false)
            onProgress(total, dirSize(dir))
            // A finished playlist (a catch-up show): everything's saved.
            if (finite && text.contains("#EXT-X-ENDLIST")) break
            delay((target * 1000L / 2).coerceIn(1_000L, 6_000L))
            text = try {
                fetchText(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = dropped("The connection dropped (${e.message ?: e::class.simpleName})") + "; it reconnected where it could"
                gap = saved.isNotEmpty()
                // A live channel's list moves on while it's away, so it starts again at the newest
                // pieces. A catch-up show's list is the same one: carry on from the last piece
                // saved (starting over saved the start of the show twice).
                if (!finite) lastSeq = -1L
                delay(3_000)
                continue
            }
        }
        writePlaylist(ended = true)
        return problem
    }

    /**
     * A direct MP4 (or MOV) channel: saves the stream whole as `<name>.mp4`, replacing the file
     * on a reconnect. Returns a problem, or null when the whole stream came in.
     */
    private suspend fun recordMp4(
        start: LiveTvRecording,
        url: String,
        headers: Map<String, String>,
        dir: String,
        finite: Boolean,
        onProgress: (Double, Long) -> Unit
    ): String? {
        val fileName = RecordingNames.baseName(start) + ".mp4"
        val finalPath = pathJoin(dir, fileName)
        val partPath = "$finalPath.part"
        var problem: String? = null
        var tries = 0
        var completed = false
        var lastReport = 0L
        while (currentCoroutineContext().isActive && !isStopRequested(start.id) && nowMs() < currentStop(start.id)) {
            var httpCode = 0
            var ended = false
            try {
                follow(url, headers) { response, _ ->
                    httpCode = response.status.value
                    if (httpCode !in 200..299) return@follow
                    val writer = RecordingPlatform.openFileWriter(partPath, append = false)
                        ?: error("Couldn't write to the recording folder")
                    try {
                        val channel = response.bodyAsChannel()
                        val buf = ByteArray(64 * 1024)
                        while (currentCoroutineContext().isActive && !isStopRequested(start.id) && nowMs() < currentStop(start.id)) {
                            val n = channel.readAvailable(buf, 0, buf.size)
                            if (n < 0) { ended = true; break }
                            if (n == 0) {
                                if (!channel.awaitContent()) { ended = true; break }
                                continue
                            }
                            if (!writer.write(buf, 0, n)) error("Couldn't write to the recording folder")
                            val now = nowMs()
                            if (now - lastReport >= 5_000) {
                                lastReport = now
                                val elapsed = ((now - start.startedAtMs) / 1000.0).coerceAtLeast(0.0)
                                onProgress(elapsed, dirSize(dir))
                            }
                        }
                        writer.flush()
                    } finally {
                        writer.close()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!RecordingPlatform.isDirectory(dir)) return "The drive it was recording to was removed"
                problem = "The connection dropped (${e.message ?: e::class.simpleName}); it reconnected where it could"
                InAppLogger.warn(TAG, "Recording ${start.id} (mp4): ${e.message}")
                delay(3_000)
                continue
            }
            if (httpCode !in 200..299) {
                problem = "The provider answered HTTP $httpCode"
                if (++tries > 3) break
                delay(3_000L * tries)
                continue
            }
            completed = ended
            break
        }
        val size = LiveTvPlatform.fileLength(partPath)
        if (size > 0L) {
            if (!RecordingPlatform.moveFile(partPath, finalPath)) return "Couldn't save the recording file"
            val stopAt = currentStop(start.id).takeIf { it > 0L } ?: nowMs()
            val elapsed = ((nowMs().coerceAtMost(stopAt) - start.startedAtMs) / 1000.0).coerceAtLeast(0.0)
            val latest = sessions.get(start.id) ?: start
            val updated = latest.copy(joinedFile = fileName, durationSec = elapsed, sizeBytes = size)
            save(updated); update(updated)
            // A one-entry VOD playlist naming the file, so mediaPath()/playUrl() keep working.
            LiveTvPlatform.writeTextFile(pathJoin(dir, RecordingMedia.PLAYLIST), JoinIndex.vodPlaylistText(fileName, elapsed))
            onProgress(elapsed, dirSize(dir))
            return if (completed) null else problem?.takeIf { elapsed < (start.stopAtMs - start.startedAtMs) / 1000.0 * 0.9 }
        }
        runCatching { RecordingPlatform.delete(partPath) }
        return problem ?: "Nothing could be recorded from this channel"
    }

    // ------------------------------------------------------------------ list and files

    private fun playlistFileOf(dir: String): String = pathJoin(dir, RecordingMedia.PLAYLIST)

    /** Adds the "finished" mark to a playlist if it hasn't got one. */
    private fun ensureEnded(playlist: String) = runCatching {
        val text = LiveTvPlatform.readTextFile(playlist) ?: return@runCatching
        if (!text.contains("#EXT-X-ENDLIST")) LiveTvPlatform.writeTextFile(playlist, text + "#EXT-X-ENDLIST\n")
    }

    private fun save(rec: LiveTvRecording) {
        // Never write a deleted recording back to life, nor a still-"recording" copy over
        // the finished one forceFinish saved.
        if (isDeleted(rec.id) || (rec.isRecording && isForced(rec.id))) return
        runCatching {
            RecordingPlatform.ensureDir(rec.dir)
            val ok = LiveTvPlatform.writeTextFile(pathJoin(rec.dir, RecordingMedia.INFO), rec.toJson().toString())
            if (!ok) error("write failed")
        }.onFailure { InAppLogger.warn(TAG, "Recording ${rec.id}: its info couldn't be saved: ${it.message}") }
    }

    private fun update(rec: LiveTvRecording) {
        if (isDeleted(rec.id) || (rec.isRecording && isForced(rec.id))) return
        sessions.update(rec)
        synchronized(lock) {
            val list = _recordings.value.filterNot { it.id == rec.id } + rec
            _recordings.value = list.sortedByDescending { it.startedAtMs }
        }
    }

    /**
     * Makes sure there's room to keep recording in [dir]: below 500 MB free, either deletes the
     * oldest finished recordings on that drive (if set to) or says no. [protect]: never deleted.
     */
    private fun ensureSpace(dir: String, protect: String): Boolean {
        fun free() = runCatching { RecordingPlatform.freeSpace(dir) }.getOrDefault(Long.MAX_VALUE)
        if (free() >= MIN_FREE) return true
        if (settings.recordingSpaceRule != "DELETE_OLDEST") return false
        val drive = normalizeDirPath(parentPath(dir))
        if (drive.isEmpty()) return false
        val oldest = _recordings.value
            .filter { !it.isRecording && !it.smb && it.id != protect && normalizeDirPath(parentPath(it.dir)) == drive }
            .sortedBy { it.startedAtMs }
        for (r in oldest) {
            if (free() >= MIN_FREE) break
            LiveTvNotice.show("Storage is low: deleted the oldest recording, \"${r.title}\"")
            RecordingResume.clear(r.id)
            synchronized(lock) { _recordings.value = _recordings.value.filterNot { it.id == r.id } }
            deleteQuietly(r.dir)
        }
        return free() >= MIN_FREE
    }

    /** Reads the recordings folders on every drive. Ones that were still recording when the app closed are finished off. */
    private fun load() {
        val out = ArrayList<LiveTvRecording>()
        val folders = (RecordingStorage.choices().map { it.dirPath } + listOf(RecordingPlatform.defaultRecordingsDir()))
            .filter { it.isNotBlank() }
            .distinctBy { normalizeDirPath(it) }
        folders.flatMap { root ->
            RecordingPlatform.listDir(root)
                .filter { RecordingPlatform.isDirectory(pathJoin(root, it)) }
                .map { pathJoin(root, it) }
        }.forEach { d ->
            val text = LiveTvPlatform.readTextFile(pathJoin(d, RecordingMedia.INFO)) ?: return@forEach
            val rec = LiveTvRecording.fromJsonText(text, d) ?: return@forEach
            if (sessions.get(rec.id) != null) return@forEach
            // A folder joined before this version knew about joins: give it its VOD playlist.
            runCatching { JoinIndex.rewritePlaylist(d, rec.durationSec) }
            if (rec.isRecording && !hasJob(rec.id)) {
                // No session and no job here (checked above): nothing in this process is making
                // this recording, so a folder still saying RECORDING is stuck — its job ended
                // without the final write landing. Settle it now rather than at its scheduled
                // stop: a stop asked for in this process keeps no app-closed note; anything else
                // gets the interruption note only when it is actually short.
                val settledRec = if (isStopRequested(rec.id)) {
                    rec.copy(
                        status = RecordingStatus.DONE,
                        endedAtMs = rec.endedAtMs ?: nowMs(),
                        problem = rec.problem
                    )
                } else {
                    RecordingMedia.afterInterruption(rec)
                }
                run {
                    val playlist = playlistFileOf(d)
                    val fixed = if (RecordingPlatform.isFile(playlist)) {
                        ensureEnded(playlist)
                        settledRec.copy(endedAtMs = LiveTvPlatform.fileLastModified(d), sizeBytes = dirSize(d))
                    } else rec.copy(status = RecordingStatus.FAILED, problem = "The app closed before anything was recorded")
                    // Persisted before the join: if the join has nothing to do, this is the only
                    // write that stops the folder reading as "recording now" on a later start.
                    save(fixed)
                    // Finish the join that was interrupted, now the recording is over.
                    joinPieces(fixed, d)
                    finishJoin(fixed, d)
                    val current = _recordings.value.firstOrNull { it.id == fixed.id }
                    out += fixed.copy(joinedFile = current?.joinedFile ?: fixed.joinedFile)
                }
            } else out += rec
        }
        synchronized(lock) {
            val running = sessions.snapshot()
            _recordings.value = (out.filterNot { o -> running.any { it.id == o.id } || o.id in deletedIds } +
                running.filterNot { it.id in deletedIds }).sortedByDescending { it.startedAtMs }
        }
        refreshRemote()
    }

    /** A combine-to-one-file job in progress. */
    data class CombineProgress(val title: String, val doneBytes: Long, val totalBytes: Long)

    private val _combine = MutableStateFlow<CombineProgress?>(null)
    val combineProgress: StateFlow<CombineProgress?> = _combine.asStateFlow()

    /**
     * Joins a finished recording's HLS segments into one `.ts`. [toShare] writes it to the
     * share's `Exports` folder (Android SMB only); otherwise it is written next to a local recording.
     */
    fun combine(id: String, toShare: Boolean, inPlace: Boolean = false) {
        val rec = _recordings.value.firstOrNull { it.id == id } ?: return
        if (_combine.value != null) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_busy) })
            return
        }
        if (rec.isRecording) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_stop_first) })
            return
        }
        if (rec.durationSec <= 0) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_no_pieces) })
            return
        }
        val smbHost = RecordingPlatform.smb
        if (toShare && (smbHost == null || !smbHost.isConfigured())) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_no_config) })
            return
        }
        scope.launch {
            _combine.value = CombineProgress(rec.title, 0L, rec.sizeBytes)
            val result = if (toShare) {
                smbHost!!.combineToShare(rec) { done, total ->
                    _combine.value = CombineProgress(rec.title, done, total)
                }
            } else {
                RecordingCombine.combineLocal(rec) { done, total ->
                    _combine.value = CombineProgress(rec.title, done, total)
                }
            }
            _combine.value = null
            result.fold(
                onSuccess = { combined ->
                    // A manual export is a copy for the user. With the join in place, [inPlace]
                    // makes that copy the recording's own media and drops the pieces it replaced.
                    if (inPlace) {
                        tidyJoined(rec, combined)
                    } else {
                        LiveTvNotice.show(getString(Res.string.live_tv_ui_combine_done, combined.destination))
                    }
                },
                onFailure = {
                    if (it is CancellationException) throw it
                    LiveTvNotice.show(
                        getString(
                            Res.string.live_tv_ui_combine_failed,
                            it.message ?: it::class.simpleName ?: "unknown error"
                        )
                    )
                }
            )
        }
    }

    fun stopServiceIfIdle() {
        val idle = synchronized(lock) { jobs.isEmpty() } && sessions.isEmpty()
        if (idle) RecordingPlatform.stopRecordingService()
    }

    /**
     * Makes the joined file the recording's media, once it is confirmed to hold every byte that
     * went into it: the pieces and playlists it was made from are dropped, the joined file and
     * `info.json` stay. A recording whose joined file is short or missing keeps its pieces.
     */
    private fun tidyJoined(rec: LiveTvRecording, result: CombineResult) {
        if (!RecordingMedia.mayReplacePieces(result.destination, result.bytes, rec.dir)) {
            LiveTvLoadReport.add(
                if (result.bytes <= 0L || !RecordingPlatform.isFile(result.destination)) {
                    "Recording \"${rec.title}\": joined file didn't match the pieces; they are kept"
                } else {
                    "Recording \"${rec.title}\": joined file isn't in the recording's folder; the pieces are kept"
                }
            )
            return
        }
        val joined = result.destination
        val joinedName = fileNameOf(joined)
        runCatching { RecordingMedia.piecesToDelete(rec.dir, joinedName).forEach { deleteQuietly(it) } }
            .onSuccess {
                // The recording stays in the list: the joined file is what it plays now, and it
                // is still the one place that recording is. Forgetting it here is what made it
                // disappear from Recordings and refuse to play.
                val updated = rec.copy(joinedFile = joinedName, sizeBytes = LiveTvPlatform.fileLength(joined))
                save(updated)
                update(updated)
                LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_done, joinedName) })
            }
            .onFailure {
                LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't remove the pieces it was joined from " +
                        "(${it.message ?: it::class.simpleName}); the joined file is used anyway"
                )
            }
    }

    // ------------------------------------------------------------------ HTTP

    /**
     * Opens [url] and follows redirects (http/https and relative Location, up to [MAX_REDIRECTS]),
     * then runs [block] with the final response and its URL inside the response scope. Stalker
     * portal links are exchanged for their real stream link first, as the player does.
     */
    private suspend fun <T> follow(
        url: String,
        headers: Map<String, String>,
        block: suspend (HttpResponse, String) -> T
    ): T {
        var current = runCatching { StalkerLinks.resolveAsync(url) }.getOrDefault(url)
        var hops = 0
        while (true) {
            // first = true when the server answered with a redirect: second is its Location.
            // first = false: second is the block's result.
            val outcome: Pair<Boolean, Any?> = client.prepareGet(current) {
                for ((k, v) in headers) if (k.isNotBlank()) header(k, v)
                if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    header("User-Agent", LiveTvRepository.DEFAULT_UA)
                }
            }.execute { response ->
                val code = response.status.value
                if (code in REDIRECT_CODES && hops < MAX_REDIRECTS) {
                    val location = response.headers["Location"]
                    if (!location.isNullOrBlank()) return@execute true to location
                }
                false to block(response, current)
            }
            if (!outcome.first) {
                @Suppress("UNCHECKED_CAST")
                return outcome.second as T
            }
            current = resolveUrl(current, outcome.second as String)
            hops++
        }
    }

    /** The playlist text at [url], and where it was really served from (for links relative to it). */
    private suspend fun fetchText(url: String, headers: Map<String, String>): Pair<String, String> =
        follow(url, headers) { response, finalUrl ->
            val code = response.status.value
            if (code !in 200..299) throw IllegalStateException("The provider answered HTTP $code")
            response.bodyAsText() to finalUrl
        }

    private suspend fun download(url: String, headers: Map<String, String>, to: String): Boolean {
        val tmp = "$to.part"
        var ok = false
        try {
            follow(url, headers) { response, _ ->
                val code = response.status.value
                if (code !in 200..299) throw IllegalStateException("The provider answered HTTP $code")
                val writer = RecordingPlatform.openFileWriter(tmp, append = false)
                    ?: throw IllegalStateException("Couldn't save the recording piece")
                try {
                    val channel = response.bodyAsChannel()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) {
                            if (!channel.awaitContent()) break
                            continue
                        }
                        if (!writer.write(buf, 0, n)) throw IllegalStateException("Couldn't save the recording piece")
                    }
                    writer.flush()
                } finally {
                    writer.close()
                }
            }
            ok = RecordingPlatform.moveFile(tmp, to)
        } catch (e: CancellationException) {
            deleteQuietly(tmp)
            throw e
        } catch (e: Exception) {
            deleteQuietly(tmp)
            InAppLogger.warn(TAG, "Download of ${InAppLogger.redactUrl(url)} failed: ${e.message}")
            return false
        }
        if (!ok) deleteQuietly(tmp)
        return ok
    }

    /** Resolves [ref] (a segment, variant playlist or redirect Location) against [base]. */
    private fun resolveUrl(base: String, ref: String): String {
        val r = ref.trim()
        if (r.isEmpty()) return base
        if (r.startsWith("http://", ignoreCase = true) || r.startsWith("https://", ignoreCase = true)) return r
        if (r.startsWith("//")) {
            val scheme = base.substringBefore("://", "http")
            return "$scheme:$r"
        }
        val schemeEnd = base.indexOf("://")
        if (schemeEnd < 0) return r
        val prefix = base.substring(0, schemeEnd + 3)
        val rest = base.substring(schemeEnd + 3)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (r.startsWith("/")) return prefix + authority + normalizePathAndQuery(r)
        if (r.startsWith("#")) return base
        if (r.startsWith("?")) {
            val path = "/" + rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
            return prefix + authority + path + r
        }
        val basePath = "/" + rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
        val dir = basePath.substringBeforeLast('/', "") + "/"
        return prefix + authority + normalizePathAndQuery(dir + r)
    }

    private fun normalizePathAndQuery(pathWithQuery: String): String {
        val q = pathWithQuery.indexOf('?')
        val path = if (q >= 0) pathWithQuery.substring(0, q) else pathWithQuery
        val query = if (q >= 0) pathWithQuery.substring(q) else ""
        val out = ArrayList<String>()
        for (seg in path.split('/')) {
            when (seg) {
                "", "." -> if (out.isEmpty()) out.add("")
                ".." -> if (out.size > 1) out.removeAt(out.size - 1)
                else -> out.add(seg)
            }
        }
        val joined = out.joinToString("/")
        return (if (joined.startsWith("/")) joined else "/$joined") + query
    }

    /** True when the first bytes look like an ISO BMFF (MP4/MOV) file: the `ftyp` box at offset 4. */
    private fun looksLikeMp4(buf: ByteArray, length: Int): Boolean {
        if (length < 8) return false
        return buf[4] == 'f'.code.toByte() && buf[5] == 't'.code.toByte() &&
            buf[6] == 'y'.code.toByte() && buf[7] == 'p'.code.toByte()
    }

    // ------------------------------------------------------------------ locked state helpers

    private fun hasJob(id: String): Boolean = synchronized(lock) { jobs.containsKey(id) }

    private fun isStopRequested(id: String): Boolean = synchronized(lock) { id in stopRequested }

    private fun markStopRequested(id: String) { synchronized(lock) { stopRequested += id } }

    private fun isForced(id: String): Boolean = synchronized(lock) { id in forced }

    private fun isDeleted(id: String): Boolean = synchronized(lock) { id in deletedIds }

    private companion object {
        const val TAG = "LiveTvRecorder"
        /** Below this much free space, recording stops (or the oldest recordings make room). */
        const val MIN_FREE = 500L * 1024 * 1024
        /** A catch-up download this much shorter than asked for was cut off (links go by the minute). */
        const val SHORT_SLACK_SEC = 120.0
        const val MAX_REDIRECTS = 8
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
