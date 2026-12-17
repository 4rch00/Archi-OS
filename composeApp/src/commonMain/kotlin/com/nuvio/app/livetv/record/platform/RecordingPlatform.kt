package com.nuvio.app.livetv.record.platform

import com.nuvio.app.livetv.record.CombineResult
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.RecordingStorage

/** A file being written sequentially (channel downloads, HLS segments, exports). */
internal interface RecordingFileWriter {
    /** Writes [length] bytes of [bytes] starting at [offset]; true when every byte was taken. */
    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Boolean

    fun flush()

    fun close()
}

/** Random-access file writer used to append recording pieces onto one joined file. */
internal interface RecordingRandomAccessWriter {
    /** Writes [length] bytes of [bytes] starting at [offsetInBytes] to [offset] in the file. */
    fun writeAt(offset: Long, bytes: ByteArray, offsetInBytes: Int, length: Int): Boolean

    /** Cuts the file to [length] bytes (a join that stopped part way left bytes past it). */
    fun truncate(length: Long): Boolean

    fun length(): Long

    fun close()
}

/** Mirrors one recording folder to a network share while it is being made. */
internal interface RecordingMirror {
    fun start()
    fun stop()

    /** Stops the mirror and waits up to [timeoutMs] for it to exit; true when it exited. */
    fun stopAndWait(timeoutMs: Long): Boolean

    /** Uploads what is left; true when everything reached the share. */
    fun finish(): Boolean
}

/**
 * Network-folder (SMB) side of recordings. Android implements this (see `AndroidRecordingSmbHost`);
 * iOS has no SMB client, so [RecordingPlatform.smb] is null there and every network-folder feature
 * is skipped.
 */
internal interface RecordingSmbHost {
    /** True when an SMB destination is set up. */
    fun isConfigured(): Boolean

    /** Label of the configured share, for storage menus. */
    fun label(): String

    /** Local staging folder whose contents are mirrored to the share. */
    fun stagingDir(): String

    /** Local placeholder folder that share-scanned recordings are listed from. */
    fun remoteRoot(): String

    fun startMirror(localDir: String, remoteDir: String, onProblem: (String) -> Unit): RecordingMirror

    /**
     * Complete recording folders found on the share, as placeholders whose [LiveTvRecording.dir]
     * is inside [remoteRoot]. The recorder settles their recording state.
     */
    fun scanRemote(): List<LiveTvRecording>

    fun deleteRemote(shareDir: String): Boolean

    /** Exports a recording's pieces into the share's `Exports` folder (combine to share). */
    suspend fun combineToShare(rec: LiveTvRecording, onProgress: (doneBytes: Long, totalBytes: Long) -> Unit): Result<CombineResult>
}

/**
 * Platform pieces of the shared recording code: files/folders for recordings, storage choices,
 * background-recording service hooks (Android foreground service), schedule alarms/notifications,
 * connectivity, and the player link. Implemented in `androidMain` and `iosMain`.
 */
internal expect object RecordingPlatform {
    /** The root folder new recordings go to on this device (created when needed). */
    fun defaultRecordingsDir(): String

    // ---- files and folders ----

    fun ensureDir(path: String): Boolean

    fun isDirectory(path: String): Boolean

    fun isFile(path: String): Boolean

    /** Names of every entry (files and folders) directly inside [path]; empty when missing. */
    fun listDir(path: String): List<String>

    /** Deletes a file, or a folder and everything in it. */
    fun delete(path: String): Boolean

    /** Moves or renames [fromPath] to [toPath], replacing [toPath] when it exists. */
    fun moveFile(fromPath: String, toPath: String): Boolean

    /** Free and total space of the storage holding [path] in bytes (0 when unknown). */
    fun freeSpace(path: String): Long

    fun totalSpace(path: String): Long

    /** Opens [path] for sequential writing (creating parent folders and the file itself). */
    fun openFileWriter(path: String, append: Boolean): RecordingFileWriter?

    /** Opens [path] for random-access writing, creating it when missing. */
    fun openRandomAccessWriter(path: String): RecordingRandomAccessWriter?

    /**
     * Reads up to [length] bytes from [path] starting at [offset] into [buffer] at [destOffset].
     * Returns the number of bytes read (0 at end of file), or -1 when the file could not be read.
     */
    fun readFileRange(path: String, offset: Long, buffer: ByteArray, destOffset: Int, length: Int): Int

    // ---- storage and network folders ----

    fun storageChoices(): List<RecordingStorage.Choice>

    fun storageProblems(): List<RecordingStorage.Problem>

    /** Network-share (SMB) support; null where the platform has none (iOS). */
    val smb: RecordingSmbHost?

    /** Calls [onChange] when a drive is plugged in, taken out or ejected (Android); no-op on iOS. */
    fun watchStorageChanges(onChange: () -> Unit)

    // ---- while recordings run ----

    /** Keeps the app alive in the background while anything records (Android foreground service). */
    fun startRecordingService()

    fun stopRecordingService()

    /** The playlist whose channel the player is watching right now, when known (Android). */
    fun watchingSourceId(): String?

    // ---- schedules ----

    /** Sets the platform alarm/notification for schedule [scheduleId] at [atMs]. */
    fun armAlarm(scheduleId: String, atMs: Long, title: String, channelName: String)

    fun disarmAlarm(scheduleId: String)

    /** Tells the user a recording just started (Android: the service notification; iOS: a local notification). */
    fun notifyRecordingStarted(title: String, channelName: String)

    /** Whether the app can reach the internet right now. */
    fun isOnline(): Boolean

    /** Calls [onBackOnline] when the connection comes back (Android network callback); no-op on iOS. */
    fun watchNetwork(onBackOnline: () -> Unit)

    // ---- playback ----

    /**
     * The link the player opens for [rec]: on Android a local server URL (or through the share);
     * on iOS a `file://` URL of the recording's joined file (or its playlist).
     */
    fun playUrl(rec: LiveTvRecording, dirPath: String, mediaName: String): String

    /** A `file://` URL for a local path. */
    fun fileUrl(path: String): String
}
