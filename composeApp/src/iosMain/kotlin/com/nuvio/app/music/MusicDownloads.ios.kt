package com.nuvio.app.music

import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlin.time.TimeSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fwrite

private const val INDEX_FILE_NAME = "music_downloads.json"
private const val INDEX_VERSION = 1
private const val DOWNLOADS_DIRECTORY_NAME = "MusicDownloads"
private const val IO_BUFFER_BYTES = 64 * 1024
private const val PROGRESS_PUBLISH_INTERVAL_MS = 250L
private const val PROGRESS_PERSIST_INTERVAL_MS = 2_000L
private const val DOWNLOAD_CONNECT_TIMEOUT_MS = 15_000L
private const val DOWNLOAD_SOCKET_TIMEOUT_MS = 30_000L
private const val DOWNLOAD_REQUEST_TIMEOUT_MS = 10 * 60 * 1000L

/**
 * Offline downloads for the Music section on iOS.
 *
 * Downloaded audio files live under `Documents/MusicDownloads/` as
 * `<sanitized videoId>.<extension>`; metadata, status and the file name of completed tracks are
 * mirrored to `music_downloads.json` in the same folder so downloads survive restarts. Streams
 * resolve through the shared YouTube client ([YtPlayerClient]), one download runs at a time,
 * and a completed track is handed to [MusicPlayer] by attaching its local `file://` URL through
 * [downloadedSong]. All shared state is guarded by one lock; network and file writes run on
 * [musicIoDispatcher].
 */
@OptIn(ExperimentalForeignApi::class)
actual object MusicDownloads {
    private val lock = SynchronizedObject()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val processStart = TimeSource.Monotonic.markNow()

    private val _state = MutableStateFlow(MusicDownloadsState())
    actual val state: StateFlow<MusicDownloadsState> = _state.asStateFlow()

    private val httpClient: HttpClient by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = DOWNLOAD_CONNECT_TIMEOUT_MS
                socketTimeoutMillis = DOWNLOAD_SOCKET_TIMEOUT_MS
                requestTimeoutMillis = DOWNLOAD_REQUEST_TIMEOUT_MS
            }
        }
    }

    // Everything below is guarded by [lock].
    private val items = LinkedHashMap<String, MusicDownloadItem>()
    /** videoId -> file name for COMPLETE tracks only. */
    private val files = HashMap<String, String>()
    private val starting = LinkedHashMap<String, Song>()
    private var pausedFlag = false
    private var stateError: String? = null
    private var dirPath = ""
    private var initialized = false
    private var scope: CoroutineScope? = null
    private var activeVideoId: String? = null
    private var activeAttempt = 0L
    private var activeJob: Job? = null
    private var attemptCounter = 0L
    private var partCounter = 0L

    private fun monotonicNowMs(): Long = processStart.elapsedNow().inWholeMilliseconds

    actual fun init() {
        synchronized(lock) {
            if (initialized) return@synchronized
            MusicSettings.init()
            dirPath = downloadsDirectoryPath()
            scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
            initialized = true
            loadIndexLocked()
            publishLocked()
            if (!pausedFlag) pumpLocked()
        }
    }

    actual fun download(song: Song) {
        enqueueSongs(listOf(song))
    }

    actual fun downloadAll(songs: List<Song>) {
        enqueueSongs(songs)
    }

    actual fun cancel(videoId: String) {
        if (videoId.isBlank()) return
        init()
        synchronized(lock) {
            if (items[videoId] == null && videoId !in starting && activeVideoId != videoId) {
                return@synchronized
            }
            removeLocked(videoId)
            publishLocked()
            persistLocked()
            pumpLocked()
        }
    }

    actual fun remove(videoId: String) {
        if (videoId.isBlank()) return
        init()
        synchronized(lock) {
            if (items[videoId] == null && videoId !in starting && activeVideoId != videoId) {
                return@synchronized
            }
            removeLocked(videoId)
            publishLocked()
            persistLocked()
            pumpLocked()
        }
    }

    actual fun retry(item: MusicDownloadItem) {
        val song = item.song
        val videoId = song.videoId
        if (videoId.isBlank()) return
        init()
        synchronized(lock) {
            val existing = items[videoId]
            if (existing != null &&
                (existing.status == MusicDownloadStatus.COMPLETE ||
                    existing.status == MusicDownloadStatus.DOWNLOADING ||
                    existing.status == MusicDownloadStatus.QUEUED)
            ) {
                return@synchronized
            }
            removeLocked(videoId)
            if (videoId !in items && videoId !in starting) {
                items[videoId] = MusicDownloadItem(
                    song = song,
                    status = MusicDownloadStatus.QUEUED,
                    progress = 0f,
                    bytes = 0L,
                    totalBytes = 0L,
                    failureReason = 0,
                )
            }
            stateError = null
            publishLocked()
            persistLocked()
            pumpLocked()
        }
    }

    actual fun pauseAll() {
        init()
        synchronized(lock) {
            if (pausedFlag) return@synchronized
            pausedFlag = true
            val job = activeJob
            activeJob = null
            activeVideoId = null
            activeAttempt = 0L
            job?.cancel()
            for ((id, item) in items.toList()) {
                if (item.status == MusicDownloadStatus.DOWNLOADING ||
                    item.status == MusicDownloadStatus.QUEUED
                ) {
                    items[id] = item.copy(
                        status = MusicDownloadStatus.PAUSED,
                        failureReason = 0,
                    )
                }
            }
            starting.clear()
            publishLocked()
            persistLocked()
        }
    }

    actual fun resumeAll() {
        init()
        synchronized(lock) {
            val hasPaused = items.values.any { it.status == MusicDownloadStatus.PAUSED }
            if (!pausedFlag && !hasPaused) return@synchronized
            pausedFlag = false
            for ((id, item) in items.toList()) {
                if (item.status == MusicDownloadStatus.PAUSED) {
                    items[id] = item.copy(
                        status = MusicDownloadStatus.QUEUED,
                        progress = 0f,
                        bytes = 0L,
                        totalBytes = 0L,
                        failureReason = 0,
                    )
                }
            }
            stateError = null
            publishLocked()
            persistLocked()
            pumpLocked()
        }
    }

    actual fun clearCompleted() {
        init()
        synchronized(lock) {
            val settled = items.values
                .filter {
                    it.status == MusicDownloadStatus.COMPLETE ||
                        it.status == MusicDownloadStatus.FAILED
                }
                .map { it.videoId }
            if (settled.isEmpty()) return@synchronized
            for (id in settled) {
                val removed = items.remove(id) ?: continue
                val fileName = files.remove(id)
                if (removed.status == MusicDownloadStatus.COMPLETE && fileName != null) {
                    deleteFileIfExists("$dirPath/$fileName")
                }
            }
            stateError = null
            publishLocked()
            persistLocked()
        }
    }

    actual fun downloadedSong(videoId: String): Song? {
        if (videoId.isBlank()) return null
        init()
        return synchronized(lock) {
            val item = items[videoId]
            if (item == null || item.status != MusicDownloadStatus.COMPLETE) {
                return@synchronized null
            }
            val fileName = files[videoId] ?: return@synchronized null
            val path = "$dirPath/$fileName"
            if (!fileExists(path)) {
                dropMissingFileLocked(videoId)
                return@synchronized null
            }
            item.song.copy(
                localUri = fileUrl(path),
                localPath = path,
            )
        }
    }

    actual fun isDownloaded(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        init()
        return synchronized(lock) {
            val item = items[videoId]
            if (item == null || item.status != MusicDownloadStatus.COMPLETE) {
                return@synchronized false
            }
            val fileName = files[videoId] ?: return@synchronized false
            val path = "$dirPath/$fileName"
            if (!fileExists(path)) {
                dropMissingFileLocked(videoId)
                return@synchronized false
            }
            true
        }
    }

    // ---- queue ----

    private fun enqueueSongs(songs: List<Song>) {
        val accepted = songs.filter { it.videoId.isNotBlank() }
        if (accepted.isEmpty()) return
        init()
        synchronized(lock) {
            var added = false
            for (song in accepted) {
                val id = song.videoId
                if (id in items || id in starting) continue
                items[id] = MusicDownloadItem(
                    song = song,
                    status = MusicDownloadStatus.QUEUED,
                    progress = 0f,
                    bytes = 0L,
                    totalBytes = 0L,
                    failureReason = 0,
                )
                added = true
            }
            if (!added) return@synchronized
            stateError = null
            publishLocked()
            persistLocked()
            pumpLocked()
        }
    }

    /** Starts the next queued track when nothing is downloading and downloads aren't paused. */
    private fun pumpLocked() {
        if (!initialized || pausedFlag) return
        if (activeVideoId != null || activeJob != null) return
        val next = items.values.firstOrNull { it.status == MusicDownloadStatus.QUEUED } ?: return
        val managerScope = scope ?: return
        val id = next.videoId
        attemptCounter += 1L
        val attempt = attemptCounter
        activeVideoId = id
        activeAttempt = attempt
        starting[id] = next.song
        items[id] = next.copy(
            status = MusicDownloadStatus.DOWNLOADING,
            progress = 0f,
            bytes = 0L,
            totalBytes = 0L,
            failureReason = 0,
        )
        publishLocked()
        persistLocked()
        // The coroutine immediately waits for [lock], so [activeJob] is assigned before it can finish.
        activeJob = managerScope.launch {
            runItem(id, attempt)
        }
    }

    private fun removeLocked(videoId: String) {
        if (activeVideoId == videoId) {
            val job = activeJob
            activeJob = null
            activeVideoId = null
            activeAttempt = 0L
            job?.cancel()
        }
        val removed = items.remove(videoId)
        starting.remove(videoId)
        val fileName = files.remove(videoId)
        if (removed != null &&
            removed.status == MusicDownloadStatus.COMPLETE &&
            fileName != null
        ) {
            deleteFileIfExists("$dirPath/$fileName")
        }
    }

    private fun isActiveOwnerLocked(videoId: String, attempt: Long): Boolean =
        activeVideoId == videoId && activeAttempt == attempt

    private fun dropMissingFileLocked(videoId: String) {
        items.remove(videoId)
        files.remove(videoId)
        publishLocked()
        persistLocked()
    }

    // ---- download worker ----

    private suspend fun runItem(videoId: String, attempt: Long) {
        var partPath: String? = null
        try {
            val song = synchronized(lock) {
                val item = items[videoId]
                if (isActiveOwnerLocked(videoId, attempt) &&
                    item != null &&
                    item.status == MusicDownloadStatus.DOWNLOADING
                ) {
                    item.song
                } else {
                    null
                }
            } ?: return

            validateDownloadable(song)
            val formats = YtPlayerClient.audioStreams(song.videoId).getOrThrow()
            val picked = pickDownloadFormat(formats)
                ?: error("No playable audio stream for this track.")
            val url = picked.url?.takeIf { it.isNotBlank() }
                ?: error("No playable audio stream for this track.")
            val safeId = sanitizeVideoId(videoId)
            val fileName = "$safeId.${extensionFor(picked)}"
            val targetPath = "$dirPath/$fileName"

            val canContinue = synchronized(lock) {
                val current = items[videoId]
                if (!isActiveOwnerLocked(videoId, attempt) ||
                    current == null ||
                    current.status != MusicDownloadStatus.DOWNLOADING
                ) {
                    false
                } else {
                    starting.remove(videoId)
                    publishLocked()
                    true
                }
            }
            if (!canContinue) return

            val uniquePart = synchronized(lock) {
                partCounter += 1L
                "$dirPath/$safeId.${partCounter}.part"
            }
            partPath = uniquePart
            deleteFileIfExists(uniquePart)

            var written = 0L
            var totalBytes = picked.contentLength?.takeIf { it > 0L } ?: 0L
            var lastPublishMs = monotonicNowMs()
            var lastPersistMs = lastPublishMs
            httpClient.prepareGet(url).execute { response ->
                val status = response.status.value
                if (status !in 200..299) {
                    error("Download failed (HTTP $status).")
                }
                val declaredLength = response.contentLength()?.takeIf { it > 0L } ?: 0L
                if (declaredLength > 0L) totalBytes = declaredLength
                val file = fopen(uniquePart, "wb") ?: error("Couldn't save the download.")
                try {
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read == -1) break
                        if (read == 0) {
                            if (!channel.awaitContent()) break
                            continue
                        }
                        val wrote = buffer.usePinned { pinned ->
                            fwrite(pinned.addressOf(0), 1.convert(), read.convert(), file)
                        }.toLong()
                        if (wrote != read.toLong()) error("Couldn't save the download.")
                        written += read
                        val now = monotonicNowMs()
                        if (now - lastPublishMs >= PROGRESS_PUBLISH_INTERVAL_MS) {
                            lastPublishMs = now
                            val persistNow = now - lastPersistMs >= PROGRESS_PERSIST_INTERVAL_MS
                            if (persistNow) lastPersistMs = now
                            val progress = computeProgress(song, picked, written, totalBytes)
                            synchronized(lock) {
                                val current = items[videoId]
                                if (isActiveOwnerLocked(videoId, attempt) &&
                                    current != null &&
                                    current.status == MusicDownloadStatus.DOWNLOADING
                                ) {
                                    items[videoId] = current.copy(
                                        progress = progress,
                                        bytes = written,
                                        totalBytes = totalBytes,
                                    )
                                    publishLocked()
                                    if (persistNow) persistLocked()
                                }
                            }
                        }
                    }
                    fflush(file)
                } finally {
                    fclose(file)
                }
            }
            if (written <= 0L) error("The download was empty.")

            synchronized(lock) {
                val current = items[videoId]
                if (!isActiveOwnerLocked(videoId, attempt) ||
                    current == null ||
                    current.status != MusicDownloadStatus.DOWNLOADING
                ) {
                    return@synchronized
                }
                val fileManager = NSFileManager.defaultManager
                if (fileManager.fileExistsAtPath(targetPath)) {
                    fileManager.removeItemAtPath(targetPath, null)
                }
                val moved = fileManager.moveItemAtPath(
                    srcPath = uniquePart,
                    toPath = targetPath,
                    error = null,
                )
                if (!moved) error("Couldn't save the download.")
                partPath = null
                val finalSize = fileSize(targetPath).takeIf { it > 0L } ?: written
                files[videoId] = fileName
                items[videoId] = current.copy(
                    status = MusicDownloadStatus.COMPLETE,
                    progress = 1f,
                    bytes = finalSize,
                    totalBytes = finalSize,
                    failureReason = 0,
                )
                publishLocked()
                persistLocked()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val message = error.message?.takeIf { it.isNotBlank() }
                ?: "Couldn't download this track."
            synchronized(lock) {
                val current = items[videoId]
                if (isActiveOwnerLocked(videoId, attempt) &&
                    current != null &&
                    current.status == MusicDownloadStatus.DOWNLOADING
                ) {
                    starting.remove(videoId)
                    items[videoId] = current.copy(
                        status = MusicDownloadStatus.FAILED,
                        failureReason = 1,
                    )
                    stateError = message
                    publishLocked()
                    persistLocked()
                }
            }
        } finally {
            partPath?.let { deleteFileIfExists(it) }
            synchronized(lock) {
                if (isActiveOwnerLocked(videoId, attempt)) {
                    val current = items[videoId]
                    if (current != null && current.status == MusicDownloadStatus.DOWNLOADING) {
                        // Cancelled without pause/cancel/remove claiming the item (for example a
                        // transport-level cancellation): leave it resumable instead of stuck.
                        starting.remove(videoId)
                        items[videoId] = current.copy(
                            status = MusicDownloadStatus.PAUSED,
                            failureReason = 0,
                        )
                        publishLocked()
                        persistLocked()
                    }
                    activeVideoId = null
                    activeAttempt = 0L
                    activeJob = null
                }
                if (!pausedFlag) pumpLocked()
            }
        }
    }

    private fun validateDownloadable(song: Song) {
        val id = song.videoId
        if (id.isBlank()) error("This track can't be downloaded.")
        if (!song.localUri.isNullOrBlank()) {
            error("This track isn't a YouTube stream and can't be downloaded.")
        }
        if (id.startsWith("local:") ||
            id.startsWith("webdav:") ||
            id.startsWith("navidrome:")
        ) {
            error("This track isn't a YouTube stream and can't be downloaded.")
        }
        if (MusicAddonRegistry.isAddonTrack(id)) {
            error("Add-on tracks can't be downloaded.")
        }
    }

    /** Prefers AAC in MP4 like the player (AVPlayer plays it natively), capped by download quality. */
    private fun pickDownloadFormat(formats: List<YtStreamFormat>): YtStreamFormat? {
        val capKbps = MusicSettings.downloadQuality.value.maxKbps.toLong() * 1000L
        val playable = formats.filter { !it.url.isNullOrBlank() }
        if (playable.isEmpty()) return null
        val aac = playable
            .filter { it.mimeBase.equals("audio/mp4", ignoreCase = true) }
            .sortedByDescending { it.bitrate }
        aac.firstOrNull { it.bitrate.toLong() <= capKbps }?.let { return it }
        aac.lastOrNull()?.let { return it }
        val others = playable.sortedByDescending { it.bitrate }
        return others.firstOrNull { it.bitrate.toLong() <= capKbps } ?: others.lastOrNull()
    }

    private fun extensionFor(format: YtStreamFormat): String {
        val base = format.mimeBase.lowercase()
        val codecs = format.codecs?.lowercase().orEmpty()
        return when {
            base == "audio/mp4" || base == "audio/aac" || base == "audio/x-m4a" -> "m4a"
            base == "audio/webm" -> "webm"
            base == "audio/ogg" -> if ("opus" in codecs) "opus" else "ogg"
            base == "audio/opus" -> "opus"
            base.contains("mpeg") -> "mp3"
            else -> {
                val fromUrl = format.url
                    ?.substringBefore('?')
                    ?.substringAfterLast('/')
                    ?.substringAfterLast('.', "")
                    ?.lowercase()
                when (fromUrl) {
                    "m4a", "aac" -> "m4a"
                    "webm" -> "webm"
                    "opus" -> "opus"
                    "ogg" -> "ogg"
                    "mp3" -> "mp3"
                    else -> "m4a"
                }
            }
        }
    }

    private fun computeProgress(
        song: Song,
        picked: YtStreamFormat,
        bytes: Long,
        totalBytes: Long,
    ): Float {
        if (totalBytes > 0L) {
            return (bytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        }
        val bitrate = picked.bitrate
        val durationMs = song.durationMillis()
        if (bitrate > 0 && durationMs > 0L) {
            val estimatedBytes = (bitrate.toDouble() / 8.0) * (durationMs / 1000.0)
            if (estimatedBytes > 0.0) {
                return (bytes.toDouble() / estimatedBytes).toFloat().coerceIn(0f, 0.99f)
            }
        }
        return 0f
    }

    // ---- state and persistence ----

    private fun publishLocked() {
        val sorted = items.values.sortedWith(
            compareBy<MusicDownloadItem> { statusRank(it.status) }
                .thenBy { it.song.title.lowercase() }
        )
        _state.value = MusicDownloadsState(
            items = sorted,
            starting = starting.toMap(),
            paused = pausedFlag,
            waitingForWifi = false,
            error = stateError,
        )
    }

    private fun statusRank(status: MusicDownloadStatus): Int = when (status) {
        MusicDownloadStatus.DOWNLOADING -> 0
        MusicDownloadStatus.QUEUED -> 1
        MusicDownloadStatus.PAUSED -> 2
        MusicDownloadStatus.FAILED -> 3
        MusicDownloadStatus.COMPLETE -> 4
    }

    private fun persistLocked() {
        if (dirPath.isBlank()) return
        val root = buildJsonObject {
            put("version", INDEX_VERSION)
            put("paused", pausedFlag)
            put("items", buildJsonArray {
                for (item in items.values) {
                    add(buildJsonObject {
                        put("song", songToJson(item.song))
                        put("status", item.status.name)
                        put("progress", item.progress.toDouble())
                        put("bytes", item.bytes)
                        put("totalBytes", item.totalBytes)
                        put("failureReason", item.failureReason)
                        if (item.status == MusicDownloadStatus.COMPLETE) {
                            files[item.videoId]?.let { put("fileName", it) }
                        }
                    })
                }
            })
        }
        writeTextFile("$dirPath/$INDEX_FILE_NAME", root.toString())
    }

    private fun loadIndexLocked() {
        cleanPartialFilesLocked()
        val raw = readTextFile("$dirPath/$INDEX_FILE_NAME")
        if (raw.isNullOrBlank()) return
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return
        pausedFlag = root.bool("paused") ?: false
        val entries = root["items"] as? JsonArray ?: return
        var repaired = false
        for (element in entries) {
            val obj = element as? JsonObject ?: continue
            val songObj = obj["song"] as? JsonObject ?: continue
            val song = songFromJson(songObj) ?: continue
            val id = song.videoId
            if (id in items) continue
            val storedStatus = runCatching {
                MusicDownloadStatus.valueOf(obj.str("status"))
            }.getOrNull() ?: MusicDownloadStatus.PAUSED
            val progress = (obj.double("progress") ?: 0.0).toFloat().coerceIn(0f, 1f)
            val bytes = (obj.long("bytes") ?: 0L).coerceAtLeast(0L)
            val totalBytes = (obj.long("totalBytes") ?: 0L).coerceAtLeast(0L)
            val failureReason = obj.int("failureReason") ?: 0
            when (storedStatus) {
                MusicDownloadStatus.COMPLETE -> {
                    val fileName = obj.nullableStr("fileName")
                    val path = if (fileName != null) "$dirPath/$fileName" else null
                    if (fileName == null || path == null || !fileExists(path)) {
                        // The audio file is gone: drop the stale entry.
                        repaired = true
                        continue
                    }
                    val size = fileSize(path).takeIf { it > 0L } ?: bytes
                    files[id] = fileName
                    items[id] = MusicDownloadItem(
                        song = song,
                        status = MusicDownloadStatus.COMPLETE,
                        progress = 1f,
                        bytes = size,
                        totalBytes = size,
                        failureReason = 0,
                    )
                }
                MusicDownloadStatus.DOWNLOADING -> {
                    // Process died mid-download; the partial file was cleaned up above and the
                    // user can resume from scratch.
                    repaired = true
                    items[id] = MusicDownloadItem(
                        song = song,
                        status = MusicDownloadStatus.PAUSED,
                        progress = progress,
                        bytes = bytes,
                        totalBytes = totalBytes,
                        failureReason = 0,
                    )
                }
                MusicDownloadStatus.QUEUED,
                MusicDownloadStatus.PAUSED,
                MusicDownloadStatus.FAILED -> {
                    items[id] = MusicDownloadItem(
                        song = song,
                        status = storedStatus,
                        progress = if (storedStatus == MusicDownloadStatus.FAILED) 0f else progress,
                        bytes = bytes,
                        totalBytes = totalBytes,
                        failureReason = if (storedStatus == MusicDownloadStatus.FAILED) {
                            failureReason.takeIf { it != 0 } ?: 1
                        } else {
                            0
                        },
                    )
                }
            }
        }
        if (repaired) persistLocked()
    }

    private fun songToJson(song: Song): JsonObject = buildJsonObject {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        put("thumbnailUrl", song.thumbnailUrl ?: "")
        put("durationText", song.durationText ?: "")
        put("artistId", song.artistId ?: "")
        put("albumId", song.albumId ?: "")
        put("albumName", song.albumName ?: "")
        put("isVideo", song.isVideo)
        put("isVideoOrigin", song.isVideoOrigin)
        put("radioName", song.radioName ?: "")
        song.trackNumber?.let { put("trackNumber", it) }
    }

    private fun songFromJson(songJson: JsonObject): Song? {
        val videoId = songJson.str("videoId").takeIf { it.isNotBlank() } ?: return null
        val isVideo = songJson.bool("isVideo") ?: false
        return Song(
            videoId = videoId,
            title = songJson.str("title").ifBlank { videoId },
            artist = songJson.str("artist"),
            thumbnailUrl = songJson.nullableStr("thumbnailUrl"),
            durationText = songJson.nullableStr("durationText"),
            artistId = songJson.nullableStr("artistId"),
            albumId = songJson.nullableStr("albumId"),
            albumName = songJson.nullableStr("albumName"),
            isVideo = isVideo,
            isVideoOrigin = songJson.bool("isVideoOrigin") ?: isVideo,
            radioName = songJson.nullableStr("radioName"),
            trackNumber = songJson.int("trackNumber"),
        )
    }

    private fun JsonObject.primitive(name: String): JsonPrimitive? = get(name) as? JsonPrimitive

    private fun JsonObject.str(name: String): String =
        primitive(name)?.takeIf { it !== JsonNull }?.contentOrNull.orEmpty()

    private fun JsonObject.nullableStr(name: String): String? =
        primitive(name)?.takeIf { it !== JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(name: String): Int? = primitive(name)?.intOrNull

    private fun JsonObject.long(name: String): Long? = primitive(name)?.longOrNull

    private fun JsonObject.double(name: String): Double? = primitive(name)?.doubleOrNull

    private fun JsonObject.bool(name: String): Boolean? = primitive(name)?.booleanOrNull

    // ---- file helpers ----

    private fun downloadsDirectoryPath(): String {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        val root = docs?.takeIf { it.isNotBlank() }
            ?: (NSHomeDirectory().trimEnd('/') + "/Documents")
        val path = "${root.trimEnd('/')}/$DOWNLOADS_DIRECTORY_NAME"
        runCatching {
            NSFileManager.defaultManager.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        return path
    }

    private fun readTextFile(path: String): String? =
        runCatching { NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) }.getOrNull()

    private fun writeTextFile(path: String, content: String): Boolean = runCatching {
        NSString.create(string = content).writeToFile(path, true, NSUTF8StringEncoding, null)
    }.getOrDefault(false)

    private fun fileExists(path: String): Boolean =
        runCatching { NSFileManager.defaultManager.fileExistsAtPath(path) }.getOrDefault(false)

    private fun fileSize(path: String): Long = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
        when (val value = attrs?.get("NSFileSize")) {
            is Long -> value
            is Number -> value.toLong()
            else -> 0L
        }
    }.getOrDefault(0L)

    private fun deleteFileIfExists(path: String) {
        runCatching {
            val fileManager = NSFileManager.defaultManager
            if (fileManager.fileExistsAtPath(path)) {
                fileManager.removeItemAtPath(path, null)
            }
        }
    }

    private fun cleanPartialFilesLocked() {
        if (dirPath.isBlank()) return
        runCatching {
            val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(dirPath, null)
                ?.filterIsInstance<String>()
                .orEmpty()
            names.filter { it.endsWith(".part") }.forEach { name ->
                deleteFileIfExists("$dirPath/$name")
            }
        }
    }

    private fun fileUrl(path: String): String =
        NSURL.fileURLWithPath(path).absoluteString ?: "file://$path"

    private fun sanitizeVideoId(videoId: String): String {
        val cleaned = buildString {
            for (ch in videoId.trim()) {
                if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.') {
                    append(ch)
                } else {
                    append('_')
                }
            }
        }.take(120)
        return cleaned.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "track"
    }
}
