package com.nuvio.app.livetv.platform

import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256_DIGEST_LENGTH
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.refTo
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual object LiveTvPlatform {
    actual fun sha256Hex(bytes: ByteArray): String {
        val input = if (bytes.isEmpty()) ByteArray(1) else bytes
        val output = UByteArray(CC_SHA256_DIGEST_LENGTH.toInt())
        CC_SHA256(input.refTo(0), bytes.size.toUInt(), output.refTo(0))
        return output.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    actual fun randomSaltHex(bytes: Int): String {
        val data = ByteArray(bytes.coerceAtLeast(0))
        kotlin.random.Random.nextBytes(data)
        return data.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    actual fun filesDirPath(): String? =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String

    actual fun cacheDirPath(): String? =
        NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String

    actual fun readTextFile(path: String): String? =
        runCatching {
            NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
        }.getOrNull()

    actual fun writeTextFile(path: String, content: String): Boolean = runCatching {
        val parent = path.substringBeforeLast('/', "")
        val fileManager = NSFileManager.defaultManager
        if (parent.isNotEmpty() && !fileManager.fileExistsAtPath(parent)) {
            fileManager.createDirectoryAtPath(parent, true, null, null)
        }
        NSString.create(string = content)
            .writeToFile(path, true, NSUTF8StringEncoding, null)
    }.getOrDefault(false)

    actual fun deleteFile(path: String): Boolean =
        runCatching { NSFileManager.defaultManager.removeItemAtPath(path, null) }.getOrDefault(false)

    actual fun fileExists(path: String): Boolean =
        runCatching { NSFileManager.defaultManager.fileExistsAtPath(path) }.getOrDefault(false)

    actual fun listFileNames(dirPath: String): List<String> =
        runCatching {
            NSFileManager.defaultManager.contentsOfDirectoryAtPath(dirPath, null)
                ?.filterIsInstance<String>()
                .orEmpty()
        }.getOrDefault(emptyList())
}
