package com.nuvio.app.livetv.record.platform

import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.RecordingStorage
import com.nuvio.app.livetv.reminders.LiveTvReminders
import kotlin.time.Clock
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSURL
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftruncate
import platform.posix.fwrite

/** Folder under Documents where iOS keeps recordings. */
private const val RECORDINGS_DIR = "LiveTvRecordings"

/** `file://` URLs and local playback directly use files in this folder (also visible in Files when enabled in Info.plist). */
@OptIn(ExperimentalForeignApi::class)
internal actual object RecordingPlatform {

    actual fun defaultRecordingsDir(): String {
        val docs = LiveTvPlatform.filesDirPath()?.takeIf { it.isNotBlank() }
            ?: (NSHomeDirectory().trimEnd('/') + "/Documents")
        val path = docs.trimEnd('/') + "/" + RECORDINGS_DIR
        ensureDir(path)
        return path
    }

    // ---- files and folders ----

    actual fun ensureDir(path: String): Boolean {
        if (path.isBlank()) return false
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(path)) return isDirectory(path)
        return runCatching {
            fm.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }.getOrDefault(false)
    }

    actual fun isDirectory(path: String): Boolean = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null) ?: return@runCatching false
        (attrs["NSFileType"] as? String) == "NSFileTypeDirectory"
    }.getOrDefault(false)

    actual fun isFile(path: String): Boolean = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null) ?: return@runCatching false
        (attrs["NSFileType"] as? String) == "NSFileTypeRegular"
    }.getOrDefault(false)

    actual fun listDir(path: String): List<String> = runCatching {
        NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, error = null)
            ?.filterIsInstance<String>()
            .orEmpty()
    }.getOrDefault(emptyList())

    actual fun delete(path: String): Boolean = runCatching {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return@runCatching false
        fm.removeItemAtPath(path, error = null)
    }.getOrDefault(false)

    actual fun moveFile(fromPath: String, toPath: String): Boolean = runCatching {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(fromPath)) return@runCatching false
        val parent = parentOf(toPath)
        if (parent.isNotEmpty()) ensureDir(parent)
        if (fm.fileExistsAtPath(toPath)) fm.removeItemAtPath(toPath, error = null)
        fm.moveItemAtPath(srcPath = fromPath, toPath = toPath, error = null)
    }.getOrDefault(false)

    /** Free bytes on the storage holding [path]; [Long.MAX_VALUE] when it can't be read, so recording is never blocked by a failed check. */
    actual fun freeSpace(path: String): Long = fileSystemSpace(path, "NSFileSystemFreeSize", fallback = Long.MAX_VALUE)

    actual fun totalSpace(path: String): Long = fileSystemSpace(path, "NSFileSystemSize", fallback = 0L)

    private fun fileSystemSpace(path: String, key: String, fallback: Long): Long = runCatching {
        val fm = NSFileManager.defaultManager
        var candidate = path
        var guard = 0
        while (candidate.isNotEmpty() && !fm.fileExistsAtPath(candidate) && guard < 64) {
            candidate = parentOf(candidate)
            guard++
        }
        if (candidate.isEmpty()) candidate = NSHomeDirectory()
        val attrs = fm.attributesOfFileSystemForPath(candidate, error = null) ?: return@runCatching fallback
        when (val value = attrs[key]) {
            is Long -> value
            is Int -> value.toLong()
            is Number -> value.toLong()
            else -> fallback
        }
    }.getOrDefault(fallback)

    actual fun openFileWriter(path: String, append: Boolean): RecordingFileWriter? {
        val parent = parentOf(path)
        if (parent.isNotEmpty()) ensureDir(parent)
        val file = fopen(path, if (append) "ab" else "wb") ?: return null
        return IosFileWriter(file)
    }

    actual fun openRandomAccessWriter(path: String): RecordingRandomAccessWriter? {
        val parent = parentOf(path)
        if (parent.isNotEmpty()) ensureDir(parent)
        val file = fopen(path, "r+b") ?: fopen(path, "w+b") ?: return null
        return IosRandomAccessWriter(path, file)
    }

    actual fun readFileRange(path: String, offset: Long, buffer: ByteArray, destOffset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (destOffset < 0 || destOffset + length > buffer.size) return -1
        val file = fopen(path, "rb") ?: return -1
        try {
            if (fseek(file, offset, SEEK_SET) != 0) return -1
            val read = buffer.usePinned { pinned -> fread(pinned.addressOf(destOffset), 1.convert(), length.convert(), file) }
            return read.toInt()
        } catch (e: Throwable) {
            return -1
        } finally {
            fclose(file)
        }
    }

    // ---- storage and network folders ----

    actual fun storageChoices(): List<RecordingStorage.Choice> {
        val dir = defaultRecordingsDir()
        val free = freeSpace(dir).let { if (it == Long.MAX_VALUE) 0L else it }
        return listOf(
            RecordingStorage.Choice(
                id = "",
                label = "This Device",
                dirPath = dir,
                freeBytes = free,
                totalBytes = totalSpace(dir),
            )
        )
    }

    actual fun storageProblems(): List<RecordingStorage.Problem> = emptyList()

    /** The iOS app sandbox has no SMB client: network-folder recordings are unavailable (skipped). */
    actual val smb: RecordingSmbHost? = null

    actual fun watchStorageChanges(onChange: () -> Unit) = Unit

    // ---- while recordings run ----

    /**
     * iOS does not allow a long-running recording service for a foreground-only app. Recording
     * runs while the app is active; there is no foreground-service notification or wake lock.
     */
    actual fun startRecordingService() = Unit

    actual fun stopRecordingService() = Unit

    actual fun watchingSourceId(): String? = null

    // ---- schedules ----

    private val notificationOptions = UNAuthorizationOptionAlert or UNAuthorizationOptionSound

    private fun notificationId(scheduleId: String): String = "livetv-recording-$scheduleId"

    private fun center(): UNUserNotificationCenter = UNUserNotificationCenter.currentNotificationCenter()

    /**
     * Schedules a local notification at [atMs] so the user is told when a recording is due even
     * if the app is in the background. The in-process coroutine timer in the scheduler does the
     * actual start while the app is open.
     */
    actual fun armAlarm(scheduleId: String, atMs: Long, title: String, channelName: String) {
        val delayMs = atMs - Clock.System.now().toEpochMilliseconds()
        if (delayMs <= 0L) return
        val id = notificationId(scheduleId)
        val c = center()
        runCatching {
            c.requestAuthorizationWithOptions(notificationOptions) { _, _ ->
                val content = UNMutableNotificationContent().apply {
                    setTitle("Recording Live TV")
                    setBody("\"$title\" on $channelName is starting")
                    setSound(UNNotificationSound.defaultSound())
                }
                val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(
                    delayMs / 1000.0,
                    false,
                )
                val request = UNNotificationRequest.requestWithIdentifier(id, content, trigger)
                c.addNotificationRequest(request) { _ -> }
            }
        }
    }

    actual fun disarmAlarm(scheduleId: String) {
        val id = notificationId(scheduleId)
        val c = center()
        runCatching {
            c.removePendingNotificationRequestsWithIdentifiers(listOf(id))
            c.removeDeliveredNotificationsWithIdentifiers(listOf(id))
        }
    }

    /** Tells the user a recording just started, through the shared reminders' local notification. */
    actual fun notifyRecordingStarted(title: String, channelName: String) {
        runCatching { LiveTvReminders.alert("Recording started", "\"$title\" on $channelName") }
    }

    /** iOS has no cheap synchronous reachability check here; retries just happen on the next try. */
    actual fun isOnline(): Boolean = true

    /** Network-return callbacks are not wired on iOS (see [isOnline]). */
    actual fun watchNetwork(onBackOnline: () -> Unit) = Unit

    // ---- playback ----

    actual fun playUrl(rec: LiveTvRecording, dirPath: String, mediaName: String): String {
        val joined = rec.joinedFile?.takeIf { it.isNotBlank() }
            ?.let { joinPath(dirPath, it) }
            ?.takeIf { isFile(it) }
        return fileUrl(joined ?: joinPath(dirPath, mediaName))
    }

    actual fun fileUrl(path: String): String =
        runCatching { NSURL.fileURLWithPath(path).absoluteString ?: "file://$path" }.getOrDefault("file://$path")

    private fun parentOf(path: String): String {
        val p = path.trimEnd('/')
        val i = p.lastIndexOf('/')
        return when {
            i < 0 -> ""
            i == 0 -> "/"
            else -> p.substring(0, i)
        }
    }

    private fun joinPath(dir: String, name: String): String =
        if (dir.isEmpty()) name.trimStart('/') else dir.trimEnd('/') + "/" + name.trimStart('/')
}

@OptIn(ExperimentalForeignApi::class)
private class IosFileWriter(private var file: CPointer<FILE>?) : RecordingFileWriter {
    private var closed = false

    override fun write(bytes: ByteArray, offset: Int, length: Int): Boolean {
        val f = file ?: return false
        if (closed) return false
        if (length == 0) return true
        if (length < 0 || offset < 0 || offset + length > bytes.size) return false
        val wrote = bytes.usePinned { pinned -> fwrite(pinned.addressOf(offset), 1.convert(), length.convert(), f) }
        return wrote.toInt() == length
    }

    override fun flush() {
        if (closed) return
        file?.let { runCatching { fflush(it) } }
    }

    override fun close() {
        if (closed) return
        closed = true
        val f = file ?: return
        file = null
        runCatching { fflush(f) }
        runCatching { fclose(f) }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosRandomAccessWriter(
    private val path: String,
    private var file: CPointer<FILE>?,
) : RecordingRandomAccessWriter {
    private var closed = false

    override fun writeAt(offset: Long, bytes: ByteArray, offsetInBytes: Int, length: Int): Boolean {
        val f = file ?: return false
        if (closed || length < 0 || offsetInBytes < 0 || offsetInBytes + length > bytes.size) return false
        if (length == 0) return true
        if (fseek(f, offset, SEEK_SET) != 0) return false
        val wrote = bytes.usePinned { pinned -> fwrite(pinned.addressOf(offsetInBytes), 1.convert(), length.convert(), f) }
        runCatching { fflush(f) }
        return wrote.toInt() == length
    }

    override fun truncate(length: Long): Boolean {
        val f = file ?: return false
        if (closed) return false
        runCatching { fflush(f) }
        return runCatching { ftruncate(fileno(f), length.convert()) == 0 }.getOrDefault(false)
    }

    override fun length(): Long {
        val f = file ?: return -1L
        if (closed) return -1L
        runCatching { fflush(f) }
        return LiveTvPlatform.fileLength(path)
    }

    override fun close() {
        if (closed) return
        closed = true
        val f = file ?: return
        file = null
        runCatching { fflush(f) }
        runCatching { fclose(f) }
    }
}
