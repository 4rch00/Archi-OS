package com.nuvio.app.livetv.platform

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

    /** Deletes a file if it exists; true when it was removed. */
    fun deleteFile(path: String): Boolean

    /** Whether a file exists at [path]. */
    fun fileExists(path: String): Boolean

    /** Names of the files directly inside [dirPath] (empty when the directory does not exist). */
    fun listFileNames(dirPath: String): List<String>
}

/** Text files kept in `<filesDir>/livetv`, the app's persistent Live TV data folder. */
object LiveTvFiles {
    private const val DIR_NAME = "livetv"

    fun dirPath(): String? = LiveTvPlatform.filesDirPath()?.let { "$it/$DIR_NAME" }

    private fun path(name: String): String? = dirPath()?.let { "$it/${name.trimStart('/')}" }

    fun read(name: String): String? = path(name)?.let { LiveTvPlatform.readTextFile(it) }

    fun write(name: String, content: String): Boolean =
        path(name)?.let { LiveTvPlatform.writeTextFile(it, content) } ?: false

    fun delete(name: String): Boolean = path(name)?.let { LiveTvPlatform.deleteFile(it) } ?: false

    fun exists(name: String): Boolean = path(name)?.let { LiveTvPlatform.fileExists(it) } ?: false

    fun listNames(): List<String> = dirPath()?.let { LiveTvPlatform.listFileNames(it) }.orEmpty()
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
