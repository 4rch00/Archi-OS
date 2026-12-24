package com.nuvio.app.livetv.platform

import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256_DIGEST_LENGTH
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.refTo
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.darwin.KERN_SUCCESS
import platform.darwin.TASK_VM_INFO
import platform.darwin.TASK_VM_INFO_COUNT
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_vm_info_data_t
import platform.posix.SEEK_END
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.rename
import platform.posix.rewind
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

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

    actual fun readBytesFile(path: String): ByteArray? =
        runCatching { readBytes(path) }.getOrNull()

    actual fun appendBytesFile(path: String, bytes: ByteArray, offset: Int, length: Int): Boolean = runCatching {
        if (length <= 0) return@runCatching true
        val parent = path.substringBeforeLast('/', "")
        val fileManager = NSFileManager.defaultManager
        if (parent.isNotEmpty() && !fileManager.fileExistsAtPath(parent)) {
            fileManager.createDirectoryAtPath(parent, true, null, null)
        }
        val file = fopen(path, "ab") ?: return@runCatching false
        try {
            val wrote = bytes.usePinned { pinned ->
                fwrite(pinned.addressOf(offset), 1.convert(), length.convert(), file)
            }
            wrote.toLong() == length.toLong()
        } finally {
            fclose(file)
        }
    }.getOrDefault(false)

    actual fun replaceFile(fromPath: String, toPath: String): Boolean = runCatching {
        if (!NSFileManager.defaultManager.fileExistsAtPath(fromPath)) return@runCatching false
        rename(fromPath, toPath) == 0
    }.getOrDefault(false)

    // Stream playlist/guide downloads straight to disk on iOS: avoids holding the whole file
    // (and its growing copies) in memory while downloading big playlists or guides.
    actual val streamsDownloadsToDisk: Boolean = true

    actual fun writeBytesFile(path: String, bytes: ByteArray): Boolean = runCatching {
        val parent = path.substringBeforeLast('/', "")
        val fileManager = NSFileManager.defaultManager
        if (parent.isNotEmpty() && !fileManager.fileExistsAtPath(parent)) {
            fileManager.createDirectoryAtPath(parent, true, null, null)
        }
        val tmp = "$path.tmp"
        writeBytes(tmp, bytes) && rename(tmp, path) == 0
    }.getOrDefault(false)

    actual fun readFilePrefix(path: String, maxBytes: Int): ByteArray? = runCatching {
        val limit = maxBytes.coerceAtLeast(0)
        if (limit == 0) return@runCatching ByteArray(0)
        val file = fopen(path, "rb") ?: return@runCatching null
        try {
            val buf = ByteArray(limit)
            val read = buf.usePinned { pinned -> fread(pinned.addressOf(0), 1.convert(), limit.convert(), file) }
            buf.copyOf(read.toInt())
        } finally {
            fclose(file)
        }
    }.getOrNull()

    actual fun fileLength(path: String): Long = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
        when (val value = attrs?.get("NSFileSize")) {
            is Long -> value
            is Number -> value.toLong()
            else -> 0L
        }
    }.getOrDefault(0L)

    actual fun fileLastModified(path: String): Long = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
        val date = attrs?.get("NSFileModificationDate") as? NSDate ?: return@runCatching 0L
        (date.timeIntervalSince1970 * 1000.0).toLong()
    }.getOrDefault(0L)

    actual fun setFileLastModified(path: String, timeMs: Long): Boolean = runCatching {
        val date = NSDate.dateWithTimeIntervalSince1970(timeMs / 1000.0)
        NSFileManager.defaultManager.setAttributes(
            mapOf<Any?, Any?>("NSFileModificationDate" to date),
            path,
            null,
        )
    }.getOrDefault(false)

    actual fun copyFile(fromPath: String, toPath: String): Boolean = runCatching {
        val fileManager = NSFileManager.defaultManager
        if (!fileManager.fileExistsAtPath(fromPath)) return@runCatching false
        val parent = toPath.substringBeforeLast('/', "")
        if (parent.isNotEmpty() && !fileManager.fileExistsAtPath(parent)) {
            fileManager.createDirectoryAtPath(parent, true, null, null)
        }
        if (fileManager.fileExistsAtPath(toPath)) fileManager.removeItemAtPath(toPath, null)
        fileManager.copyItemAtPath(fromPath, toPath, null)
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

    actual fun gzipBytes(bytes: ByteArray, bestSpeed: Boolean): ByteArray? {
        // Store Live TV files uncompressed on iOS. The common downloader already accepts plain
        // bytes, and skipping zlib compression avoids an extra native encode/decode step on every
        // playlist/guide update; gunzipBytes below still handles genuinely gzipped remote files.
        return bytes
    }

    actual fun gunzipBytes(bytes: ByteArray): ByteArray? = runCatching {
        if (bytes.isEmpty()) return@runCatching null
        val chunks = ArrayList<ByteArray>()
        var total = 0
        memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            stream.next_in = null
            stream.avail_in = 0u
            stream.next_out = null
            stream.avail_out = 0u
            // windowBits = 15 + 32 = 47: gzip or zlib wrapper, detected automatically.
            val init = inflateInit2(stream.ptr, 47)
            check(init == Z_OK) { "inflateInit2 failed: $init" }
            try {
                bytes.usePinned { pinIn ->
                    stream.next_in = pinIn.addressOf(0).reinterpret()
                    stream.avail_in = bytes.size.toUInt()
                    var status: Int = Z_OK
                    while (status == Z_OK) {
                        val chunk = ByteArray(64 * 1024)
                        chunk.usePinned { pinOut ->
                            stream.next_out = pinOut.addressOf(0).reinterpret()
                            stream.avail_out = chunk.size.toUInt()
                            status = inflate(stream.ptr, Z_NO_FLUSH)
                            val produced = chunk.size - stream.avail_out.toInt()
                            if (produced > 0) {
                                chunks.add(chunk.copyOf(produced))
                                total += produced
                            }
                            if (status == Z_OK && produced == 0 && stream.avail_in == 0u) {
                                // Truncated stream: zlib should report Z_BUF_ERROR here, but never
                                // risk spinning forever if inflate keeps saying Z_OK without progress.
                                status = -5
                            }
                        }
                    }
                    check(status == Z_STREAM_END) { "inflate failed: $status" }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
        val result = ByteArray(total)
        var pos = 0
        chunks.forEach { chunk ->
            chunk.copyInto(result, pos)
            pos += chunk.size
        }
        result
    }.getOrNull()

    actual fun memoryUsedBytes(): Long = runCatching {
        memScoped {
            val info = alloc<task_vm_info_data_t>()
            val count = alloc<mach_msg_type_number_tVar>()
            count.value = TASK_VM_INFO_COUNT
            val result = task_info(
                mach_task_self_,
                TASK_VM_INFO.toUInt(),
                info.ptr.reinterpret(),
                count.ptr,
            )
            if (result != KERN_SUCCESS) return@memScoped 0L
            // phys_footprint is the footprint iOS jetsam watches; fall back to RSS if unset.
            val footprint = info.phys_footprint.toLong()
            if (footprint > 0L) footprint else info.resident_size.toLong()
        }
    }.getOrDefault(0L)

    actual fun memoryMaxBytes(): Long = runCatching {
        NSProcessInfo.processInfo.physicalMemory.toLong()
    }.getOrDefault(0L)

    @OptIn(kotlin.native.runtime.NativeRuntimeApi::class)
    actual fun collectGarbage() {
        runCatching { kotlin.native.runtime.GC.collect() }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun readBytes(path: String): ByteArray? {
    val file = fopen(path, "rb") ?: return null
    return try {
        if (fseek(file, 0, SEEK_END) != 0) return null
        val size = ftell(file)
        if (size < 0L || size > Int.MAX_VALUE) return null
        rewind(file)
        if (size == 0L) return ByteArray(0)
        val result = ByteArray(size.toInt())
        val read = result.usePinned { pinned -> fread(pinned.addressOf(0), 1.convert(), result.size.convert(), file) }
        if (read.toLong() != result.size.toLong()) return null
        result
    } finally {
        fclose(file)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun writeBytes(path: String, bytes: ByteArray): Boolean {
    val file = fopen(path, "wb") ?: return false
    return try {
        if (bytes.isEmpty()) return true
        val wrote = bytes.usePinned { pinned -> fwrite(pinned.addressOf(0), 1.convert(), bytes.size.convert(), file) }
        wrote.toLong() == bytes.size.toLong()
    } finally {
        fclose(file)
    }
}

actual object LiveTvBackground {
    // On Native, kotlinx.coroutines.IO is a separate extension property on Dispatchers.
    actual val quiet: CoroutineDispatcher = Dispatchers.IO
    actual val reads: CoroutineDispatcher = Dispatchers.IO
    actual val nuvioPlaying: MutableStateFlow<Boolean> = MutableStateFlow(false)
    actual val guideBuilding: MutableStateFlow<Boolean> = MutableStateFlow(false)

    actual suspend fun awaitIdle() {
        if (nuvioPlaying.value) nuvioPlaying.first { !it }
    }

    actual suspend fun <T> heavy(block: suspend () -> T): T = block()
}

actual fun showLiveTvNotice(text: String) = Unit
