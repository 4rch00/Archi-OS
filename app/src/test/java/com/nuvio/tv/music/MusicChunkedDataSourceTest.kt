package com.nuvio.tv.music

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.net.SocketException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MusicChunkedDataSourceTest {
    private val song = ByteArray(1_000) { it.toByte() }
    private val youtube = Uri.parse("https://r1.googlevideo.com/videoplayback?clen=1000")

    /** Serves [song]; each answer stops after [cutAfter] bytes, as an end or as an error. */
    private inner class Server(val cutAfter: Int = Int.MAX_VALUE, val throws: Boolean = false) : DataSource {
        val asked = mutableListOf<Pair<Long, Long>>()
        private var at = 0
        private var end = 0
        private var cut = 0
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            asked += dataSpec.position to dataSpec.length
            at = dataSpec.position.toInt()
            end = if (dataSpec.length < 0) song.size else at + dataSpec.length.toInt()
            cut = if (cutAfter == Int.MAX_VALUE) end else minOf(end, at + cutAfter)
            return (end - at).toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at >= cut) {
                if (throws && cut < end) throw SocketException("closed")
                return -1
            }
            val n = minOf(length, cut - at)
            song.copyInto(buffer, offset, at, at + n)
            at += n
            return n
        }
        override fun getUri(): Uri? = youtube
        override fun close() = Unit
    }

    private fun readAll(source: DataSource, uri: Uri = youtube, from: Long = 0L): ByteArray {
        source.open(DataSpec.Builder().setUri(uri).setPosition(from).build())
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    @Test
    fun `a song is read whole in short ranges`() {
        val server = Server()
        assertArrayEquals(song, readAll(MusicChunkedDataSource(server, chunkBytes = 300)))
        assertEquals(listOf(0L to 300L, 300L to 300L, 600L to 300L, 900L to 100L), server.asked)
    }

    @Test
    fun `a connection closed part way is not the end of the song`() {
        assertArrayEquals(song, readAll(MusicChunkedDataSource(Server(cutAfter = 70), chunkBytes = 300)))
        assertArrayEquals(song, readAll(MusicChunkedDataSource(Server(cutAfter = 70, throws = true), chunkBytes = 300)))
        assertArrayEquals(song.copyOfRange(450, 1_000), readAll(MusicChunkedDataSource(Server(cutAfter = 70), 300), from = 450))
    }

    @Test
    fun `a song that cannot be read on fails instead of ending early`() {
        val failure = runCatching { readAll(MusicChunkedDataSource(Server(cutAfter = 0), chunkBytes = 300)) }.exceptionOrNull()
        assertTrue(failure is EOFException)
    }

    @Test
    fun `other servers are left alone`() {
        val server = Server()
        assertArrayEquals(song, readAll(MusicChunkedDataSource(server, 300), Uri.parse("http://192.168.1.2/a.mp3?clen=1000")))
        assertEquals(1, server.asked.size)
    }
}
