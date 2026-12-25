package com.nuvio.tv.music

import android.app.Application
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadRequest
import java.io.File
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class MusicSongCacheTest {
    private fun address(id: String, itag: Int, sign: String, clen: Long = 4_000_000, tags: String = "") = Uri.parse(
        "https://r1.googlevideo.com/videoplayback?id=$id&itag=$itag&clen=$clen&lmt=5&dur=200&mime=audio/webm&xtags=$tags&sig=$sign"
    )

    @Test
    fun manifestPartsAreStoredBySongNotByAddress() {
        MusicSongCache.note("song", listOf(address("a", 251, "x")))
        MusicSongCache.note("song", listOf(address("b", 251, "y")))
        // the player names each part of a manifest by its plain address
        fun part(uri: Uri) = DataSpec.Builder().setUri(uri).setKey(uri.toString()).setPosition(10).setLength(20).build()
        val first = MusicSongCache.keyOf(part(address("a", 251, "x")))
        assertEquals(first, MusicSongCache.keyOf(part(address("b", 251, "y"))))
        assertEquals("music:song:yt|251|5||4000000", first)
        assertEquals(address("z", 251, "x").toString(), MusicSongCache.keyOf(part(address("z", 251, "x"))))
    }

    @Test
    fun aGivenNameIsKept() {
        val spec = DataSpec.Builder().setUri("https://example.com/a.flac").setKey("music:abc:Tidal").build()
        assertEquals("music:abc:Tidal", MusicSongCache.keyOf(spec))
    }

    @Test
    fun piecesStartAtWhatIsHeardAndThenGoBack() {
        val mb = 1024L * 1024L
        assertEquals(listOf(0L, mb, 2 * mb), MusicSongCache.pieces(2 * mb + 5, 0))
        assertEquals(listOf(mb, 2 * mb, 0L), MusicSongCache.pieces(2 * mb + 5, mb + 7))
        assertEquals(listOf(2 * mb, 0L, mb), MusicSongCache.pieces(2 * mb + 5, 99 * mb))
        assertEquals(emptyList<Long>(), MusicSongCache.pieces(0, 0))
        // an hour-long mix is only fetched a stretch ahead
        assertEquals(16, MusicSongCache.pieces(200 * mb, 50 * mb).size)
        assertEquals(50 * mb, MusicSongCache.pieces(200 * mb, 50 * mb).first())
    }

    @Test
    fun theNextSongIsFetchedInTheFormatThatWillPlay() {
        val low = address("a", 249, "x", clen = 1_250_000)
        val high = address("a", 251, "x", clen = 4_000_000)
        val dubbed = address("a", 251, "x", clen = 4_000_000, tags = "acont%3Ddubbed")
        assertEquals(high, MusicSongCache.pick(listOf(dubbed, low, high), 320, null))
        assertEquals(low, MusicSongCache.pick(listOf(dubbed, low, high), 96, null))
        assertEquals(low, MusicSongCache.pick(listOf(high, low), 320, "249"))
        assertNull(MusicSongCache.pick(emptyList(), 320, null))
    }

    private fun sound(at: Long) = (at * 31 % 251).toByte()

    /** A stand-in for YouTube: links signed "old" are refused past the first megabyte, as happens a minute into a song. */
    private class FakeTube(val served: MutableList<String>, val sound: (Long) -> Byte) : BaseDataSource(true), HttpDataSource {
        private var spec: DataSpec? = null
        private var at = 0L
        private var left = 0L
        override fun open(dataSpec: DataSpec): Long {
            spec = dataSpec
            val sign = dataSpec.uri.getQueryParameter("sig").orEmpty()
            if (sign == "old" && dataSpec.position >= 1024 * 1024) {
                throw HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), dataSpec, ByteArray(0))
            }
            served += "$sign@${dataSpec.position}"
            val total = checkNotNull(dataSpec.uri.getQueryParameter("clen")).toLong()
            at = dataSpec.position
            left = if (dataSpec.length < 0) total - at else minOf(dataSpec.length, total - at)
            return left
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (left == 0L) return -1
            val count = minOf(length.toLong(), left).toInt()
            repeat(count) { buffer[offset + it] = sound(at + it) }
            at += count
            left -= count
            return count
        }
        override fun getUri() = spec?.uri
        override fun close() { spec = null }
        override fun setRequestProperty(name: String, value: String) = Unit
        override fun clearRequestProperty(name: String) = Unit
        override fun clearAllRequestProperties() = Unit
        override fun getResponseCode() = 200
        override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
    }

    @Test
    fun aRefusedLinkIsReplacedAndTheWholeSongIsStored() {
        val app = RuntimeEnvironment.getApplication()
        val served = Collections.synchronizedList(ArrayList<String>())
        val tube = DataSource.Factory { FakeTube(served, ::sound) }
        val database = StandaloneDatabaseProvider(app)
        MusicSongCache.open(app, database, 64L * 1024 * 1024, tube)
        val length = 3L * 1024 * 1024 + 77
        val old = address("one", 251, "old", clen = length)
        val fresh = address("two", 251, "new", clen = length)
        MusicSongCache.note("whole", listOf(old))
        MusicSongCache.prepareNext("whole", 320)
        // the same song looked up again while the first links are being used
        val key = checkNotNull(MusicSongCache.youTubeKey(old))
        val store = checkNotNull(MusicSongCache.store)
        waitFor { store.isCached(key, 0, 1024 * 1024) }
        MusicSongCache.note("whole", listOf(fresh))
        waitFor { store.isCached(key, 0, length) }
        assertTrue(served.any { it.startsWith("new@") })

        // the player still holds the refused address, and hears the stored song without asking YouTube
        served.clear()
        val downloads = SimpleCache(File(app.cacheDir, "downloads-a"), NoOpCacheEvictor(), database)
        val player = MusicSongCache.playerSource(downloads, tube).createDataSource()
        val part = DataSpec.Builder().setUri(old).setKey(old.toString()).setPosition(2_000_000).setLength(500_000).build()
        val heard = DataSourceInputStream(player, part).use { it.readBytes() }
        assertEquals(500_000, heard.size)
        assertTrue(heard.indices.all { heard[it] == sound(2_000_000L + it) })
        assertEquals(emptyList<String>(), served.toList())
        assertEquals(0, downloads.keys.size)
        downloads.release()
    }

    @Test
    fun oldStreamsLeaveTheDownloadsAlone() {
        val app = RuntimeEnvironment.getApplication()
        val downloads = SimpleCache(File(app.cacheDir, "downloads-b"), NoOpCacheEvictor(), StandaloneDatabaseProvider(app))
        fun put(key: String, bytes: ByteArray) {
            val hole = checkNotNull(downloads.startReadWriteNonBlocking(key, 0, bytes.size.toLong()))
            val file = downloads.startFile(key, 0, bytes.size.toLong())
            file.writeBytes(bytes)
            downloads.commitFile(file, bytes.size.toLong())
            downloads.releaseHoleSpan(hole)
        }
        val kept = address("k", 251, "x").toString()
        val manifest = "http://127.0.0.1:4000/yt/k.mpd"
        put(manifest, "<MPD><BaseURL>${kept.replace("&", "&amp;")}</BaseURL></MPD>".toByteArray())
        put(kept, ByteArray(10))
        put(address("other", 251, "x").toString(), ByteArray(10))
        put("music:abc:youtube", ByteArray(10))
        put("http://127.0.0.1:4000/yt/other.mpd", ByteArray(10))
        val request = DownloadRequest.Builder("k", Uri.parse(manifest)).setMimeType("application/dash+xml").build()
        val unknown = DownloadRequest.Builder("h", Uri.parse("https://example.com/a.m3u8")).setMimeType("application/x-mpegURL").build()

        // a download whose parts cannot be told apart: nothing is removed
        assertFalse(MusicSongCache.clearOldStreams(downloads, listOf(request, unknown)))
        assertEquals(5, downloads.keys.size)
        assertTrue(MusicSongCache.clearOldStreams(downloads, listOf(request)))
        assertEquals(setOf(manifest, kept), downloads.keys.toSet())
        downloads.release()
    }

    private fun waitFor(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "took too long" }
            Thread.sleep(20)
        }
    }
}
