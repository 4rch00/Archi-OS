package com.nuvio.app.livetv.platform

import com.nuvio.app.music.MusicPrefs
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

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
}
