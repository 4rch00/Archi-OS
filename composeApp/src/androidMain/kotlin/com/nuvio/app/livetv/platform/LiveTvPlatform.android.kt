package com.nuvio.app.livetv.platform

import com.nuvio.app.livetv.data.BackgroundWork
import com.nuvio.app.music.MusicPrefs
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow

actual object LiveTvPlatform {
    actual fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }

    actual fun randomSaltHex(bytes: Int): String {
        val data = ByteArray(bytes.coerceAtLeast(0))
        SecureRandom().nextBytes(data)
        return data.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    actual fun filesDirPath(): String? =
        runCatching { MusicPrefs.applicationContext()?.filesDir?.absolutePath }.getOrNull()

    actual fun cacheDirPath(): String? =
        runCatching { MusicPrefs.applicationContext()?.cacheDir?.absolutePath }.getOrNull()

    actual fun readTextFile(path: String): String? =
        runCatching { File(path).takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()

    actual fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val file = File(path)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        // Written to a temporary file first, so a stop in the middle leaves the old copy whole.
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
        true
    }.getOrDefault(false)

    actual fun readBytesFile(path: String): ByteArray? =
        runCatching { File(path).takeIf { it.isFile }?.readBytes() }.getOrNull()

    actual fun writeBytesFile(path: String, bytes: ByteArray): Boolean = runCatching {
        val file = File(path)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
        true
    }.getOrDefault(false)

    actual fun appendBytesFile(path: String, bytes: ByteArray, offset: Int, length: Int): Boolean = runCatching {
        if (length <= 0) return@runCatching true
        val file = File(path)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        java.io.FileOutputStream(file, true).use { it.write(bytes, offset, length) }
        true
    }.getOrDefault(false)

    actual fun replaceFile(fromPath: String, toPath: String): Boolean = runCatching {
        val from = File(fromPath)
        if (!from.isFile) return@runCatching false
        val to = File(toPath)
        val parent = to.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        if (to.exists()) to.delete()
        if (!from.renameTo(to)) {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
        true
    }.getOrDefault(false)

    actual val streamsDownloadsToDisk: Boolean = false

    actual fun readFilePrefix(path: String, maxBytes: Int): ByteArray? = runCatching {
        val file = File(path)
        if (!file.isFile) return@runCatching null
        val out = ByteArray(maxBytes.coerceAtLeast(0))
        file.inputStream().use { input ->
            var total = 0
            while (total < out.size) {
                val n = input.read(out, total, out.size - total)
                if (n < 0) break
                total += n
            }
            out.copyOf(total)
        }
    }.getOrNull()

    actual fun fileLength(path: String): Long =
        runCatching { File(path).length() }.getOrDefault(0L)

    actual fun fileLastModified(path: String): Long =
        runCatching { File(path).lastModified() }.getOrDefault(0L)

    actual fun setFileLastModified(path: String, timeMs: Long): Boolean =
        runCatching { File(path).setLastModified(timeMs) }.getOrDefault(false)

    actual fun copyFile(fromPath: String, toPath: String): Boolean = runCatching {
        val from = File(fromPath)
        if (!from.isFile) return@runCatching false
        val to = File(toPath)
        val parent = to.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        from.copyTo(to, overwrite = true)
        true
    }.getOrDefault(false)

    actual fun deleteFile(path: String): Boolean =
        runCatching { File(path).delete() }.getOrDefault(false)

    actual fun fileExists(path: String): Boolean =
        runCatching { File(path).exists() }.getOrDefault(false)

    actual fun listFileNames(dirPath: String): List<String> =
        runCatching {
            File(dirPath).listFiles()
                ?.filter { it.isFile }
                ?.map { it.name }
                .orEmpty()
        }.getOrDefault(emptyList())

    actual fun gzipBytes(bytes: ByteArray, bestSpeed: Boolean): ByteArray? = runCatching {
        val out = java.io.ByteArrayOutputStream(maxOf(bytes.size / 4, 64))
        val gzip = object : GZIPOutputStream(out, 64 * 1024) {
            init { if (bestSpeed) def.setLevel(Deflater.BEST_SPEED) }
        }
        gzip.use { it.write(bytes) }
        out.toByteArray()
    }.getOrNull()

    actual fun gunzipBytes(bytes: ByteArray): ByteArray? = runCatching {
        GZIPInputStream(bytes.inputStream(), 64 * 1024).use { it.readBytes() }
    }.getOrNull()

    actual fun memoryUsedBytes(): Long = runCatching {
        val runtime = Runtime.getRuntime()
        runtime.totalMemory() - runtime.freeMemory()
    }.getOrDefault(0L)

    actual fun memoryMaxBytes(): Long =
        runCatching { Runtime.getRuntime().maxMemory() }.getOrDefault(0L)

    actual fun collectGarbage() {
        runCatching { System.gc() }
    }
}

actual object LiveTvBackground {
    actual val quiet: CoroutineDispatcher get() = BackgroundWork.quiet
    actual val reads: CoroutineDispatcher get() = BackgroundWork.reads
    actual val nuvioPlaying: MutableStateFlow<Boolean> get() = BackgroundWork.nuvioPlaying
    actual val guideBuilding: MutableStateFlow<Boolean> get() = BackgroundWork.guideBuilding
    actual suspend fun awaitIdle() = BackgroundWork.awaitIdle()
    actual suspend fun <T> heavy(block: suspend () -> T): T = BackgroundWork.heavy(block)
}

actual fun showLiveTvNotice(text: String) {
    com.nuvio.app.livetv.record.LiveTvNotice.show(text)
}
