package com.nuvio.app.livetv.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Platform pieces of the shared Live TV code: SHA-256 hashing, random salts, and the app's
 * persistent/cache storage. Implemented in androidMain and iosMain.
 */
expect object LiveTvPlatform {
    /** Lowercase SHA-256 hex of [bytes]. */
    fun sha256Hex(bytes: ByteArray): String

    /** Lowercase hex of [bytes] random bytes (8 bytes = 16 hex characters by default). */
    fun randomSaltHex(bytes: Int = 8): String

    /** The app's persistent files directory, or null when storage is not ready. */
    fun filesDirPath(): String?

    /** The app's cache directory, or null when storage is not ready. */
    fun cacheDirPath(): String?

    /** Reads a UTF-8 text file, or null when it is missing or unreadable. */
    fun readTextFile(path: String): String?

    /** Writes a UTF-8 text file atomically, creating its directory when needed; true on success. */
    fun writeTextFile(path: String, content: String): Boolean

    /** Reads a file as raw bytes, or null when it is missing or unreadable. */
    fun readBytesFile(path: String): ByteArray?

    /** Writes raw bytes atomically, creating its directory when needed; true on success. */
    fun writeBytesFile(path: String, bytes: ByteArray): Boolean

    /** Appends [length] bytes of [bytes] (from [offset]) to a file, creating it and its folder when needed. */
    fun appendBytesFile(path: String, bytes: ByteArray, offset: Int, length: Int): Boolean

    /** Moves [fromPath] over [toPath] (replacing an existing file); true on success. */
    fun replaceFile(fromPath: String, toPath: String): Boolean

    /**
     * True when downloads should be streamed straight to their file instead of being buffered in
     * memory (iOS). Android keeps the in-memory gzip path so big guides stay compressed on disk.
     */
    val streamsDownloadsToDisk: Boolean

    /** The first [maxBytes] bytes of a file, or null when it is missing or unreadable. */
    fun readFilePrefix(path: String, maxBytes: Int): ByteArray?

    /** Size of a file in bytes (0 when it is missing). */
    fun fileLength(path: String): Long

    /** Last modified time of a file in epoch milliseconds (0 when it is missing). */
    fun fileLastModified(path: String): Long

    /** Sets a file's last modified time in epoch milliseconds; true on success. */
    fun setFileLastModified(path: String, timeMs: Long): Boolean

    /** Copies [fromPath] to [toPath], overwriting it and creating its directory; true on success. */
    fun copyFile(fromPath: String, toPath: String): Boolean

    /** Deletes a file if it exists; true when it was removed. */
    fun deleteFile(path: String): Boolean

    /** Whether a file exists at [path]. */
    fun fileExists(path: String): Boolean

    /** Names of the files directly inside [dirPath] (empty when the directory does not exist). */
    fun listFileNames(dirPath: String): List<String>

    /** Gzip-compresses [bytes] (RFC 1952); null on failure. [bestSpeed] picks the fastest level. */
    fun gzipBytes(bytes: ByteArray, bestSpeed: Boolean): ByteArray?

    /** Gzip-decompresses [bytes] (RFC 1952); null on failure. */
    fun gunzipBytes(bytes: ByteArray): ByteArray?

    /** Bytes of memory in use by the app, or 0 when the platform does not report it. */
    fun memoryUsedBytes(): Long

    /** Maximum memory the app may use, or 0 when the platform does not report it. */
    fun memoryMaxBytes(): Long

    /** Asks the platform to reclaim memory when it is nearly full (no-op where not supported). */
    fun collectGarbage()
}

/** Text files kept in `<filesDir>/livetv`, the app's persistent Live TV data folder. */
object LiveTvFiles {
    private const val DIR_NAME = "livetv"

    fun dirPath(): String? = LiveTvPlatform.filesDirPath()?.let { "$it/$DIR_NAME" }

    fun path(name: String): String? = dirPath()?.let { "$it/${name.trimStart('/')}" }

    fun read(name: String): String? = path(name)?.let { LiveTvPlatform.readTextFile(it) }

    fun write(name: String, content: String): Boolean =
        path(name)?.let { LiveTvPlatform.writeTextFile(it, content) } ?: false

    fun readBytes(name: String): ByteArray? = path(name)?.let { LiveTvPlatform.readBytesFile(it) }

    fun writeBytes(name: String, bytes: ByteArray): Boolean =
        path(name)?.let { LiveTvPlatform.writeBytesFile(it, bytes) } ?: false

    fun appendBytes(name: String, bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Boolean =
        path(name)?.let { LiveTvPlatform.appendBytesFile(it, bytes, offset, length) } ?: false

    fun replace(fromName: String, toName: String): Boolean {
        val from = path(fromName) ?: return false
        val to = path(toName) ?: return false
        return LiveTvPlatform.replaceFile(from, to)
    }

    fun readPrefix(name: String, maxBytes: Int): ByteArray? =
        path(name)?.let { LiveTvPlatform.readFilePrefix(it, maxBytes) }

    fun length(name: String): Long = path(name)?.let { LiveTvPlatform.fileLength(it) } ?: 0L

    fun lastModified(name: String): Long = path(name)?.let { LiveTvPlatform.fileLastModified(it) } ?: 0L

    fun setLastModified(name: String, timeMs: Long): Boolean =
        path(name)?.let { LiveTvPlatform.setFileLastModified(it, timeMs) } ?: false

    fun copy(fromName: String, toName: String): Boolean {
        val from = path(fromName) ?: return false
        val to = path(toName) ?: return false
        return LiveTvPlatform.copyFile(from, to)
    }

    fun delete(name: String): Boolean = path(name)?.let { LiveTvPlatform.deleteFile(it) } ?: false

    fun exists(name: String): Boolean = path(name)?.let { LiveTvPlatform.fileExists(it) } ?: false

    fun listNames(): List<String> = dirPath()?.let { LiveTvPlatform.listFileNames(it) }.orEmpty()

    /** Names of the files in [subdir] inside the Live TV data folder (empty when it does not exist). */
    fun listNamesIn(subdir: String): List<String> =
        path(subdir)?.let { LiveTvPlatform.listFileNames(it) }.orEmpty()
}

/** Text files kept in `<cacheDir>/livetv` for data that can be thrown away and rebuilt. */
object LiveTvCacheFiles {
    private const val DIR_NAME = "livetv"

    fun dirPath(): String? = LiveTvPlatform.cacheDirPath()?.let { "$it/$DIR_NAME" }

    private fun path(name: String): String? = dirPath()?.let { "$it/${name.trimStart('/')}" }

    fun read(name: String): String? = path(name)?.let { LiveTvPlatform.readTextFile(it) }

    fun write(name: String, content: String): Boolean =
        path(name)?.let { LiveTvPlatform.writeTextFile(it, content) } ?: false

    fun delete(name: String): Boolean = path(name)?.let { LiveTvPlatform.deleteFile(it) } ?: false

    fun exists(name: String): Boolean = path(name)?.let { LiveTvPlatform.fileExists(it) } ?: false

    fun listNames(): List<String> = dirPath()?.let { LiveTvPlatform.listFileNames(it) }.orEmpty()
}

/**
 * Background work for the shared Live TV repository. On Android this is the livetv `BackgroundWork`
 * object (low priority threads, pausing while Nuvio's player is open); on iOS it uses the IO dispatcher.
 */
expect object LiveTvBackground {
    val quiet: CoroutineDispatcher
    val reads: CoroutineDispatcher
    val nuvioPlaying: MutableStateFlow<Boolean>
    val guideBuilding: MutableStateFlow<Boolean>
    suspend fun awaitIdle()
    suspend fun <T> heavy(block: suspend () -> T): T
}

/** Posts a short notice for the Live TV screens (playlist expiry, …). */
expect fun showLiveTvNotice(text: String)
