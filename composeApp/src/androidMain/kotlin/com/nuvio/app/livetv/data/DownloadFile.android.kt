package com.nuvio.app.livetv.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal actual fun openDownloadFile(path: String): DownloadFile = object : DownloadFile {
    private val file = File(path).also { it.parentFile?.mkdirs() }.outputStream()
    private var out: OutputStream? = null
    private var start = ByteArray(0)
    private var closed = false

    override fun write(bytes: ByteArray, count: Int) {
        out?.let { return it.write(bytes, 0, count) }
        // The first two bytes tell whether it's zipped already, and can come in one at a time.
        start += bytes.copyOf(count)
        if (start.size >= 2) begin()
    }

    private fun begin() {
        val zipped = start.size >= 2 && start[0] == 0x1f.toByte() && start[1] == 0x8b.toByte()
        val to = if (zipped) file.buffered(64 * 1024) else object : GZIPOutputStream(file, 64 * 1024) {
            init { def.setLevel(Deflater.BEST_SPEED) }
        }
        out = to
        to.write(start)
        start = ByteArray(0)
    }

    override fun close() {
        if (closed) return
        closed = true
        file.use {
            if (out == null) begin()
            out?.close()
        }
    }
}

private fun unzipped(path: String): InputStream {
    val raw = File(path).inputStream().buffered(64 * 1024)
    return try {
        raw.mark(2)
        val zipped = raw.read() == 0x1f && raw.read() == 0x8b
        raw.reset()
        if (zipped) GZIPInputStream(raw, 64 * 1024) else raw
    } catch (e: Throwable) {
        raw.close()
        throw e
    }
}

/** Fills [into] as far as the stream goes: one read can give less than was asked for. */
private fun InputStream.fill(into: ByteArray): Int {
    var size = 0
    while (size < into.size) {
        val n = read(into, size, into.size - size)
        if (n < 0) break
        size += n
    }
    return size
}

internal actual fun sameUnzipped(a: String, b: String): Boolean = runCatching {
    unzipped(a).use { one ->
        unzipped(b).use { two ->
            val left = ByteArray(64 * 1024)
            val right = ByteArray(64 * 1024)
            while (true) {
                val n = one.fill(left)
                if (n != two.fill(right)) return@runCatching false
                for (i in 0 until n) if (left[i] != right[i]) return@runCatching false
                if (n < left.size) return@runCatching true
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }
}.getOrDefault(false)

internal actual fun unzippedPrefix(path: String, most: Int): ByteArray? = runCatching {
    val bytes = ByteArray(most)
    bytes.copyOf(unzipped(path).use { it.fill(bytes) })
}.getOrNull()
