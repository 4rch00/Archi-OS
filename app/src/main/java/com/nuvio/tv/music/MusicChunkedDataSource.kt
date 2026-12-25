package com.nuvio.tv.music

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * Reads a YouTube audio stream as a run of short ranges and hands it on as one unbroken stream.
 *
 * A single long request to YouTube's servers can be closed part way through (a throttled or recycled connection) and
 * a response that simply stops reads as the end of the song, so the song ends a minute in and the next one starts.
 * Here every request asks for one megabyte, the end of a range is never taken for the end of the song, a range that
 * drops is asked for again from where it stopped, and a stream that still cannot be read fails loudly (so the
 * player's own retry looks the song up again) instead of finishing early.
 *
 * It only acts on YouTube's own media addresses that say how long the stream is (the `clen` value); anything else
 * (a Navidrome server, a WebDAV file, an add-on's stream) passes straight through.
 */
@UnstableApi
internal class MusicChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = ChunkBytes,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var passthrough = false
    private var opened = false
    private var position = 0L
    private var remaining = 0L
    private var rangeRemaining = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        val total = totalLength(dataSpec.uri)
        if (total == null || dataSpec.position >= total) {
            passthrough = true
            return upstream.open(dataSpec)
        }
        passthrough = false
        position = dataSpec.position
        remaining = if (dataSpec.length < 0) total - position else minOf(dataSpec.length, total - position)
        rangeRemaining = 0L
        if (remaining > 0L) openNextRange()
        return remaining
    }

    private fun openNextRange() {
        closeRange()
        rangeRemaining = minOf(chunkBytes, remaining)
        // close() is owed even when this open throws
        opened = true
        upstream.open(checkNotNull(baseSpec).buildUpon().setPosition(position).setLength(rangeRemaining).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0L) return -1
        repeat(MaxReadAttempts) { attempt ->
            if (rangeRemaining == 0L) openNextRange()
            val count = try {
                upstream.read(buffer, offset, minOf(length.toLong(), rangeRemaining).toInt())
            } catch (error: IOException) {
                // a body cut short can throw rather than return the end
                if (attempt == MaxReadAttempts - 1 || !error.canResume()) throw error
                -1
            }
            if (count >= 0) {
                position += count
                rangeRemaining -= count
                remaining -= count
                return count
            }
            // the range ended early: ask again from where it stopped
            rangeRemaining = 0L
        }
        // an ordinary end here would let a cut-off song be taken (and kept in the cache) for a whole one
        throw EOFException("Stream stopped at byte $position with $remaining bytes still to come")
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        try {
            if (passthrough) upstream.close() else closeRange()
        } finally {
            baseSpec = null
            passthrough = false
            rangeRemaining = 0L
            remaining = 0L
        }
    }

    private fun closeRange() {
        if (opened) {
            opened = false
            upstream.close()
        }
    }

    private fun IOException.canResume(): Boolean {
        if (Thread.currentThread().isInterrupted) return false
        for (cause in generateSequence<Throwable>(this) { it.cause }) {
            when (cause) {
                is SocketTimeoutException, is EOFException, is ProtocolException, is SocketException -> return true
                is InterruptedIOException -> return false
            }
        }
        return false
    }

    private companion object {
        const val ChunkBytes = 1024L * 1024L
        const val MaxReadAttempts = 3

        /** The stream's length, when this is one of YouTube's media addresses and it says so. */
        fun totalLength(uri: Uri): Long? = runCatching {
            uri.takeIf { it.isHierarchical && (it.host == "googlevideo.com" || it.host?.endsWith(".googlevideo.com") == true) }
                ?.getQueryParameter("clen")
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
        }.getOrNull()
    }
}
