package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.CompactHttpLink
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal interface ChannelCacheReader {
    fun nextBoolean(): Boolean
    fun nextInt(): Int
    fun nextDouble(): Double
    fun nextUTF(): String
}

/** Counts consumed bytes, excluding read-ahead. The mapping and parser share the same
 * descriptor so an atomic cache replacement cannot change a published link. */
internal class ChannelCacheInput(private val source: FileInputStream) :
    BufferedInputStream(source, 256 * 1024), ChannelCacheReader {
    /** Select one reader for the lifetime of this stream. Never mix buffered and custom reads. */
    fun reader(usePlatformDecoder: Boolean): ChannelCacheReader {
        if (!usePlatformDecoder) return this
        val input = DataInputStream(this)
        return object : ChannelCacheReader {
            override fun nextBoolean() = input.readBoolean()
            override fun nextInt() = input.readInt()
            override fun nextDouble() = input.readDouble()
            override fun nextUTF() = input.readUTF()
        }
    }

    // Single reader. Do not intercept every byte just to track offsets. Account for
    // read-ahead only when sealing a compact link. No seek/stat per channel.
    private var fast = false
    private var base = 0L
    private fun refill() {
        fast = true
        base += count
        val n = source.read(buf, 0, buf.size)
        if (n <= 0) throw java.io.EOFException()
        pos = 0
        count = n
    }

    fun position() = if (fast) base + pos else source.channel.position() - count + pos

    // Use a separate fast reader for the sequential path. The normal stream API
    // remains available to callers which consume the stream through DataInputStream.
    fun nextByte(): Int {
        if (pos >= count) refill()
        return buf[pos++].toInt() and 255
    }
    override fun nextBoolean() = nextByte() != 0
    override fun nextInt(): Int {
        if (count - pos < 4) return (nextByte() shl 24) or (nextByte() shl 16) or
            (nextByte() shl 8) or nextByte()
        val at = pos
        val buf = this.buf
        pos += 4
        return (buf[at].toInt() shl 24) or ((buf[at + 1].toInt() and 255) shl 16) or
            ((buf[at + 2].toInt() and 255) shl 8) or (buf[at + 3].toInt() and 255)
    }

    override fun nextDouble() = Double.fromBits((nextInt().toLong() shl 32) or (nextInt().toLong() and 0xffffffffL))

    // DataOutput.writeUTF uses modified UTF-8, including for NUL and surrogate pairs.
    // Delegate those records to the platform decoder, also across buffer boundaries.
    private val scratch = ByteArray(65537)
    private val utfSource = java.io.ByteArrayInputStream(scratch)
    private val utfReader = java.io.DataInputStream(utfSource)
    override fun nextUTF(): String {
        val length = (nextByte() shl 8) or nextByte()
        if (length == 0) return ""
        if (length <= count - pos) {
            val start = pos
            val buf = this.buf
            val end = start + length
            var i = start
            while (i < end && buf[i] > 0) i++
            if (i == end) {
                pos = end
                return String(buf, start, length, Charsets.US_ASCII)
            }
        }
        scratch[0] = (length ushr 8).toByte()
        scratch[1] = length.toByte()
        var copied = 0
        while (copied < length) {
            if (pos >= count) refill()
            val n = minOf(length - copied, count - pos)
            System.arraycopy(buf, pos, scratch, copied + 2, n)
            pos += n
            copied += n
        }
        utfSource.reset()
        return utfReader.readUTF()
    }

    fun mapping(): ByteBuffer? = runCatching {
        val size = source.channel.size()
        if (size in 1L..Int.MAX_VALUE.toLong())
            source.channel.map(FileChannel.MapMode.READ_ONLY, 0, size) else null
    }.getOrNull()
}

/** One assembly pass only. No global pool, file handles or credentials in diagnostics. */
internal class ChannelLinkStorage(
    private val hidden: HiddenEverywhere?,
    private val cache: ChannelCacheInput? = null,
    private val directory: File? = null
) {
    private val mapping by lazy { cache?.mapping() }
    private var page: Page? = null
    private var disabled = false
    private var packed = 0
    private var bytes = 0L

    fun store(key: String, groupId: String, group: String, url: String): CharSequence {
        if (hidden == null || disabled || url.length !in 32..65535 ||
            !(url.startsWith("http://") || url.startsWith("https://")) ||
            !hidden.hides(key, groupId, group) || url.any { it.code !in 1..127 }) return url
        // For non-zero ASCII, writeUTF's payload is byte-for-byte the original link.
        val result = if (cache != null) {
            val mapped = mapping ?: return url
            val offset = cache.position() - url.length
            if (offset < 0 || offset + url.length > mapped.limit()) return url
            Link(mapped, offset.toInt(), url.length, url.hashCode())
        } else {
            val dir = directory ?: return url
            if ((page?.remaining ?: 0) < url.length) {
                finishPage(dir)
                if (disabled) return url
                page = Page()
            }
            page!!.append(url)
        }
        packed++
        bytes += url.length
        return result
    }

    private fun finishPage(dir: File) {
        val current = page ?: return
        page = null
        if (!current.seal(dir)) disabled = true
    }

    fun finish() {
        directory?.let { finishPage(it) }
        if (hidden != null) {
            val runtime = Runtime.getRuntime()
            LiveTvLoadReport.add("Channel links: $packed compact, ${bytes / 1024} KiB payload, " +
                "heap ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} MiB")
        }
    }

    // Fresh imports have no saved offsets yet. Seal small pages before publication.
    // Unlink before writing any URL. Low storage or a failed map leaves the page readable in RAM.
    private class Page {
        var buffer: ByteBuffer = ByteBuffer.allocate(512 * 1024)
            private set
        val remaining get() = buffer.remaining()
        fun append(url: String): Link {
            val offset = buffer.position()
            buffer.put(url.toByteArray(Charsets.US_ASCII))
            return Link(this, offset, url.length, url.hashCode())
        }
        fun seal(dir: File): Boolean = runCatching {
            val tmp = File.createTempFile("live-links-", ".tmp", dir)
            var unlinked = false
            try {
                RandomAccessFile(tmp, "rw").use { file ->
                    // Unlink before writing on platforms that allow it (Android/Linux), so a
                    // crash leaves no temp file. Windows refuses while the handle is open; keep
                    // the mapped file there and clean it up at process exit.
                    unlinked = runCatching { tmp.delete() }.getOrDefault(false)
                    val size = buffer.position()
                    file.write(buffer.array(), 0, size)
                    buffer = file.channel.map(FileChannel.MapMode.READ_ONLY, 0, size.toLong())
                }
                if (!unlinked && tmp.exists()) {
                    runCatching { tmp.delete() }
                    if (tmp.exists()) tmp.deleteOnExit()
                }
                true
            } finally {
                if (!unlinked) runCatching { tmp.delete() }
            }
        }.getOrDefault(false)
    }

    private class Link(
        private val source: Any,
        private val offset: Int,
        override val length: Int,
        private val hash: Int
    ) : CompactHttpLink {
        private val data get() = if (source is Page) source.buffer else source as ByteBuffer
        override fun get(index: Int): Char {
            require(index in 0 until length)
            return data.get(offset + index).toInt().toChar()
        }
        override fun subSequence(startIndex: Int, endIndex: Int) = toString().substring(startIndex, endIndex)
        override fun toString(): String {
            val bytes = ByteArray(length)
            val view = data.duplicate()
            view.position(offset)
            view.get(bytes)
            return String(bytes, Charsets.US_ASCII)
        }
        override fun hashCode() = hash
        override fun equals(other: Any?) = this === other ||
            (other is Link && hash == other.hash && length == other.length &&
                (0 until length).all { this[it] == other[it] })
    }
}

internal class ChannelTextPool {
    private val values = HashMap<String, String>()
    fun share(text: String): String = values[text] ?: text.also {
        if (values.size < 8192 && text.length <= 256) values[text] = it
    }
}
